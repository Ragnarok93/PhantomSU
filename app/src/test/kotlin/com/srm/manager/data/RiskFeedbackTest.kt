package com.srm.manager.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RiskFeedbackTest {
    @Test
    fun parsesProtectionStatusAndNeverDefaultsToEnabledWhenUnknown() {
        assertEquals(RiskProtectionState.ENABLED, parseRiskProtectionStatus("Enabled\n"))
        assertEquals(RiskProtectionState.DISABLED, parseRiskProtectionStatus("Disabled\r\n"))
        assertEquals(RiskProtectionState.UNKNOWN, parseRiskProtectionStatus(""))
        assertEquals(RiskProtectionState.UNKNOWN, parseRiskProtectionStatus("Error: permission denied"))
        assertEquals(RiskProtectionState.UNKNOWN, parseRiskProtectionStatus("enabled"))
    }

    @Test
    fun classifiesBlockedExpiredFailedAndCompleteOutcomes() {
        val blocked = "Installation Blocked\n│ Reason: blocks suspicious binaries\n"
        assertEquals(InstallRiskOutcome.BLOCKED, classifyInstallRiskOutcome(1, "", blocked))
        assertEquals(
            InstallRiskOutcome.BLOCKED,
            classifyInstallRiskOutcome(0, blocked, ""),
        )
        val expired = "Installation Paused\nInstallation Stopped\n" +
            "Permission confirmation timed out\n"
        assertEquals(InstallRiskOutcome.EXPIRED, classifyInstallRiskOutcome(1, "", expired))
        assertEquals(
            "Expiry must not become approval even with a zero exit code",
            InstallRiskOutcome.EXPIRED,
            classifyInstallRiskOutcome(0, expired, ""),
        )
        assertEquals(
            InstallRiskOutcome.FAILED,
            classifyInstallRiskOutcome(1, "Risk scan failed: cannot scan zip", ""),
        )
        assertEquals(
            InstallRiskOutcome.COMPLETE_CONFIRMED,
            classifyInstallRiskOutcome(0, "✅ Installation allowed after user confirmation.", ""),
        )
        assertEquals(InstallRiskOutcome.COMPLETE, classifyInstallRiskOutcome(0, "installed", ""))
        assertEquals(InstallRiskOutcome.FAILED, classifyInstallRiskOutcome(1, "other failure", ""))
    }

    @Test
    fun installSuccessRequiresZeroExitAndNoScannerFailureMarker() {
        assertTrue(installResultSucceeded(CommandResult(0, "installed", "")))
        assertTrue(installResultSucceeded(CommandResult(0, "✅ Installation allowed after user confirmation.", "")))
        for (output in listOf(
            "Installation Blocked",
            "Installation Stopped",
            "Permission confirmation timed out",
            "Risk scan failed",
        )) {
            assertFalse(
                "$output must not be reported as installed with exit 0",
                installResultSucceeded(CommandResult(0, output, "")),
            )
            assertFalse(installResultSucceeded(CommandResult(0, "", output)))
        }
        assertFalse(installResultSucceeded(CommandResult(1, "installed", "")))
    }

    @Test
    fun extractsScannerReasonAndBlockedItemOffersNoConfirmation() {
        val detail = "Installation Blocked\n│ Severity: High\n│ Reason: matches borrow rules\n└───"
        assertEquals("matches borrow rules", extractRiskReason(detail))
        assertNull(extractRiskReason("plain failure"))
        assertEquals(InstallRiskOutcome.BLOCKED, classifyInstallRiskOutcome(1, detail, ""))
    }

    @Test
    fun singleUpdateHandoffConsumesOnlyOnceAcrossRepeatedTaps() {
        val handoff = SingleUpdateHandoff()
        assertTrue(handoff.consume())
        assertFalse(handoff.consume())
        assertFalse(handoff.consume())
    }
}
