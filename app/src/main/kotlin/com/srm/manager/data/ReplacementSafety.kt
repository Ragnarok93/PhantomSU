package com.srm.manager.data

import android.content.Context
import com.typesafe.config.ConfigException
import com.typesafe.config.ConfigFactory
import com.typesafe.config.ConfigParseOptions
import com.typesafe.config.ConfigSyntax
import java.io.File
import java.io.FileOutputStream
import java.time.Instant
import java.util.UUID

/**
 * Diagnostic states for Manager-side mutation and recovery reporting. The
 * categories stay separate so UI text never collapses an unverified outcome
 * into success.
 */
enum class RecoveryDiagnostic {
    OPERATION_FAILED,
    RECOVERY_INCOMPLETE,
    RECOVERY_FAILED,
    PRESERVATION_UNKNOWN,
    RECOVERY_VERIFIED,
}

/** Durable intent for one Manager package installation whose result is not yet verified. */
internal data class PendingManagerOperation(
    val schema: Int = 1,
    val operationId: String,
    val targetModuleId: String,
    val expectedVersion: String,
    val expectedVersionCode: Int?,
    val startedAt: String,
)

internal object PendingManagerOperationCodec {
    private const val SCHEMA = 1
    private const val MAX_BYTES = 32 * 1024
    private val idPattern = Regex("^[A-Za-z0-9][A-Za-z0-9._-]{0,127}$")

    fun encode(operation: PendingManagerOperation): String {
        require(operation.schema == SCHEMA) { "Unsupported operation record schema." }
        require(idPattern.matches(operation.operationId)) { "Invalid operation id." }
        validateTarget(operation.targetModuleId, operation.expectedVersion)
        require(operation.startedAt.isNotBlank() && operation.startedAt.length <= 64) {
            "Invalid operation timestamp."
        }
        val text = buildString {
            append("{\"schema\":").append(SCHEMA)
            append(",\"operation_id\":").append(quote(operation.operationId))
            append(",\"target_module_id\":").append(quote(operation.targetModuleId))
            append(",\"expected_version\":").append(quote(operation.expectedVersion))
            append(",\"expected_version_code\":")
            if (operation.expectedVersionCode == null) append("null") else append(operation.expectedVersionCode)
            append(",\"started_at\":").append(quote(operation.startedAt))
            append('}')
        }
        require(text.length <= MAX_BYTES) { "Operation record is too large." }
        return text
    }

    fun decode(raw: String): PendingManagerOperation {
        require(raw.length <= MAX_BYTES) { "Operation record is too large." }
        val root = try {
            ConfigFactory.parseString(raw, ConfigParseOptions.defaults().setSyntax(ConfigSyntax.JSON)).resolve()
        } catch (_: ConfigException) {
            throw IllegalArgumentException("Invalid operation record.")
        }
        require(root.getInt("schema") == SCHEMA) { "Unsupported operation record schema." }
        val operationId = root.getString("operation_id")
        require(idPattern.matches(operationId)) { "Invalid operation id." }
        val targetId = root.getString("target_module_id")
        val expectedVersion = root.getString("expected_version")
        validateTarget(targetId, expectedVersion)
        val rawCode = root.getAnyRef("expected_version_code")
        val code = when (rawCode) {
            null -> null
            is Number -> rawCode.toInt().also { require(it >= 0) { "Invalid version code." } }
            else -> throw IllegalArgumentException("Invalid version code.")
        }
        val startedAt = root.getString("started_at")
        require(startedAt.isNotBlank() && startedAt.length <= 64) { "Invalid operation timestamp." }
        return PendingManagerOperation(
            schema = SCHEMA,
            operationId = operationId,
            targetModuleId = targetId,
            expectedVersion = expectedVersion,
            expectedVersionCode = code,
            startedAt = startedAt,
        )
    }

    private fun validateTarget(targetId: String, expectedVersion: String) {
        require(targetId.length <= 128 && idPattern.matches(targetId)) { "Invalid target module id." }
        require(expectedVersion.isNotBlank() && expectedVersion.length <= 256) {
            "Invalid expected version."
        }
    }

    private fun quote(value: String): String = buildString {
        append('"')
        for (c in value) {
            when (c) {
                '"' -> append("\\\"")
                '\\' -> append("\\\\")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> if (c.code < 0x20) append("\\u%04x".format(c.code)) else append(c)
            }
        }
        append('"')
    }
}

internal sealed interface OperationJournalRead {
    data object Absent : OperationJournalRead
    data class Present(val operation: PendingManagerOperation) : OperationJournalRead
    data class Malformed(val detail: String) : OperationJournalRead
    data class Unavailable(val detail: String) : OperationJournalRead
}

/**
 * Durable single-record journal. A new record is only accepted when storage is
 * empty: corrupt bytes and unresolved records are never overwritten or deleted
 * implicitly. Storage failures stay distinguishable from missing data.
 */
