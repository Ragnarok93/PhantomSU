package com.srm.manager.data

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Isolated Manager replacement-guard tests over synthetic storage and results. */
class ReplacementSafetyTest {
    private class SyntheticStorage {
        var raw: String? = null
        var failRead = false
        var failWrite = false
        var failClear = false
        var interruptNextWrite = false
        val store = ReplacementJournalStore(
            readRaw = {
                if (failRead) throw IOException("storage unavailable")
                raw
            },
            writeRaw = { value ->
                if (failWrite) throw IOException("storage unavailable")
                check(raw == null) { "record already exists" }
                if (interruptNextWrite) {
                    interruptNextWrite = false
                    raw = value.take(value.length / 2)
                    throw IOException("interrupted write")
                }
                raw = value
            },
            clearRaw = {
                if (failClear) throw IOException("storage unavailable")
                raw = null
            },
        )
    }

    private fun guard(storage: SyntheticStorage, id: String = "op-1") =
        ModuleReplacementGuard(storage.store, now = { "2027-01-01T00:00:00Z" }, newId = { id })

    private fun tempFileStore(file: File): ReplacementJournalStore = ReplacementJournalStore(
        readRaw = { if (file.exists()) file.readText() else null },
        writeRaw = { raw ->
            val tmp = File(file.parentFile, file.name + ".tmp")
            try {
                FileOutputStream(tmp).use { output ->
                    output.write(raw.toByteArray(Charsets.UTF_8))
                    output.flush()
                    output.fd.sync()
                }
                check(!file.exists() && tmp.renameTo(file)) { "record already exists" }
            } finally {
                if (tmp.exists()) tmp.delete()
            }
        },
        clearRaw = { check(!file.exists() || file.delete()) },
    )

    private fun freshDecision(storage: SyntheticStorage, targetId: String = "fresh-module") =
        guard(storage).beginInstall(
            targetModuleId = targetId,
            expectedVersion = "2.0.0",
            expectedVersionCode = 2,
            installed = listOf(ModuleInfo("installed", "enabled", "1.0.0")),
            inventoryUnavailable = false,
        )

    @Test
    fun installedModuleReplacementIsBlockedBeforeAnyStorageWrite() {
        var writes = 0
        val store = ReplacementJournalStore(
            readRaw = { null },
            writeRaw = { writes++ },
            clearRaw = {},
        )
        val decision = ModuleReplacementGuard(store).beginInstall(
            targetModuleId = "probe",
            expectedVersion = "2.0.0",
            expectedVersionCode = 2,
            installed = listOf(ModuleInfo("probe", "enabled", "1.0.0")),
            inventoryUnavailable = false,
        )
        val blocked = decision as InstallGateDecision.Blocked
        assertEquals(RecoveryDiagnostic.PRESERVATION_UNKNOWN, blocked.diagnostic)
        assertTrue(blocked.detail.contains("Replacement of installed module"))
        assertEquals(0, writes)
        assertEquals(OperationJournalRead.Absent, store.read())
    }

