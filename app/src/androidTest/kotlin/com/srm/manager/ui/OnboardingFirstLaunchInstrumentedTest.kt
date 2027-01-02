package com.srm.manager.ui

import android.content.res.Configuration
import android.content.pm.ActivityInfo
import android.view.KeyEvent
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.ghostlock.app.R
import com.ghostlock.app.ui.MainActivity
import com.ghostlock.app.ui.ONBOARDING_SEEN_KEY
import com.ghostlock.app.ui.ONBOARDING_VERSION
import com.ghostlock.app.ui.ONBOARDING_VERSION_KEY
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain

/** Fresh-install-only onboarding scenarios on an isolated nonprivileged package. */
class OnboardingFirstLaunchInstrumentedTest {
    private val compose = createEmptyComposeRule()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(DeviceReadyRule()).around(compose)

    private lateinit var context: android.content.Context
    private var scenario: ActivityScenario<MainActivity>? = null

    @Before
    fun setUp() {
        context = isolatedTargetContext()
        clearIsolatedOnboardingState(context)
        setTestLanguage(context, "en")
    }

    @After
    fun tearDown() {
        scenario?.close()
        scenario = null
        if (::context.isInitialized) {
            clearIsolatedOnboardingState(context)
            setTestLanguage(context, null)
        }
    }

    private fun label(id: Int, vararg args: Any): String = context.getString(id, *args)

    private fun launch(): ActivityScenario<MainActivity> {
        val next = ActivityScenario.launch(MainActivity::class.java)
        scenario = next
        return next
    }

    private fun waitForText(text: String, timeoutMs: Long = 15_000) {
        compose.waitUntil(timeoutMs) {
            runCatching {
                compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
            }.getOrDefault(false)
        }
    }

    private fun waitForAbsent(text: String, timeoutMs: Long = 15_000) {
        compose.waitUntil(timeoutMs) {
            runCatching {
                compose.onAllNodesWithText(text).fetchSemanticsNodes().isEmpty()
            }.getOrDefault(false)
        }
    }

    private fun prefs() = onboardingPreferences(context)

    @Test
    fun freshLaunchDisplaysOnboarding() {
        launch()
        val title = label(R.string.mgr_host_onboarding_title)
        waitForText(title)
        compose.onNodeWithText(title).assertIsDisplayed()
        compose.onNodeWithText(label(R.string.mgr_host_onboarding_accept)).assertIsDisplayed()
        assertFalse(prefs().getBoolean(ONBOARDING_SEEN_KEY, false))
        assertEquals(0, prefs().getInt(ONBOARDING_VERSION_KEY, 0))
    }

    @Test
    fun completingOnboardingPersistsExpectedPreference() {
        launch()
        val title = label(R.string.mgr_host_onboarding_title)
        waitForText(title)
        compose.onNodeWithText(label(R.string.mgr_host_onboarding_accept)).performClick()
        waitForAbsent(title)
        assertTrue(prefs().getBoolean(ONBOARDING_SEEN_KEY, false))
        assertEquals(ONBOARDING_VERSION, prefs().getInt(ONBOARDING_VERSION_KEY, 0))
    }

    @Test
    fun rotationDuringOnboardingKeepsNoticeAndPreferencesUnchanged() {
        val launched = launch()
        val title = label(R.string.mgr_host_onboarding_title)
        waitForText(title)
        try {
            launched.onActivity { it.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE }
            var landscape = false
            compose.waitUntil(10_000) {
                runCatching {
                    launched.onActivity {
                        landscape = it.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
                    }
                }
                landscape
            }
            waitForText(title)
            compose.onNodeWithText(title).assertIsDisplayed()
            compose.onNodeWithText(label(R.string.mgr_host_onboarding_accept)).assertIsDisplayed()
            assertFalse(prefs().getBoolean(ONBOARDING_SEEN_KEY, false))
            assertEquals(0, prefs().getInt(ONBOARDING_VERSION_KEY, 0))

            compose.onNodeWithText(label(R.string.mgr_host_onboarding_accept)).performClick()
            waitForAbsent(title)
            assertTrue(prefs().getBoolean(ONBOARDING_SEEN_KEY, false))
            assertEquals(ONBOARDING_VERSION, prefs().getInt(ONBOARDING_VERSION_KEY, 0))
        } finally {
            runCatching {
                launched.onActivity { it.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED }
            }
        }
    }

    @Test
    fun processRecreationBeforeCompletionKeepsNotice() {
        val title = label(R.string.mgr_host_onboarding_title)
        launch()
        waitForText(title)
        scenario?.close()
        launch()
        waitForText(title)
        compose.onNodeWithText(title).assertIsDisplayed()
        assertFalse(prefs().getBoolean(ONBOARDING_SEEN_KEY, false))
        assertEquals(0, prefs().getInt(ONBOARDING_VERSION_KEY, 0))
    }

    @Test
    fun englishOnboarding() {
        val englishTitle = label(R.string.mgr_host_onboarding_title)
        assertEquals("Before you use PhantomSU", englishTitle)
        launch()
        waitForText(englishTitle)
        compose.onNodeWithText(englishTitle).assertIsDisplayed()
        compose.onNodeWithText("I understand").assertIsDisplayed()
    }

    @Test
    fun backNavigationDoesNotBypassOrCompleteOnboarding() {
        val launched = launch()
        val title = label(R.string.mgr_host_onboarding_title)
        waitForText(title)
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
        compose.waitForIdle()
        waitForText(title)
        compose.onNodeWithText(title).assertIsDisplayed()
        var finishing = false
        launched.onActivity { finishing = it.isFinishing }
        assertFalse("Back must not finish the activity or bypass onboarding", finishing)
        assertFalse(prefs().getBoolean(ONBOARDING_SEEN_KEY, false))
        assertEquals(0, prefs().getInt(ONBOARDING_VERSION_KEY, 0))

        compose.onNodeWithText(label(R.string.mgr_host_onboarding_accept)).performClick()
        waitForAbsent(title)
        assertTrue(prefs().getBoolean(ONBOARDING_SEEN_KEY, false))
    }
}
