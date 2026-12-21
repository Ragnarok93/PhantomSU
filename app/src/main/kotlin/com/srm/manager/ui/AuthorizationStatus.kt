package com.srm.manager.ui

import com.srm.manager.data.AuditEntry
import com.srm.manager.data.JailbreakState
import com.srm.manager.data.PolicyRule

/**
 * User-visible status for a saved authorization. A rule is policy state only;
 * it is never presented as proof that the app used root or that a request
 * succeeded. Only a matching explicit denial recorded after the latest policy
 * decision is a trustworthy app-specific outcome from the loaded audit view.
 */
internal data class AuthorizationStatus(
    val policyLabel: String,
    val accessLabel: String,
    val accessDetail: String,
)

internal fun authorizationStatus(
    rule: PolicyRule,
    audit: List<AuditEntry>,
    durationText: String,
): AuthorizationStatus {
    val decisionLabel = if (rule.allow) "Allowed by policy" else "Denied by policy"
    val policyLabel = "$decisionLabel · $durationText"
    if (!rule.allow) {
        return AuthorizationStatus(
            policyLabel = policyLabel,
            accessLabel = "Access unverified",
            accessDetail = "A deny rule does not prove whether the app tried to use root.",
        )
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
        AuthorizationStatus(
            policyLabel = policyLabel,
            accessLabel = "Denied for that recorded request",
            accessDetail = "A request from this package was denied at ${denialAfterDecision.timestamp}. " +
                "This applies only to that recorded request, not to every later attempt.",
        )
    } else {
        AuthorizationStatus(
            policyLabel = policyLabel,
            accessLabel = "Access unverified",
            accessDetail = "No trustworthy app-specific success result is recorded. " +
                "A saved policy rule, an active Manager service or another app's result does not prove " +
                "that this app completed a root request.",
        )
    }
}

private fun AuditEntry.matchesPackage(pkg: String): Boolean =
    detail == pkg || detail.startsWith("$pkg ")

/** Exact UID scope shown before a shared-UID decision. */
internal fun sharedUidScopeNotice(
    uid: Int,
    packages: List<String>,
    selectedPackage: String,
): String? {
    val affected = packages.map { it.trim() }.filter { it.isNotEmpty() }.distinct().sorted()
    if (affected.size <= 1) return null
    return "Shared UID $uid is used by ${affected.joinToString(", ")}. " +
        "Provider root checks are per UID, so this decision affects every app with UID $uid; " +
        "PhantomSU cannot isolate $selectedPackage. The saved rule names $selectedPackage."
}

/** Short line for an authorized-app card; null for a single-package UID. */
internal fun sharedUidCardNotice(uid: Int, packages: List<String>): String? {
    val affected = packages.map { it.trim() }.filter { it.isNotEmpty() }.distinct().sorted()
    if (affected.size <= 1) return null
    return "Shares UID $uid with ${affected.joinToString(", ")} · provider root scope is the whole UID"
}

internal data class AppFacingSuStatus(
    /** true = mounted, false = confirmed missing, null = unknown. */
    val mounted: Boolean?,
    val text: String,
)

/**
 * App-facing `su` depends on the jailbreak overlay mounting PhantomSU's su
 * client as `/system/bin/su`, not on a policy rule alone. This uses only the
 * daemon's existing jailbreak status result.
 */
internal fun appFacingSuStatus(serviceDown: Boolean, jailbreak: JailbreakState): AppFacingSuStatus = when {
    serviceDown || !jailbreak.available -> AppFacingSuStatus(
        mounted = null,
        text = "App-facing su status unavailable. A saved policy rule does not install su.",
    )
    jailbreak.appSu -> AppFacingSuStatus(
        mounted = true,
        text = "App-facing su: /system/bin/su is mounted for new app processes.",
    )
    else -> AppFacingSuStatus(
        mounted = false,
        text = "App-facing su unavailable: /system/bin/su is not mounted for app processes " +
            "(jailbreak overlay is off). Apps that call su can report that su is missing. " +
            "A saved policy rule does not install su.",
    )
}