    @Test
    fun caseInsensitiveInstalledIdAndMalformedInventoryAreBlocked() {
        val storage = SyntheticStorage()
        val upper = guard(storage).beginInstall(
            targetModuleId = "PROBE",
            expectedVersion = "2.0.0",
            expectedVersionCode = 2,
            installed = listOf(ModuleInfo("probe", "enabled", "1.0.0")),
            inventoryUnavailable = false,
        ) as InstallGateDecision.Blocked
        assertEquals(RecoveryDiagnostic.PRESERVATION_UNKNOWN, upper.diagnostic)

        val incomplete = guard(storage).beginInstall(
            targetModuleId = "fresh",
            expectedVersion = "1.0",
            expectedVersionCode = 1,
            installed = listOf(ModuleInfo("", "enabled", "1.0")),
            inventoryUnavailable = false,
        ) as InstallGateDecision.Blocked
        assertEquals(RecoveryDiagnostic.PRESERVATION_UNKNOWN, incomplete.diagnostic)

        val unavailable = guard(storage).beginInstall(
            targetModuleId = "fresh",
            expectedVersion = "1.0",
            expectedVersionCode = 1,
            installed = listOf(ModuleInfo("probe", "enabled", "1.0")),
            inventoryUnavailable = true,
        ) as InstallGateDecision.Blocked
        assertEquals(RecoveryDiagnostic.PRESERVATION_UNKNOWN, unavailable.diagnostic)

        val missingInventory = guard(storage).beginInstall(
            targetModuleId = "fresh",
            expectedVersion = "1.0",
            expectedVersionCode = 1,
            installed = null,
            inventoryUnavailable = false,
        ) as InstallGateDecision.Blocked
        assertEquals(RecoveryDiagnostic.PRESERVATION_UNKNOWN, missingInventory.diagnostic)
    }

    @Test
    fun missingOrInvalidPackageIdentityReportsOperationFailed() {
        val storage = SyntheticStorage()
        for ((id, version) in listOf(null to "1.0", "" to "1.0", "../bad" to "1.0", "fresh" to null, "fresh" to "")) {
            val blocked = guard(storage).beginInstall(
                targetModuleId = id,
                expectedVersion = version,
                expectedVersionCode = 1,
                installed = emptyList(),
                inventoryUnavailable = false,
            ) as InstallGateDecision.Blocked
            assertEquals(RecoveryDiagnostic.OPERATION_FAILED, blocked.diagnostic)
        }
        assertEquals(OperationJournalRead.Absent, storage.store.read())
    }

    @Test
    fun unavailableStorageBlocksBeforeMutationAndPreservesUnreadableBytes() {
        val storage = SyntheticStorage().apply { failRead = true }
        val decision = freshDecision(storage) as InstallGateDecision.Blocked
        assertEquals(RecoveryDiagnostic.PRESERVATION_UNKNOWN, decision.diagnostic)
        assertTrue(storage.store.read() is OperationJournalRead.Unavailable)

        storage.failRead = false
        storage.failWrite = true
        val writeBlocked = freshDecision(storage) as InstallGateDecision.Blocked
        assertEquals(RecoveryDiagnostic.PRESERVATION_UNKNOWN, writeBlocked.diagnostic)
        assertNull(storage.raw)

        // A corrupt record is preserved and blocks until independently resolved.
        storage.failWrite = false
        storage.raw = "{truncated-record"
        val malformed = freshDecision(storage) as InstallGateDecision.Blocked
        assertEquals(RecoveryDiagnostic.RECOVERY_INCOMPLETE, malformed.diagnostic)
        assertEquals("{truncated-record", storage.raw)
        assertFalse(storage.store.clear("anything"))
        assertEquals("{truncated-record", storage.raw)
        assertTrue(storage.store.read() is OperationJournalRead.Malformed)
    }

    @Test
    fun interruptedWriteLeavesPreservedRecordThatBlocksAcrossInstances() {
        val storage = SyntheticStorage().apply { interruptNextWrite = true }
        val interrupted = freshDecision(storage) as InstallGateDecision.Blocked
        assertEquals(RecoveryDiagnostic.PRESERVATION_UNKNOWN, interrupted.diagnostic)
        val partial = storage.raw
        assertNotNull(partial)
        assertTrue(partial!!.startsWith("{"))

        // A new guard instance (process restart) sees the preserved partial record.
        val afterRestart = guard(storage, id = "op-2").beginInstall(
            targetModuleId = "another-fresh",
            expectedVersion = "1.0",
            expectedVersionCode = 1,
            installed = emptyList(),
            inventoryUnavailable = false,
        ) as InstallGateDecision.Blocked
        assertEquals(RecoveryDiagnostic.RECOVERY_INCOMPLETE, afterRestart.diagnostic)
        assertEquals(partial, storage.raw)
        assertEquals(
            RecoveryDiagnostic.RECOVERY_INCOMPLETE,
            guard(storage).reconcile(emptyList(), inventoryUnavailable = false),
        )
        assertEquals(partial, storage.raw)
    }

