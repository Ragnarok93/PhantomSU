package com.srm.manager.ui

import java.util.UUID

internal enum class ConsentAction {
    GRANT, DENY, REVOKE, UNDENY,
    APPROVE_ONCE, APPROVE_TIMED, APPROVE_ALWAYS, REJECT,
    ;

    val changesPolicy: Boolean
        get() = this !in setOf(REJECT)

    val label: String
        get() = when (this) {
            GRANT -> "Grant permanent access"
            DENY -> "Deny access"
            REVOKE -> "Revoke access"
            UNDENY -> "Lift deny rule"
            APPROVE_ONCE -> "Allow one use"
            APPROVE_TIMED -> "Allow for 10 minutes"
            APPROVE_ALWAYS -> "Allow permanently"
            REJECT -> "Deny this request"
        }
}

/** Maximum age of a reviewed selection before it must be reopened. */
internal const val PENDING_CONSENT_TTL_MS = 120_000L

internal fun newOperationId(): String = UUID.randomUUID().toString()

/**
 * One reviewed selection waiting for an explicit confirmation. It is held only
 * in transient UI state, so rotation, process restoration, dismissal or a
 * vanished callback cannot write a policy decision.
 */
internal data class PendingConsent(
    val app: InstalledApp,
    val action: ConsentAction = ConsentAction.GRANT,
    val requestId: Int? = null,
    val durationSpec: String? = null,
    val operationId: String = newOperationId(),
    val createdAtMs: Long = System.currentTimeMillis(),
    val sessionId: Long? = null,
    val actorUid: Int? = null,
    val userId: Int = 0,
) {
    val identity: String get() = app.identity

    /** Sorted package list for this UID as shown in the review dialog. */
    val scopeAtReview: List<String> = normalizeUidPackages(app.sharedUidPackages)
}

internal fun normalizeUidPackages(packages: List<String>): List<String> =
    packages.map { it.trim() }.filter { it.isNotEmpty() }.distinct().sorted()

internal sealed interface ConsentOutcome {
    data class Submitted(
        val uid: Int,
        val packageName: String,
        val scope: List<String>,
        val action: ConsentAction = ConsentAction.GRANT,
        val requestId: Int? = null,
        val durationSpec: String? = null,
        val operationId: String = "",
        val actorUid: Int? = null,
        val sessionId: Long? = null,
        val decidedAtMs: Long = 0L,
    ) : ConsentOutcome

    data class Rejected(val message: String) : ConsentOutcome
}

/**
 * Evaluates a confirmation against the current package mapping, selected
 * provider session, actor, user and policy. Any change to those values, expiry
 * of the review, or a duplicate in-flight decision rejects before a write.
 */
