package com.srm.manager.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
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

/** Returning-user and recovery cases; each test seeds its own isolated state. */
class OnboardingReturningUserInstrumentedTest {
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

    private fun completeOnboarding() {
        val title = label(R.string.mgr_host_onboarding_title)
        waitForText(title)
        compose.onNodeWithText(label(R.string.mgr_host_onboarding_accept)).performClick()
        waitForAbsent(title)
        assertTrue(prefs().getBoolean(ONBOARDING_SEEN_KEY, false))
        assertEquals(ONBOARDING_VERSION, prefs().getInt(ONBOARDING_VERSION_KEY, 0))
    }

    private fun assertManagerScreen() {
        waitForText(label(R.string.mgr_host_nav_home))
        compose.onNodeWithText(label(R.string.mgr_host_nav_home)).assertIsDisplayed()
        assertTrue(
            compose.onAllNodesWithText(label(R.string.mgr_host_onboarding_title))
                .fetchSemanticsNodes().isEmpty(),
        )
    }

    @Test
    fun relaunchAfterCompletionOpensManagerScreen() {
        launch()
        completeOnboarding()
        scenario?.close()
        launch()
        assertManagerScreen()
    }

    @Test
    fun processRecreationAfterCompletionKeepsAcknowledgement() {
        val first = launch()
        completeOnboarding()
        first.recreate()
        assertManagerScreen()
        scenario?.close()
        launch()
        assertManagerScreen()
        assertTrue(prefs().getBoolean(ONBOARDING_SEEN_KEY, false))
        assertEquals(ONBOARDING_VERSION, prefs().getInt(ONBOARDING_VERSION_KEY, 0))
    }

    @Test
    fun returningUserWithExistingPreferencesSkipsOnboarding() {
        check(
            prefs().edit()
                .putBoolean(ONBOARDING_SEEN_KEY, true)
                .putInt(ONBOARDING_VERSION_KEY, ONBOARDING_VERSION)
                .commit(),
        )
        launch()
        assertManagerScreen()
        assertTrue(prefs().getBoolean(ONBOARDING_SEEN_KEY, false))
        assertEquals(ONBOARDING_VERSION, prefs().getInt(ONBOARDING_VERSION_KEY, 0))
    }

    @Test
    fun managerLockRequirementAppliesAfterOnboarding() {
        check(
            context.getSharedPreferences("phantomsu_manager_lock", android.content.Context.MODE_PRIVATE)
                .edit()
                .putBoolean("enabled", true)
                .putInt("relock_seconds", 0)
                .commit(),
        )
        launch()
        completeOnboarding()
        val lockTitle = label(R.string.mgr_lock_title)
        waitForText(lockTitle)
        compose.onNodeWithText(lockTitle).assertIsDisplayed()
        assertTrue(
            compose.onAllNodesWithText(label(R.string.mgr_host_nav_home))
                .fetchSemanticsNodes().isEmpty(),
        )
        scenario?.close()
        launch()
        waitForText(lockTitle)
        compose.onNodeWithText(lockTitle).assertIsDisplayed()
        assertTrue(
            compose.onAllNodesWithText(label(R.string.mgr_host_onboarding_title))
                .fetchSemanticsNodes().isEmpty(),
        )
        assertTrue(prefs().getBoolean(ONBOARDING_SEEN_KEY, false))
    }

    @Test
    fun missingCorruptAndIncompatiblePreferences() {
        val title = label(R.string.mgr_host_onboarding_title)
        val home = label(R.string.mgr_host_nav_home)

        // Missing preferences require the warning.
        launch()
        waitForText(title)
        compose.onNodeWithText(title).assertIsDisplayed()
        scenario?.close()

        // Wrong stored types must not crash and require the warning again.
        check(
            prefs().edit()
                .clear()
                .putString(ONBOARDING_SEEN_KEY, "yes")
                .putString(ONBOARDING_VERSION_KEY, "corrupt")
                .commit(),
        )
        launch()
        waitForText(title)
        compose.onNodeWithText(title).assertIsDisplayed()
        scenario?.close()

        // Negative/out-of-range versions are corrupt and require the warning.
        check(
            prefs().edit()
                .clear()
                .putBoolean(ONBOARDING_SEEN_KEY, false)
                .putInt(ONBOARDING_VERSION_KEY, -7)
                .commit(),
        )
        launch()
        waitForText(title)
        compose.onNodeWithText(title).assertIsDisplayed()
        scenario?.close()

        // A newer compatible acknowledgement is trusted and opens the Manager.
        check(
            prefs().edit()
                .clear()
                .putBoolean(ONBOARDING_SEEN_KEY, false)
                .putInt(ONBOARDING_VERSION_KEY, ONBOARDING_VERSION + 5)
                .commit(),
        )
        launch()
        waitForText(home)
        compose.onNodeWithText(home).assertIsDisplayed()
        assertFalse(
            compose.onAllNodesWithText(title).fetchSemanticsNodes().isNotEmpty(),
        )
        scenario?.close()
    }
}
