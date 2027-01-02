package com.srm.manager.ui

import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.platform.app.InstrumentationRegistry
import com.ghostlock.app.R
import com.srm.manager.data.ModuleInfo
import com.srm.manager.data.PinRequestStatus
import com.srm.manager.data.ShortcutContract
import com.srm.manager.data.ShortcutKind
import com.srm.manager.data.ShortcutPinCallbacks
import com.srm.manager.data.ShortcutPinSession
import com.srm.manager.data.SHORTCUT_PIN_FALLBACK_TIMEOUT_MS
import com.srm.manager.data.ShortcutPinPhase
import com.srm.manager.data.ShortcutPublisher
import com.srm.manager.data.ShortcutPinAttempt
import com.srm.manager.data.ShortcutRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain

class ShortcutDialogInstrumentedTest {
    private val composeRule = createComposeRule()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(DeviceReadyRule()).around(composeRule)

    private class FakePublisher : ShortcutPublisher {
        val attempts = mutableListOf<ShortcutPinAttempt>()
        override fun requestPin(attempt: ShortcutPinAttempt): PinRequestStatus {
            attempts += attempt
            return PinRequestStatus.REQUESTED
        }
        override fun hasPinnedShortcut(shortcutId: String): Boolean? = false
    }

    private fun label(id: Int) = InstrumentationRegistry.getInstrumentation().targetContext.getString(id)

    private val module = ModuleInfo(
        id = "m3probe",
        state = "enabled",
        version = "1.2.3",
        hasAction = true,
        hasWebroot = false,
    )

    @Test
    fun freshStateRendersAndSendsNoRequest() {
        val publisher = FakePublisher()
        val session = ShortcutPinSession(publisher = publisher, callbacks = ShortcutPinCallbacks())
        composeRule.setContent {
            CreateShortcutDialog(module = module, actorUid = 2000, onDismiss = {},
                publisher = publisher, initialSession = session)
        }
        composeRule.onNodeWithText(label(R.string.mgr_shortcut_pin)).assertIsEnabled()
        composeRule.waitForIdle()
        assertEquals(0, publisher.attempts.size)
    }

    @Test
    fun cancelRetryTimeoutIssuesOneAttemptPerTap() {
        val publisher = FakePublisher()
        val callbacks = ShortcutPinCallbacks()
        val session = ShortcutPinSession(publisher = publisher, callbacks = callbacks)
        val shortcutId = ShortcutContract.shortcutId(ShortcutRequest(ShortcutKind.ACTION, module.id, 2000))
        composeRule.setContent {
            CreateShortcutDialog(module = module, actorUid = 2000, onDismiss = {}, initialSession = session)
        }
        val pin = composeRule.onNodeWithText(label(R.string.mgr_shortcut_pin))
        pin.performClick()
        composeRule.onNodeWithText(label(R.string.mgr_shortcut_requesting)).assertIsNotEnabled()
        val first = composeRule.runOnIdle { publisher.attempts.single() }
        assertEquals(shortcutId, first.shortcutId)

        // A cancelled launcher may return without sending any callback.
        composeRule.mainClock.advanceTimeBy(SHORTCUT_PIN_FALLBACK_TIMEOUT_MS + 100)
        composeRule.onNodeWithText(label(R.string.mgr_shortcut_status_unconfirmed)).assertExists()
        composeRule.runOnIdle {
            assertEquals(ShortcutPinPhase.NOT_CONFIRMED, session.state.phase)
            assertEquals(1, publisher.attempts.size)
        }
        pin.assertIsEnabled().performClick()
        composeRule.runOnIdle {
            assertEquals(2, publisher.attempts.size)
            val retry = publisher.attempts.last()
            assertEquals(shortcutId, retry.shortcutId)
            assertNotEquals(first.attemptId, retry.attemptId)
            assertFalse(callbacks.deliver(first.attemptId))
            assertEquals(retry.attemptId, session.state.attemptId)
        }
        composeRule.onNodeWithText(label(R.string.mgr_shortcut_close)).performClick()
        composeRule.runOnIdle {
            assertEquals(ShortcutPinPhase.IDLE, session.state.phase)
            assertFalse(callbacks.deliver(publisher.attempts.last().attemptId))
            assertEquals(2, publisher.attempts.size)
        }
    }
}