internal fun evaluateConsent(
    pending: PendingConsent?,
    currentUidPackages: List<String>?,
    existingPolicyUids: Set<Int>,
    serviceDown: Boolean,
    sessionLive: Boolean,
    busy: Boolean,
    inFlight: Boolean,
    nowMs: Long = System.currentTimeMillis(),
    currentSessionId: Long? = pending?.sessionId,
    currentActorUid: Int? = pending?.actorUid,
    currentUserId: Int = pending?.userId ?: 0,
    currentRequestIds: Set<Int>? = null,
): ConsentOutcome {
    val selected = pending?.app ?: return ConsentOutcome.Rejected(NOTHING_SAVED)
    if (inFlight || busy) return ConsentOutcome.Rejected("A decision is already in progress. Nothing was saved.")
    if (pending.createdAtMs <= 0L || nowMs < pending.createdAtMs || nowMs - pending.createdAtMs > PENDING_CONSENT_TTL_MS) {
        return ConsentOutcome.Rejected("This review has expired. Open the review again. Nothing was saved.")
    }
    if (serviceDown) return ConsentOutcome.Rejected("The root service is not available. Nothing was saved.")
    if (!sessionLive) return ConsentOutcome.Rejected("A live root session is required to change access. Nothing was saved.")
    if (currentUserId != pending.userId || pending.userId != 0) {
        return ConsentOutcome.Rejected("Android user changed or is unsupported. Review the app again. Nothing was saved.")
    }
    if (pending.sessionId != null && currentSessionId != pending.sessionId) {
        return ConsentOutcome.Rejected("The provider session changed. Review the app again. Nothing was saved.")
    }
    if (pending.actorUid != null && currentActorUid != pending.actorUid) {
        return ConsentOutcome.Rejected("The Manager actor changed. Review the app again. Nothing was saved.")
    }
    if (selected.uid !in 10000..19999) {
        return ConsentOutcome.Rejected("This UID is outside the supported app range. Nothing was saved.")
    }
    val current = currentUidPackages?.let(::normalizeUidPackages).orEmpty()
    val revokingMissingPackage = pending.action == ConsentAction.REVOKE && current.isEmpty() &&
        selected.uid in existingPolicyUids
    if (!revokingMissingPackage) {
        if (current.isEmpty() || selected.packageName !in current) {
            return ConsentOutcome.Rejected("App identity is no longer available. Select the app again. Nothing was saved.")
        }
        if (current != pending.scopeAtReview) {
            return ConsentOutcome.Rejected(
                "App identity or shared-UID scope changed. Review the app again. Nothing was saved.",
            )
        }
    }
    if (pending.action in setOf(
            ConsentAction.GRANT, ConsentAction.APPROVE_ONCE,
            ConsentAction.APPROVE_TIMED, ConsentAction.APPROVE_ALWAYS,
        ) && selected.uid in existingPolicyUids
    ) {
        return ConsentOutcome.Rejected("A policy rule for UID ${selected.uid} already exists. Nothing was saved.")
    }
    if (pending.action in setOf(ConsentAction.REVOKE, ConsentAction.DENY, ConsentAction.UNDENY) &&
        selected.uid !in existingPolicyUids
    ) {
        return ConsentOutcome.Rejected("No saved policy rule exists for UID ${selected.uid}. Refresh and try again. Nothing was saved.")
    }
    if (pending.requestId != null && currentRequestIds != null && pending.requestId !in currentRequestIds) {
        return ConsentOutcome.Rejected("The pending request is no longer waiting. Nothing was saved.")
    }
    return ConsentOutcome.Submitted(
        uid = selected.uid,
        packageName = selected.packageName,
        scope = if (revokingMissingPackage) current else current,
        action = pending.action,
        requestId = pending.requestId,
        durationSpec = pending.durationSpec,
        operationId = pending.operationId,
        actorUid = pending.actorUid,
        sessionId = pending.sessionId,
        decidedAtMs = nowMs,
    )
}

/**
 * Validates a confirmation and invokes [write] at most once, only when the
 * outcome is [ConsentOutcome.Submitted].
 */
internal fun confirmConsent(
    pending: PendingConsent?,
    currentUidPackages: List<String>?,
    existingPolicyUids: Set<Int>,
    serviceDown: Boolean,
    sessionLive: Boolean,
    busy: Boolean,
    inFlight: Boolean,
    nowMs: Long = System.currentTimeMillis(),
    currentSessionId: Long? = pending?.sessionId,
    currentActorUid: Int? = pending?.actorUid,
    currentUserId: Int = pending?.userId ?: 0,
    currentRequestIds: Set<Int>? = null,
    write: (ConsentOutcome.Submitted) -> Unit,
): ConsentOutcome {
    val outcome = evaluateConsent(
        pending = pending,
        currentUidPackages = currentUidPackages,
        existingPolicyUids = existingPolicyUids,
        serviceDown = serviceDown,
        sessionLive = sessionLive,
        busy = busy,
        inFlight = inFlight,
        nowMs = nowMs,
        currentSessionId = currentSessionId,
        currentActorUid = currentActorUid,
        currentUserId = currentUserId,
        currentRequestIds = currentRequestIds,
    )
    if (outcome is ConsentOutcome.Submitted) write(outcome)
    return outcome
}

internal const val NOTHING_SAVED = "No app decision was confirmed. Nothing was saved."
