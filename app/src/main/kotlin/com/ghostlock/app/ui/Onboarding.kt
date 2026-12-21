package com.ghostlock.app.ui

/**
 * First-run warning acknowledgment. The "seen" boolean is the legacy key from
 * build 37; build 4c8d435 and older had no onboarding at all. A materially
 * revised warning raises ONBOARDING_VERSION, which asks for a new acknowledgment
 * while keeping older completed acknowledgments valid for their version.
 */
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