internal class ReplacementJournalStore(
    private val readRaw: () -> String?,
    private val writeRaw: (String) -> Unit,
    private val clearRaw: () -> Unit,
) {
    @Synchronized
    fun read(): OperationJournalRead {
        val raw = try {
            readRaw()
        } catch (_: Exception) {
            return OperationJournalRead.Unavailable("Recovery storage is unavailable.")
        } ?: return OperationJournalRead.Absent
        return try {
            OperationJournalRead.Present(PendingManagerOperationCodec.decode(raw))
        } catch (_: Exception) {
            OperationJournalRead.Malformed("Unresolved operation record is unreadable or invalid.")
        }
    }

    @Synchronized
    fun write(operation: PendingManagerOperation): Boolean {
        if (read() !is OperationJournalRead.Absent) return false
        return try {
            val raw = PendingManagerOperationCodec.encode(operation)
            writeRaw(raw)
            when (val after = read()) {
                is OperationJournalRead.Present -> after.operation == operation
                else -> false
            }
        } catch (_: Exception) {
            false
        }
    }

    @Synchronized
    fun clear(operationId: String): Boolean {
        val current = read()
        if (current !is OperationJournalRead.Present || current.operation.operationId != operationId) {
            return false
        }
        return try {
            clearRaw()
            read() is OperationJournalRead.Absent
        } catch (_: Exception) {
            false
        }
    }

    companion object {
        const val FILE_NAME = "phantomsu-manager-recovery.json"

        fun inMemory(): ReplacementJournalStore {
            var stored: String? = null
            return ReplacementJournalStore(
                readRaw = { stored },
                writeRaw = { stored = it },
                clearRaw = { stored = null },
            )
        }

        fun android(context: Context): ReplacementJournalStore {
            val file = File(context.applicationContext.filesDir, FILE_NAME)
            return ReplacementJournalStore(
                readRaw = { if (file.exists()) file.readText() else null },
                writeRaw = { raw ->
                    val parent = file.parentFile
                    if (parent != null && !parent.exists()) parent.mkdirs()
                    val tmp = File(parent, file.name + ".tmp")
                    try {
                        FileOutputStream(tmp).use { output ->
                            output.write(raw.toByteArray(Charsets.UTF_8))
                            output.flush()
                            output.fd.sync()
                        }
                        check(!file.exists() && tmp.renameTo(file)) {
                            "Could not create the operation record."
                        }
                    } finally {
                        if (tmp.exists()) tmp.delete()
                    }
                },
                clearRaw = { check(!file.exists() || file.delete()) },
            )
        }
    }
}

internal sealed interface InstallGateDecision {
    data class Allowed(val operation: PendingManagerOperation) : InstallGateDecision
    data class Blocked(
        val diagnostic: RecoveryDiagnostic,
        val detail: String,
        val targetModuleId: String? = null,
    ) : InstallGateDecision
}

/**
 * Manager-side protection against replacing installed module data. The current
 * privileged installer does not provide a verified preservation mechanism, so
 * every replacement of an installed module is blocked before any backend call.
 * A fresh install writes a durable intent first; success is reported only after
 * the refreshed inventory independently verifies the target version and the
 * record is gone.
 */
