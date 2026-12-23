package com.ghostlock.app.ui

import android.app.Activity
import android.app.Application
import android.app.KeyguardManager
import android.content.res.Configuration
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.Text
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import com.ghostlock.app.R
import java.util.concurrent.CopyOnWriteArrayList
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowBiometricPrompt
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class ManagerLockGateLifecycleTest {
    @get:Rule
    val composeRule = createEmptyComposeRule()

    private val context get() = RuntimeEnvironment.getApplication()
    private val createdActivities = CopyOnWriteArrayList<ComponentActivity>()
    private var lifecycleCallbacks: Application.ActivityLifecycleCallbacks? = null

    @Before
    fun setUp() {
        ShadowBiometricPrompt.reset()
        val keyguard = context.getSystemService(KeyguardManager::class.java)
        shadowOf(keyguard).setIsDeviceSecure(true)
    }

    @After
    fun tearDown() {
        ShadowBiometricPrompt.reset()
    }

    private fun label(id: Int): String = context.getString(id)

    private fun launchHost(
        relockSeconds: Int = 300,
        clock: () -> Long = { 0L },
    ): ActivityScenario<ComponentActivity> {
        createdActivities.clear()
        val callbacks = object : Application.ActivityLifecycleCallbacks {
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {
                if (activity is ComponentActivity && !activity.isFinishing) {
                    createdActivities += activity
                    activity.setContent {
                        ManagerLockGate(
                            enabled = true,
                            relockSeconds = relockSeconds,
                            clock = clock,
                        ) {
                            Text("private content")
                        }
                    }
                }
            }

            override fun onActivityStarted(activity: Activity) {}
            override fun onActivityResumed(activity: Activity) {}
            override fun onActivityPaused(activity: Activity) {}
            override fun onActivityStopped(activity: Activity) {}
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
            override fun onActivityDestroyed(activity: Activity) {}
        }
        context.registerActivityLifecycleCallbacks(callbacks)
        lifecycleCallbacks = callbacks
        return ActivityScenario.launch(ComponentActivity::class.java)
    }

    private fun cleanupHost(scenario: ActivityScenario<ComponentActivity>?) {
        lifecycleCallbacks?.let { context.unregisterActivityLifecycleCallbacks(it) }
        lifecycleCallbacks = null
        scenario?.close()
    }

    private fun waitForLock() {
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithText(label(R.string.mgr_lock_title))
                .fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun unlockWithBiometric() {
        composeRule.onNodeWithText(label(R.string.mgr_lock_unlock)).performClick()
        composeRule.waitForIdle()
        ShadowBiometricPrompt.authenticateCurrentSessionSuccessfully()
        ShadowLooper.idleMainLooper()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("private content").assertExists()
    }

    @Test
    fun activityRecreationDuringPendingPromptCancelsOldPromptAndLocksAgain() {
        var scenario: ActivityScenario<ComponentActivity>? = null
        try {
            scenario = launchHost()
            waitForLock()
            composeRule.onNodeWithText("private content").assertDoesNotExist()
            composeRule.onNodeWithText(label(R.string.mgr_lock_unlock)).assertIsEnabled()
                .performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithText(label(R.string.mgr_lock_waiting)).assertExists()
            assertEquals(1, createdActivities.size)
            val first = createdActivities[0]

            scenario.recreate()
            waitForLock()
            composeRule.waitForIdle()
            assertEquals(2, createdActivities.size)
            assertFalse(first === createdActivities[1])
            composeRule.onNodeWithText(label(R.string.mgr_lock_waiting)).assertDoesNotExist()
            composeRule.onNodeWithText(label(R.string.mgr_lock_unlock)).assertIsEnabled()
            composeRule.onNodeWithText("private content").assertDoesNotExist()

            unlockWithBiometric()
            composeRule.onNodeWithText(label(R.string.mgr_lock_waiting)).assertDoesNotExist()
        } finally {
            cleanupHost(scenario)
        }
    }

    @Test
    @Config(qualifiers = "port")
    fun rotationRequiresAuthenticationAgainAndKeepsProtectedContentAbsent() {
        var scenario: ActivityScenario<ComponentActivity>? = null
        try {
            scenario = launchHost()
            waitForLock()
            unlockWithBiometric()
            assertEquals(1, createdActivities.size)
            assertEquals(
                Configuration.ORIENTATION_PORTRAIT,
                createdActivities[0].resources.configuration.orientation,
            )

            RuntimeEnvironment.setQualifiers("+land")
            composeRule.waitForIdle()
            composeRule.waitUntil(5_000) { createdActivities.size >= 2 }
            waitForLock()
            val rotated = createdActivities.last()
            assertFalse(createdActivities[0] === rotated)
            assertEquals(
                Configuration.ORIENTATION_LANDSCAPE,
                rotated.resources.configuration.orientation,
            )
            composeRule.onNodeWithText("private content").assertDoesNotExist()
            composeRule.onNodeWithText(label(R.string.mgr_lock_title)).assertExists()
            composeRule.onNodeWithText(label(R.string.mgr_lock_unlock)).assertIsEnabled()

            unlockWithBiometric()
            assertTrue((rotated.window.attributes.flags and
                android.view.WindowManager.LayoutParams.FLAG_SECURE) != 0)
        } finally {
            cleanupHost(scenario)
        }
    }
}