    @Test
    fun freshInstallRequiresIndependentInventoryVerificationBeforeSuccess() {
        val storage = SyntheticStorage()
        val decision = freshDecision(storage) as InstallGateDecision.Allowed
        val operation = decision.operation
        assertTrue(storage.store.read() is OperationJournalRead.Present)

        // No refreshed module data yet: ambiguous, never success.
        assertEquals(
            RecoveryDiagnostic.RECOVERY_INCOMPLETE,
            guard(storage).verifyOperation(operation.operationId, emptyList(), inventoryUnavailable = false),
        )
        assertEquals(
            RecoveryDiagnostic.RECOVERY_INCOMPLETE,
            guard(storage).verifyOperation(operation.operationId, null, inventoryUnavailable = true),
        )
        // Installed data with a different version is a recovery failure.
        assertEquals(
            RecoveryDiagnostic.RECOVERY_FAILED,
            guard(storage).verifyOperation(
                operation.operationId,
                listOf(ModuleInfo("fresh-module", "enabled", "9.9.9")),
                inventoryUnavailable = false,
            ),
        )
        // Matching version independently verifies and clears the record.
        assertEquals(
            RecoveryDiagnostic.RECOVERY_VERIFIED,
            guard(storage).verifyOperation(
                operation.operationId,
                listOf(ModuleInfo("fresh-module", "enabled", "2.0.0")),
                inventoryUnavailable = false,
            ),
        )
        assertEquals(OperationJournalRead.Absent, storage.store.read())
    }

    @Test
    fun staleCallbackCannotClearNewerOperationOrClaimSuccess() {
        val storage = SyntheticStorage()
        val first = guard(storage, id = "op-old").beginInstall(
            targetModuleId = "fresh-module",
            expectedVersion = "2.0.0",
            expectedVersionCode = 2,
            installed = listOf(ModuleInfo("installed", "enabled", "1.0.0")),
            inventoryUnavailable = false,
        ) as InstallGateDecision.Allowed
        assertEquals(
            RecoveryDiagnostic.RECOVERY_VERIFIED,
            guard(storage).verifyOperation(
                first.operation.operationId,
                listOf(ModuleInfo("fresh-module", "enabled", "2.0.0")),
                inventoryUnavailable = false,
            ),
        )
        val second = guard(storage, id = "op-new").beginInstall(
            targetModuleId = "second-module",
            expectedVersion = "3.0.0",
            expectedVersionCode = 3,
            installed = listOf(ModuleInfo("fresh-module", "enabled", "2.0.0")),
            inventoryUnavailable = false,
        ) as InstallGateDecision.Allowed
        assertEquals("op-new", second.operation.operationId)
        assertEquals(
            RecoveryDiagnostic.RECOVERY_INCOMPLETE,
            guard(storage).verifyOperation(
                "op-old",
                listOf(ModuleInfo("second-module", "enabled", "3.0.0")),
                inventoryUnavailable = false,
            ),
        )
        val current = storage.store.read() as OperationJournalRead.Present
        assertEquals("op-new", current.operation.operationId)
    }

