package com.srm.manager.data

import android.app.Application
import android.content.Context
import com.ghostlock.app.data.AppearancePreferences
import com.ghostlock.app.data.ManagerLockPreferences
import com.ghostlock.app.ui.ONBOARDING_PREFS
import com.ghostlock.app.ui.ONBOARDING_SEEN_KEY
import com.ghostlock.app.ui.ONBOARDING_VERSION
import com.ghostlock.app.ui.ONBOARDING_VERSION_KEY
import com.ghostlock.app.ui.shouldShowOnboarding
import com.srm.manager.ui.ConsentAction
import com.srm.manager.ui.DecisionJournal
import com.srm.manager.ui.DecisionOutcome
import com.srm.manager.ui.DecisionRecord
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Synthetic prior-version records for Manager preferences, metadata, backups and
 * decision journals. No device, privileged service or real user data is used.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class ManagerMigrationCompatibilityTest {
    private val context: Application get() = RuntimeEnvironment.getApplication()
    private val journalFile get() = File(context.filesDir, "phantomsu-backup-journal.json")

    @Before
    fun clearSyntheticStores() {
        for (name in listOf(
            "phantomsu_appearance", "phantomsu_manager_lock", "phantomsu_manager_settings",
            "module_catalog", "phantomsu_templates", "phantomsu_decisions", ONBOARDING_PREFS,
        )) {
            assertTrue(context.getSharedPreferences(name, Context.MODE_PRIVATE).edit().clear().commit())
        }
        if (journalFile.exists()) assertTrue(journalFile.delete())
    }

    @Test
    fun priorVersionAppearanceLockMetadataAndTemplatesSurviveReloadAndRestore() {
        val priorSources = listOf(
            CatalogSource(DEFAULT_INDEX),
            CatalogSource(NON_FREE_INDEX, enabled = false),
            CatalogSource("https://example.org/inert-one.json", enabled = true),
        )
        val priorTemplates = listOf(
            PermissionTemplate(id = "prior-template", name = "Prior", allowOnce = true, umountModules = true),
            PermissionTemplate(id = "prior-deny", name = "Deny", deny = true),
        )
        // Seed the exact pref files/keys used by the prior records.
        context.getSharedPreferences("phantomsu_appearance", Context.MODE_PRIVATE).edit()
            .putBoolean("dynamic_colors", true)
            .putBoolean("black_background", true)
            .putString("theme_mode", "dark")
            .putString("language", "zh")
            .putBoolean("banners_enabled", false)
            .putBoolean("webui_debug_logging", false)
            .putString("navigation_style", "standard")
            .commit()
        context.getSharedPreferences("phantomsu_manager_lock", Context.MODE_PRIVATE).edit()
            .putBoolean("enabled", true)
            .putInt("relock_seconds", 300)
            .commit()
        context.getSharedPreferences("phantomsu_manager_settings", Context.MODE_PRIVATE).edit()
            .putString(SettingsCodec.KEY_USE_DIRECT_GATEWAY, "false")
            .putString(SettingsCodec.KEY_AUTO_CLOSE_MINUTES, "15")
            .putString(SettingsCodec.KEY_AUDIT_RETENTION_DAYS, "90")
            .commit()
        context.getSharedPreferences("module_catalog", Context.MODE_PRIVATE).edit()
            .putString("sources", encodeSources(priorSources))
            .putBoolean("descending", true)
            .putString("sort_mode", CatalogSort.NAME_DESC.name)
            .putString("filter_query", "prior")
            .putString("filter_source", priorSources.last().url)
            .commit()
        context.getSharedPreferences("phantomsu_templates", Context.MODE_PRIVATE).edit()
            .putString("templates", PermissionTemplateCodec.encode(priorTemplates))
            .commit()

        val appearance = AppearancePreferences(context)
        val lock = ManagerLockPreferences(context)
        val settings = ManagerSettingsStore(context)
        val catalog = CatalogStore(context)
        val templates = TemplateStore(context)
        val before = SettingsBackup.current(context)

        assertEquals("dark", appearance.themeMode)
        assertEquals("zh", appearance.language)
        assertEquals("standard", appearance.navigationStyle)
        assertTrue(appearance.dynamicColors)
        assertTrue(appearance.blackBackground)
        assertFalse(appearance.bannersEnabled)
        assertEquals(lock.enabled, true)
        assertEquals(300, lock.relockSeconds)
        assertEquals(ManagerSettings(false, 15, 90), settings.settings)
        assertEquals(priorSources, catalog.sources)
        assertTrue(catalog.descending)
        assertEquals(CatalogSort.NAME_DESC, catalog.sort)
        assertEquals("prior", catalog.query)
        assertEquals(priorSources.last().url, catalog.selectedSource)
        assertEquals(priorTemplates, templates.load())

        // Backup compatibility: schema 1 encodes, decodes and validates the prior data.
        val encoded = BackupCodec.encode(before)
        val decoded = BackupCodec.decode(encoded)
        assertNull(decoded.validate())
        assertEquals(1, decoded.schema)
        assertEquals(BackupDocument.APP_ID, decoded.appIdentity)
        assertEquals(before.settings, decoded.settings)
        assertEquals(before.appearance, decoded.appearance)
        assertEquals(before.sources, decoded.sources)
        assertEquals(before.sourceConfig, decoded.sourceConfig)
        assertEquals(before.templates, decoded.templates)

        // Change every restorable section, then compare before/after restore.
        appearance.themeMode = "light"
        appearance.language = "en"
        appearance.navigationStyle = "floating"
        settings.settings = ManagerSettings(true, 45, 200)
        assertTrue(catalog.commitSources(defaultSources))
        assertTrue(templates.save(emptyList()))
        lock.enabled = false
        lock.relockSeconds = 60

        assertNull(
            SettingsBackup.apply(
                context, decoded,
                setOf(
                    BackupDocument.Section.SETTINGS,
                    BackupDocument.Section.APPEARANCE,
                    BackupDocument.Section.SOURCES,
                    BackupDocument.Section.TEMPLATES,
                ),
            ),
        )
        val after = SettingsBackup.current(context)
        assertEquals(before.settings, after.settings)
        assertEquals(before.appearance, after.appearance)
        assertEquals(before.sources, after.sources)
        assertEquals(before.sourceConfig, after.sourceConfig)
        assertEquals(before.templates, after.templates)
        // Manager lock settings are local-only and are never restored from a settings backup.
        assertEquals(false, lock.enabled)
        assertEquals(60, lock.relockSeconds)
    }

    @Test
    fun partialBackupUpdatesOnlyPresentKeysAndPreservesOtherSections() {
        val appearance = AppearancePreferences(context)
        appearance.themeMode = "dark"
        appearance.language = "zh"
        appearance.navigationStyle = "standard"
        val settings = ManagerSettingsStore(context)
        settings.settings = ManagerSettings(useDirectGateway = true, autoCloseMinutes = 45, auditRetentionDays = 200)
        CatalogStore(context).sources = defaultSources
        val oldTemplate = PermissionTemplate(id = "kept", name = "Kept", deny = true)
        assertTrue(TemplateStore(context).save(listOf(oldTemplate)))
        val before = SettingsBackup.current(context)

        val partial = BackupDocument(
            createdAt = "2026-12-20T00:00:00Z",
            settings = mapOf(SettingsCodec.KEY_AUTO_CLOSE_MINUTES to "15"),
            appearance = mapOf("theme_mode" to "light"),
        )
        val decoded = BackupCodec.decode(BackupCodec.encode(partial))
        assertNull(
            SettingsBackup.apply(
                context, decoded,
                setOf(BackupDocument.Section.SETTINGS, BackupDocument.Section.APPEARANCE),
            ),
        )
        val after = SettingsBackup.current(context)
        assertEquals("15", after.settings[SettingsCodec.KEY_AUTO_CLOSE_MINUTES])
        assertEquals(before.settings[SettingsCodec.KEY_USE_DIRECT_GATEWAY], after.settings[SettingsCodec.KEY_USE_DIRECT_GATEWAY])
        assertEquals(before.settings[SettingsCodec.KEY_AUDIT_RETENTION_DAYS], after.settings[SettingsCodec.KEY_AUDIT_RETENTION_DAYS])
        assertEquals("light", after.appearance["theme_mode"])
        assertEquals(before.appearance["language"], after.appearance["language"])
        assertEquals(before.appearance["navigation_style"], after.appearance["navigation_style"])
        assertEquals(before.sources, after.sources)
        assertEquals(before.templates, after.templates)
        assertFalse(journalFile.exists())
    }

    @Test
    fun legacyJournalDuplicateIdsMalformedRecordsAndClockCorrectionsAreHandled() {
        val legacy = """
            {"records":[{"operationId":"legacy","action":"GRANT","uid":10123,
            "packageName":"org.example.notes","scopeAtConfirmation":["org.example.notes"],
            "confirmedAtMs":100,"updatedAtMs":95,"outcome":"FAILED","detail":"Stopped"}]}
        """.trimIndent()
        val decisions = context.getSharedPreferences("phantomsu_decisions", Context.MODE_PRIVATE)
        assertTrue(decisions.edit().putString("records", legacy).commit())
        val journal = DecisionJournal(context)
        assertEquals(1, journal.records().size)
        assertEquals(95L, journal.records().single().updatedAtMs)

        val duplicate = """
            {"records":[
            {"operationId":"same","action":"GRANT","uid":10123,"packageName":"org.example.notes",
            "scopeAtConfirmation":["org.example.notes"],"confirmedAtMs":100,"updatedAtMs":100,
            "outcome":"PENDING","detail":""},
            {"operationId":"same","action":"GRANT","uid":10124,"packageName":"org.example.notes",
            "scopeAtConfirmation":["org.example.notes"],"confirmedAtMs":100,"updatedAtMs":100,
            "outcome":"FAILED","detail":""}]}
        """.trimIndent()
        val malformed = listOf(
            duplicate,
            legacy.dropLast(3),
            legacy.replace("\"updatedAtMs\":95,", ""),
            legacy.replace("\"outcome\":\"FAILED\"", "\"outcome\":\"UNKNOWN_V2\""),
        )
        for (raw in malformed) {
            assertTrue(decisions.edit().putString("records", raw).commit())
            val broken = DecisionJournal(context)
            assertTrue(broken.records().isEmpty())
            assertFalse(broken.record(DecisionRecord(
                operationId = "new", action = ConsentAction.GRANT, uid = 10125,
                packageName = "org.example.notes", scopeAtConfirmation = listOf("org.example.notes"),
                confirmedAtMs = 200L,
            )))
            assertEquals(raw, decisions.getString("records", null))
        }

        val pendingRaw = """
            {"records":[{"operationId":"current","action":"GRANT","uid":10123,
            "packageName":"org.example.notes","scopeAtConfirmation":["org.example.notes"],
            "confirmedAtMs":100,"updatedAtMs":100,"outcome":"PENDING","detail":""}]}
        """.trimIndent()
        assertTrue(decisions.edit().putString("records", pendingRaw).commit())
        val live = DecisionJournal(context)
        // A backwards wall-clock correction settles the pending decision once.
        assertTrue(live.update("current", DecisionOutcome.SUCCEEDED, "clock corrected", 50L))
        val settled = live.records().single()
        assertEquals(DecisionOutcome.SUCCEEDED, settled.outcome)
        assertEquals(100L, settled.updatedAtMs)
        assertFalse(live.update("current", DecisionOutcome.FAILED, "duplicate callback", 300L))
        assertEquals(settled, live.records().single())
        assertEquals(1, live.records().count { it.operationId == "current" })
    }

    @Test
    fun onboardingAcknowledgementSurvivesReloadAndIsNeverRestoredFromBackup() {
        val onboarding = context.getSharedPreferences(ONBOARDING_PREFS, Context.MODE_PRIVATE)
        // Legacy seen-only acknowledgement counts as version one.
        assertTrue(onboarding.edit().clear().putBoolean(ONBOARDING_SEEN_KEY, true).commit())
        assertFalse(shouldShowOnboarding(onboarding))
        // Current explicit acknowledgement survives a new preferences instance.
        assertTrue(
            onboarding.edit()
                .putBoolean(ONBOARDING_SEEN_KEY, true)
                .putInt(ONBOARDING_VERSION_KEY, ONBOARDING_VERSION)
                .commit(),
        )
        assertFalse(shouldShowOnboarding(context.getSharedPreferences(ONBOARDING_PREFS, Context.MODE_PRIVATE)))

        AppearancePreferences(context).themeMode = "dark"
        val before = SettingsBackup.current(context)
        val encoded = BackupCodec.encode(before)
        assertFalse(encoded.contains(ONBOARDING_PREFS))
        assertTrue(onboarding.edit().clear().putBoolean(ONBOARDING_SEEN_KEY, true).commit())
        // Restoring a backup never clears or rewrites onboarding acknowledgement.
        assertNull(
            SettingsBackup.apply(
                context,
                BackupCodec.decode(encoded),
                setOf(BackupDocument.Section.APPEARANCE),
                before,
            ),
        )
        assertFalse(shouldShowOnboarding(onboarding))
        // Corrupt or wrong-type onboarding state fails closed and stays local.
        assertTrue(onboarding.edit().clear().putString(ONBOARDING_SEEN_KEY, "true").commit())
        assertTrue(shouldShowOnboarding(onboarding))
        assertNull(
            SettingsBackup.apply(
                context,
                BackupCodec.decode(encoded),
                setOf(BackupDocument.Section.APPEARANCE),
                before,
            ),
        )
        assertTrue(shouldShowOnboarding(onboarding))
        assertEquals("true", onboarding.getString(ONBOARDING_SEEN_KEY, null))
    }

    @Test
    fun corruptRecordsAndInterruptedRestorePreserveCurrentDataUntilRetry() {
        val appearance = AppearancePreferences(context)
        appearance.themeMode = "dark"
        appearance.language = "en"
        val settings = ManagerSettingsStore(context)
        settings.settings = ManagerSettings(false, 15, 90)
        val before = SettingsBackup.current(context)

        // Truncated, wrong-schema and out-of-domain documents never reach a write.
        val good = BackupCodec.encode(before)
        assertThrows(IllegalArgumentException::class.java) { BackupCodec.decode(good.dropLast(4)) }
        assertNotNull(before.copy(schema = 0).validate())
        assertNotNull(before.copy(appearance = mapOf("theme_mode" to "neon")).validate())

        // A corrupt durable journal blocks import and preserves its bytes.
        journalFile.writeText("{corrupt-journal")
        val incoming = before.copy(
            appearance = mapOf("theme_mode" to "light", "language" to "zh", "navigation_style" to "standard"),
        )
        assertEquals(BackupRestore.UNREADABLE, SettingsBackup.recover(context))
        assertEquals(
            BackupRestore.UNREADABLE,
            SettingsBackup.apply(context, incoming, setOf(BackupDocument.Section.APPEARANCE), before),
        )
        assertEquals("{corrupt-journal", journalFile.readText())
        assertEquals("dark", AppearancePreferences(context).themeMode)

        // A valid interrupted journal restores the complete previous snapshot; retry is idempotent.
        journalFile.writeText(BackupJournalCodec.encode(BackupJournal(startedAt = "2026-12-20T00:00:00Z", previous = before)))
        appearance.themeMode = "light"
        appearance.language = "zh"
        appearance.navigationStyle = "standard"
        settings.settings = ManagerSettings(true, 45, 200)
        assertEquals(BackupRestore.RECOVERED, SettingsBackup.recover(context))
        assertEquals(before.appearance, SettingsBackup.current(context).appearance)
        assertEquals(before.settings, SettingsBackup.current(context).settings)
        assertFalse(journalFile.exists())
        assertNull(SettingsBackup.recover(context))
    }
}
