package com.srm.manager.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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
        nowMs: Long = pending?.createdAtMs ?: System.currentTimeMillis(),
        currentSessionId: Long? = pending?.sessionId,
        currentActorUid: Int? = pending?.actorUid,
        currentUserId: Int = pending?.userId ?: 0,
        currentRequestIds: Set<Int>? = null,
    ): ConsentOutcome = confirmConsent(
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
        assertEquals(
            ConsentRejectReason.NO_DECISION,
            (confirm(backend, null) as ConsentOutcome.Rejected).reason,
        )
    }

    @Test
    fun staleConfirmationIsRejectedWhenPackageIdentityOrUidScopeChanges() {
        val backend = FakeAuthorizationBackend()
        val pending = PendingConsent(termux)
        val removed = confirm(backend, pending, currentUidPackages = listOf("com.termux.gui"))
        assertTrue(removed is ConsentOutcome.Rejected)
        assertEquals(ConsentRejectReason.IDENTITY_UNAVAILABLE, (removed as ConsentOutcome.Rejected).reason)
        val addedSibling = confirm(backend, pending, currentUidPackages = listOf("com.termux", "com.termux.gui", "com.termux.api"))
        assertTrue(addedSibling is ConsentOutcome.Rejected)
        assertEquals(ConsentRejectReason.SCOPE_CHANGED, (addedSibling as ConsentOutcome.Rejected).reason)
        val queryFailed = confirm(backend, pending, currentUidPackages = null)
        assertTrue(queryFailed is ConsentOutcome.Rejected)
        assertTrue(backend.decisions.isEmpty())
    }

    @Test
    fun expiredReviewIsRejectedAndAFreshReviewIsAccepted() {
        val backend = FakeAuthorizationBackend()
        val now = 1_000_000L
        val pending = PendingConsent(termux, operationId = "op-expiry", createdAtMs = now)
        val expired = confirm(backend, pending, nowMs = now + PENDING_CONSENT_TTL_MS + 1)
        assertTrue(expired is ConsentOutcome.Rejected)
        assertEquals(ConsentRejectReason.EXPIRED, (expired as ConsentOutcome.Rejected).reason)
        assertTrue(backend.decisions.isEmpty())
        val fresh = PendingConsent(termux, operationId = "op-fresh", createdAtMs = now + PENDING_CONSENT_TTL_MS + 2)
        assertTrue(confirm(backend, fresh, nowMs = fresh.createdAtMs + 1) is ConsentOutcome.Submitted)
        assertEquals(1, backend.decisions.size)
        assertEquals("op-fresh", backend.decisions.single().operationId)
    }

    @Test
    fun sessionActorUserAndRequestChangesRejectStaleConfirmation() {
        val backend = FakeAuthorizationBackend()
        val pending = PendingConsent(
            termux,
            action = ConsentAction.APPROVE_TIMED,
            requestId = 7,
            durationSpec = "600",
            operationId = "op-session",
            sessionId = 42,
            actorUid = 2000,
        )
        val sessionChanged = confirm(backend, pending, currentSessionId = 43)
        assertTrue(sessionChanged is ConsentOutcome.Rejected)
        assertEquals(ConsentRejectReason.SESSION_CHANGED, (sessionChanged as ConsentOutcome.Rejected).reason)
        val actorChanged = confirm(backend, pending, currentActorUid = 2001)
        assertTrue(actorChanged is ConsentOutcome.Rejected)
        assertEquals(ConsentRejectReason.ACTOR_CHANGED, (actorChanged as ConsentOutcome.Rejected).reason)
        val userChanged = confirm(backend, pending, currentUserId = 10)
        assertTrue(userChanged is ConsentOutcome.Rejected)
        assertEquals(ConsentRejectReason.USER_UNSUPPORTED, (userChanged as ConsentOutcome.Rejected).reason)
        val requestGone = confirm(backend, pending, currentRequestIds = setOf(8))
        assertTrue(requestGone is ConsentOutcome.Rejected)
        assertEquals(ConsentRejectReason.REQUEST_GONE, (requestGone as ConsentOutcome.Rejected).reason)
        assertTrue(backend.decisions.isEmpty())
        assertTrue(
            confirm(
                backend, pending, currentRequestIds = setOf(7),
                currentSessionId = 42, currentActorUid = 2000, currentUserId = 0,
            ) is ConsentOutcome.Submitted,
        )
        assertEquals(1, backend.decisions.size)
        assertEquals(ConsentAction.APPROVE_TIMED, backend.decisions.single().action)
        assertEquals("600", backend.decisions.single().durationSpec)
    }

    @Test
    fun doubleTapIsRejectedAfterFirstSubmissionIsInFlight() {
        val backend = FakeAuthorizationBackend()
        val pending = PendingConsent(termux, operationId = "op-double")
        assertTrue(confirm(backend, pending) is ConsentOutcome.Submitted)
        val second = confirm(backend, pending, inFlight = true)
        assertTrue(second is ConsentOutcome.Rejected)
        assertEquals(ConsentRejectReason.ALREADY_IN_PROGRESS, (second as ConsentOutcome.Rejected).reason)
        assertEquals(1, backend.decisions.size)
        assertEquals("op-double", backend.decisions.single().operationId)
    }

    @Test
    fun revokeAndDenyRequireAnExistingRuleAndRevokeAllowsMissingPackage() {
        val backend = FakeAuthorizationBackend()
        val revoke = PendingConsent(termux, action = ConsentAction.REVOKE, operationId = "op-revoke")
        assertTrue(confirm(backend, revoke, existingPolicyUids = emptySet()) is ConsentOutcome.Rejected)
        assertTrue(backend.decisions.isEmpty())
        val missing = confirm(backend, revoke, currentUidPackages = null, existingPolicyUids = setOf(10414))
        assertTrue(missing is ConsentOutcome.Submitted)
        assertTrue((missing as ConsentOutcome.Submitted).scope.isEmpty())
        val deny = PendingConsent(termux, action = ConsentAction.DENY, operationId = "op-deny")
        assertTrue(confirm(backend, deny, existingPolicyUids = emptySet()) is ConsentOutcome.Rejected)
        assertTrue(confirm(backend, deny, existingPolicyUids = setOf(10414)) is ConsentOutcome.Submitted)
        assertEquals(2, backend.decisions.size)
    }

    @Test
    fun deliberateSharedUidConfirmationWritesExactlyOneDecisionWithKnownScope() {
        val backend = FakeAuthorizationBackend()
        val pending = PendingConsent(termux, operationId = "op-shared", actorUid = 2000, sessionId = 5)
        val outcome = confirm(backend, pending, nowMs = pending.createdAtMs)
        val submitted = outcome as ConsentOutcome.Submitted
        assertEquals(10414, submitted.uid)
        assertEquals("com.termux", submitted.packageName)
        assertEquals(listOf("com.termux", "com.termux.gui"), submitted.scope)
        assertEquals(ConsentAction.GRANT, submitted.action)
        assertEquals("op-shared", submitted.operationId)
        assertEquals(2000, submitted.actorUid ?: -1)
        assertEquals(5L, submitted.sessionId ?: -1L)
        assertEquals(pending.createdAtMs, submitted.decidedAtMs)
        assertEquals(1, backend.decisions.size)
        assertEquals(submitted, backend.decisions.single())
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

    @Test
    fun decisionRecordCodecKeepsNonsecretCorrelationAndUnknownActor() {
        val record = DecisionRecord(
            operationId = "op-123",
            action = ConsentAction.GRANT,
            uid = 10414,
            packageName = "com.termux",
            scopeAtConfirmation = listOf("com.termux.gui", "com.termux", "com.termux"),
            requestId = null,
            durationSpec = null,
            actorUid = null,
            sessionId = 42,
            confirmedAtMs = 1000,
            updatedAtMs = 1200,
            outcome = DecisionOutcome.UNKNOWN,
            detail = "Outcome unknown; no session credential is stored.",
        )
        val decoded = DecisionRecordCodec.decode(DecisionRecordCodec.encode(listOf(record)))
        assertEquals(1, decoded.size)
        val restored = decoded.single()
        assertEquals("op-123", restored.operationId)
        assertEquals(ConsentAction.GRANT, restored.action)
        assertEquals(listOf("com.termux", "com.termux.gui"), restored.scopeAtConfirmation)
        assertNull(restored.actorUid)
        assertEquals(42L, restored.sessionId ?: -1L)
        assertEquals(DecisionOutcome.UNKNOWN, restored.outcome)
        assertTrue(!DecisionRecordCodec.encode(listOf(record)).contains("token"))
    }
}
