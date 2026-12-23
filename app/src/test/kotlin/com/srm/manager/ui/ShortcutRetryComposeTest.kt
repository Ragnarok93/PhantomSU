package com.srm.manager.ui

import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.srm.manager.data.ModuleInfo
import com.srm.manager.data.PinRequestStatus
import com.srm.manager.data.SHORTCUT_PIN_FALLBACK_TIMEOUT_MS
import com.srm.manager.data.ShortcutContract
import com.srm.manager.data.ShortcutKind
import com.srm.manager.data.ShortcutPinCallbacks
import com.srm.manager.data.ShortcutPinPhase
import com.srm.manager.data.ShortcutPinSession
import com.srm.manager.data.ShortcutPublisher
import com.srm.manager.data.ShortcutPinAttempt
import com.srm.manager.data.ShortcutPinSpec
import com.srm.manager.data.ShortcutRequest
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class ShortcutRetryComposeTest {
    @get:Rule
    val composeRule = createComposeRule()

    private class FakePublisher : ShortcutPublisher {
        val attempts = mutableListOf<ShortcutPinAttempt>()
        val pinnedIds = mutableSetOf<String>()
        override fun requestPin(attempt: ShortcutPinAttempt): PinRequestStatus {
            attempts += attempt
            return PinRequestStatus.REQUESTED
        }
        override fun hasPinnedShortcut(shortcutId: String): Boolean? = shortcutId in pinnedIds
        override fun pinnedAttemptId(shortcutId: String): String? = null
    }

    private val module = ModuleInfo(
        id = "m3probe",
        state = "enabled",
        version = "1.2.3",
        hasAction = true,
        hasWebroot = false,
    )

    private fun makeSession(publisher: FakePublisher, callbacks: ShortcutPinCallbacks): ShortcutPinSession =
        ShortcutPinSession(publisher = publisher, callbacks = callbacks)

    @Test
    fun delayedCallbackArmsSecondRetry() {
        val callbacks = ShortcutPinBus.callbacks
        val publisher = FakePublisher()
        val session = makeSession(publisher, callbacks)
        val shortcutId = ShortcutContract.shortcutId(ShortcutRequest(ShortcutKind.ACTION, "m3probe", 2000))
        publisher.pinnedIds += shortcutId

        composeRule.setContent {
            CreateShortcutDialog(module = module, actorUid = 2000, onDismiss = {}, publisher = publisher, initialSession = session)
        }
        // Existing pin detected only after the first tap; zero dispatches.
        composeRule.onNodeWithText("Pin shortcut").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Already pinned.").assertExists()
        composeRule.onNodeWithText("Pin again").assertExists()
        assertEquals(0, publisher.attempts.size)

        composeRule.onNodeWithText("Pin again").performClick()
        composeRule.waitForIdle()
        assertEquals(1, publisher.attempts.size)
        val attempt1 = publisher.attempts.last()

        publisher.pinnedIds += attempt1.shortcutId
        callbacks.deliver(attempt1.attemptId)
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Pin again").performClick()
        composeRule.waitForIdle()
        assertEquals(2, publisher.attempts.size)
        org.junit.Assert.assertNotEquals(publisher.attempts[0].attemptId, publisher.attempts[1].attemptId)
        assertEquals(publisher.attempts[0].shortcutId, publisher.attempts[1].shortcutId)
    }

    @Test
    fun timeoutArmsSecondRetry() {
        val callbacks = ShortcutPinBus.callbacks
        val publisher = FakePublisher()
        val session = makeSession(publisher, callbacks)
        val shortcutId = ShortcutContract.shortcutId(ShortcutRequest(ShortcutKind.ACTION, "m3probe", 2000))
        publisher.pinnedIds += shortcutId

        composeRule.setContent {
            CreateShortcutDialog(module = module, actorUid = 2000, onDismiss = {}, publisher = publisher, initialSession = session)
        }
        composeRule.onNodeWithText("Pin shortcut").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Pin again").performClick()
        composeRule.waitForIdle()
        assertEquals(1, publisher.attempts.size)

        composeRule.mainClock.advanceTimeBy(SHORTCUT_PIN_FALLBACK_TIMEOUT_MS + 100)
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Pin again").performClick()
        composeRule.waitForIdle()
        assertEquals(2, publisher.attempts.size)
        org.junit.Assert.assertNotEquals(publisher.attempts[0].attemptId, publisher.attempts[1].attemptId)
        assertEquals(publisher.attempts[0].shortcutId, publisher.attempts[1].shortcutId)
    }

    @Test
    fun lateCallbackForDismissedAttemptDoesNotAffectReopenedAttempt() {
        val callbacks = ShortcutPinBus.callbacks
        val publisher = FakePublisher()
        val session = makeSession(publisher, callbacks)
        val moduleBoth = ModuleInfo(
            id = "m3probe",
            state = "enabled",
            version = "1.2.3",
            hasAction = true,
            hasWebroot = true,
        )

        composeRule.setContent {
            CreateShortcutDialog(module = moduleBoth, actorUid = 2000, onDismiss = {}, publisher = publisher, initialSession = session)
        }
        composeRule.onNodeWithText("Pin shortcut").performClick()
        composeRule.waitForIdle()
        assertEquals(1, publisher.attempts.size)
        val attemptA = publisher.attempts.last()

        composeRule.onNodeWithText("Close").performClick()
        composeRule.waitForIdle()
        assertEquals(ShortcutPinPhase.IDLE, session.state.phase)

        val delivered = callbacks.deliver(attemptA.attemptId)
        org.junit.Assert.assertFalse(delivered)
        composeRule.waitForIdle()
        composeRule.mainClock.advanceTimeBy(SHORTCUT_PIN_FALLBACK_TIMEOUT_MS + 100)
        composeRule.waitForIdle()
        assertEquals(1, publisher.attempts.size)
        org.junit.Assert.assertTrue(composeRule.onAllNodes(androidx.compose.ui.test.hasText("Shortcut pinned.")).fetchSemanticsNodes().isEmpty())
        org.junit.Assert.assertTrue(composeRule.onAllNodes(androidx.compose.ui.test.hasText("Already pinned.")).fetchSemanticsNodes().isEmpty())

        composeRule.onNodeWithText("Module action").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Pin shortcut").performClick()
        composeRule.waitForIdle()
        assertEquals(2, publisher.attempts.size)
        val attemptB = publisher.attempts.last()
        org.junit.Assert.assertNotEquals(attemptA.attemptId, attemptB.attemptId)
        org.junit.Assert.assertNotEquals(attemptA.shortcutId, attemptB.shortcutId)
        org.junit.Assert.assertTrue(attemptA.shortcutId.contains("webui"))
        org.junit.Assert.assertTrue(attemptB.shortcutId.contains("action"))
    }
}
