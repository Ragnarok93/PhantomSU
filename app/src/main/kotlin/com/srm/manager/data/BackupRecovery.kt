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
    fun record(previous: BackupDocument, startedAt: String): Boolean =
        runCatching { writeRaw(BackupJournalCodec.encode(BackupJournal(startedAt = startedAt, previous = previous))) }.isSuccess

    fun pending(): BackupDocument? {
        val raw = readRaw() ?: return null
        return runCatching { BackupJournalCodec.decode(raw).previous }.getOrNull()
    }

    fun hasCorruptJournal(): Boolean {
        val raw = readRaw() ?: return false
        return runCatching { BackupJournalCodec.decode(raw) }.isFailure
    }

    fun clear(): Boolean = runCatching { clearRaw() }.isSuccess
}
