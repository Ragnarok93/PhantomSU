package com.ghostlock.app.domain.model

/**
 * The one reason Run cannot start, or [NONE] when it can.
 *
 * P0-onboarding: the run path used to answer "not ready" with a single generic
 * message. Each blocker below is shown with its own text and its own fix, which
 * is what the device harness distinguishes (Shizuku not visible, permission,
 * no run control) plus the parameter problems the app already detected.
 */
enum class RunBlocker {
    NONE,
    KERNEL_UNSUPPORTED,
    NO_PROFILE,
    PROFILE_INVALID,
    SHIZUKU_NOT_INSTALLED,
    SHIZUKU_NOT_RUNNING,
    SHIZUKU_PERMISSION_REQUIRED,
}

/**
 * Why the Shizuku server cannot be used, in the order the user has to fix it.
 * [NOT_INSTALLED] and [NOT_RUNNING] are separate causes because the fix differs:
 * install the app versus start its service.
 */
enum class ShizukuAvailability { NOT_INSTALLED, NOT_RUNNING, PERMISSION_REQUIRED, READY }

object RunReadiness {
    /** Pure: the caller supplies what it observed, so this is host-testable. */
    fun shizukuAvailability(
        installed: Boolean,
        serverUp: Boolean,
        permissionGranted: Boolean,
    ): ShizukuAvailability = when {
        !installed -> ShizukuAvailability.NOT_INSTALLED
        !serverUp -> ShizukuAvailability.NOT_RUNNING
        !permissionGranted -> ShizukuAvailability.PERMISSION_REQUIRED
        else -> ShizukuAvailability.READY
    }

    /**
     * Validates access up front, before any payload is started, and names the
     * first thing the user has to fix. Parameter problems win over Shizuku ones:
     * fixing Shizuku cannot help a kernel with no profile.
     */
    fun block(
        kernelSupported: Boolean,
        hasProfile: Boolean,
        profileValid: Boolean,
        shizukuRequired: Boolean,
        availability: ShizukuAvailability,
    ): RunBlocker = when {
        !kernelSupported -> RunBlocker.KERNEL_UNSUPPORTED
        !hasProfile -> RunBlocker.NO_PROFILE
        !profileValid -> RunBlocker.PROFILE_INVALID
        !shizukuRequired -> RunBlocker.NONE
        availability == ShizukuAvailability.NOT_INSTALLED -> RunBlocker.SHIZUKU_NOT_INSTALLED
        availability == ShizukuAvailability.NOT_RUNNING -> RunBlocker.SHIZUKU_NOT_RUNNING
        availability == ShizukuAvailability.PERMISSION_REQUIRED -> RunBlocker.SHIZUKU_PERMISSION_REQUIRED
        else -> RunBlocker.NONE
    }

    fun isShizukuBlocker(blocker: RunBlocker): Boolean = when (blocker) {
        RunBlocker.SHIZUKU_NOT_INSTALLED,
        RunBlocker.SHIZUKU_NOT_RUNNING,
        RunBlocker.SHIZUKU_PERMISSION_REQUIRED,
            -> true

        else -> false
    }
}