    @Test
    fun protectionSurvivesRotationProcessDeathAndManagerRestartWithFileStorage() {
        val dir = File(System.getProperty("java.io.tmpdir"), "psu-recovery-${System.nanoTime()}")
        assertTrue(dir.mkdirs())
        try {
            val file = File(dir, ReplacementJournalStore.FILE_NAME)
            val firstStore = tempFileStore(file)
            val first = ModuleReplacementGuard(firstStore).beginInstall(
                targetModuleId = "fresh-module",
                expectedVersion = "2.0.0",
                expectedVersionCode = 2,
                installed = emptyList(),
                inventoryUnavailable = false,
            ) as InstallGateDecision.Allowed
            assertTrue(file.exists())

            // New process/activity/controller reads the same file and stays blocked.
            val restartedStore = tempFileStore(file)
            val restartedGuard = ModuleReplacementGuard(restartedStore)
            val blocked = restartedGuard.beginInstall(
                targetModuleId = "other-module",
                expectedVersion = "1.0",
                expectedVersionCode = 1,
                installed = emptyList(),
                inventoryUnavailable = false,
            ) as InstallGateDecision.Blocked
            assertEquals(RecoveryDiagnostic.RECOVERY_INCOMPLETE, blocked.diagnostic)
            assertEquals(first.operation.operationId, (restartedStore.read() as OperationJournalRead.Present).operation.operationId)

            // Rotation/refresh verifies against the current inventory and clears only on match.
            assertEquals(
                RecoveryDiagnostic.RECOVERY_VERIFIED,
                restartedGuard.reconcile(
                    listOf(ModuleInfo("fresh-module", "enabled", "2.0.0")),
                    inventoryUnavailable = false,
                ),
            )
            assertFalse(file.exists())
            val next = ModuleReplacementGuard(tempFileStore(file)).beginInstall(
                targetModuleId = "other-module",
                expectedVersion = "1.0",
                expectedVersionCode = 1,
                installed = listOf(ModuleInfo("fresh-module", "enabled", "2.0.0")),
                inventoryUnavailable = false,
            )
            assertTrue(next is InstallGateDecision.Allowed)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun unsuccessfulRecoveryReportingNeverBecomesVerified() {
        val storage = SyntheticStorage()
        val operation = freshDecision(storage) as InstallGateDecision.Allowed
        storage.failClear = true
        assertEquals(
            RecoveryDiagnostic.RECOVERY_FAILED,
            guard(storage).reconcile(
                listOf(ModuleInfo("fresh-module", "enabled", "2.0.0")),
                inventoryUnavailable = false,
            ),
        )
        assertTrue(storage.store.read() is OperationJournalRead.Present)
        assertEquals(
            RecoveryDiagnostic.RECOVERY_FAILED,
            guard(storage).verifyOperation(
                operation.operation.operationId,
                listOf(ModuleInfo("fresh-module", "enabled", "2.0.0")),
                inventoryUnavailable = false,
            ),
        )
        assertTrue(storage.store.read() is OperationJournalRead.Present)

        // Recovery becomes verified only after the clear actually succeeds.
        storage.failClear = false
        assertEquals(
            RecoveryDiagnostic.RECOVERY_VERIFIED,
            guard(storage).verifyOperation(
                operation.operation.operationId,
                listOf(ModuleInfo("fresh-module", "enabled", "2.0.0")),
                inventoryUnavailable = false,
            ),
        )
        assertEquals(OperationJournalRead.Absent, storage.store.read())
    }

    @Test
    fun recoveryDiagnosticCategoriesRemainDistinct() {
        assertNull(backupRecoveryDiagnostic(BackupRecoveryOutcome.NONE))
        assertEquals(RecoveryDiagnostic.RECOVERY_VERIFIED, backupRecoveryDiagnostic(BackupRecoveryOutcome.RECOVERED))
        assertEquals(RecoveryDiagnostic.RECOVERY_INCOMPLETE, backupRecoveryDiagnostic(BackupRecoveryOutcome.PENDING))
        assertEquals(RecoveryDiagnostic.RECOVERY_INCOMPLETE, backupRecoveryDiagnostic(BackupRecoveryOutcome.UNREADABLE))
        assertEquals(RecoveryDiagnostic.RECOVERY_FAILED, backupRecoveryDiagnostic(BackupRecoveryOutcome.FAILED))
        val diagnostics = RecoveryDiagnostic.values().toSet()
        assertEquals(5, diagnostics.size)
    }
}
