package com.ghostlock.app.ui

import android.app.KeyguardManager
import android.content.Context
import android.content.ContextWrapper
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.ghostlock.app.R
import java.util.concurrent.Executor
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowBiometricPrompt
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class ManagerLockGateTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private class TestLifecycleOwner : LifecycleOwner {
        private val registry = LifecycleRegistry(this)
        override val lifecycle: Lifecycle get() = registry

        fun start() {
            registry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
            registry.handleLifecycleEvent(Lifecycle.Event.ON_START)
            registry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        }

        fun stop() = registry.handleLifecycleEvent(Lifecycle.Event.ON_STOP)

        fun pause() = registry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)

        fun resume() = registry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)

        fun restart() {
            registry.handleLifecycleEvent(Lifecycle.Event.ON_START)
            registry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        }
    }

    private class QueueingExecutor : Executor {
        private val tasks = ArrayDeque<Runnable>()

        override fun execute(command: Runnable) {
            tasks.addLast(command)
        }

        fun drain() {
            while (tasks.isNotEmpty()) tasks.removeFirst().run()
        }
    }

    @After
    fun resetPrompt() {
        ShadowBiometricPrompt.reset()
    }

    private fun label(id: Int): String = compose.activity.getString(id)

    private fun secureDevice(secure: Boolean = true) {
        val keyguard = compose.activity.getSystemService(KeyguardManager::class.java)
        shadowOf(keyguard).setIsDeviceSecure(secure)
    }

    private fun setControlledGate(
        owner: TestLifecycleOwner,
        relockSeconds: Int,
        clock: () -> Long,
        executor: Executor? = null,
    ) {
        secureDevice()
        val base = compose.activity
        val context: Context = if (executor == null) base else object : ContextWrapper(base) {
            override fun getMainExecutor(): Executor = executor
        }
        compose.setContent {
            CompositionLocalProvider(
                LocalContext provides context,
                LocalLifecycleOwner provides owner,
            ) {
                ManagerLockGate(
                    enabled = true,
                    relockSeconds = relockSeconds,
                    clock = clock,
                ) {
                    Text("private content")
                }
            }
        }
        compose.waitForIdle()
    }

    private fun unlockWithBiometric() {
        compose.onNodeWithText(label(R.string.mgr_lock_unlock)).performClick()
        compose.waitForIdle()
        ShadowBiometricPrompt.authenticateCurrentSessionSuccessfully()
        ShadowLooper.idleMainLooper()
        compose.waitForIdle()
        compose.onNodeWithText("private content").assertExists()
    }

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
    fun relockElapsedBoundariesMatchSupportedChoices() {
        assertTrue(relockElapsed(300, -1L))
        assertTrue(relockElapsed(0, 0L))
        assertTrue(relockElapsed(0, 1L))
        assertFalse(relockElapsed(60, 59_999L))
        assertTrue(relockElapsed(60, 60_000L))
        assertTrue(relockElapsed(60, 60_001L))
        assertFalse(relockElapsed(300, 299_999L))
        assertTrue(relockElapsed(300, 300_000L))
        assertTrue(relockElapsed(300, 300_001L))
    }

    @Test
    fun promptCancellationDoesNotDisturbRetryAndBusyFeedbackSettles() {
        val owner = TestLifecycleOwner().apply { start() }
        val queue = QueueingExecutor()
        var now = 0L
        setControlledGate(owner, relockSeconds = 300, clock = { now }, executor = queue)
        val unlock = label(R.string.mgr_lock_unlock)
        val waiting = label(R.string.mgr_lock_waiting)
        val cancelled = label(R.string.mgr_lock_auth_cancelled)
        compose.onNodeWithText("private content").assertDoesNotExist()
        compose.onNodeWithText(unlock).assertIsEnabled().performClick()
        compose.waitForIdle()
        compose.onNodeWithText(waiting).assertExists()
        compose.onNodeWithText(unlock).assertDoesNotExist()

        compose.runOnIdle { owner.stop() }
        compose.waitForIdle()
        compose.onNodeWithText(waiting).assertDoesNotExist()
        compose.onNodeWithText(unlock).assertIsEnabled()
        compose.onNodeWithText(cancelled).assertDoesNotExist()
        compose.onNodeWithText("private content").assertDoesNotExist()

        compose.runOnIdle { owner.restart() }
        compose.waitForIdle()
        compose.onNodeWithText(unlock).performClick()
        compose.waitForIdle()
        compose.onNodeWithText(waiting).assertExists()
        // Deliver the cancelled prompt's error callback only after the retry started.
        queue.drain()
        compose.waitForIdle()
        compose.onNodeWithText(cancelled).assertDoesNotExist()
        compose.onNodeWithText(waiting).assertExists()
        compose.onNodeWithText("private content").assertDoesNotExist()

        ShadowBiometricPrompt.authenticateCurrentSessionSuccessfully()
        queue.drain()
        compose.waitForIdle()
        compose.onNodeWithText(waiting).assertDoesNotExist()
        compose.onNodeWithText("private content").assertExists()
    }

    @Test
    fun credentialLossOverridesGraceAndRestoringItRequiresFreshAuthentication() {
        val owner = TestLifecycleOwner().apply { start() }
        setControlledGate(owner, relockSeconds = 300, clock = { 1L })
        unlockWithBiometric()
        compose.runOnIdle {
            owner.stop()
            secureDevice(false)
            owner.restart()
        }
        compose.onNodeWithText("private content").assertDoesNotExist()
        compose.onNodeWithText(label(R.string.mgr_lock_no_credential)).assertExists()
        compose.onNodeWithText(label(R.string.mgr_lock_unlock)).performClick()
        compose.onNodeWithText(label(R.string.mgr_lock_credential_unavailable)).assertExists()
        compose.runOnIdle {
            owner.stop()
            secureDevice()
            owner.restart()
        }
        compose.onNodeWithText("private content").assertDoesNotExist()
        compose.onNodeWithText(label(R.string.mgr_lock_credential_unavailable)).assertDoesNotExist()
        unlockWithBiometric()
    }

    @Test
    fun settingsRefreshesWhileReturningFromAndroidScreenLockSetup() {
        val owner = TestLifecycleOwner().apply { start() }
        secureDevice(false)
        compose.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides owner) {
                Text(if (rememberDeviceCredentialAvailable()) "available" else "unavailable")
            }
        }
        compose.onNodeWithText("unavailable").assertExists()
        compose.runOnIdle {
            owner.stop()
            secureDevice()
            owner.restart()
        }
        compose.onNodeWithText("available").assertExists()
        compose.runOnIdle {
            owner.pause()
            secureDevice(false)
            owner.resume()
        }
        compose.onNodeWithText("unavailable").assertExists()
    }

    @Test
    fun resumingWithoutStopAlsoChecksForRemovedCredential() {
        val owner = TestLifecycleOwner().apply { start() }
        setControlledGate(owner, relockSeconds = 60, clock = { 10L })
        unlockWithBiometric()
        compose.runOnIdle {
            owner.pause()
            secureDevice(false)
            owner.resume()
        }
        compose.onNodeWithText("private content").assertDoesNotExist()
        compose.onNodeWithText(label(R.string.mgr_lock_no_credential)).assertExists()
    }

    @Test
    fun queuedSuccessCannotUnlockAfterCredentialRemoval() {
        val owner = TestLifecycleOwner().apply { start() }
        val queue = QueueingExecutor()
        setControlledGate(owner, relockSeconds = 60, clock = { 10L }, executor = queue)
        compose.onNodeWithText(label(R.string.mgr_lock_unlock)).performClick()
        compose.waitForIdle()
        ShadowBiometricPrompt.authenticateCurrentSessionSuccessfully()
        compose.runOnIdle {
            secureDevice(false)
            queue.drain()
        }
        compose.onNodeWithText("private content").assertDoesNotExist()
        compose.onNodeWithText(label(R.string.mgr_lock_no_credential)).assertExists()
        compose.onNodeWithText(label(R.string.mgr_lock_unlock)).assertIsEnabled()
    }

    @Test
    fun immediateRelockLocksOnStop() {
        val owner = TestLifecycleOwner().apply { start() }
        var now = 5_000L
        setControlledGate(owner, relockSeconds = 0, clock = { now })
        unlockWithBiometric()
        compose.runOnIdle { owner.stop() }
        compose.waitForIdle()
        compose.onNodeWithText("private content").assertDoesNotExist()
        compose.onNodeWithText(label(R.string.mgr_lock_title)).assertExists()
        now = 5_001L
        compose.runOnIdle { owner.restart() }
        compose.waitForIdle()
        compose.onNodeWithText("private content").assertDoesNotExist()
    }

    @Test
    fun stopAtElapsedZeroStillCountsForRelock() {
        val owner = TestLifecycleOwner().apply { start() }
        var now = 0L
        setControlledGate(owner, relockSeconds = 60, clock = { now })
        unlockWithBiometric()
        compose.runOnIdle { owner.stop() }
        compose.waitForIdle()
        now = 60_000L
        compose.runOnIdle { owner.restart() }
        compose.waitForIdle()
        compose.onNodeWithText("private content").assertDoesNotExist()
    }

    @Test
    fun repeatedStopsKeepEarliestStopAndRelockAtTimeoutBoundary() {
        val owner = TestLifecycleOwner().apply { start() }
        var now = 1_000L
        setControlledGate(owner, relockSeconds = 60, clock = { now })
        unlockWithBiometric()
        compose.runOnIdle { owner.stop() }
        compose.waitForIdle()
        now = 5_000L
        compose.runOnIdle { owner.stop() }
        compose.waitForIdle()
        now = 62_000L
        compose.runOnIdle { owner.restart() }
        compose.waitForIdle()
        compose.onNodeWithText("private content").assertDoesNotExist()
    }

    @Test
    fun fiveMinuteRelockStaysUnlockedJustBeforeBoundaryAndLocksAtBoundary() {
        val owner = TestLifecycleOwner().apply { start() }
        var now = 10_000L
        setControlledGate(owner, relockSeconds = 300, clock = { now })
        unlockWithBiometric()
        compose.runOnIdle { owner.stop() }
        compose.waitForIdle()
        now = 309_999L
        compose.runOnIdle { owner.restart() }
        compose.waitForIdle()
        compose.onNodeWithText("private content").assertExists()
        now = 500_000L
        compose.runOnIdle { owner.stop() }
        compose.waitForIdle()
        now = 800_000L
        compose.runOnIdle { owner.restart() }
        compose.waitForIdle()
        compose.onNodeWithText("private content").assertDoesNotExist()
    }

    @Test
    @Config(fontScale = 2.0f)
    fun largeFontLockedScreenInEnglishKeepsHeadingSingleActionAndLongErrorAccessible() {
        exerciseLargeFontError()
    }

    @Test
    @Config(fontScale = 2.0f, qualifiers = "zh-rCN")
    fun largeFontLockedScreenInSimplifiedChineseKeepsHeadingSingleActionAndLongErrorAccessible() {
        exerciseLargeFontError()
    }

    private fun exerciseLargeFontError() {
        secureDevice()
        val title = label(R.string.mgr_lock_title)
        val instructions = label(R.string.mgr_lock_unlock_biometric)
        val unlock = label(R.string.mgr_lock_unlock)
        val longError = listOf(
            R.string.mgr_lock_no_credential,
            R.string.mgr_lock_requires_screen,
            R.string.mgr_lock_auth_cancelled,
            R.string.mgr_lock_auth_unavailable,
        ).joinToString(" ") { label(it) }
        compose.setContent {
            Box(Modifier.width(300.dp).height(160.dp)) {
                ManagerLockGate(enabled = true, relockSeconds = 0) { Text("private content") }
            }
        }
        compose.onNodeWithText("private content").assertDoesNotExist()
        compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.OnClick))
            .assertCountEquals(1)
        compose.onNodeWithText(title).performScrollTo().assertIsDisplayed()
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
        compose.onNodeWithText(instructions).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(unlock).performScrollTo().assertIsDisplayed().performClick()
        compose.waitForIdle()
        ShadowBiometricPrompt.authenticateCurrentSessionWithError(5, longError)
        ShadowLooper.idleMainLooper()
        compose.waitForIdle()
        compose.onNodeWithText(longError).performScrollTo().assertIsDisplayed()
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Error))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
        compose.onNodeWithText(instructions).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(title).performScrollTo().assertIsDisplayed()
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
        compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.OnClick))
            .assertCountEquals(1)
        compose.onNodeWithText(unlock).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("private content").assertDoesNotExist()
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
