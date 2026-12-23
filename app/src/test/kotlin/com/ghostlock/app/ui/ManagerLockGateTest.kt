package com.ghostlock.app.ui

import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import com.ghostlock.app.R
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class ManagerLockGateTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun cancellationInvalidatesOwnershipBeforeCallbacksAndRetry() {
        val state = LockPromptState()
        val first = checkNotNull(state.begin())
        assertNull(state.begin())
        var cancelled = false
        first.setOnCancelListener {
            cancelled = true
            assertFalse(state.active)
            assertFalse(state.finish(first))
        }
        state.cancel()
        assertTrue(cancelled)
        assertTrue(first.isCanceled)
        val second = checkNotNull(state.begin())
        assertFalse(state.owns(first))
        assertFalse(state.finish(first))
        assertTrue(state.owns(second))
        assertTrue(state.finish(second))
        assertFalse(state.finish(second))
        assertFalse(state.active)
    }

    @Test
    fun removingGateRestoresWindowWithoutExposingContentWhileLocked() {
        exerciseWindow(initiallySecure = false)
    }

    @Test
    fun removingGatePreservesExistingWindowPrivacy() {
        exerciseWindow(initiallySecure = true)
    }

    private fun exerciseWindow(initiallySecure: Boolean) {
        val secure = WindowManager.LayoutParams.FLAG_SECURE
        val enabled = mutableStateOf(true)
        val window = compose.activity.window
        compose.runOnIdle {
            if (initiallySecure) window.addFlags(secure) else window.clearFlags(secure)
        }
        compose.setContent {
            ManagerLockGate(enabled = enabled.value, relockSeconds = 0) { Text("private content") }
        }
        compose.onNodeWithText("private content").assertDoesNotExist()
        compose.runOnIdle {
            assertTrue(window.attributes.flags and secure != 0)
            enabled.value = false
        }
        compose.onNodeWithText("private content").assertExists()
        compose.runOnIdle {
            assertTrue((window.attributes.flags and secure != 0) == initiallySecure)
        }
    }

    @Test
    @Config(fontScale = 2.0f)
    fun shortWindowKeepsUnlockReachableAndAnnouncesError() {
        exerciseShortWindow()
    }

    @Test
    @Config(fontScale = 2.0f, qualifiers = "zh-rCN")
    fun shortChineseWindowKeepsUnlockReachableAndAnnouncesError() {
        exerciseShortWindow()
    }

    private fun exerciseShortWindow() {
        val unlock = compose.activity.getString(R.string.mgr_lock_unlock)
        val message = compose.activity.getString(R.string.mgr_lock_credential_unavailable)
        compose.setContent {
            Box(Modifier.width(300.dp).height(160.dp)) {
                ManagerLockGate(enabled = true, relockSeconds = 0) { Text("private content") }
            }
        }
        compose.onNodeWithText(unlock).performScrollTo().assertIsDisplayed().performClick()
        compose.onNodeWithText(message).performScrollTo().assertIsDisplayed()
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Error))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
        compose.onNodeWithText(unlock).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("private content").assertDoesNotExist()
    }
}
