package com.ghostlock.app.domain

import com.ghostlock.app.domain.model.RunBlocker
import com.ghostlock.app.domain.model.RunReadiness
import com.ghostlock.app.domain.model.ShizukuAvailability
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * P0-onboarding host regression tests: the run path must name one distinct,
 * actionable cause per failure, and must not start anything while blocked.
 */
class RunReadinessTest {
    @Test
    fun `availability reports the first thing to fix`() {
        assertEquals(
            ShizukuAvailability.NOT_INSTALLED,
            RunReadiness.shizukuAvailability(
                installed = false,
                serverUp = false,
                permissionGranted = false,
            ),
        )
        assertEquals(
            "an installed app whose service is down is not 'not installed'",
            ShizukuAvailability.NOT_RUNNING,
            RunReadiness.shizukuAvailability(
                installed = true,
                serverUp = false,
                permissionGranted = false,
            ),
        )
        assertEquals(
            ShizukuAvailability.PERMISSION_REQUIRED,
            RunReadiness.shizukuAvailability(
                installed = true,
                serverUp = true,
                permissionGranted = false,
            ),
        )
        assertEquals(
            ShizukuAvailability.READY,
            RunReadiness.shizukuAvailability(
                installed = true,
                serverUp = true,
                permissionGranted = true,
            ),
        )
    }

    @Test
    fun `each shizuku cause maps to its own blocker`() {
        val blockers = ShizukuAvailability.entries
            .filter { it != ShizukuAvailability.READY }
            .map { availability ->
                RunReadiness.block(
                    kernelSupported = true,
                    hasProfile = true,
                    profileValid = true,
                    shizukuRequired = true,
                    availability = availability,
                )
            }
        assertEquals(
            "distinct causes must not collapse into one message",
            blockers.size,
            blockers.toSet().size,
        )
        assertTrue(blockers.all(RunReadiness::isShizukuBlocker))
    }

    @Test
    fun `ready access and valid parameters block nothing`() {
        assertEquals(
            RunBlocker.NONE,
            RunReadiness.block(
                kernelSupported = true,
                hasProfile = true,
                profileValid = true,
                shizukuRequired = true,
                availability = ShizukuAvailability.READY,
            ),
        )
        assertEquals(
            "without Shizuku the server state is irrelevant",
            RunBlocker.NONE,
            RunReadiness.block(
                kernelSupported = true,
                hasProfile = true,
                profileValid = true,
                shizukuRequired = false,
                availability = ShizukuAvailability.NOT_RUNNING,
            ),
        )
    }

    @Test
    fun `parameter problems win over shizuku problems`() {
        val down = ShizukuAvailability.NOT_INSTALLED
        assertEquals(
            RunBlocker.KERNEL_UNSUPPORTED,
            RunReadiness.block(false, true, true, true, down),
        )
        assertEquals(
            RunBlocker.NO_PROFILE,
            RunReadiness.block(true, false, true, true, down),
        )
        assertEquals(
            RunBlocker.PROFILE_INVALID,
            RunReadiness.block(true, true, false, true, down),
        )
        assertFalse(RunReadiness.isShizukuBlocker(RunBlocker.NO_PROFILE))
    }
}
