package com.srm.manager.ui

import com.srm.manager.data.AuditEntry
import com.srm.manager.data.JailbreakState
import com.srm.manager.data.PolicyRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AuthorizationStatusTest {
    private val rule = PolicyRule(10414, "com.termux", allow = true)
    private val grant = AuditEntry("2026-12-21T03:14:52Z", 2000, 18265, "grant", "allow", "com.termux via=root-delegation")

    @Test
    fun savedAllowWithoutClientResultIsPolicyOnlyAndAccessUnverified() {
        val status = authorizationStatus(rule, emptyList())
        assertEquals(PolicyDecision.ALLOWED, status.policyDecision)
        assertEquals(AccessEvidence.Unverified, status.accessEvidence)
        val deniedRule = authorizationStatus(rule.copy(allow = false), listOf(grant))
        assertEquals(PolicyDecision.DENIED, deniedRule.policyDecision)
        assertEquals(AccessEvidence.Unverified, deniedRule.accessEvidence)
    }

    @Test
    fun grantAuditEventDoesNotProveSuccessfulClientAccess() {
        val status = authorizationStatus(rule, listOf(grant, grant))
        assertEquals(PolicyDecision.ALLOWED, status.policyDecision)
        assertEquals(AccessEvidence.Unverified, status.accessEvidence)
    }

    @Test
    fun matchingRejectionAfterLatestDecisionIsDeniedForThatRecordedRequest() {
        val denial = AuditEntry(
            "2026-12-21T03:20:10Z", 10414, 1234, "auth", "deny", "com.termux",
        )
        val status = authorizationStatus(rule, listOf(grant, denial))
        assertEquals(PolicyDecision.ALLOWED, status.policyDecision)
        assertEquals(AccessEvidence.RecordedDenial("2026-12-21T03:20:10Z"), status.accessEvidence)
    }

    @Test
    fun olderRejectionBeforeLatestGrantDoesNotOverrideSavedDecision() {
        val oldDenial = AuditEntry("2026-12-21T03:00:00Z", 10414, 100, "auth", "deny", "com.termux")
        val status = authorizationStatus(rule, listOf(oldDenial, grant))
        assertEquals(PolicyDecision.ALLOWED, status.policyDecision)
        assertEquals(AccessEvidence.Unverified, status.accessEvidence)
    }

    @Test
    fun authAllowEventIsNotPresentedAsCompletedClientOperation() {
        val authAllow = AuditEntry("2026-12-21T03:21:00Z", 10414, 1234, "auth", "allow", "com.termux")
        val status = authorizationStatus(rule, listOf(grant, authAllow))
        assertEquals(AccessEvidence.Unverified, status.accessEvidence)
    }

    @Test
    fun serviceOrAnotherAppSuccessDoesNotChangeThisAppsStatus() {
        val otherGrant = AuditEntry("2026-12-21T03:30:00Z", 10019, 55, "grant", "allow", "in.hridayan.ashell")
        val otherAuth = AuditEntry("2026-12-21T03:31:00Z", 10019, 56, "auth", "allow", "in.hridayan.ashell")
        val otherDenial = AuditEntry("2026-12-21T03:32:00Z", 10019, 57, "auth", "deny", "in.hridayan.ashell")
        val status = authorizationStatus(rule, listOf(grant, otherGrant, otherAuth, otherDenial))
        assertEquals(AccessEvidence.Unverified, status.accessEvidence)
    }

    @Test
    fun sharedUidNoticeStatesWholeUidScopeAndNeverClaimsPackageIsolation() {
        val notice = sharedUidScopeNotice(10414, listOf("com.termux", "com.termux.gui"), "com.termux")
        assertEquals(10414, notice!!.uid)
        assertEquals(listOf("com.termux", "com.termux.gui"), notice.packages)
        assertEquals("com.termux", notice.selectedPackage)
        assertNull(sharedUidScopeNotice(10321, listOf("org.example.notes"), "org.example.notes"))
        val card = sharedUidCardNotice(10414, listOf("com.termux", "com.termux.gui"))
        assertEquals(10414, card!!.uid)
        assertEquals(listOf("com.termux", "com.termux.gui"), card.packages)
        assertNull(sharedUidCardNotice(10321, listOf("org.example.notes")))
    }

    @Test
    fun appFacingSuStatusUsesOnlyJailbreakStatusEvidence() {
        val off = appFacingSuStatus(false, JailbreakState(available = true, overlay = false, appSu = false))
        assertEquals(false, off.mounted)
        assertEquals(AppFacingSuState.NOT_MOUNTED, off.state)

        val on = appFacingSuStatus(false, JailbreakState(available = true, overlay = true, appSu = true))
        assertEquals(true, on.mounted)
        assertEquals(AppFacingSuState.MOUNTED, on.state)

        val down = appFacingSuStatus(true, JailbreakState(available = false))
        assertNull(down.mounted)
        assertEquals(AppFacingSuState.UNAVAILABLE, down.state)
    }
}
