package com.srm.manager.data

import com.typesafe.config.ConfigException
import com.typesafe.config.ConfigFactory
import com.typesafe.config.ConfigParseOptions
import com.typesafe.config.ConfigSyntax

/** Durable intent written before a restore mutates any section. */
internal data class BackupJournal(
    val schema: Int = 1,
    val startedAt: String,
    val previous: BackupDocument,
)

internal object BackupJournalCodec {
    private const val SCHEMA = 1
    private const val MAX_BYTES = 1024 * 1024

    fun encode(journal: BackupJournal): String {
        require(journal.schema == SCHEMA) { "Unsupported backup journal schema." }
        require(journal.startedAt.isNotBlank() && journal.startedAt.length <= 64) { "Invalid journal timestamp." }
        val previous = BackupCodec.encode(journal.previous)
        val text = "{\"schema\":$SCHEMA,\"started_at\":${quote(journal.startedAt)},\"previous\":${quote(previous)}}"
        require(text.length <= MAX_BYTES) { "Backup journal is too large." }
        return text
    }

    fun decode(raw: String): BackupJournal {
        require(raw.length <= MAX_BYTES) { "Backup journal is too large." }
        val root = try {
            ConfigFactory.parseString(raw, ConfigParseOptions.defaults().setSyntax(ConfigSyntax.JSON)).resolve()
        } catch (_: ConfigException) {
            throw IllegalArgumentException("Invalid backup journal.")
        }
        require(root.getInt("schema") == SCHEMA) { "Unsupported backup journal schema." }
        val startedAt = root.getString("started_at")
        require(startedAt.isNotBlank() && startedAt.length <= 64) { "Invalid journal timestamp." }
        val previousRaw = root.getString("previous")
        val previous = BackupCodec.decode(previousRaw)
        return BackupJournal(SCHEMA, startedAt, previous)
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

/**
 * Pure durable journal store over supplied storage callbacks so tests can
 * simulate process death and restart without Android context.
 */
internal class BackupJournalStore(
    private val readRaw: () -> String?,
    private val writeRaw: (String) -> Unit,
    private val clearRaw: () -> Unit,
) {
    fun record(previous: BackupDocument, startedAt: String): Boolean = runCatching {
        val encoded = BackupJournalCodec.encode(BackupJournal(startedAt = startedAt, previous = previous))
        writeRaw(encoded)
        readRaw() == encoded
    }.getOrDefault(false)

    // Only absence means that another restore may start. An I/O error is
    // different from a missing file, even if no JSON could be read.
    fun read(): Result<BackupDocument?> = runCatching {
        readRaw()?.let { BackupJournalCodec.decode(it).previous }
    }

    fun pending(): BackupDocument? = read().getOrNull()

    fun hasCorruptJournal(): Boolean = read().isFailure

    fun clear(): Boolean = runCatching {
        clearRaw()
        readRaw() == null
    }.getOrDefault(false)
}

/** Classifies journal strings returned by [BackupRestore] for UI notices and error state. */
internal enum class BackupRecoveryOutcome { NONE, RECOVERED, PENDING, UNREADABLE, FAILED }

internal fun backupRecoveryOutcome(message: String?): BackupRecoveryOutcome = when {
    message == null -> BackupRecoveryOutcome.NONE
    message == BackupRestore.RECOVERED -> BackupRecoveryOutcome.RECOVERED
    message == BackupRestore.PENDING -> BackupRecoveryOutcome.PENDING
    message == BackupRestore.UNREADABLE || message.startsWith("Recovery journal") -> BackupRecoveryOutcome.UNREADABLE
    else -> BackupRecoveryOutcome.FAILED
}

/** The previous snapshot stays authoritative until the journal is gone. */
internal class BackupRestore(
    private val journal: BackupJournalStore,
    private val writeSection: (BackupDocument.Section, BackupDocument) -> Boolean,
) {
    companion object {
        const val UNREADABLE = "Recovery journal is unreadable. Settings were not changed; inspect the backup journal file."
        const val PENDING = "Recovery is pending. Reopen Backup to retry before importing settings."
        const val ROLLED_BACK = "Restore failed. The previous settings were restored."
        const val RECOVERED = "Recovered the previous settings after an interrupted restore."
    }

    private fun write(section: BackupDocument.Section, document: BackupDocument): Boolean =
        try {
            writeSection(section, document)
        } catch (_: Exception) {
            false
        }

    fun restore(
        previous: BackupDocument,
        incoming: BackupDocument,
        selected: Set<BackupDocument.Section>,
        startedAt: String,
    ): String? {
        if (journal.read().getOrElse { return UNREADABLE } != null) return PENDING
        if (!journal.record(previous, startedAt)) {
            return "Could not create the recovery journal. No changes were applied."
        }
        val attempted = mutableListOf<BackupDocument.Section>()
        var failed = false
        for (section in SettingsBackup.SECTIONS) {
            if (section !in selected) continue
            // A failed preference commit can still change the in-memory value.
            attempted += section
            if (!write(section, incoming)) {
                failed = true
                break
            }
        }
        if (!failed && journal.clear()) return null

        var restored = true
        for (section in attempted.asReversed()) {
            if (!write(section, previous)) restored = false
        }
        return if (restored && journal.clear()) ROLLED_BACK else PENDING
    }

    fun recover(): String? {
        val previous = journal.read().getOrElse { return UNREADABLE } ?: return null
        for (section in SettingsBackup.SECTIONS) {
            if (!write(section, previous)) return PENDING
        }
        return if (journal.clear()) RECOVERED else PENDING
    }
}
