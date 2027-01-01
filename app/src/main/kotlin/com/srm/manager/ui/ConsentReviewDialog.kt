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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.ghostlock.app.R
import com.srm.manager.UiState
import com.srm.manager.data.CommandResult
import java.util.concurrent.atomic.AtomicBoolean

private sealed interface ConsentDialogError {
    data class Rejected(val reason: ConsentRejectReason, val uid: Int?) : ConsentDialogError
    data object JournalSaveFailed : ConsentDialogError
    data object JournalUpdateFailed : ConsentDialogError
}

@Composable
private fun consentDialogErrorText(error: ConsentDialogError): String = when (error) {
    is ConsentDialogError.Rejected -> consentRejectText(error.reason, error.uid)
    ConsentDialogError.JournalSaveFailed -> stringResource(R.string.mgr_consent_journal_save_failed)
    ConsentDialogError.JournalUpdateFailed -> stringResource(R.string.mgr_consent_journal_update_failed)
}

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
    var error by remember(pending.operationId) { mutableStateOf<ConsentDialogError?>(null) }
    val selected = pending.app
    val scopeNotice = sharedUidScopeNotice(selected.uid, pending.scopeAtReview, selected.packageName)
    val actorLabel = pending.actorUid?.let { stringResource(R.string.mgr_consent_actor_uid, it) }
        ?: stringResource(R.string.mgr_consent_actor_unknown)
    val sessionLabel = pending.sessionId?.takeIf { it >= 0 }?.let { stringResource(R.string.mgr_consent_session, it) }
        ?: stringResource(R.string.mgr_consent_session_unknown)
    val consequence = when (pending.action) {
        ConsentAction.GRANT, ConsentAction.APPROVE_ALWAYS ->
            stringResource(R.string.mgr_consent_consequence_grant, selected.packageName)
        ConsentAction.APPROVE_ONCE ->
            stringResource(R.string.mgr_consent_consequence_once, selected.packageName)
        ConsentAction.APPROVE_TIMED ->
            stringResource(R.string.mgr_consent_consequence_timed, selected.packageName)
        ConsentAction.REVOKE -> stringResource(R.string.mgr_consent_consequence_revoke, selected.uid)
        ConsentAction.DENY -> stringResource(
            R.string.mgr_consent_consequence_deny,
            selected.packageName,
            selected.uid,
        )
        ConsentAction.UNDENY -> stringResource(R.string.mgr_consent_consequence_undeny, selected.packageName)
        ConsentAction.REJECT -> stringResource(R.string.mgr_consent_consequence_reject, selected.packageName)
    }
    val actionLabel = consentActionLabel(pending.action)
    AlertDialog(
        onDismissRequest = { if (!inFlight) onDismiss() },
        title = { Text(actionLabel) },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    stringResource(
                        R.string.mgr_consent_identity,
                        selected.displayName,
                        selected.packageName,
                        selected.uid,
                    ),
                )
                if (scopeNotice != null) {
                    Text(sharedUidScopeText(scopeNotice), color = MaterialTheme.colorScheme.error)
                } else {
                    Text(
                        stringResource(
                            R.string.mgr_consent_scope_single,
                            selected.uid,
                            selected.packageName,
                        ),
                    )
                }
                Text(consequence)
                Text(
                    stringResource(
                        R.string.mgr_consent_meta,
                        actorLabel,
                        sessionLabel,
                        pending.operationId,
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (pending.actorUid == null) {
                    Text(
                        stringResource(R.string.mgr_consent_actor_unknown_warning),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                if (scopeNotice != null || pending.scopeAtReview.size > 1) {
                    Text(
                        stringResource(
                            R.string.mgr_consent_scope_confirmed,
                            pending.scopeAtReview.joinToString(", "),
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                error?.let {
                    val message = consentDialogErrorText(it)
                    Text(
                        message,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.semantics {
                            this.error(message)
                            liveRegion = LiveRegionMode.Polite
                        },
                    )
                }
            }
        },
        dismissButton = {
            TextButton(enabled = !inFlight, onClick = onDismiss) {
                Text(stringResource(R.string.mgr_common_cancel))
            }
        },
        confirmButton = {
            Button(
                enabled = !state.busy && !inFlight && !snapshot.serviceDown && snapshot.sessionLive &&
                    error != ConsentDialogError.JournalUpdateFailed,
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
                            error = ConsentDialogError.JournalSaveFailed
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
                                    error = ConsentDialogError.JournalUpdateFailed
                                }
                            }
                        }
                    }
                    when (outcome) {
                        // Consent validation can succeed even when the local journal rejected the write.
                        is ConsentOutcome.Submitted -> if (error == null) onSubmitted()
                        is ConsentOutcome.Rejected -> {
                            lock.set(false)
                            error = ConsentDialogError.Rejected(outcome.reason, outcome.uid)
                        }
                    }
                },
            ) {
                Text(
                    if (pending.action == ConsentAction.GRANT && selected.sharesUid) {
                        stringResource(R.string.mgr_consent_confirm_shared_uid, selected.uid)
                    } else {
                        actionLabel
                    },
                )
            }
        },
    )
}
