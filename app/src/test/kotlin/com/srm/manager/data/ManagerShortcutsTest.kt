package com.srm.manager.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ManagerShortcutsTest {
    private val module = ModuleInfo(
        id = "m3probe",
        state = "enabled",
        version = "1.2.3",
        hasAction = true,
        hasWebroot = true,
    )
    private val snapshot = ManagerSnapshot(
        service = ServiceState.READY,
        modules = listOf(module),
        sessionLive = true,
        actorUid = 2000,
    )
    private val request = ShortcutRequest(ShortcutKind.ACTION, "m3probe", 2000)

    private class FakePublisher(
        var status: PinRequestStatus = PinRequestStatus.REQUESTED,
        var synchronousSuccess: Boolean = false,
        val callbacks: ShortcutPinCallbacks = ShortcutPinCallbacks(),
    ) : ShortcutPublisher {
        val attempts = mutableListOf<ShortcutPinAttempt>()
        val pinnedIds = mutableSetOf<String>()
        val pinnedAttempts = mutableMapOf<String, String>()
        var lookupReturnsNull: Boolean = false
        override fun requestPin(attempt: ShortcutPinAttempt): PinRequestStatus {
            attempts += attempt
            if (synchronousSuccess) callbacks.deliver(attempt.attemptId)
            return status
        }
        override fun hasPinnedShortcut(shortcutId: String): Boolean? =
            if (lookupReturnsNull) null else shortcutId in pinnedIds
        override fun pinnedAttemptId(shortcutId: String): String? = pinnedAttempts[shortcutId]
    }

    @Test
    fun contractParsesOnlyValidShortcutIdentityAndValidatesNames() {
        val parsed = ShortcutContract.parse("webui", "m3probe", 2000)
        assertEquals(ShortcutRequest(ShortcutKind.WEBUI, "m3probe", 2000), parsed)
        assertNull(ShortcutContract.parse("unknown", "m3probe", 2000))
        assertNull(ShortcutContract.parse("action", "../etc/passwd", null))
        assertNull(ShortcutContract.parse("action", "", null))
        assertNull(ShortcutContract.parse("action", "bad id", null))
        assertNull(ShortcutContract.parse("action", "a".repeat(129), null))
        assertEquals(ShortcutKind.WEBUI, ShortcutKind.fromExtra("webui"))
        assertEquals(ShortcutKind.ACTION, ShortcutKind.fromExtra("ACTION"))
        assertNull(ShortcutKind.fromExtra(null))
        val id = ShortcutContract.shortcutId(ShortcutRequest(ShortcutKind.WEBUI, "M3Probe"))
        assertEquals("phantomsu-webui-m3probe", id)
        assertNull(ShortcutContract.shortcutNameError("  Daily check  "))
        assertEquals(ShortcutNameError.EMPTY, ShortcutContract.shortcutNameError("   "))
        assertEquals(ShortcutNameError.CONTROL_CHARACTER, ShortcutContract.shortcutNameError("a\nb"))
        assertEquals(ShortcutNameError.TOO_LONG, ShortcutContract.shortcutNameError("x".repeat(41)))
        assertEquals(ShortcutContract.callbackRequestCode("attempt-a"), ShortcutContract.callbackRequestCode("attempt-a"))
        assertNotEquals(ShortcutContract.callbackRequestCode("attempt-a"), ShortcutContract.callbackRequestCode("attempt-b"))
    }

    @Test
    fun readyShortcutRechecksAvailabilityAndIdentity() {
        val webRequest = ShortcutRequest(ShortcutKind.WEBUI, "m3probe", 2000)
        assertTrue(evaluateShortcut(webRequest, snapshot, sessionId = 9) is ShortcutAvailability.Ready)
        assertTrue(evaluateShortcut(webRequest.copy(actorUid = 2001), snapshot, 9) is ShortcutAvailability.Unavailable)
        assertTrue(
            evaluateShortcut(webRequest.copy(kind = ShortcutKind.ACTION), snapshot, 9) is ShortcutAvailability.Ready,
        )
        assertTrue(
            evaluateShortcut(webRequest, snapshot.copy(actorUid = 9999), 9) is ShortcutAvailability.Unavailable,
        )
    }

    @Test
    fun staleModulesAndExpiredSessionAreRejected() {
        val webRequest = ShortcutRequest(ShortcutKind.WEBUI, "m3probe", 2000)
        fun reason(snapshot: ManagerSnapshot, sessionId: Long? = 9, req: ShortcutRequest = webRequest): ShortcutUnavailableReason =
            (evaluateShortcut(req, snapshot, sessionId) as ShortcutAvailability.Unavailable).reason

        assertEquals(ShortcutUnavailableReason.MODULE_NOT_INSTALLED, reason(snapshot.copy(modules = emptyList())))
        assertEquals(
            ShortcutUnavailableReason.MODULE_DISABLED,
            reason(snapshot.copy(modules = listOf(module.copy(state = "disabled")))),
        )
        assertEquals(
            ShortcutUnavailableReason.MODULE_PENDING_REMOVAL,
            reason(snapshot.copy(modules = listOf(module.copy(state = "remove-pending")))),
        )
        assertEquals(
            ShortcutUnavailableReason.NO_WEBUI,
            reason(snapshot.copy(modules = listOf(module.copy(hasWebroot = false)))),
        )
        assertEquals(
            ShortcutUnavailableReason.NO_ACTION,
            reason(snapshot.copy(modules = listOf(module.copy(hasAction = false))), req = webRequest.copy(kind = ShortcutKind.ACTION)),
        )
        assertEquals(ShortcutUnavailableReason.SESSION_EXPIRED, reason(snapshot, sessionId = null))
        assertEquals(ShortcutUnavailableReason.SESSION_EXPIRED, reason(snapshot.copy(sessionLive = false)))
        assertEquals(ShortcutUnavailableReason.SERVICE_UNAVAILABLE, reason(snapshot.copy(service = ServiceState.DOWN)))
        assertEquals(
            ShortcutUnavailableReason.MODULE_INVENTORY_UNAVAILABLE,
            reason(snapshot.copy(moduleError = "read failed")),
        )
        assertEquals(
            ShortcutUnavailableReason.INVALID_MODULE_ID,
            reason(snapshot, req = webRequest.copy(moduleId = "../bad")),
        )
    }

    @Test
    fun launchNeverExecutesAndConfirmRequiresLiveReview() {
        assertEquals(ShortcutEffect.NONE, shortcutEffectOnLaunch(request, snapshot, 9))
        assertEquals(ShortcutEffect.NONE, shortcutEffectOnLaunch(null, snapshot, 9))
        assertEquals(ShortcutConfirmResult.Execute(ShortcutKind.ACTION, "m3probe"), confirmShortcutRequest(request, snapshot, 9))
        assertEquals(
            ShortcutConfirmResult.Refuse(ShortcutUnavailableReason.NO_ACTIVE_REVIEW),
            confirmShortcutRequest(null, snapshot, 9),
        )
        val stale = confirmShortcutRequest(
            request,
            snapshot.copy(modules = listOf(module.copy(hasAction = false))),
            9,
        )
        assertEquals(ShortcutConfirmResult.Refuse(ShortcutUnavailableReason.NO_ACTION), stale)
        val expired = confirmShortcutRequest(request, snapshot.copy(sessionLive = false), 9)
        assertEquals(ShortcutConfirmResult.Refuse(ShortcutUnavailableReason.SESSION_EXPIRED), expired)
    }

    @Test
    fun requestAcceptanceIsNotConfirmationAndSynchronousCallbackIsNotOverwritten() {
        val callbacks = ShortcutPinCallbacks()
        val publisher = FakePublisher(callbacks = callbacks)
        val session = ShortcutPinSession(publisher, callbacks, newAttemptToken = { "one" })
        val states = mutableListOf<ShortcutPinState>()
        session.start(ShortcutPinSpec(request, "  Daily check  ", includeIcon = false)) { states += it }

        assertEquals(ShortcutPinPhase.REQUESTING, states.first().phase)
        assertEquals(ShortcutPinPhase.REQUESTING, session.state.phase)
        assertEquals(1, publisher.attempts.size)
        assertEquals("Daily check", publisher.attempts.single().spec.name)
        assertFalse(publisher.attempts.single().spec.includeIcon)
        assertEquals("phantomsu-action-m3probe", publisher.attempts.single().shortcutId)
        assertEquals(1, callbacks.pendingCount())

        // Synchronous completion during requestPin stays confirmed after the call returns.
        callbacks.deliver(publisher.attempts.single().attemptId)
        assertEquals(ShortcutPinPhase.CONFIRMED, session.state.phase)
        assertEquals(0, callbacks.pendingCount())
    }

    @Test
    fun synchronousConfirmationInsidePublisherIsPreserved() {
        val callbacks = ShortcutPinCallbacks()
        val publisher = FakePublisher(callbacks = callbacks, synchronousSuccess = true)
        val session = ShortcutPinSession(publisher, callbacks, newAttemptToken = { "sync" })
        val states = mutableListOf<ShortcutPinState>()
        session.start(ShortcutPinSpec(request, "Daily", includeIcon = true)) { states += it }
        assertEquals(listOf(ShortcutPinPhase.REQUESTING, ShortcutPinPhase.CONFIRMED), states.map { it.phase })
        assertEquals(ShortcutPinPhase.CONFIRMED, session.state.phase)
        assertTrue(publisher.attempts.single().spec.includeIcon)
        assertEquals(0, callbacks.pendingCount())
        assertFalse(callbacks.deliver(publisher.attempts.single().attemptId))
    }

    @Test
    fun noCallbackSettlesNeutrallyAndRetryUsesFreshAttemptIdentity() {
        val callbacks = ShortcutPinCallbacks()
        val publisher = FakePublisher(callbacks = callbacks)
        var token = 0
        val session = ShortcutPinSession(publisher, callbacks, newAttemptToken = { "attempt-${++token}" })
        val states = mutableListOf<ShortcutPinState>()
        session.start(ShortcutPinSpec(request, "Daily")) { states += it }
        val firstAttempt = publisher.attempts.single()
        // Simulate returning from the launcher with no callback.
        session.settleNotConfirmed(firstAttempt.attemptId)
        assertEquals(ShortcutPinPhase.NOT_CONFIRMED, session.state.phase)
        assertEquals(0, callbacks.pendingCount())

        // Late callback from attempt A cannot complete or confirm retry B.
        assertFalse(callbacks.deliver(firstAttempt.attemptId))
        session.start(ShortcutPinSpec(request, "Daily", includeIcon = true)) { states += it }
        val secondAttempt = publisher.attempts.last()
        assertEquals(firstAttempt.shortcutId, secondAttempt.shortcutId)
        assertNotEquals(firstAttempt.attemptId, secondAttempt.attemptId)
        assertEquals(ShortcutPinPhase.REQUESTING, session.state.phase)
        assertEquals(1, callbacks.pendingCount())
        assertFalse(callbacks.deliver(firstAttempt.attemptId))
        assertEquals(ShortcutPinPhase.REQUESTING, session.state.phase)
        assertTrue(callbacks.deliver(secondAttempt.attemptId))
        assertEquals(ShortcutPinPhase.CONFIRMED, session.state.phase)
        assertEquals(0, callbacks.pendingCount())
        assertFalse(callbacks.deliver(secondAttempt.attemptId))
        assertEquals(2, publisher.attempts.size)
    }

    @Test
    fun launcherWithoutCallbackConfirmsOnlyThisAttemptsPinnedShortcut() {
        val callbacks = ShortcutPinCallbacks()
        val publisher = FakePublisher(callbacks = callbacks)

        // First pin: the shortcut did not exist before the request; Samsung One UI
        // pins it without sending the success callback.
        val first = ShortcutPinSession(publisher, callbacks, newAttemptToken = { "first" })
        first.start(ShortcutPinSpec(request, "Daily")) {}
        val firstAttempt = publisher.attempts.last()
        publisher.pinnedIds += firstAttempt.shortcutId
        first.settleNotConfirmed(firstAttempt.attemptId)
        assertEquals(ShortcutPinPhase.CONFIRMED, first.state.phase)
        assertEquals(0, callbacks.pendingCount())

        // Existing shortcut: the exact stable ID is already reported pinned, so
        // Manager shows the existing state and does not make another request.
        val second = ShortcutPinSession(publisher, callbacks, newAttemptToken = { "second" })
        second.start(ShortcutPinSpec(request, "Daily")) {}
        assertEquals(ShortcutPinPhase.ALREADY_PINNED, second.state.phase)
        assertEquals(1, publisher.attempts.size)
        assertEquals(0, callbacks.pendingCount())

        // An explicit retry can still request another launcher prompt.
        val forced = ShortcutPinSession(publisher, callbacks, newAttemptToken = { "forced" })
        forced.start(ShortcutPinSpec(request, "Daily"), force = true) {}
        val forcedAttempt = publisher.attempts.last()
        forced.settleNotConfirmed(forcedAttempt.attemptId)
        assertEquals(ShortcutPinPhase.ALREADY_PINNED, forced.state.phase)
        assertEquals(0, callbacks.pendingCount())

        // Repin: the launcher replaced the shortcut with this attempt id.
        val third = ShortcutPinSession(publisher, callbacks, newAttemptToken = { "third" })
        third.start(ShortcutPinSpec(request, "Daily"), force = true) {}
        val thirdAttempt = publisher.attempts.last()
        publisher.pinnedAttempts[thirdAttempt.shortcutId] = thirdAttempt.attemptId
        third.settleNotConfirmed(thirdAttempt.attemptId)
        assertEquals(ShortcutPinPhase.CONFIRMED, third.state.phase)
        assertEquals(0, callbacks.pendingCount())
    }

    @Test
    fun delayedSuccessDoubleTapUnsupportedAndFailureCleanUpCallback() {
        val callbacks = ShortcutPinCallbacks()
        val publisher = FakePublisher(callbacks = callbacks)
        val session = ShortcutPinSession(publisher, callbacks, newAttemptToken = { "t" })
        session.start(ShortcutPinSpec(request, "Daily")) {}
        session.start(ShortcutPinSpec(request, "Daily")) {} // double tap while pending
        assertEquals(1, publisher.attempts.size)
        val attempt = publisher.attempts.single()
        assertEquals(ShortcutPinPhase.REQUESTING, session.state.phase)

        // Unexpected result codes and unknown attempts do not settle or confirm.
        assertFalse(acceptPinCallback(1, ShortcutContract.ACTION_PIN_RESULT, attempt.attemptId, callbacks))
        assertFalse(acceptPinCallback(-2, ShortcutContract.ACTION_PIN_RESULT, attempt.attemptId, callbacks))
        assertFalse(acceptPinCallback(0, ShortcutContract.ACTION_PIN_RESULT, "stale", callbacks))
        assertEquals(ShortcutPinPhase.REQUESTING, session.state.phase)
        assertEquals(1, callbacks.pendingCount())
        assertTrue(acceptPinCallback(0, ShortcutContract.ACTION_PIN_RESULT, attempt.attemptId, callbacks))
        assertEquals(ShortcutPinPhase.CONFIRMED, session.state.phase)
        assertEquals(0, callbacks.pendingCount())
        // A duplicate delivery after confirmation is ignored.
        assertFalse(acceptPinCallback(0, ShortcutContract.ACTION_PIN_RESULT, attempt.attemptId, callbacks))
        assertEquals(ShortcutPinPhase.CONFIRMED, session.state.phase)

        publisher.status = PinRequestStatus.UNSUPPORTED
        session.start(ShortcutPinSpec(request, "Daily")) {}
        assertEquals(ShortcutPinPhase.UNSUPPORTED, session.state.phase)
        assertEquals(0, callbacks.pendingCount())

        publisher.status = PinRequestStatus.FAILED
        session.start(ShortcutPinSpec(request, "Daily")) {}
        assertEquals(ShortcutPinPhase.FAILED, session.state.phase)
        assertEquals(0, callbacks.pendingCount())

        // Thrown publisher failures also release the callback.
        val throwing = object : ShortcutPublisher {
            override fun requestPin(attempt: ShortcutPinAttempt): PinRequestStatus =
                throw IllegalStateException("launcher binder failure")
        }
        val throwingSession = ShortcutPinSession(throwing, callbacks, newAttemptToken = { "throw" })
        throwingSession.start(ShortcutPinSpec(request, "Daily")) {}
        assertEquals(ShortcutPinPhase.FAILED, throwingSession.state.phase)
        assertEquals(0, callbacks.pendingCount())
    }

    @Test
    fun dismissalAndLifecycleDisposalDropCallbacksWithoutReplay() {
        val callbacks = ShortcutPinCallbacks()
        val publisher = FakePublisher(callbacks = callbacks)
        val session = ShortcutPinSession(publisher, callbacks, newAttemptToken = { "first" })
        session.start(ShortcutPinSpec(request, "Daily")) {}
        val attempt = publisher.attempts.single()
        // Closing while pending disposes the registration; a late callback is ignored.
        session.dismiss()
        assertEquals(ShortcutPinPhase.IDLE, session.state.phase)
        assertEquals(0, callbacks.pendingCount())
        assertFalse(callbacks.deliver(attempt.attemptId))

        // Recreation uses a fresh session: no replay and no reference to the old attempt.
        publisher.status = PinRequestStatus.REQUESTED
        val recreated = ShortcutPinSession(publisher, callbacks, newAttemptToken = { "second" })
        assertEquals(ShortcutPinPhase.IDLE, recreated.state.phase)
        assertEquals(1, publisher.attempts.size)
        assertFalse(callbacks.deliver(attempt.attemptId))
        recreated.start(ShortcutPinSpec(request, "Daily")) {}
        assertEquals(2, publisher.attempts.size)
        assertFalse(callbacks.deliver(attempt.attemptId))
        assertEquals(ShortcutPinPhase.REQUESTING, recreated.state.phase)
        assertEquals(1, callbacks.pendingCount())
        recreated.dismiss()
        assertEquals(0, callbacks.pendingCount())
    }

    @Test
    fun invalidNameAndInvalidModuleFailWithoutDispatchingOrRegistering() {
        val callbacks = ShortcutPinCallbacks()
        val publisher = FakePublisher(callbacks = callbacks)
        val session = ShortcutPinSession(publisher, callbacks, newAttemptToken = { "bad" })
        session.start(ShortcutPinSpec(request, "   ")) {}
        assertEquals(ShortcutPinPhase.FAILED, session.state.phase)
        session.start(ShortcutPinSpec(request.copy(moduleId = "../bad"), "Daily")) {}
        assertEquals(ShortcutPinPhase.FAILED, session.state.phase)
        assertTrue(publisher.attempts.isEmpty())
        assertEquals(0, callbacks.pendingCount())
    }

    @Test
    fun callbackRegistryDeliversOnceAndCleanupRemovesRegistration() {
        val callbacks = ShortcutPinCallbacks()
        var count = 0
        val unregister = callbacks.register("attempt-id") { count++ }
        assertEquals(1, callbacks.pendingCount())
        assertTrue(callbacks.deliver("attempt-id"))
        assertFalse(callbacks.deliver("attempt-id"))
        assertEquals(1, count)
        assertEquals(0, callbacks.pendingCount())
        val unregisterAgain = callbacks.register("attempt-id-2") { count++ }
        unregisterAgain()
        assertFalse(callbacks.deliver("attempt-id-2"))
        assertEquals(0, callbacks.pendingCount())
        unregister()
        assertEquals(0, callbacks.pendingCount())
    }

    @Test
    fun callbackOnlyAcceptsMatchingSuccessActionAndAttempt() {
        val callbacks = ShortcutPinCallbacks()
        val publisher = FakePublisher(callbacks = callbacks)
        val session = ShortcutPinSession(publisher, callbacks, newAttemptToken = { "match" })
        session.start(ShortcutPinSpec(request, "Daily")) {}
        val attempt = publisher.attempts.single()
        assertFalse(acceptPinCallback(0, "wrong.action", attempt.attemptId, callbacks))
        assertFalse(acceptPinCallback(-1, "wrong.action", attempt.attemptId, callbacks))
        assertFalse(acceptPinCallback(0, ShortcutContract.ACTION_PIN_RESULT, null, callbacks))
        assertFalse(acceptPinCallback(0, ShortcutContract.ACTION_PIN_RESULT, "   ", callbacks))
        assertFalse(acceptPinCallback(0, ShortcutContract.ACTION_PIN_RESULT, "stale", callbacks))
        assertFalse(acceptPinCallback(1, ShortcutContract.ACTION_PIN_RESULT, attempt.attemptId, callbacks))
        assertEquals(ShortcutPinPhase.REQUESTING, session.state.phase)
        assertEquals(1, callbacks.pendingCount())
    }

    @Test
    fun standardMinusOneAndSamsungZeroBothConfirmOnceAndConsumeCleanup() {
        val callbacks = ShortcutPinCallbacks()
        val publisher = FakePublisher(callbacks = callbacks)

        // Standard Activity.RESULT_OK (-1) approval confirms exactly once.
        val standard = ShortcutPinSession(publisher, callbacks, newAttemptToken = { "std" })
        standard.start(ShortcutPinSpec(request, "Daily")) {}
        val standardAttempt = publisher.attempts.single()
        assertTrue(acceptPinCallback(-1, ShortcutContract.ACTION_PIN_RESULT, standardAttempt.attemptId, callbacks))
        assertEquals(ShortcutPinPhase.CONFIRMED, standard.state.phase)
        assertEquals(0, callbacks.pendingCount())
        assertFalse(acceptPinCallback(-1, ShortcutContract.ACTION_PIN_RESULT, standardAttempt.attemptId, callbacks))

        // Samsung approval (0) confirms exactly once and does not consume a newer attempt.
        val samsung = ShortcutPinSession(publisher, callbacks, newAttemptToken = { "ss" })
        samsung.start(ShortcutPinSpec(request, "Daily")) {}
        val samsungAttempt = publisher.attempts.last()
        assertFalse(acceptPinCallback(0, ShortcutContract.ACTION_PIN_RESULT, standardAttempt.attemptId, callbacks))
        assertEquals(ShortcutPinPhase.REQUESTING, samsung.state.phase)
        assertTrue(acceptPinCallback(0, ShortcutContract.ACTION_PIN_RESULT, samsungAttempt.attemptId, callbacks))
        assertEquals(ShortcutPinPhase.CONFIRMED, samsung.state.phase)
        assertEquals(0, callbacks.pendingCount())
        assertFalse(acceptPinCallback(0, ShortcutContract.ACTION_PIN_RESULT, samsungAttempt.attemptId, callbacks))

        // After dismissal the registration is gone; a delivered callback is ignored.
        val dismissed = ShortcutPinSession(publisher, callbacks, newAttemptToken = { "gone" })
        dismissed.start(ShortcutPinSpec(request, "Daily")) {}
        val dismissedAttempt = publisher.attempts.last()
        dismissed.dismiss()
        assertEquals(0, callbacks.pendingCount())
        assertFalse(acceptPinCallback(0, ShortcutContract.ACTION_PIN_RESULT, dismissedAttempt.attemptId, callbacks))
        assertFalse(acceptPinCallback(-1, ShortcutContract.ACTION_PIN_RESULT, dismissedAttempt.attemptId, callbacks))
        assertEquals(ShortcutPinPhase.IDLE, dismissed.state.phase)
    }

    @Test
    fun shortcutPinRetryEligibilityIsDerivedFromSettledPhaseAndExactId() {
        val shortcutId = "phantomsu-action-m3probe"
        assertTrue(
            shortcutPinRetryEligible(
                ShortcutPinPhase.ALREADY_PINNED,
                shortcutId,
                shortcutId,
            ),
        )
        assertFalse(
            shortcutPinRetryEligible(
                ShortcutPinPhase.ALREADY_PINNED,
                shortcutId,
                "phantomsu-webui-m3probe",
            ),
        )
        assertFalse(
            shortcutPinRetryEligible(
                ShortcutPinPhase.ALREADY_PINNED,
                null,
                shortcutId,
            ),
        )
        assertFalse(
            shortcutPinRetryEligible(
                ShortcutPinPhase.REQUESTING,
                shortcutId,
                shortcutId,
            ),
        )
        assertFalse(
            shortcutPinRetryEligible(
                ShortcutPinPhase.CONFIRMED,
                shortcutId,
                shortcutId,
            ),
        )
        assertFalse(
            shortcutPinRetryEligible(
                ShortcutPinPhase.NOT_CONFIRMED,
                shortcutId,
                shortcutId,
            ),
        )
    }

    @Test
    fun asyncRetrySettleArmsRetryEligibilityForSameStableId() {
        val callbacks = ShortcutPinCallbacks()
        val publisher = FakePublisher(callbacks = callbacks)
        val shortcutId = "phantomsu-action-m3probe"
        publisher.pinnedIds += shortcutId
        // Existing pin: precheck reports already pinned, no request dispatched.
        val session = ShortcutPinSession(publisher, callbacks, newAttemptToken = { "retry" })
        session.start(ShortcutPinSpec(request, "Daily")) {}
        assertEquals(ShortcutPinPhase.ALREADY_PINNED, session.state.phase)
        assertEquals(shortcutId, session.state.shortcutId)
        assertTrue(
            shortcutPinRetryEligible(
                session.state.phase,
                session.state.shortcutId,
                shortcutId,
            ),
        )

        // Explicit retry is dispatched and, when it settles to an existing pin via
        // an asynchronous callback, the settled state still arms the next retry.
        val retrySession = ShortcutPinSession(publisher, callbacks, newAttemptToken = { "retry-2" })
        retrySession.start(ShortcutPinSpec(request, "Daily"), force = true) {}
        val retryAttempt = publisher.attempts.last()
        publisher.pinnedIds += retryAttempt.shortcutId
        // Asynchronous existing-pin callback path.
        assertTrue(callbacks.deliver(retryAttempt.attemptId))
        assertEquals(ShortcutPinPhase.ALREADY_PINNED, retrySession.state.phase)
        assertTrue(
            shortcutPinRetryEligible(
                retrySession.state.phase,
                retrySession.state.shortcutId,
                shortcutId,
            ),
        )

        // Timeout reconciliation path yields the same eligibility.
        val timeoutSession = ShortcutPinSession(publisher, callbacks, newAttemptToken = { "retry-3" })
        timeoutSession.start(ShortcutPinSpec(request, "Daily"), force = true) {}
        val timeoutAttempt = publisher.attempts.last()
        publisher.pinnedIds += timeoutAttempt.shortcutId
        timeoutSession.settleNotConfirmed(timeoutAttempt.attemptId)
        assertEquals(ShortcutPinPhase.ALREADY_PINNED, timeoutSession.state.phase)
        assertTrue(
            shortcutPinRetryEligible(
                timeoutSession.state.phase,
                timeoutSession.state.shortcutId,
                shortcutId,
            ),
        )
    }

    @Test
    fun failedPinLookupStaysUnknownAndDoesNotClaimFreshPin() {
        val callbacks = ShortcutPinCallbacks()
        val publisher = FakePublisher(callbacks = callbacks)
        publisher.lookupReturnsNull = true
        val session = ShortcutPinSession(publisher, callbacks, newAttemptToken = { "lookup" })
        session.start(ShortcutPinSpec(request, "Daily")) {}
        val attempt = publisher.attempts.last()
        assertEquals(ShortcutPinPhase.REQUESTING, session.state.phase)
        assertEquals(1, publisher.attempts.size)

        publisher.lookupReturnsNull = false
        publisher.pinnedIds += attempt.shortcutId
        session.settleNotConfirmed(attempt.attemptId)
        assertEquals(ShortcutPinPhase.ALREADY_PINNED, session.state.phase)
        assertEquals(0, callbacks.pendingCount())

        publisher.lookupReturnsNull = true
        val early = ShortcutPinSession(publisher, callbacks, newAttemptToken = { "early" })
        early.start(ShortcutPinSpec(request, "Daily")) {}
        val earlyAttempt = publisher.attempts.last()
        assertTrue(callbacks.deliver(earlyAttempt.attemptId))
        assertEquals(ShortcutPinPhase.NOT_CONFIRMED, early.state.phase)
    }

}
