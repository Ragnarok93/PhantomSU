package com.srm.manager.data

import android.content.Context
import com.ghostlock.app.data.AppearancePreferences
import java.io.File
import java.io.FileOutputStream
import java.time.Instant

/** Persisted Manager settings that are safe to include in a settings backup. */
internal class ManagerSettingsStore(context: Context) {
    private val preferences = context.applicationContext
        .getSharedPreferences("phantomsu_manager_settings", Context.MODE_PRIVATE)

    var settings: ManagerSettings
        get() = SettingsCodec.decode(
            mapOf(
                SettingsCodec.KEY_USE_DIRECT_GATEWAY to preferences.getString(SettingsCodec.KEY_USE_DIRECT_GATEWAY, null),
                SettingsCodec.KEY_AUTO_CLOSE_MINUTES to preferences.getString(SettingsCodec.KEY_AUTO_CLOSE_MINUTES, null),
                SettingsCodec.KEY_AUDIT_RETENTION_DAYS to preferences.getString(SettingsCodec.KEY_AUDIT_RETENTION_DAYS, null),
            ),
        )
        set(value) {
            preferences.edit()
                .putString(SettingsCodec.KEY_USE_DIRECT_GATEWAY, value.useDirectGateway.toString())
                .putString(SettingsCodec.KEY_AUTO_CLOSE_MINUTES, value.autoCloseMinutes.toString())
                .putString(SettingsCodec.KEY_AUDIT_RETENTION_DAYS, value.auditRetentionDays.toString())
                .apply()
        }

    fun backupValues(): Map<String, String> = SettingsCodec.encode(settings)

    fun restoreBackup(values: Map<String, String>): Boolean {
        val restored = SettingsCodec.decode(values)
        return preferences.edit()
            .putString(SettingsCodec.KEY_USE_DIRECT_GATEWAY, restored.useDirectGateway.toString())
            .putString(SettingsCodec.KEY_AUTO_CLOSE_MINUTES, restored.autoCloseMinutes.toString())
            .putString(SettingsCodec.KEY_AUDIT_RETENTION_DAYS, restored.auditRetentionDays.toString())
            .commit()
    }
}

/** Local permission templates; not applied automatically to any application. */
internal class TemplateStore(context: Context) {
    private val preferences = context.applicationContext
        .getSharedPreferences("phantomsu_templates", Context.MODE_PRIVATE)

    fun load(): List<PermissionTemplate> {
        val raw = preferences.getString("templates", null) ?: return emptyList()
        return runCatching { PermissionTemplateCodec.decode(raw) }.getOrDefault(emptyList())
    }

    fun save(templates: List<PermissionTemplate>): Boolean {
        val encoded = runCatching { PermissionTemplateCodec.encode(templates) }.getOrNull() ?: return false
        return preferences.edit().putString("templates", encoded).commit()
    }
}

/**
 * Builds and transactionally applies non-sensitive settings backups. Credentials,
 * sessions, tokens, authorization records, and module inventory are never exported
 * or restored by this path. A durable journal preserves the prior snapshot so an
 * interrupted restore can roll back to a complete previous state on restart.
 */
internal object SettingsBackup {
    val SECTIONS = listOf(
        BackupDocument.Section.SETTINGS,
        BackupDocument.Section.APPEARANCE,
        BackupDocument.Section.SOURCES,
        BackupDocument.Section.TEMPLATES,
    )

    private fun journalFile(context: Context): File = File(context.applicationContext.filesDir, "phantomsu-backup-journal.json")

    private fun journalStore(context: Context): BackupJournalStore {
        val file = journalFile(context)
        return BackupJournalStore(
            readRaw = { if (file.isFile) runCatching { file.readText() }.getOrNull() else null },
            writeRaw = { raw ->
                val parent = file.parentFile
                if (parent != null && !parent.exists()) parent.mkdirs()
                val tmp = File(parent, file.name + ".tmp")
                FileOutputStream(tmp).use { output ->
                    output.write(raw.toByteArray(Charsets.UTF_8))
                    output.flush()
                    output.fd.sync()
                }
                if (file.exists() && !file.delete()) error("Could not replace the recovery journal.")
                if (!tmp.renameTo(file)) {
                    tmp.copyTo(file, overwrite = true)
                    tmp.delete()
                }
            },
            clearRaw = { if (file.exists()) file.delete() },
        )
    }

