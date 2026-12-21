package com.srm.manager.ui

/**
 * One reviewed selection waiting for an explicit confirmation. It is held only
 * in transient UI state, so rotation, process restoration, dismissal or a
 * vanished callback cannot write a policy decision.
 */
internal data class PendingConsent(val app: InstalledApp) {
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
    ) : ConsentOutcome

    data class Rejected(val message: String) : ConsentOutcome
}

/**
 * Evaluates a confirmation against the current package mapping and policy.
 * Any change to the selected package or its UID scope rejects the stale
 * confirmation before a write. The result is pure so tests can inject package
 * and policy state.
 */
internal fun evaluateConsent(
    pending: PendingConsent?,
    currentUidPackages: List<String>?,
    existingPolicyUids: Set<Int>,
    serviceDown: Boolean,
    sessionLive: Boolean,
    busy: Boolean,
    inFlight: Boolean,
): ConsentOutcome {
    val selected = pending?.app ?: return ConsentOutcome.Rejected(NOTHING_SAVED)
    if (inFlight || busy) return ConsentOutcome.Rejected("A decision is already in progress. Nothing was saved.")
    if (serviceDown) return ConsentOutcome.Rejected("The root service is not available. Nothing was saved.")
    if (!sessionLive) return ConsentOutcome.Rejected("A live root session is required to change access. Nothing was saved.")
    if (selected.uid !in 10000..19999) {
        return ConsentOutcome.Rejected("This UID is outside the supported app range. Nothing was saved.")
    }
    val current = currentUidPackages?.let(::normalizeUidPackages).orEmpty()
    if (current.isEmpty() || selected.packageName !in current) {
        return ConsentOutcome.Rejected("App identity is no longer available. Select the app again. Nothing was saved.")
    }
    if (current != pending.scopeAtReview) {
        return ConsentOutcome.Rejected(
            "App identity or shared-UID scope changed. Review the app again. Nothing was saved.",
        )
    }
    if (selected.uid in existingPolicyUids) {
        return ConsentOutcome.Rejected("A policy rule for UID ${selected.uid} already exists. Nothing was saved.")
    }
    return ConsentOutcome.Submitted(selected.uid, selected.packageName, current)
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
    )
    if (outcome is ConsentOutcome.Submitted) write(outcome)
    return outcome
}

internal const val NOTHING_SAVED = "No app decision was confirmed. Nothing was saved."
