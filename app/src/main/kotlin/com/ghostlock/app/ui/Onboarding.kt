package com.ghostlock.app.ui

/** The legacy seen flag acknowledges version one. Increase this when the warning changes materially. */
internal const val ONBOARDING_VERSION = 1
internal const val ONBOARDING_PREFS = "phantomsu_onboarding"
internal const val ONBOARDING_SEEN_KEY = "seen"
internal const val ONBOARDING_VERSION_KEY = "ack_version"

internal fun onboardingAcknowledgedVersion(seen: Boolean, storedVersion: Int): Int =
    maxOf(storedVersion, if (seen) 1 else 0)

internal fun shouldShowOnboarding(
    seen: Boolean,
    storedVersion: Int,
    requiredVersion: Int = ONBOARDING_VERSION,
): Boolean = onboardingAcknowledgedVersion(seen, storedVersion) < requiredVersion
