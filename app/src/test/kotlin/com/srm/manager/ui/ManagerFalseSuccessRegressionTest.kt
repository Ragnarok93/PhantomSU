package com.srm.manager.ui

import com.srm.manager.ManagerController
import com.srm.manager.PackageInstallFailure
import com.srm.manager.UiMessage
import com.srm.manager.data.CommandResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Manager-layer regression coverage for scanner failures that arrive with exit code 0. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class ManagerFalseSuccessRegressionTest {
    private fun waitFor(predicate: () -> Boolean, message: String) {
        val deadline = System.currentTimeMillis() + 15_000
        while (System.currentTimeMillis() < deadline) {
            testIdleMain()
            if (runCatching(predicate).getOrDefault(false)) return
            Thread.sleep(20)
        }
        throw AssertionError(message)
    }

    @Test
    fun moduleInstallWithZeroExitAndScannerFailureMarkerIsNotReportedInstalled() {
        val gateway = FakeManagerGateway().apply {
            installResult = CommandResult(
                0,
                "Installation Blocked\n│ Reason: blocks suspicious binaries\n",
                "",
            )
        }
        val controller = refreshedController(gateway)
        try {
            controller.installModule { moduleZip(id = "fresh-blocked").inputStream() }
            waitFor({
                controller.state.value.message is UiMessage.InstallSummary && !controller.state.value.busy
            }, "install summary never arrived")
            val summary = controller.state.value.message as UiMessage.InstallSummary
            assertEquals(1, summary.failed)
            assertFalse(summary.results.single().installed)
            val failure = summary.results.single().failure as PackageInstallFailure.Backend
            assertTrue(failure.detail.contains("Installation Blocked"))
        } finally {
            controller.dispose()
        }
    }

    @Test
    fun repositoryInstallWithZeroExitAndExpiredMarkerIsNotReportedInstalled() {
        val gateway = FakeManagerGateway().apply {
            installResult = CommandResult(0, "Permission confirmation timed out\n", "")
        }
        val controller = refreshedController(gateway)
        var callback: Pair<Boolean, UiMessage>? = null
        try {
            controller.installRepositoryModule(
                openStream = { moduleZip(id = "fresh-expired").inputStream() },
                cleanup = {},
                label = "fixture",
            ) { ok, message -> callback = ok to message }
            waitFor({ callback != null }, "repository install callback never arrived")
            val (ok, message) = callback!!
            assertFalse(ok)
            val result = (message as UiMessage.RepositoryInstall).result
            assertFalse(result.ok)
            val failure = result.failure as PackageInstallFailure.Backend
            assertTrue(failure.detail.contains("Permission confirmation timed out"))
        } finally {
            controller.dispose()
        }
    }
}
