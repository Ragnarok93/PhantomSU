package com.srm.manager.ui

import com.srm.manager.data.AuditEntry
import com.srm.manager.data.JailbreakState
import com.srm.manager.data.PolicyRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AuthorizationStatusTest {
    private val rule = PolicyRule(10414, "com.termux", allow = true)
    private val grant = AuditEntry("2026-12-21T03:14:52Z", 2000, 18265, "grant", "allow", "com.termux via=root-delegation")

    @Test
    fun savedAllowWithoutClientResultIsPolicyOnlyAndAccessUnverified() {
        val status = authorizationStatus(rule, emptyList(), "always")
        assertEquals("Allowed by policy · always", status.policyLabel)
        assertEquals("Access unverified", status.accessLabel)
        assertTrue(status.accessDetail.contains("No trustworthy app-specific success result"))
        assertTrue(status.accessDetail.contains("does not prove"))
    }

    @Test
    fun grantAuditEventDoesNotProveSuccessfulClientAccess() {
        val status = authorizationStatus(rule, listOf(grant, grant), "always")
        assertEquals("Allowed by policy · always", status.policyLabel)
        assertEquals("Access unverified", status.accessLabel)
    }

    @Test
    fun matchingRejectionAfterLatestDecisionIsDeniedForThatRecordedRequest() {
        val denial = AuditEntry(
            "2026-12-21T03:20:10Z", 10414, 1234, "auth", "deny", "com.termux",
        )
        val status = authorizationStatus(rule, listOf(grant, denial), "always")
        assertEquals("Denied for that recorded request", status.accessLabel)
        assertTrue(status.accessDetail.contains("2026-12-21T03:20:10Z"))
        assertTrue(status.accessDetail.contains("only to that recorded request"))
    }

    @Test
    fun olderRejectionBeforeLatestGrantDoesNotOverrideSavedDecision() {
        val oldDenial = AuditEntry("2026-12-21T03:00:00Z", 10414, 100, "auth", "deny", "com.termux")
        val status = authorizationStatus(rule, listOf(oldDenial, grant), "always")
        assertEquals("Allowed by policy · always", status.policyLabel)
        assertEquals("Access unverified", status.accessLabel)
    }

    @Test
    fun authAllowEventIsNotPresentedAsCompletedClientOperation() {
        val authAllow = AuditEntry("2026-12-21T03:21:00Z", 10414, 1234, "auth", "allow", "com.termux")
        val status = authorizationStatus(rule, listOf(grant, authAllow), "always")
        assertEquals("Access unverified", status.accessLabel)
    }

    @Test
    fun serviceOrAnotherAppSuccessDoesNotChangeThisAppsStatus() {
        val otherGrant = AuditEntry("2026-12-21T03:30:00Z", 10019, 55, "grant", "allow", "in.hridayan.ashell")
        val otherAuth = AuditEntry("2026-12-21T03:31:00Z", 10019, 56, "auth", "allow", "in.hridayan.ashell")
        val otherDenial = AuditEntry("2026-12-21T03:32:00Z", 10019, 57, "auth", "deny", "in.hridayan.ashell")
        val status = authorizationStatus(rule, listOf(grant, otherGrant, otherAuth, otherDenial), "always")
        assertEquals("Access unverified", status.accessLabel)
    }

    @Test
    fun sharedUidNoticeStatesWholeUidScopeAndNeverClaimsPackageIsolation() {
        val notice = sharedUidScopeNotice(10414, listOf("com.termux", "com.termux.gui"), "com.termux")
        assertTrue(notice!!.contains("com.termux, com.termux.gui"))
        assertTrue(notice.contains("Provider root checks are per UID"))
        assertTrue(notice.contains("affects every app with UID 10414"))
        assertTrue(notice.contains("cannot isolate com.termux"))
        assertTrue(notice.contains("saved rule names com.termux"))
        assertNull(sharedUidScopeNotice(10321, listOf("org.example.notes"), "org.example.notes"))
        assertTrue(sharedUidCardNotice(10414, listOf("com.termux", "com.termux.gui"))!!
            .contains("provider root scope is the whole UID"))
        assertNull(sharedUidCardNotice(10321, listOf("org.example.notes")))
    }

    @Test
    fun appFacingSuStatusUsesOnlyJailbreakStatusEvidence() {
        val off = appFacingSuStatus(false, JailbreakState(available = true, overlay = false, appSu = false))
        assertEquals(false, off.mounted)
        assertTrue(off.text.contains("/system/bin/su is not mounted"))
        assertTrue(off.text.contains("saved policy rule does not install su"))

        val on = appFacingSuStatus(false, JailbreakState(available = true, overlay = true, appSu = true))
        assertEquals(true, on.mounted)
        assertTrue(on.text.contains("/system/bin/su is mounted"))

        val down = appFacingSuStatus(true, JailbreakState(available = false))
        assertNull(down.mounted)
        assertTrue(down.text.contains("unavailable"))
    }
}
