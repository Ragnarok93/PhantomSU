package com.ghostlock.app.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OnboardingTest {
    @Test fun freshInstallShowsOnboarding() {
        assertTrue(shouldShowOnboarding(seen = false, storedVersion = 0, requiredVersion = 1))
    }

    @Test fun upgradeFromVersionWithoutAcknowledgementShowsOnboarding() {
        // Base 4c8d435 had no onboarding preference at all; build 37 added it.
        assertTrue(shouldShowOnboarding(seen = false, storedVersion = 0, requiredVersion = 1))
    }

    @Test fun completedOnboardingDoesNotPromptAgain() {
        assertFalse(shouldShowOnboarding(seen = false, storedVersion = 1, requiredVersion = 1))
        assertFalse(shouldShowOnboarding(seen = true, storedVersion = 0, requiredVersion = 1))
    }

    @Test fun legacySeenKeyIsHonouredAsVersionOne() {
        assertFalse(shouldShowOnboarding(seen = true, storedVersion = 0, requiredVersion = 1))
    }

    @Test fun materiallyRevisedWarningsRequireNewAcknowledgement() {
        assertTrue(shouldShowOnboarding(seen = true, storedVersion = 1, requiredVersion = 2))
        assertFalse(shouldShowOnboarding(seen = false, storedVersion = 2, requiredVersion = 2))
    }
}
