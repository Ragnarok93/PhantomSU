package com.srm.manager.data

import android.content.Context
import com.ghostlock.app.data.AppearancePreferences
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Exercise the app's actual journal file and preference stores in disposable app data. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class BackupStorageTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val file get() = File(context.filesDir, "phantomsu-backup-journal.json")
    private val selected = setOf(BackupDocument.Section.APPEARANCE)

    @Test
    fun invalidBackupValuesAreRejectedWithoutPartialWritesAndPartialSettingsPreserveOtherKeys() {
        val appearance = AppearancePreferences(context)
        appearance.themeMode = "dark"
        appearance.language = "zh"
        appearance.navigationStyle = "standard"
        val settingsStore = ManagerSettingsStore(context)
        settingsStore.settings = ManagerSettings(useDirectGateway = true, autoCloseMinutes = 45, auditRetentionDays = 200)
        val before = SettingsBackup.current(context)

        val invalid = before.copy(
            settings = mapOf(SettingsCodec.KEY_AUTO_CLOSE_MINUTES to "999", SettingsCodec.KEY_USE_DIRECT_GATEWAY to "maybe"),
            appearance = mapOf("theme_mode" to "neon", "language" to "fr"),
        )
        assertEquals(
            "Invalid backup value.",
            SettingsBackup.apply(context, invalid, SettingsBackup.SECTIONS.toSet(), before),
        )
        assertEquals(before.settings, SettingsBackup.current(context).settings)
        assertEquals(before.appearance, SettingsBackup.current(context).appearance)
        assertFalse(file.exists())

        // Invalid direct store writes are rejected atomically instead of silently dropping values.
        assertFalse(appearance.restoreBackup(mapOf("theme_mode" to "light", "language" to "fr")))
        assertEquals("dark", appearance.themeMode)
        assertEquals("zh", appearance.language)
        assertFalse(settingsStore.restoreBackup(mapOf(SettingsCodec.KEY_AUTO_CLOSE_MINUTES to "bad")))
        assertEquals(ManagerSettings(true, 45, 200), settingsStore.settings)

        // Older or partial backups update present keys and preserve unspecified settings.
        assertTrue(settingsStore.restoreBackup(mapOf(SettingsCodec.KEY_AUTO_CLOSE_MINUTES to "15")))
        assertEquals(ManagerSettings(true, 15, 200), settingsStore.settings)
    }

    @Test
    fun interruptedAppearanceRestoreBlocksReplacementAndRecoversOnlyOnce() {
        val previous = SettingsBackup.current(context)
        val changed = previous.copy(appearance = previous.appearance + ("theme_mode" to "dark"))
        assertNull(SettingsBackup.apply(context, changed, selected))
        assertEquals("dark", SettingsBackup.current(context).appearance["theme_mode"])
        assertFalse(file.exists())
        assertFalse(File(context.filesDir, file.name + ".tmp").exists())

        // Recreate the state on disk just before a successful restore clears its journal.
        val snapshot = BackupJournalCodec.encode(BackupJournal(startedAt = previous.createdAt, previous = previous))
        file.writeText(snapshot)
        assertEquals(BackupRestore.PENDING, SettingsBackup.apply(context, previous, selected))
        assertEquals(snapshot, file.readText())
        assertEquals("dark", SettingsBackup.current(context).appearance["theme_mode"])
        assertEquals(BackupRestore.RECOVERED, SettingsBackup.recover(context))
        assertEquals(previous.appearance, SettingsBackup.current(context).appearance)
        assertFalse(file.exists())
        assertNull(SettingsBackup.recover(context))
    }

    @Test
    fun corruptJournalSurvivesRecoveryAndNewImport() {
        val previous = SettingsBackup.current(context)
        val changed = previous.copy(appearance = previous.appearance + ("theme_mode" to "dark"))
        file.writeText("{invalid")
        assertEquals(BackupRestore.UNREADABLE, SettingsBackup.recover(context))
        assertEquals(BackupRestore.UNREADABLE, SettingsBackup.apply(context, changed, selected))
        assertEquals("{invalid", file.readText())
        assertEquals(previous.appearance, SettingsBackup.current(context).appearance)
    }

    @Test
    fun pendingJournalRecoveryRestoresAllSectionsAndPreservesUnrelatedData() {
        val oldSources = defaultSources + CatalogSource("https://example.org/inert-index.json", enabled = true)
        val oldTemplates = listOf(PermissionTemplate(id = "inert-local", name = "Inert Local", deny = true))
        val unrelated = context.getSharedPreferences("inert_unrelated_local_only", Context.MODE_PRIVATE)
        unrelated.edit().clear().putString("local_only", "keep-me").putInt("version", 7).commit()
        val appearance = AppearancePreferences(context)
        appearance.themeMode = "dark"
        appearance.language = "en"
        appearance.navigationStyle = "standard"
        appearance.bannersEnabled = false
        val settingsStore = ManagerSettingsStore(context)
        settingsStore.settings = ManagerSettings(useDirectGateway = false, autoCloseMinutes = 15, auditRetentionDays = 90)
        CatalogStore(context).sources = oldSources
        assertTrue(TemplateStore(context).save(oldTemplates))
        val previous = SettingsBackup.current(context)
        assertEquals(oldTemplates, previous.templates)
        assertEquals(oldSources.map { it.url }, previous.sources)

        // Move every section forward, then leave the durable journal behind as if
        // the process stopped before the restore finished or cleared the journal.
        appearance.themeMode = "light"
        appearance.language = "zh"
        appearance.navigationStyle = "floating"
        appearance.bannersEnabled = true
        settingsStore.settings = ManagerSettings(useDirectGateway = true, autoCloseMinutes = 30, auditRetentionDays = 30)
        CatalogStore(context).sources = listOf(CatalogSource("https://example.org/changed.json"))
        assertTrue(TemplateStore(context).save(emptyList()))
        file.writeText(
            BackupJournalCodec.encode(
                BackupJournal(startedAt = "2026-12-27T00:00:00Z", previous = previous),
            ),
        )

        assertEquals(BackupRestore.RECOVERED, SettingsBackup.recover(context))
        assertEquals("dark", appearance.themeMode)
        assertEquals("en", appearance.language)
        assertEquals("standard", appearance.navigationStyle)
        assertFalse(appearance.bannersEnabled)
        assertEquals(
            ManagerSettings(useDirectGateway = false, autoCloseMinutes = 15, auditRetentionDays = 90),
            settingsStore.settings,
        )
        assertEquals(oldSources, CatalogStore(context).sources)
        assertEquals(oldTemplates, TemplateStore(context).load())
        assertEquals("keep-me", unrelated.getString("local_only", null))
        assertEquals(7, unrelated.getInt("version", 0))
        assertFalse(file.exists())
        assertNull(SettingsBackup.recover(context))
    }

    @Test
    fun selectiveRestoreChangesOnlyTheSelectedSectionAndKeepsLocalOnlyData() {
        val oldSources = defaultSources
        val oldTemplates = listOf(PermissionTemplate(id = "kept", name = "Kept", deny = true))
        AppearancePreferences(context).apply {
            themeMode = "dark"
            language = "en"
        }
        val settingsStore = ManagerSettingsStore(context)
        settingsStore.settings = ManagerSettings(useDirectGateway = false, autoCloseMinutes = 15, auditRetentionDays = 90)
        CatalogStore(context).sources = oldSources
        assertTrue(TemplateStore(context).save(oldTemplates))
        val unrelated = context.getSharedPreferences("inert_unrelated_selective", Context.MODE_PRIVATE)
        unrelated.edit().clear().putString("local_only", "keep-me").commit()
        val reviewed = SettingsBackup.current(context)
        val incoming = reviewed.copy(
            settings = SettingsCodec.encode(ManagerSettings(true, 25, 45)),
            appearance = mapOf("theme_mode" to "light", "language" to "zh"),
            sources = listOf("https://example.org/ignored.json"),
            sourceConfig = encodeSources(listOf(CatalogSource("https://example.org/ignored.json"))),
            templates = emptyList(),
        )
        assertNull(SettingsBackup.apply(context, incoming, setOf(BackupDocument.Section.SETTINGS), reviewed))
        assertEquals(
            ManagerSettings(useDirectGateway = true, autoCloseMinutes = 25, auditRetentionDays = 45),
            settingsStore.settings,
        )
        assertEquals("dark", AppearancePreferences(context).themeMode)
        assertEquals("en", AppearancePreferences(context).language)
        assertEquals(oldSources, CatalogStore(context).sources)
        assertEquals(oldTemplates, TemplateStore(context).load())
        assertEquals("keep-me", unrelated.getString("local_only", null))
        assertFalse(file.exists())
    }
}