    fun current(context: Context): BackupDocument {
        val catalog = CatalogStore(context)
        val sources = catalog.sources
        return BackupDocument(
            createdAt = Instant.now().toString(),
            settings = ManagerSettingsStore(context).backupValues(),
            appearance = AppearancePreferences(context).backupValues(),
            sources = sources.map { it.url },
            sourceConfig = encodeSources(sources),
            templates = TemplateStore(context).load(),
            authorizations = emptyList(),
            modules = emptyList(),
        )
    }

    /** Returns null on success, or a user-facing error after rolling back all changes. */
    fun apply(context: Context, incoming: BackupDocument, sections: Set<BackupDocument.Section>): String? {
        incoming.validate()?.let { return it }
        val selected = sections.intersect(SECTIONS.toSet())
        if (selected.isEmpty()) return "Select at least one section to restore."
        val previous = current(context)
        val journal = journalStore(context)
        if (!journal.record(previous, Instant.now().toString())) {
            return "Could not create the recovery journal. No changes were applied."
        }
        val error = applySections(context, incoming, selected, previous)
        if (error == null) journal.clear()
        return error
    }

    /**
     * Restores the complete previous snapshot after an interrupted restore.
     * Returns null when no journal exists, a notice after recovery, or an error
     * that keeps the journal in place for another attempt.
     */
    fun recover(context: Context): String? {
        val journal = journalStore(context)
        if (journal.hasCorruptJournal()) {
            return "Recovery journal is unreadable. Settings were not changed; inspect the backup journal file."
        }
        val previous = journal.pending() ?: return null
        val error = applySections(context, previous, SECTIONS.toSet(), current(context))
        if (error != null) {
            return "Could not recover the previous settings: $error The recovery journal was kept for retry."
        }
        journal.clear()
        return "Recovered the previous settings after an interrupted restore."
    }

    private fun applySections(
        context: Context,
        incoming: BackupDocument,
        selected: Set<BackupDocument.Section>,
        previous: BackupDocument,
    ): String? {
        val appearance = AppearancePreferences(context)
        val settings = ManagerSettingsStore(context)
        val catalog = CatalogStore(context)
        val templates = TemplateStore(context)

        var appearanceDone = false
        var settingsDone = false
        var sourcesDone = false
        var templatesDone = false
        fun rollback() {
            if (templatesDone) templates.save(previous.templates)
            if (sourcesDone) catalog.commitSources(decodeSources(previous.sourceConfig))
            if (settingsDone) settings.restoreBackup(previous.settings)
            if (appearanceDone) appearance.restoreBackup(previous.appearance)
        }

        if (BackupDocument.Section.APPEARANCE in selected) {
            if (!appearance.restoreBackup(incoming.appearance)) {
                rollback()
                return "Could not save appearance settings. No changes were applied."
            }
            appearanceDone = true
        }
        if (BackupDocument.Section.SETTINGS in selected) {
            if (!settings.restoreBackup(incoming.settings)) {
                rollback()
                return "Could not save Manager settings. No changes were applied."
            }
            settingsDone = true
        }
        if (BackupDocument.Section.SOURCES in selected) {
            val restored = if (incoming.sourceConfig.isNotBlank()) {
                decodeSources(incoming.sourceConfig)
            } else {
                defaultSources.map { preset ->
                    preset.copy(enabled = incoming.sources.any { it == preset.url })
                } + incoming.sources
                    .filter { url -> defaultSources.none { it.url == url } }
                    .map { CatalogSource(it) }
            }
            if (!catalog.commitSources(restored)) {
                rollback()
                return "Could not save repository settings. No changes were applied."
            }
            sourcesDone = true
        }
        if (BackupDocument.Section.TEMPLATES in selected) {
            if (!templates.save(incoming.templates)) {
                rollback()
                return "Could not save permission templates. No changes were applied."
            }
            templatesDone = true
        }
        return null
    }
}
