package com.srm.manager.ui

import com.srm.manager.data.AuditEntry
import com.srm.manager.data.JailbreakState
import com.srm.manager.data.PolicyRule

internal enum class PolicyDecision { ALLOWED, DENIED }

internal sealed interface AccessEvidence {
    data object Unverified : AccessEvidence
    data class RecordedDenial(val timestamp: String) : AccessEvidence
}

/**
 * User-visible status for a saved authorization, kept structured so formatting
 * and localization happen at the UI boundary. A rule is policy state only; it
 * is never presented as proof that the app used root or that a request
 * succeeded.
 */
internal data class AuthorizationStatus(
    val policyDecision: PolicyDecision,
    val accessEvidence: AccessEvidence,
)

internal fun authorizationStatus(
    rule: PolicyRule,
    audit: List<AuditEntry>,
): AuthorizationStatus {
    if (!rule.allow) {
        return AuthorizationStatus(PolicyDecision.DENIED, AccessEvidence.Unverified)
    }
    // grant/approve entries carry the Manager actor uid and the target package;
    // auth/request entries carry the requesting app's uid and package.
    val latestDecision = audit.withIndex().lastOrNull { (_, entry) ->
        (entry.op == "grant" || entry.op == "approve") && entry.matchesPackage(rule.pkg)
    }
    val denialAfterDecision = latestDecision?.let { decision ->
        audit.withIndex().lastOrNull { (index, entry) ->
            index > decision.index &&
                entry.uid == rule.uid && entry.matchesPackage(rule.pkg) &&
                (entry.op == "auth" || entry.op == "request") &&
                entry.decision == "deny"
        }
    }?.value
    return if (denialAfterDecision != null) {
        AuthorizationStatus(PolicyDecision.ALLOWED, AccessEvidence.RecordedDenial(denialAfterDecision.timestamp))
    } else {
        AuthorizationStatus(PolicyDecision.ALLOWED, AccessEvidence.Unverified)
    }
}

private fun AuditEntry.matchesPackage(pkg: String): Boolean =
    detail == pkg || detail.startsWith("$pkg ")

internal data class SharedUidScope(
    val uid: Int,
    val packages: List<String>,
    val selectedPackage: String,
)

/** Exact UID scope shown before a shared-UID decision; null for a single-package UID. */
internal fun sharedUidScopeNotice(
    uid: Int,
    packages: List<String>,
    selectedPackage: String,
): SharedUidScope? {
    val affected = packages.map { it.trim() }.filter { it.isNotEmpty() }.distinct().sorted()
    if (affected.size <= 1) return null
    return SharedUidScope(uid, affected, selectedPackage)
}

internal data class SharedUidCard(val uid: Int, val packages: List<String>)

/** Short line for an authorized-app card; null for a single-package UID. */
internal fun sharedUidCardNotice(uid: Int, packages: List<String>): SharedUidCard? {
    val affected = packages.map { it.trim() }.filter { it.isNotEmpty() }.distinct().sorted()
    if (affected.size <= 1) return null
    return SharedUidCard(uid, affected)
}

internal enum class AppFacingSuState { UNAVAILABLE, MOUNTED, NOT_MOUNTED }

internal data class AppFacingSuStatus(
    /** true = mounted, false = confirmed missing, null = unknown. */
    val mounted: Boolean?,
    val state: AppFacingSuState,
)

/**
 * App-facing `su` depends on the jailbreak overlay mounting PhantomSU's su
 * client as `/system/bin/su`, not on a policy rule alone. This uses only the
 * daemon's existing jailbreak status result.
 */
internal fun appFacingSuStatus(serviceDown: Boolean, jailbreak: JailbreakState): AppFacingSuStatus = when {
    serviceDown || !jailbreak.available -> AppFacingSuStatus(
        mounted = null,
        state = AppFacingSuState.UNAVAILABLE,
    )
    jailbreak.appSu -> AppFacingSuStatus(mounted = true, state = AppFacingSuState.MOUNTED)
    else -> AppFacingSuStatus(mounted = false, state = AppFacingSuState.NOT_MOUNTED)
}
