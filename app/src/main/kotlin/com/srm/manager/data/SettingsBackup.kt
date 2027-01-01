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
        if (!SettingsCodec.backupValuesValid(values)) return false
        val current = settings
        // Missing keys in an older or partial backup preserve current values.
        val restored = SettingsCodec.decode(
            mapOf(
                SettingsCodec.KEY_USE_DIRECT_GATEWAY to
                    (values[SettingsCodec.KEY_USE_DIRECT_GATEWAY] ?: current.useDirectGateway.toString()),
                SettingsCodec.KEY_AUTO_CLOSE_MINUTES to
                    (values[SettingsCodec.KEY_AUTO_CLOSE_MINUTES] ?: current.autoCloseMinutes.toString()),
                SettingsCodec.KEY_AUDIT_RETENTION_DAYS to
                    (values[SettingsCodec.KEY_AUDIT_RETENTION_DAYS] ?: current.auditRetentionDays.toString()),
            ),
        )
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
    const val STALE_PREVIEW = "Selected settings changed after preview. Import the backup again to review them."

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
                    check(!file.exists() && tmp.renameTo(file)) { "Could not create the recovery journal." }
                } finally {
                    if (tmp.exists()) tmp.delete()
                }
            },
            clearRaw = { check(!file.exists() || file.delete()) },
        )
    }

    @Synchronized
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

    // Serialize screen entry and import, including snapshot capture, across
    // activity recreation. Never replace an unresolved recovery journal.
    @Synchronized
    fun apply(
        context: Context,
        incoming: BackupDocument,
        sections: Set<BackupDocument.Section>,
        reviewed: BackupDocument? = null,
    ): String? {
        incoming.validate()?.let { return it }
        val selected = sections.intersect(SECTIONS.toSet())
        if (selected.isEmpty()) return "Select at least one section to restore."
        val previous = current(context)
        // Timestamps change on every read. Compare actual values rather than
        // the display diff, which summarizes some sections only by count.
        if (reviewed != null && selected.any { section ->
                when (section) {
                    BackupDocument.Section.SETTINGS -> previous.settings != reviewed.settings
                    BackupDocument.Section.APPEARANCE -> previous.appearance != reviewed.appearance
                    BackupDocument.Section.SOURCES ->
                        previous.sources != reviewed.sources || previous.sourceConfig != reviewed.sourceConfig
                    BackupDocument.Section.TEMPLATES -> previous.templates != reviewed.templates
                    else -> false
                }
            }
        ) return STALE_PREVIEW
        return transaction(context).restore(previous, incoming, selected, Instant.now().toString())
    }

    @Synchronized
    fun recover(context: Context): String? = transaction(context).recover()

    private fun transaction(context: Context) = BackupRestore(journalStore(context)) { section, document ->
        when (section) {
            BackupDocument.Section.APPEARANCE -> AppearancePreferences(context).restoreBackup(document.appearance)
            BackupDocument.Section.SETTINGS -> ManagerSettingsStore(context).restoreBackup(document.settings)
            BackupDocument.Section.SOURCES -> CatalogStore(context).commitSources(restoredSources(document))
            BackupDocument.Section.TEMPLATES -> TemplateStore(context).save(document.templates)
            else -> false
        }
    }

    private fun restoredSources(document: BackupDocument): List<CatalogSource> {
        if (document.sourceConfig.isNotBlank()) return decodeSources(document.sourceConfig)
        return defaultSources.map { preset ->
            preset.copy(enabled = preset.url in document.sources)
        } + document.sources
            .filter { url -> defaultSources.none { it.url == url } }
            .map { CatalogSource(it) }
    }
}
