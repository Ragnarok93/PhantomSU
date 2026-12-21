package com.srm.manager.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AuthorizationConsentTest {
    private class FakeAuthorizationBackend {
        val decisions = mutableListOf<ConsentOutcome.Submitted>()
        fun write(submission: ConsentOutcome.Submitted) {
            decisions += submission
        }
    }

    private val termux = InstalledApp(
        packageName = "com.termux",
        label = "Termux",
        uid = 10414,
        enabled = true,
        system = false,
        sharedUidPackages = listOf("com.termux", "com.termux.gui"),
    )
    private val notes = InstalledApp(
        packageName = "org.example.notes",
        label = "Notes",
        uid = 10321,
        enabled = true,
        system = false,
        sharedUidPackages = listOf("org.example.notes"),
    )

    private fun confirm(
        backend: FakeAuthorizationBackend,
        pending: PendingConsent?,
        currentUidPackages: List<String>? = listOf("com.termux", "com.termux.gui"),
        existingPolicyUids: Set<Int> = emptySet(),
        serviceDown: Boolean = false,
        sessionLive: Boolean = true,
        busy: Boolean = false,
        inFlight: Boolean = false,
    ): ConsentOutcome = confirmConsent(
        pending = pending,
        currentUidPackages = currentUidPackages,
        existingPolicyUids = existingPolicyUids,
        serviceDown = serviceDown,
        sessionLive = sessionLive,
        busy = busy,
        inFlight = inFlight,
        write = backend::write,
    )

    @Test
    fun loadingSearchingFilteringReviewOpenBackCancelDismissRotationAndRestoreWriteNothing() {
        val backend = FakeAuthorizationBackend()
        // List loading, searching, filtering: no reviewed selection exists.
        assertTrue(confirm(backend, pending = null) is ConsentOutcome.Rejected)
        // Opening a review only creates transient pending state.
        val pending = PendingConsent(termux)
        assertEquals("0:com.termux", pending.identity)
        assertEquals(listOf("com.termux", "com.termux.gui"), pending.scopeAtReview)
        assertTrue(backend.decisions.isEmpty())
        // Back, cancel, dismiss, rotation and process restoration discard the transient review.
        assertTrue(confirm(backend, pending = null, currentUidPackages = termux.sharedUidPackages) is ConsentOutcome.Rejected)
        assertTrue(backend.decisions.isEmpty())
    }

    @Test
    fun backgroundingProviderReconnectAndStaleCallbacksWriteNothing() {
        val backend = FakeAuthorizationBackend()
        val pending = PendingConsent(termux)
        // Provider reconnect without a live service/session.
        assertTrue(confirm(backend, pending, serviceDown = true) is ConsentOutcome.Rejected)
        assertTrue(confirm(backend, pending, sessionLive = false) is ConsentOutcome.Rejected)
        // A stale callback after another rule for this UID appeared.
        assertTrue(confirm(backend, pending, existingPolicyUids = setOf(10414)) is ConsentOutcome.Rejected)
        // Backgrounded or already-busy state.
        assertTrue(confirm(backend, pending, busy = true) is ConsentOutcome.Rejected)
        assertTrue(backend.decisions.isEmpty())
        assertEquals(NOTHING_SAVED, (confirm(backend, null) as ConsentOutcome.Rejected).message)
    }

    @Test
    fun staleConfirmationIsRejectedWhenPackageIdentityOrUidScopeChanges() {
        val backend = FakeAuthorizationBackend()
        val pending = PendingConsent(termux)
        val removed = confirm(backend, pending, currentUidPackages = listOf("com.termux.gui"))
        assertTrue(removed is ConsentOutcome.Rejected)
        assertTrue((removed as ConsentOutcome.Rejected).message.contains("identity"))
        val addedSibling = confirm(backend, pending, currentUidPackages = listOf("com.termux", "com.termux.gui", "com.termux.api"))
        assertTrue(addedSibling is ConsentOutcome.Rejected)
        assertTrue((addedSibling as ConsentOutcome.Rejected).message.contains("scope changed"))
        val queryFailed = confirm(backend, pending, currentUidPackages = null)
        assertTrue(queryFailed is ConsentOutcome.Rejected)
        assertTrue(backend.decisions.isEmpty())
    }

    @Test
    fun doubleTapIsRejectedAfterFirstSubmissionIsInFlight() {
        val backend = FakeAuthorizationBackend()
        val pending = PendingConsent(termux)
        assertTrue(confirm(backend, pending) is ConsentOutcome.Submitted)
        assertTrue(confirm(backend, pending, inFlight = true) is ConsentOutcome.Rejected)
        assertEquals(1, backend.decisions.size)
    }

    @Test
    fun deliberateSharedUidConfirmationWritesExactlyOneDecisionWithKnownScope() {
        val backend = FakeAuthorizationBackend()
        val outcome = confirm(backend, PendingConsent(termux))
        val submitted = outcome as ConsentOutcome.Submitted
        assertEquals(10414, submitted.uid)
        assertEquals("com.termux", submitted.packageName)
        assertEquals(listOf("com.termux", "com.termux.gui"), submitted.scope)
        assertEquals(listOf(ConsentOutcome.Submitted(10414, "com.termux", listOf("com.termux", "com.termux.gui"))), backend.decisions)
    }

    @Test
    fun deliberateSinglePackageControlWritesExactlyOneDecision() {
        val backend = FakeAuthorizationBackend()
        val outcome = confirm(backend, PendingConsent(notes), currentUidPackages = listOf("org.example.notes"))
        val submitted = outcome as ConsentOutcome.Submitted
        assertEquals(10321, submitted.uid)
        assertEquals("org.example.notes", submitted.packageName)
        assertEquals(listOf("org.example.notes"), submitted.scope)
        assertEquals(1, backend.decisions.size)
    }
}
