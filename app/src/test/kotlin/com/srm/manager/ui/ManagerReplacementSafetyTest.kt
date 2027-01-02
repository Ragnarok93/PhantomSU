package com.srm.manager.ui

import com.srm.manager.ManagerController
import com.srm.manager.PackageInstallFailure
import com.srm.manager.UiMessage
import com.srm.manager.data.CommandResult
import com.srm.manager.data.ManagerRepository
import com.srm.manager.data.ModuleInfo
import com.srm.manager.data.ModuleReplacementGuard
import com.srm.manager.data.OperationJournalRead
import com.srm.manager.data.RecoveryDiagnostic
import com.srm.manager.data.ReplacementJournalStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Manager-layer regression coverage for B4 replacement safeguards and recovery reporting. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class ManagerReplacementSafetyTest {
    private fun waitFor(predicate: () -> Boolean, message: String) {
        val deadline = System.currentTimeMillis() + 15_000
        while (System.currentTimeMillis() < deadline) {
            testIdleMain()
            if (runCatching(predicate).getOrDefault(false)) return
            Thread.sleep(20)
        }
        throw AssertionError(message)
    }

    private fun controller(
        gateway: FakeManagerGateway,
        guard: ModuleReplacementGuard,
    ): ManagerController = ManagerController(ManagerRepository(gateway), guard).also {
        it.refresh()
        testIdleMain()
    }

    @Test
    fun installedModuleReplacementIsBlockedBeforeBackendAndReportsSafety() {
        var raw: String? = null
        val store = ReplacementJournalStore(
            readRaw = { raw },
            writeRaw = { raw = it },
            clearRaw = { raw = null },
        )
        val gateway = FakeManagerGateway()
        val controller = controller(gateway, ModuleReplacementGuard(store))
        try {
            controller.installModule { moduleZip(id = "probe", version = "2.0.0").inputStream() }
            waitFor({
                controller.state.value.message is UiMessage.InstallSummary && !controller.state.value.busy
            }, "install summary never arrived")
            val summary = controller.state.value.message as UiMessage.InstallSummary
            assertEquals(1, summary.failed)
            assertFalse(summary.results.single().installed)
            val failure = summary.results.single().failure as PackageInstallFailure.Safety
            assertEquals(RecoveryDiagnostic.PRESERVATION_UNKNOWN, failure.diagnostic)
            assertEquals(0, gateway.installCalls)
            assertEquals(OperationJournalRead.Absent, store.read())
            assertEquals(null, raw)
        } finally {
            controller.dispose()
        }
    }

    @Test
    fun freshInstallIsReportedSuccessOnlyAfterInventoryIndependentlyVerifiesIt() {
        val store = ReplacementJournalStore.inMemory()
        val gateway = FakeManagerGateway().apply {
            afterInstallModule = ModuleInfo("fresh", "enabled", "2.0.0")
        }
        val controller = controller(gateway, ModuleReplacementGuard(store))
        try {
            controller.installModule { moduleZip(id = "fresh", version = "2.0.0", versionCode = "2").inputStream() }
            waitFor({
                controller.state.value.message is UiMessage.InstallSummary && !controller.state.value.busy
            }, "install summary never arrived")
            val summary = controller.state.value.message as UiMessage.InstallSummary
            assertEquals(0, summary.failed)
            assertTrue(summary.results.single().installed)
            assertEquals(1, gateway.installCalls)
            assertEquals(OperationJournalRead.Absent, store.read())
        } finally {
            controller.dispose()
        }
    }

    @Test
    fun unverifiedInstallKeepsRecordThenRefreshIndependentlyVerifiesRecovery() {
        val store = ReplacementJournalStore.inMemory()
        val gateway = FakeManagerGateway() // inventory still reports the old probe module
        val controller = controller(gateway, ModuleReplacementGuard(store))
        try {
            controller.installModule { moduleZip(id = "fresh", version = "2.0.0", versionCode = "2").inputStream() }
            waitFor({
                controller.state.value.message is UiMessage.InstallSummary && !controller.state.value.busy
            }, "install summary never arrived")
            val summary = controller.state.value.message as UiMessage.InstallSummary
            assertEquals(1, summary.failed)
            val failure = summary.results.single().failure as PackageInstallFailure.Safety
            assertEquals(RecoveryDiagnostic.RECOVERY_INCOMPLETE, failure.diagnostic)
            assertEquals(1, gateway.installCalls)
            assertTrue(store.read() is OperationJournalRead.Present)

            // Another install is blocked while the unresolved record remains.
            controller.installModule { moduleZip(id = "second", version = "1.0.0", versionCode = "1").inputStream() }
            waitFor({
                controller.state.value.message is UiMessage.InstallSummary && !controller.state.value.busy
            }, "second install summary never arrived")
            val blocked = controller.state.value.message as UiMessage.InstallSummary
            assertEquals(1, blocked.failed)
            assertEquals(
                RecoveryDiagnostic.RECOVERY_INCOMPLETE,
                (blocked.results.single().failure as PackageInstallFailure.Safety).diagnostic,
            )
            assertEquals(1, gateway.installCalls)

            // An independent inventory read confirms the target and clears the record.
            gateway.reportInstalledModule(ModuleInfo("fresh", "enabled", "2.0.0"))
            controller.refresh()
            waitFor({
                val message = controller.state.value.message
                message is UiMessage.Safety && !controller.state.value.busy
            }, "verified recovery notice never arrived")
            val notice = controller.state.value.message as UiMessage.Safety
            assertEquals(RecoveryDiagnostic.RECOVERY_VERIFIED, notice.diagnostic)
            assertEquals(OperationJournalRead.Absent, store.read())
        } finally {
            controller.dispose()
        }
    }

    @Test
    fun backendFailureKeepsUnresolvedRecordAcrossManagerRestart() {
        val store = ReplacementJournalStore.inMemory()
        val gateway = FakeManagerGateway().apply {
            installResult = CommandResult(1, "", "simulated installer failure")
        }
        val first = controller(gateway, ModuleReplacementGuard(store))
        try {
            first.installModule { moduleZip(id = "fresh", version = "2.0.0", versionCode = "2").inputStream() }
            waitFor({
                first.state.value.message is UiMessage.InstallSummary && !first.state.value.busy
            }, "install summary never arrived")
            val summary = first.state.value.message as UiMessage.InstallSummary
            assertEquals(1, summary.failed)
            assertEquals(
                "simulated installer failure",
                (summary.results.single().failure as PackageInstallFailure.Backend).detail,
            )
            assertTrue(store.read() is OperationJournalRead.Present)
        } finally {
            first.dispose()
        }

        // A recreated Manager sees the durable record and never treats it as success.
        val second = controller(gateway, ModuleReplacementGuard(store))
        try {
            waitFor({ second.state.value.message is UiMessage.Safety }, "pending recovery notice never arrived")
            assertEquals(
                RecoveryDiagnostic.RECOVERY_INCOMPLETE,
                (second.state.value.message as UiMessage.Safety).diagnostic,
            )
            second.installModule { moduleZip(id = "other", version = "1.0.0", versionCode = "1").inputStream() }
            waitFor({
                second.state.value.message is UiMessage.InstallSummary && !second.state.value.busy
            }, "restarted install summary never arrived")
            val blocked = second.state.value.message as UiMessage.InstallSummary
            assertEquals(1, blocked.failed)
            assertEquals(
                RecoveryDiagnostic.RECOVERY_INCOMPLETE,
                (blocked.results.single().failure as PackageInstallFailure.Safety).diagnostic,
            )
            assertEquals(1, gateway.installCalls)
            assertTrue(store.read() is OperationJournalRead.Present)
        } finally {
            second.dispose()
        }
    }

    @Test
    fun malformedStoredRecordIsReportedAsIncompleteAndBlocksInstalls() {
        val store = ReplacementJournalStore(
            readRaw = { "{corrupt-operation-record" },
            writeRaw = { error("must not overwrite a corrupt record") },
            clearRaw = { error("must not clear a corrupt record") },
        )
        val gateway = FakeManagerGateway()
        val controller = controller(gateway, ModuleReplacementGuard(store))
        try {
            waitFor({ controller.state.value.message is UiMessage.Safety }, "malformed recovery notice never arrived")
            assertEquals(
                RecoveryDiagnostic.RECOVERY_INCOMPLETE,
                (controller.state.value.message as UiMessage.Safety).diagnostic,
            )
            controller.installModule { moduleZip(id = "fresh", version = "1.0.0", versionCode = "1").inputStream() }
            waitFor({
                controller.state.value.message is UiMessage.InstallSummary && !controller.state.value.busy
            }, "blocked install summary never arrived")
            val summary = controller.state.value.message as UiMessage.InstallSummary
            assertEquals(1, summary.failed)
            assertEquals(
                RecoveryDiagnostic.RECOVERY_INCOMPLETE,
                (summary.results.single().failure as PackageInstallFailure.Safety).diagnostic,
            )
            assertEquals(0, gateway.installCalls)
        } finally {
            controller.dispose()
        }
    }
}
