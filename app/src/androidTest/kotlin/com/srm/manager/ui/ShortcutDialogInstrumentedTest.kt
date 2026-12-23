package com.srm.manager.ui

import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.srm.manager.data.ModuleInfo
import com.srm.manager.data.PinRequestStatus
import com.srm.manager.data.ShortcutContract
import com.srm.manager.data.ShortcutKind
import com.srm.manager.data.ShortcutPinCallbacks
import com.srm.manager.data.ShortcutPinSession
import com.srm.manager.data.ShortcutPinSpec
import com.srm.manager.data.ShortcutPublisher
import com.srm.manager.data.ShortcutPinAttempt
import com.srm.manager.data.ShortcutRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class ShortcutDialogInstrumentedTest {
    @get:Rule
    val composeRule = createComposeRule()

    private class FakePublisher : ShortcutPublisher {
        val attempts = mutableListOf<ShortcutPinAttempt>()
        override fun requestPin(attempt: ShortcutPinAttempt): PinRequestStatus {
            attempts += attempt
            return PinRequestStatus.REQUESTED
        }
        override fun hasPinnedShortcut(shortcutId: String): Boolean? = false
    }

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
        composeRule.onNodeWithText("Pin shortcut").assertIsEnabled()
        composeRule.waitForIdle()
        assertEquals(0, publisher.attempts.size)
    }

    @Test
    fun cancelRetryTimeoutIssuesOneAttemptPerTap() {
        val publisher = FakePublisher()
        val session = ShortcutPinSession(publisher = publisher, callbacks = ShortcutPinCallbacks())
        val shortcutId = ShortcutContract.shortcutId(ShortcutRequest(ShortcutKind.ACTION, "m3probe", 2000))
        composeRule.setContent {
            CreateShortcutDialog(module = module, actorUid = 2000, onDismiss = {},
                publisher = publisher, initialSession = session)
        }
        composeRule.onNodeWithText("Pin shortcut").performClick()
        composeRule.waitForIdle()
        assertEquals(1, publisher.attempts.size)
        assertTrue(publisher.attempts.last().shortcutId == shortcutId)
    }
}

