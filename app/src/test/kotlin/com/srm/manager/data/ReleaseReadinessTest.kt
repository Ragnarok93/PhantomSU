package com.srm.manager.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ReleaseReadinessTest {
    @Test
    fun settingsBackupRoundTripsRepositoryStateWithoutPrivilegedRecords() {
        val sources = listOf(
            CatalogSource(DEFAULT_INDEX, enabled = true),
            CatalogSource(NON_FREE_INDEX, enabled = false),
            CatalogSource("https://example.org/modules.json", enabled = true),
        )
        val document = BackupDocument(
            createdAt = "2026-12-20T12:00:00Z",
            settings = mapOf(SettingsCodec.KEY_AUTO_CLOSE_MINUTES to "15"),
            appearance = mapOf("theme_mode" to "dark"),
            sources = sources.map { it.url },
            sourceConfig = encodeSources(sources),
            templates = listOf(PermissionTemplate("local", "Local", deny = true)),
        )
        val decoded = BackupCodec.decode(BackupCodec.encode(document))
        assertEquals(document, decoded)
        assertEquals(sources, decodeSources(decoded.sourceConfig))
        assertTrue(decoded.authorizations.isEmpty())
        assertTrue(decoded.modules.isEmpty())
        assertTrue(decoded.previewDiff(decoded.copy(sourceConfig = encodeSources(defaultSources))).isNotEmpty())
    }

    @Test
    fun backupRejectsMalformedRepositoryConfigurationAndCredentials() {
        val base = BackupDocument(sources = listOf(DEFAULT_INDEX))
        assertThrows(IllegalArgumentException::class.java) {
            BackupCodec.encode(base.copy(sourceConfig = "+http://insecure.example.org/index.json"))
        }
        assertThrows(IllegalArgumentException::class.java) {
            BackupCodec.encode(base.copy(sourceConfig = "not-a-source"))
        }
        assertThrows(IllegalArgumentException::class.java) {
            BackupCodec.encode(base.copy(appearance = mapOf("session_token" to "secret")))
        }
    }

    @Test
    fun catalogParsesUpdateDateAndComparesInstalledVersions() {
        val modules = parseIndex(
            """[
              {"name":"Older","version":"1.0.0","updatedAt":"2026-01-01T00:00:00Z","repoUrl":"https://example.org/older"},
              {"name":"Newer","version":"2.0.0","updatedAt":"2026-06-01T00:00:00Z","repoUrl":"https://example.org/newer"}
            ]""",
        )
        assertEquals("2026-06-01T00:00:00Z", modules.first { it.name == "Newer" }.updatedAt)
        val rows = catalogRows(
            listOf(CatalogResult(defaultSources.first(), modules)),
            selected = null, query = "", sort = CatalogSort.UPDATED,
        )
        assertEquals("Newer", rows.first().module.name)
        val installed = listOf(ModuleInfo("Older", "enabled", "0.9.0"))
        assertEquals("Update available", installedStatus(modules.first { it.name == "Older" }, installed))
        assertEquals("Installed", installedStatus(modules.first { it.name == "Older" }, listOf(ModuleInfo("Older", "enabled", "1.0.0"))))
        assertNull(installedStatus(modules.first { it.name == "Newer" }, installed))
        assertNull(installedStatus(modules.first { it.name == "Older" }, null))
    }

    @Test
    fun catalogResultCarriesLiveAndCachedSyncTimes() {
        val source = CatalogSource("https://example.org/modules.json")
        val raw = """[{"name":"Yarrow","repoUrl":"https://example.org/y"}]"""
        val live = loadCatalog(source, { raw }, { "" }, {}, now = { 1_000L }, cacheTime = { 500L })
        assertFalse(live.cached)
        assertEquals(1_000L, live.syncedAt)
        val cached = loadCatalog(source, { throw java.io.IOException() }, { raw }, {}, now = { 2_000L }, cacheTime = { 500L })
        assertTrue(cached.cached)
        assertEquals(500L, cached.syncedAt)
        val missing = loadCatalog(source, { throw java.io.IOException() }, { "" }, {}, now = { 2_000L }, cacheTime = { null })
        assertNull(missing.syncedAt)
    }

    @Test
    fun diagnosticsRedactsSecretAssignmentsAndAuthorizationHeaders() {
        val text = DiagnosticsArchive.redact(
            "Authorization: Bearer abc.def.ghi password=hunter2\n" +
                "token=short123 android_id:deadbeef user@example.org com.example.app",
        )
        assertFalse(text.contains("abc.def.ghi"))
        assertFalse(text.contains("hunter2"))
        assertFalse(text.contains("short123"))
        assertFalse(text.contains("deadbeef"))
        assertFalse(text.contains("user@example.org"))
        assertFalse(text.contains("com.example.app"))
        assertTrue(text.contains("<redacted-token>"))
        assertTrue(text.contains("<redacted>"))
    }

    @Test
    fun appearanceNavigationPreferenceIsAcceptedByBackup() {
        val document = BackupDocument(appearance = mapOf("navigation_style" to "standard"))
        val decoded = BackupCodec.decode(BackupCodec.encode(document))
        assertEquals("standard", decoded.appearance["navigation_style"])
        assertThrows(IllegalArgumentException::class.java) {
            BackupCodec.encode(BackupDocument(appearance = mapOf("navigation_style" to "custom" + "x".repeat(140))))
        }
    }

    @Test
    fun sourceOrderSurvivesEncodeDecodeAndImport() {
        val custom = CatalogSource("https://example.org/modules.json")
        val ordered = listOf(custom, defaultSources.last().copy(enabled = true), defaultSources.first())
        val decoded = decodeSources(encodeSources(ordered))
        assertEquals(ordered, decoded)
        val imported = importSourceConfig(encodeSources(ordered))
        assertEquals(ordered, imported)
    }

    @Test
    fun updateMetadataIdentifiesPrereleaseChannel() {
        val stable = UpdateChecker.parseRelease(
            """{"tag_name":"v1.0","body":"Notes","html_url":"https://github.com/Ragnarok93/PhantomSU/releases/tag/v1.0","prerelease":false}""",
        )
        assertFalse(stable.prerelease)
        val pre = UpdateChecker.parseRelease(
            """{"tag_name":"v1.1-rc1","body":"RC","html_url":"https://github.com/Ragnarok93/PhantomSU/releases/tag/v1.1-rc1","prerelease":true}""",
        )
        assertTrue(pre.prerelease)
        assertEquals("1.1-rc1", pre.version)
    }
}
