package com.srm.manager.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FeatureAvailabilityTest {
    @Test
    fun classifiesSupportedAndUnsupportedCapabilitiesExplicitly() {
        val supported = FeatureAvailability.entries.filter { it.supported }.map { it.key }
        assertEquals(
            listOf("root_grant", "module_management", "module_service_reload", "webui_download", "root_profiles"),
            supported,
        )
        val unsupported = FeatureAvailability.entries.filterNot { it.supported }.map { it.key }
        assertEquals(
            listOf(
                "kernel_profiles",
                "live_selinux_policy",
                "kernel_features",
                "secondary_users",
                "userspace_reboot",
            ),
            unsupported,
        )
    }

    @Test
    fun archiveLinesReportCapabilitiesAndReloadState() {
        val lines = featureAvailabilityArchiveLines()
        assertEquals(FeatureAvailability.entries.size, lines.size)
        assertTrue(lines.contains("root_grant=supported"))
        assertTrue(lines.contains("module_service_reload=supported"))
        assertTrue(lines.contains("webui_download=supported"))
        assertTrue(lines.contains("root_profiles=supported"))
        assertTrue(lines.contains("kernel_profiles=unsupported"))
        assertTrue(lines.contains("live_selinux_policy=unsupported"))
        assertTrue(lines.contains("kernel_features=unsupported"))
        assertTrue(lines.contains("secondary_users=unsupported"))
        assertTrue(lines.contains("userspace_reboot=unsupported"))
        assertFalse(lines.any { it.contains("soft_restart", ignoreCase = true) })

        val running = featureAvailabilityArchiveLines("RUNNING")
        assertTrue(running.contains("module_service_reload=supported state=running"))
        assertTrue(featureAvailabilityArchiveLines(" ").contains("module_service_reload=supported"))
    }
}
