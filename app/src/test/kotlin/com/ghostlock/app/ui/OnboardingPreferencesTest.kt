package com.ghostlock.app.ui

import android.app.Application
import android.content.Context
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Missing, corrupt and future-version onboarding preference handling. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class OnboardingPreferencesTest {
    private val context: Application get() = RuntimeEnvironment.getApplication()
    private val prefs get() = context.getSharedPreferences(ONBOARDING_PREFS, Context.MODE_PRIVATE)

    @Test
    fun missingPreferencesRequireOnboarding() {
        assertTrue(prefs.edit().clear().commit())
        assertTrue(shouldShowOnboarding(prefs))
    }

    @Test
    fun wrongStoredTypesAreTreatedAsCorruptAndRequireOnboarding() {
        assertTrue(
            prefs.edit()
                .clear()
                .putString(ONBOARDING_SEEN_KEY, "true")
                .putString(ONBOARDING_VERSION_KEY, "one")
                .commit(),
        )
        assertEquals(false to 0, readOnboardingPreferenceState(prefs))
        assertTrue(shouldShowOnboarding(prefs))
    }

    @Test
    fun negativeStoredVersionIsCorruptAndRequiresOnboarding() {
        assertTrue(
            prefs.edit()
                .clear()
                .putBoolean(ONBOARDING_SEEN_KEY, false)
                .putInt(ONBOARDING_VERSION_KEY, -1)
                .commit(),
        )
        assertTrue(shouldShowOnboarding(prefs))
        assertTrue(prefs.edit().clear().putBoolean(ONBOARDING_SEEN_KEY, true).commit())
        assertFalse(shouldShowOnboarding(prefs))
    }

    @Test
    fun futureAcknowledgementSkipsOnboardingAndNewerVersionCanReopenIt() {
        assertTrue(
            prefs.edit()
                .clear()
                .putBoolean(ONBOARDING_SEEN_KEY, false)
                .putInt(ONBOARDING_VERSION_KEY, ONBOARDING_VERSION + 1)
                .commit(),
        )
        assertFalse(shouldShowOnboarding(prefs))
        assertTrue(shouldShowOnboarding(prefs, requiredVersion = ONBOARDING_VERSION + 2))
    }

    @Test
    fun completedAcknowledgementPersistsTheExpectedVersion() {
        assertTrue(
            prefs.edit()
                .clear()
                .putBoolean(ONBOARDING_SEEN_KEY, true)
                .putInt(ONBOARDING_VERSION_KEY, ONBOARDING_VERSION)
                .commit(),
        )
        assertFalse(shouldShowOnboarding(prefs))
        assertEquals(true to ONBOARDING_VERSION, readOnboardingPreferenceState(prefs))
    }
}
