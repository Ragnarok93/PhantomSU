package com.ghostlock.app.ui

import android.app.KeyguardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import com.ghostlock.app.R
import com.ghostlock.app.data.ManagerLockPreferences
import org.junit.After
import org.junit.Assert.assertEquals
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
class MainActivityLauncherTest {
    @get:Rule
    val composeRule = createEmptyComposeRule()

    private val context get() = RuntimeEnvironment.getApplication()

    @Before
    fun setUp() {
        ShadowBiometricPrompt.reset()
        val keyguard = context.getSystemService(KeyguardManager::class.java)
        shadowOf(keyguard).setIsDeviceSecure(true)
        ManagerLockPreferences(context).apply {
            enabled = true
            relockSeconds = 0
        }
        context.getSharedPreferences(ONBOARDING_PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(ONBOARDING_SEEN_KEY, true)
            .putInt(ONBOARDING_VERSION_KEY, ONBOARDING_VERSION)
            .commit()
    }

    @After
    fun tearDown() {
        ShadowBiometricPrompt.reset()
    }

    private fun label(id: Int, vararg args: Any): String = context.getString(id, *args)

    private fun shortcutIntent(action: String): Intent =
        Intent(context, MainActivity::class.java).setAction(action)

    private fun closeScenario(scenario: ActivityScenario<MainActivity>, startIntent: Intent) {
        // ActivityScenario matches lifecycle events against the launch intent. Restore it
        // after onNewIntent set a different action so close can observe destruction.
        runCatching { scenario.onActivity { it.setIntent(startIntent) } }
        idleMain()
        scenario.close()
    }

    private fun idleMain() {
        ShadowLooper.idleMainLooper()
    }

    private fun waitFor(predicate: () -> Boolean, message: String) {
        val deadline = System.currentTimeMillis() + 15_000
        while (System.currentTimeMillis() < deadline) {
            idleMain()
            composeRule.waitForIdle()
            if (runCatching(predicate).getOrDefault(false)) return
            Thread.sleep(20)
        }
        throw AssertionError(message)
    }

    private fun waitForText(text: String) {
        waitFor({
            composeRule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
        }, "Missing text: $text")
    }

    private fun waitForLock() = waitForText(label(R.string.mgr_lock_title))

    private fun unlock() {
        composeRule.onNodeWithText(label(R.string.mgr_lock_unlock)).assertIsEnabled().performClick()
        composeRule.waitForIdle()
        ShadowBiometricPrompt.authenticateCurrentSessionSuccessfully()
        ShadowLooper.idleMainLooper()
        composeRule.waitForIdle()
    }

    private fun protectedMarker(page: String): String = label(
        when (page) {
            "ACTION_SUPERUSER" -> R.string.mgr_superuser_choose_app
            "ACTION_MODULES" -> R.string.mgr_modules_install_packages
            else -> R.string.mgr_host_settings_appearance
        },
    )

    private fun assertNoProtectedContent() {
        for (id in listOf(
            R.string.mgr_superuser_choose_app,
            R.string.mgr_modules_install_packages,
            R.string.mgr_host_settings_appearance,
            R.string.mgr_host_root_access,
        )) {
            composeRule.onAllNodesWithText(label(id)).assertCountEquals(0)
        }
    }

    @Test
    fun mergedManifestAndThreeStaticShortcutsTargetMainActivityWithExactPages() {
        val info = context.packageManager.getActivityInfo(
            ComponentName(context, MainActivity::class.java),
            PackageManager.GET_META_DATA,
        )
        assertTrue(info.exported)
        val metadata = info.metaData
        assertTrue(metadata != null && metadata.containsKey("android.app.shortcuts"))
        assertEquals(R.xml.shortcuts, metadata!!.getInt("android.app.shortcuts"))
        val launcher = context.packageManager.queryIntentActivities(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                .setPackage(context.packageName),
            0,
        )
        assertTrue(launcher.any { it.activityInfo.name == MainActivity::class.java.name })

        val androidNs = "http://schemas.android.com/apk/res/android"
        data class Entry(
            val id: String,
            val labelRes: Int,
            val action: String,
            val targetPackage: String,
            val targetClass: String,
        )
        val parser = context.resources.getXml(R.xml.shortcuts)
        val entries = mutableListOf<Entry>()
        var event = parser.eventType
        while (event != org.xmlpull.v1.XmlPullParser.END_DOCUMENT) {
            if (event == org.xmlpull.v1.XmlPullParser.START_TAG && parser.name == "shortcut") {
                val id = parser.getAttributeValue(androidNs, "shortcutId")
                val labelRes = parser.getAttributeResourceValue(androidNs, "shortcutShortLabel", 0)
                // The nested intent tag carries the action and component.
                var nested = parser.next()
                var action = ""
                var targetPackage = ""
                var targetClass = ""
                while (nested != org.xmlpull.v1.XmlPullParser.END_TAG || parser.name != "shortcut") {
                    if (nested == org.xmlpull.v1.XmlPullParser.START_TAG && parser.name == "intent") {
                        action = parser.getAttributeValue(androidNs, "action").orEmpty()
                        targetPackage = parser.getAttributeValue(androidNs, "targetPackage").orEmpty()
                        targetClass = parser.getAttributeValue(androidNs, "targetClass").orEmpty()
                    }
                    if (nested == org.xmlpull.v1.XmlPullParser.END_DOCUMENT) break
                    nested = parser.next()
                }
                entries += Entry(
                    id = id,
                    labelRes = labelRes,
                    action = action,
                    targetPackage = targetPackage,
                    targetClass = targetClass,
                )
                event = nested
            } else {
                event = parser.next()
            }
        }
        parser.close()
        assertEquals(
            listOf(
                Entry(
                    "superuser_shortcut",
                    R.string.mgr_host_page_superuser,
                    "ACTION_SUPERUSER",
                    "com.phantomsu.app",
                    "com.ghostlock.app.ui.MainActivity",
                ),
                Entry(
                    "modules_shortcut",
                    R.string.mgr_host_page_modules,
                    "ACTION_MODULES",
                    "com.phantomsu.app",
                    "com.ghostlock.app.ui.MainActivity",
                ),
                Entry(
                    "settings_shortcut",
                    R.string.mgr_host_page_settings,
                    "ACTION_SETTINGS",
                    "com.phantomsu.app",
                    "com.ghostlock.app.ui.MainActivity",
                ),
            ),
            entries,
        )
    }

    @Test
    fun allThreeStaticDestinationsUnlockToExactPageWithNoProtectedContentBeforeUnlock() {
        for (page in listOf("ACTION_SUPERUSER", "ACTION_MODULES", "ACTION_SETTINGS")) {
            val startIntent = shortcutIntent(page)
            val scenario = ActivityScenario.launch<MainActivity>(startIntent)
            try {
                waitForLock()
                assertNoProtectedContent()
                unlock()
                waitForText(protectedMarker(page))
                assertNoProtectedContentExcept(page)
                composeRule.onAllNodesWithText(label(R.string.mgr_review_title)).assertCountEquals(0)
                composeRule.onAllNodesWithText(label(R.string.mgr_review_title_blocked))
                    .assertCountEquals(0)
                composeRule.onAllNodesWithText(label(R.string.mgr_review_install)).assertCountEquals(0)
            } finally {
                closeScenario(scenario, startIntent)
            }
        }
    }

    private fun assertNoProtectedContentExcept(page: String) {
        for ((action, id) in listOf(
            "ACTION_SUPERUSER" to R.string.mgr_superuser_choose_app,
            "ACTION_MODULES" to R.string.mgr_modules_install_packages,
            "ACTION_SETTINGS" to R.string.mgr_host_settings_appearance,
        )) {
            if (action != page) {
                composeRule.onAllNodesWithText(label(id)).assertCountEquals(0)
            }
        }
    }

    @Test
    fun cancelledUnlockKeepsProtectedContentAbsentAndRetryUsesSameTarget() {
        val startIntent = shortcutIntent("ACTION_SUPERUSER")
        val scenario = ActivityScenario.launch<MainActivity>(startIntent)
        try {
            waitForLock()
            assertNoProtectedContent()
            composeRule.onNodeWithText(label(R.string.mgr_lock_unlock)).assertIsEnabled().performClick()
            composeRule.waitForIdle()
            ShadowBiometricPrompt.authenticateCurrentSessionWithError(5, "cancelled")
            ShadowLooper.idleMainLooper()
            composeRule.waitForIdle()
            waitForLock()
            assertNoProtectedContent()
            composeRule.onAllNodesWithText(label(R.string.mgr_review_install)).assertCountEquals(0)

            unlock()
            waitForText(label(R.string.mgr_superuser_choose_app))
            composeRule.onAllNodesWithText(label(R.string.mgr_review_title)).assertCountEquals(0)
            composeRule.onAllNodesWithText(label(R.string.mgr_review_install)).assertCountEquals(0)
        } finally {
            closeScenario(scenario, startIntent)
        }
    }

    @Test
    fun onNewIntentNavigatesOnceDuplicatesAreIdempotentAndBackReturnsHome() {
        val startIntent = shortcutIntent("ACTION_MODULES")
        val scenario = ActivityScenario.launch<MainActivity>(startIntent)
        try {
            waitForLock()
            unlock()
            waitForText(label(R.string.mgr_modules_install_packages))

            scenario.onActivity { activity ->
                activity.onNewIntent(shortcutIntent("ACTION_SETTINGS"))
            }
            waitForText(label(R.string.mgr_host_settings_appearance))
            composeRule.onAllNodesWithText(label(R.string.mgr_modules_install_packages))
                .assertCountEquals(0)
            composeRule.onAllNodesWithText(label(R.string.mgr_host_settings_appearance))
                .assertCountEquals(1)

            // Duplicate deliveries must not add screens, prompts or actions.
            scenario.onActivity { activity ->
                repeat(2) { activity.onNewIntent(shortcutIntent("ACTION_SETTINGS")) }
            }
            idleMain()
            composeRule.waitForIdle()
            composeRule.onAllNodesWithText(label(R.string.mgr_host_settings_appearance))
                .assertCountEquals(1)
            composeRule.onAllNodesWithText(label(R.string.mgr_review_title)).assertCountEquals(0)
            composeRule.onAllNodesWithText(label(R.string.mgr_review_install)).assertCountEquals(0)

            scenario.onActivity { activity ->
                activity.onBackPressedDispatcher.onBackPressed()
            }
            waitForText(label(R.string.mgr_host_root_access))
            composeRule.onAllNodesWithText(label(R.string.mgr_host_settings_appearance))
                .assertCountEquals(0)
            composeRule.onAllNodesWithText(label(R.string.mgr_review_title)).assertCountEquals(0)
        } finally {
            closeScenario(scenario, startIntent)
        }
    }

    @Test
    fun rotationWhileLockedKeepsTargetAndRecreationRelocksWithoutRepeatDelivery() {
        RuntimeEnvironment.setQualifiers("port")
        val startIntent = shortcutIntent("ACTION_SETTINGS")
        val scenario = ActivityScenario.launch<MainActivity>(startIntent)
        try {
            waitForLock()
            RuntimeEnvironment.setQualifiers("+land")
            composeRule.waitForIdle()
            waitForLock()
            assertNoProtectedContent()
            unlock()
            waitForText(label(R.string.mgr_host_settings_appearance))
            assertNoProtectedContentExcept("ACTION_SETTINGS")

            scenario.recreate()
            waitForLock()
            assertNoProtectedContent()
            unlock()
            waitForText(label(R.string.mgr_host_settings_appearance))
            composeRule.onAllNodesWithText(label(R.string.mgr_host_settings_appearance))
                .assertCountEquals(1)
            composeRule.onAllNodesWithText(label(R.string.mgr_review_title)).assertCountEquals(0)
            composeRule.onAllNodesWithText(label(R.string.mgr_review_install)).assertCountEquals(0)
        } finally {
            RuntimeEnvironment.setQualifiers("port")
            closeScenario(scenario, startIntent)
        }
    }
}