internal class ModuleReplacementGuard(
    private val store: ReplacementJournalStore,
    private val now: () -> String = { Instant.now().toString() },
    private val newId: () -> String = { UUID.randomUUID().toString().replace("-", "") },
) {
    fun beginInstall(
        targetModuleId: String?,
        expectedVersion: String?,
        expectedVersionCode: Int?,
        installed: List<ModuleInfo>?,
        inventoryUnavailable: Boolean,
    ): InstallGateDecision {
        when (val journal = store.read()) {
            is OperationJournalRead.Unavailable -> return InstallGateDecision.Blocked(
                RecoveryDiagnostic.PRESERVATION_UNKNOWN,
                journal.detail,
                targetModuleId,
            )
            is OperationJournalRead.Malformed -> return InstallGateDecision.Blocked(
                RecoveryDiagnostic.RECOVERY_INCOMPLETE,
                journal.detail,
                targetModuleId,
            )
            is OperationJournalRead.Present -> return InstallGateDecision.Blocked(
                pendingDiagnostic(journal.operation, installed, inventoryUnavailable),
                "An unresolved package operation is still present; further installations are blocked.",
                journal.operation.targetModuleId,
            )
            OperationJournalRead.Absent -> Unit
        }
        val id = targetModuleId?.trim().orEmpty()
        val version = expectedVersion?.trim().orEmpty()
        if (id.isEmpty() || !MODULE_ID.matches(id) || id.length > 128) {
            return InstallGateDecision.Blocked(
                RecoveryDiagnostic.OPERATION_FAILED,
                "The package module id is missing or invalid. No changes were applied.",
                id.takeIf { it.isNotEmpty() },
            )
        }
        if (version.isEmpty() || version.length > 256) {
            return InstallGateDecision.Blocked(
                RecoveryDiagnostic.OPERATION_FAILED,
                "The package module version is missing or invalid. No changes were applied.",
                id,
            )
        }
        if (inventoryUnavailable || installed == null) {
            return InstallGateDecision.Blocked(
                RecoveryDiagnostic.PRESERVATION_UNKNOWN,
                "Installed module inventory is unavailable; existing data cannot be protected.",
                id,
            )
        }
        if (installed.any { it.id.isBlank() }) {
            return InstallGateDecision.Blocked(
                RecoveryDiagnostic.PRESERVATION_UNKNOWN,
                "Installed module inventory is incomplete; existing data cannot be protected.",
                id,
            )
        }
        if (installed.any { it.id.equals(id, ignoreCase = true) }) {
            return InstallGateDecision.Blocked(
                RecoveryDiagnostic.PRESERVATION_UNKNOWN,
                "Replacement of installed module \"$id\" is blocked because existing data cannot be protected. No changes were made.",
                id,
            )
        }
        val operation = PendingManagerOperation(
            operationId = newId(),
            targetModuleId = id,
            expectedVersion = version,
            expectedVersionCode = expectedVersionCode,
            startedAt = now(),
        )
        if (!store.write(operation)) {
            return InstallGateDecision.Blocked(
                RecoveryDiagnostic.PRESERVATION_UNKNOWN,
                "Could not write the safety record; no changes were applied.",
                id,
            )
        }
        return InstallGateDecision.Allowed(operation)
    }

    /** Returns a diagnostic when an unresolved record is still present. */
    fun reconcile(installed: List<ModuleInfo>?, inventoryUnavailable: Boolean): RecoveryDiagnostic? =
        when (val journal = store.read()) {
            OperationJournalRead.Absent -> null
            is OperationJournalRead.Unavailable -> RecoveryDiagnostic.PRESERVATION_UNKNOWN
            is OperationJournalRead.Malformed -> RecoveryDiagnostic.RECOVERY_INCOMPLETE
            is OperationJournalRead.Present -> {
                val diagnostic = pendingDiagnostic(journal.operation, installed, inventoryUnavailable)
                if (diagnostic == RecoveryDiagnostic.RECOVERY_VERIFIED) {
                    if (!store.clear(journal.operation.operationId)) {
                        RecoveryDiagnostic.RECOVERY_FAILED
                    } else {
                        RecoveryDiagnostic.RECOVERY_VERIFIED
                    }
                } else {
                    diagnostic
                }
            }
        }

    /**
     * Verifies one operation from a fresh snapshot and clears only that exact
     * record. A stale callback for another operation cannot clear a newer record.
     */
    fun verifyOperation(
        operationId: String,
        installed: List<ModuleInfo>?,
        inventoryUnavailable: Boolean,
    ): RecoveryDiagnostic {
        val journal = store.read()
        if (journal !is OperationJournalRead.Present || journal.operation.operationId != operationId) {
            return RecoveryDiagnostic.RECOVERY_INCOMPLETE
        }
        val diagnostic = pendingDiagnostic(journal.operation, installed, inventoryUnavailable)
        if (diagnostic != RecoveryDiagnostic.RECOVERY_VERIFIED) return diagnostic
        return if (store.clear(operationId)) {
            RecoveryDiagnostic.RECOVERY_VERIFIED
        } else {
            RecoveryDiagnostic.RECOVERY_FAILED
        }
    }

    private fun pendingDiagnostic(
        operation: PendingManagerOperation,
        installed: List<ModuleInfo>?,
        inventoryUnavailable: Boolean,
    ): RecoveryDiagnostic {
        if (inventoryUnavailable || installed == null) return RecoveryDiagnostic.RECOVERY_INCOMPLETE
        val current = installed.firstOrNull {
            it.id.equals(operation.targetModuleId, ignoreCase = true)
        } ?: return RecoveryDiagnostic.RECOVERY_INCOMPLETE
        if (current.version != operation.expectedVersion) return RecoveryDiagnostic.RECOVERY_FAILED
        return RecoveryDiagnostic.RECOVERY_VERIFIED
    }

    companion object {
        private val MODULE_ID = Regex("^[A-Za-z0-9][A-Za-z0-9._-]*$")
    }
}

/** Maps settings backup recovery outcomes onto the shared diagnostic categories. */
internal fun backupRecoveryDiagnostic(outcome: BackupRecoveryOutcome): RecoveryDiagnostic? = when (outcome) {
    BackupRecoveryOutcome.NONE -> null
    BackupRecoveryOutcome.RECOVERED -> RecoveryDiagnostic.RECOVERY_VERIFIED
    BackupRecoveryOutcome.PENDING, BackupRecoveryOutcome.UNREADABLE -> RecoveryDiagnostic.RECOVERY_INCOMPLETE
    BackupRecoveryOutcome.FAILED -> RecoveryDiagnostic.RECOVERY_FAILED
}
