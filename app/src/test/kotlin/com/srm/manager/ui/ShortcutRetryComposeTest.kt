package com.srm.manager.ui

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.ghostlock.app.R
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
import com.srm.manager.data.ShortcutRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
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

    private fun label(id: Int) = RuntimeEnvironment.getApplication().getString(id)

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
        val callbacks = ShortcutPinCallbacks()
        val publisher = FakePublisher()
        val session = makeSession(publisher, callbacks)
        val shortcutId = ShortcutContract.shortcutId(ShortcutRequest(ShortcutKind.ACTION, "m3probe", 2000))
        publisher.pinnedIds += shortcutId

        composeRule.setContent {
            CreateShortcutDialog(module = module, actorUid = 2000, onDismiss = {}, publisher = publisher, initialSession = session)
        }
        // Existing pin detected only after the first tap; zero dispatches.
        composeRule.onNodeWithText(label(R.string.mgr_shortcut_pin)).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText(label(R.string.mgr_shortcut_status_already_pinned)).assertExists()
        composeRule.onNodeWithText(label(R.string.mgr_shortcut_pin_again)).assertExists()
        assertEquals(0, publisher.attempts.size)

        composeRule.onNodeWithText(label(R.string.mgr_shortcut_pin_again)).performClick()
        composeRule.waitForIdle()
        assertEquals(1, publisher.attempts.size)
        val attempt1 = publisher.attempts.last()

        publisher.pinnedIds += attempt1.shortcutId
        composeRule.runOnIdle { assertEquals(true, callbacks.deliver(attempt1.attemptId)) }
        composeRule.waitForIdle()

        composeRule.onNodeWithText(label(R.string.mgr_shortcut_pin_again)).performClick()
        composeRule.waitForIdle()
        assertEquals(2, publisher.attempts.size)
        assertNotEquals(publisher.attempts[0].attemptId, publisher.attempts[1].attemptId)
        assertEquals(publisher.attempts[0].shortcutId, publisher.attempts[1].shortcutId)
    }

    @Test
    fun timeoutArmsSecondRetry() {
        val callbacks = ShortcutPinCallbacks()
        val publisher = FakePublisher()
        val session = makeSession(publisher, callbacks)
        val shortcutId = ShortcutContract.shortcutId(ShortcutRequest(ShortcutKind.ACTION, "m3probe", 2000))
        publisher.pinnedIds += shortcutId

        composeRule.setContent {
            CreateShortcutDialog(module = module, actorUid = 2000, onDismiss = {}, publisher = publisher, initialSession = session)
        }
        composeRule.onNodeWithText(label(R.string.mgr_shortcut_pin)).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText(label(R.string.mgr_shortcut_pin_again)).performClick()
        composeRule.waitForIdle()
        assertEquals(1, publisher.attempts.size)

        composeRule.mainClock.advanceTimeBy(SHORTCUT_PIN_FALLBACK_TIMEOUT_MS + 100)
        composeRule.waitForIdle()

        composeRule.onNodeWithText(label(R.string.mgr_shortcut_pin_again)).performClick()
        composeRule.waitForIdle()
        assertEquals(2, publisher.attempts.size)
        assertNotEquals(publisher.attempts[0].attemptId, publisher.attempts[1].attemptId)
        assertEquals(publisher.attempts[0].shortcutId, publisher.attempts[1].shortcutId)
    }

    @Test
    fun lateCallbackForDismissedAttemptDoesNotAffectReopenedAttempt() {
        val callbacks = ShortcutPinCallbacks()
        val publisher = FakePublisher()
        val first = makeSession(publisher, callbacks)
        val second = makeSession(publisher, callbacks)
        val webModule = ModuleInfo(
            id = module.id,
            state = "enabled",
            version = "1.2.3",
            hasAction = false,
            hasWebroot = true,
        )
        // Remove the first dialog from composition before opening another.
        val shown = mutableStateOf<ModuleInfo?>(webModule)
        composeRule.setContent {
            shown.value?.let { target ->
                CreateShortcutDialog(
                    module = target,
                    actorUid = 2000,
                    onDismiss = { shown.value = null },
                    initialSession = if (target.hasWebroot) first else second,
                )
            }
        }
        composeRule.onNodeWithText(label(R.string.mgr_shortcut_pin)).performClick()
        val attemptA = composeRule.runOnIdle { publisher.attempts.single() }
        composeRule.onNodeWithText(label(R.string.mgr_shortcut_close)).performClick()
        composeRule.onNodeWithText(label(R.string.mgr_shortcut_close)).assertDoesNotExist()
        composeRule.runOnIdle {
            assertEquals(ShortcutPinPhase.IDLE, first.state.phase)
            shown.value = module
        }
        composeRule.onNodeWithText(label(R.string.mgr_shortcut_pin)).performClick()
        composeRule.runOnIdle {
            assertEquals(2, publisher.attempts.size)
            val attemptB = publisher.attempts.last()
            assertNotEquals(attemptA.attemptId, attemptB.attemptId)
            assertEquals(ShortcutKind.WEBUI, attemptA.spec.request.kind)
            assertEquals(ShortcutKind.ACTION, attemptB.spec.request.kind)
            assertNotEquals(attemptA.shortcutId, attemptB.shortcutId)
            assertFalse(callbacks.deliver(attemptA.attemptId))
            assertEquals(ShortcutPinPhase.REQUESTING, second.state.phase)
            assertEquals(attemptB.attemptId, second.state.attemptId)
            assertEquals(attemptB.shortcutId, second.state.shortcutId)
        }
        composeRule.onNodeWithText(label(R.string.mgr_shortcut_status_pinned)).assertDoesNotExist()
        composeRule.onNodeWithText(label(R.string.mgr_shortcut_status_already_pinned)).assertDoesNotExist()
        composeRule.onNodeWithText(label(R.string.mgr_shortcut_requesting)).assertIsNotEnabled()
        composeRule.mainClock.advanceTimeBy(SHORTCUT_PIN_FALLBACK_TIMEOUT_MS + 100)
        composeRule.onNodeWithText(label(R.string.mgr_shortcut_pin)).assertIsEnabled()
        composeRule.runOnIdle {
            assertEquals(ShortcutPinPhase.NOT_CONFIRMED, second.state.phase)
            assertEquals(2, publisher.attempts.size)
        }
    }

    @Test
    @Config(qualifiers = "zh-rCN")
    fun iconRowExposesSwitchStateAndAnnouncesPinFeedback() {
        assertEquals("使用 PhantomSU 图标", label(R.string.mgr_shortcut_icon_label))
        val publisher = FakePublisher()
        val session = makeSession(publisher, ShortcutPinCallbacks())
        composeRule.setContent {
            CreateShortcutDialog(module = module, actorUid = 2000, onDismiss = {}, initialSession = session)
        }
        val icon = composeRule.onNodeWithText(label(R.string.mgr_shortcut_icon_label))
        icon.assertIsOff().performClick()
        icon.assertIsOn()
        composeRule.onNodeWithText(label(R.string.mgr_shortcut_pin)).performClick()
        icon.assertIsNotEnabled()
        composeRule.runOnIdle { assertEquals(true, publisher.attempts.single().spec.includeIcon) }
        composeRule.mainClock.advanceTimeBy(SHORTCUT_PIN_FALLBACK_TIMEOUT_MS + 100)
        composeRule.onNodeWithText(label(R.string.mgr_shortcut_status_unconfirmed)).assert(
            SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite),
        )
        icon.assertIsEnabled().assertIsOn()
    }
}
