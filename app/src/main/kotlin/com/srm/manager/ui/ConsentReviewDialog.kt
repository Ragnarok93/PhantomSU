package com.srm.manager.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.srm.manager.UiState
import com.srm.manager.data.CommandResult
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Explicit review dialog for every action that affects another app's policy
 * or answers a waiting request. The pending review is transient; confirmation
 * revalidates identity, scope, user, session and actor before one write.
 */
@Composable
internal fun DecisionReviewDialog(
    pending: PendingConsent,
    state: UiState,
    onDismiss: () -> Unit,
    onSubmitted: () -> Unit = onDismiss,
    onConfirmed: (ConsentOutcome.Submitted, (CommandResult?, Throwable?) -> Unit) -> Unit,
) {
    val context = LocalContext.current
    val snapshot = state.snapshot
    val journal = remember(context) { DecisionJournal(context) }
    val lock = remember(pending.operationId) { AtomicBoolean(false) }
    val settlement = remember(pending.operationId) { DecisionSettlementTracker() }
    var inFlight by remember(pending.operationId) { mutableStateOf(false) }
    var error by remember(pending.operationId) { mutableStateOf<String?>(null) }
    val selected = pending.app
    val scopeNotice = sharedUidScopeNotice(selected.uid, pending.scopeAtReview, selected.packageName)
    val actorLabel = pending.actorUid?.let { "Manager actor UID $it" } ?: "Manager actor unknown"
    val sessionLabel = pending.sessionId?.takeIf { it >= 0 }?.let { "session #$it" } ?: "session unknown"
    val consequence = when (pending.action) {
        ConsentAction.GRANT, ConsentAction.APPROVE_ALWAYS ->
            "This saves an allow rule for ${selected.packageName} until revoked. A saved rule is policy state only; " +
                "access remains unverified until the app itself reports a successful root result."
        ConsentAction.APPROVE_ONCE -> "This allows one use for ${selected.packageName}."
        ConsentAction.APPROVE_TIMED -> "This allows access for ${selected.packageName} for 10 minutes."
        ConsentAction.REVOKE -> "This removes the saved policy rule for UID ${selected.uid}. "
        ConsentAction.DENY -> "This adds a deny rule for ${selected.packageName}. This affects every app with UID ${selected.uid}."
        ConsentAction.UNDENY -> "This lifts the deny rule for ${selected.packageName}."
        ConsentAction.REJECT -> "This denies the waiting request from ${selected.packageName}."
    }
    AlertDialog(
        onDismissRequest = { if (!inFlight) onDismiss() },
        title = { Text(pending.action.label) },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("${selected.displayName}\n${selected.packageName}\nUID ${selected.uid}")
                if (scopeNotice != null) {
                    Text(scopeNotice, color = MaterialTheme.colorScheme.error)
                } else {
                    Text("Single-package UID ${selected.uid}. Only ${selected.packageName} uses this UID.")
                }
                Text(consequence)
                Text(
                    "$actorLabel · $sessionLabel · operation ${pending.operationId}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (pending.actorUid == null) {
                    Text(
                        "Actor identity is unknown. The decision will be recorded with actor=unknown.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                if (scopeNotice != null || pending.scopeAtReview.size > 1) {
                    Text(
                        "Confirmed scope: ${pending.scopeAtReview.joinToString(", ")}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        dismissButton = {
            TextButton(enabled = !inFlight, onClick = onDismiss) { Text("Cancel") }
        },
        confirmButton = {
            Button(
                enabled = !state.busy && !inFlight && !snapshot.serviceDown && snapshot.sessionLive,
                onClick = {
                    if (!lock.compareAndSet(false, true)) return@Button
                    val currentPackages = runCatching {
                        context.packageManager.getPackagesForUid(selected.uid)?.toList()
                    }.getOrNull()
                    val outcome = confirmConsent(
                        pending = pending,
                        currentUidPackages = currentPackages,
                        existingPolicyUids = snapshot.policy.mapTo(mutableSetOf()) { it.uid },
                        serviceDown = snapshot.serviceDown,
                        sessionLive = snapshot.sessionLive,
                        busy = state.busy,
                        inFlight = inFlight,
                        currentSessionId = state.sessionId,
                        currentActorUid = snapshot.actorUid.takeIf { it >= 0 },
                        currentUserId = android.os.Process.myUid() / 100000,
                        currentRequestIds = snapshot.requests.mapTo(mutableSetOf()) { it.id },
                    ) { submission ->
                        val recorded = journal.record(
                            DecisionRecord(
                                operationId = submission.operationId,
                                action = submission.action,
                                uid = submission.uid,
                                packageName = submission.packageName,
                                scopeAtConfirmation = submission.scope,
                                requestId = submission.requestId,
                                durationSpec = submission.durationSpec,
                                actorUid = submission.actorUid,
                                sessionId = submission.sessionId,
                                confirmedAtMs = submission.decidedAtMs,
                                outcome = DecisionOutcome.PENDING,
                            ),
                        )
                        if (!recorded) {
                            error = "Could not save the decision journal. Nothing was sent."
                            lock.set(false)
                            return@confirmConsent
                        }
                        inFlight = true
                        error = null
                        onConfirmed(submission) { result, failure ->
                            settlement.settle {
                                val (outcome, detail) = decisionOutcomeFor(result, failure)
                                val saved = journal.update(submission.operationId, outcome, detail)
                                inFlight = false
                                if (!saved) {
                                    error = "The decision was sent, but its journal status could not be saved."
                                }
                            }
                        }
                    }
                    when (outcome) {
                        is ConsentOutcome.Submitted -> onSubmitted()
                        is ConsentOutcome.Rejected -> {
                            lock.set(false)
                            error = outcome.message
                        }
                    }
                },
            ) {
                Text(
                    if (pending.action == ConsentAction.GRANT && selected.sharesUid) {
                        "Allow for UID ${selected.uid}"
                    } else {
                        pending.action.label
                    },
                )
            }
        },
    )
}
