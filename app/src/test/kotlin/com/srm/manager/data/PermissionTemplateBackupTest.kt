package com.srm.manager.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class PermissionTemplateBackupTest {

    private val sampleTemplate = PermissionTemplate(
        id = "read-only", name = "Read only", allowOnce = true, umountModules = true,
    )
    private val sampleBackup = BackupDocument(
        createdAt = "2026-12-20T00:00:00Z",
        settings = mapOf(SettingsCodec.KEY_AUTO_CLOSE_MINUTES to "10"),
        appearance = mapOf("theme_mode" to "dark"),
        sources = listOf(DEFAULT_INDEX),
        templates = listOf(sampleTemplate),
        authorizations = listOf(BackupAuthorization(10001, "com.example.app", true, once = true)),
        modules = listOf(BackupModule("fixture", enabled = true, removePending = false, version = "1.0")),
    )

    @Test
    fun templateCodecRoundTripsValidatesAndDuplicates() {
        val encoded = PermissionTemplateCodec.encode(listOf(sampleTemplate))
        assertEquals(listOf(sampleTemplate), PermissionTemplateCodec.decode(encoded))
        assertTrue(PermissionTemplateCodec.validate(sampleTemplate.copy(id = "../bad")) != null)
        assertTrue(PermissionTemplateCodec.validate(sampleTemplate.copy(allowTimedSeconds = -1)) != null)
        val duplicate = PermissionTemplateCodec.duplicate(sampleTemplate, setOf("read-only"))
        assertNull(PermissionTemplateCodec.validate(duplicate))
        assertEquals("read-only-copy", duplicate.id)
        val changes = PermissionTemplateCodec.differences(sampleTemplate, sampleTemplate.copy(deny = true, allowOnce = false))
        assertTrue(changes.any { it.contains("One use") })
        assertTrue(changes.any { it.contains("Deny") })
    }

    @Test
    fun templateRejectsDenyCombinedWithAnyAllowMode() {
        val base = PermissionTemplate(id = "conflict", name = "Conflict", deny = true)
        assertNull(PermissionTemplateCodec.validate(base))
        for (template in listOf(
            base.copy(allowOnce = true),
            base.copy(allowTimedSeconds = 60),
            base.copy(allowPermanent = true),
        )) {
            assertEquals(
                "A template cannot allow and deny at the same time.",
                PermissionTemplateCodec.validate(template),
            )
            assertThrows(IllegalArgumentException::class.java) {
                PermissionTemplateCodec.encode(listOf(template))
            }
        }
    }

    @Test
    fun templateRejectsMalformedUnknownAndDuplicateIds() {
        assertThrows(IllegalArgumentException::class.java) {
            PermissionTemplateCodec.decode("""{"schema":2,"templates":[]}""")
        }
        assertThrows(IllegalArgumentException::class.java) {
            PermissionTemplateCodec.decode(
                """{"schema":1,"templates":[{"id":"a","name":"A","allowOnce":true,"unknown":1}]}""",
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            PermissionTemplateCodec.decode(
                """{"schema":1,"templates":[{"id":"a","name":"A","allowOnce":true},{"id":"a","name":"B","deny":true}]}""",
            )
        }
    }

    @Test
    fun backupRoundTripsWithIntegrityAndSelectiveRestore() {
        val encoded = BackupCodec.encode(sampleBackup)
        val decoded = BackupCodec.decode(encoded)
        assertEquals(sampleBackup, decoded)
        val current = sampleBackup.copy(
            settings = emptyMap(), appearance = mapOf("theme_mode" to "light"), templates = emptyList(),
        )
        val selected = decoded.selectFrom(
            current, decoded,
            setOf(BackupDocument.Section.SETTINGS, BackupDocument.Section.TEMPLATES),
        )
        assertEquals(sampleBackup.settings, selected.settings)
        assertEquals(sampleBackup.templates, selected.templates)
        assertEquals(current.appearance, selected.appearance)
        assertTrue(decoded.previewDiff(current).isNotEmpty())
    }

    @Test
    fun backupRejectsTamperingWrongIdentitySecretsAndInvalidSchema() {
        val encoded = BackupCodec.encode(sampleBackup)
        assertThrows(IllegalArgumentException::class.java) {
            BackupCodec.decode(encoded.replace("2026-12-20", "2026-12-21"))
        }
        assertThrows(IllegalArgumentException::class.java) {
            BackupCodec.decode(encoded.replace("com.phantomsu.app", "com.other.app"))
        }
        assertThrows(IllegalArgumentException::class.java) {
            BackupCodec.encode(sampleBackup.copy(settings = mapOf("access_token" to "secret")))
        }
        assertThrows(IllegalArgumentException::class.java) {
            BackupCodec.encode(sampleBackup.copy(schema = 99))
        }
    }

    @Test
    fun diagnosticsArchiveIsRedactedAndWorksOffline() {
        val snapshot = ManagerSnapshot(
            service = ServiceState.DOWN,
            serviceDetail = "srm: cannot connect for com.example.secret /data/user/0/x",
            moduleError = "failed for com.example.secret",
            modules = listOf(ModuleInfo("fixture", "enabled", "1.0", hasAction = true)),
            policy = listOf(PolicyRule(10001, "com.example.secret", true)),
            requests = listOf(PendingRequest(1, 10001, "com.example.secret", left = "60s", want = "600s")),
            kernel = KernelInventory("4.19.113-27095354", listOf("m1", "m2")),
            sessionLive = false,
        )
        val text = DiagnosticsArchive.build(
            "0.1", 42, "SM-G986U1", "13", 33, snapshot, catalogSupported = true,
            logs = listOf("auth com.example.secret token=0123456789abcdef0123456789abcdef"),
        )
        assertTrue(text.contains("state=DOWN"))
        assertTrue(text.contains("catalogSupported=true"))
        assertTrue(text.contains("modules=1"))
        assertTrue(text.contains("pendingRequests=1"))
        assertTrue(!text.contains("com.example.secret"))
        assertTrue(!text.contains("0123456789abcdef0123456789abcdef"))
        assertTrue(text.contains("sessionInactive=true"))
        assertTrue(text.contains("[Feature availability]"))
        assertTrue(text.contains("root_grant=supported"))
        assertTrue(text.contains("module_service_reload=supported state=idle"))
        assertTrue(text.contains("kernel_profiles=unsupported"))
        assertTrue(text.contains("live_selinux_policy=unsupported"))
        assertTrue(text.contains("kernel_features=unsupported"))
        assertTrue(text.contains("secondary_users=unsupported"))
        assertTrue(!text.contains("soft_restart"))
    }

    @Test
    fun templateProvenanceComparisonAndRemoteRefreshKeepLocalCopies() {
        val remote = PermissionTemplate("remote-read", "Remote read", allowTimedSeconds = 600)
        val local = sampleTemplate.copy(version = 2)
        val remoteJson = PermissionTemplateCodec.encode(
            listOf(remote, sampleTemplate.copy(name = "Remote newer", allowOnce = false, deny = true)),
        )
        val refreshed = applyRemoteTemplates(
            listOf(local), remoteJson, "https://example.org/templates.json", "2026-12-21T00:00:00Z",
        )
        assertEquals(1, refreshed.added)
        assertEquals(0, refreshed.updated)
        assertEquals(1, refreshed.conflicts.size)
        assertTrue(refreshed.conflicts.single().contains("local copy kept"))
        val added = refreshed.templates.first { it.id == "remote-read" }
        assertEquals("remote", added.source)
        assertEquals("https://example.org/templates.json", added.sourceUrl)
        assertEquals("2026-12-21T00:00:00Z", added.lastRefreshedAt)
        val cached = TemplateCacheCodec.decode(
            TemplateCacheCodec.encode(
                TemplateCache("https://example.org/templates.json", "2026-12-21T00:00:00Z", refreshed.templates),
            ),
        )
        assertEquals(refreshed.templates, cached.templates)
        assertThrows(IllegalArgumentException::class.java) {
            TemplateCacheCodec.encode(TemplateCache("http://example.org/x", "now", emptyList()))
        }
        val comparison = compareTemplateState(sampleTemplate, sampleTemplate.copy(deny = true))
        assertTrue(!comparison.equivalent)
        assertTrue(comparison.changes.any { it.contains("Deny") })
        assertTrue(compareTemplateState(sampleTemplate, sampleTemplate).equivalent)
        assertTrue(supportedTemplateFieldSummary().contains("Unsupported fields are rejected"))
        assertTrue(compareTemplateState(local, local).equivalent)
        val unapplied = compareTemplateState(sampleTemplate, null)
        assertTrue(!unapplied.equivalent)
        assertEquals("No effective template", unapplied.effectiveSummary)
        assertTrue(unapplied.changes.isNotEmpty())
    }

    @Test
    fun backupReportsExcludedSectionsForPreviewNotice() {
        assertEquals(
            listOf(BackupDocument.Section.AUTHORIZATIONS, BackupDocument.Section.MODULES),
            sampleBackup.excludedRestoreSections(),
        )
        assertEquals(
            listOf(BackupDocument.Section.AUTHORIZATIONS),
            sampleBackup.copy(modules = emptyList()).excludedRestoreSections(),
        )
        assertEquals(
            listOf(BackupDocument.Section.MODULES),
            sampleBackup.copy(authorizations = emptyList()).excludedRestoreSections(),
        )
        assertTrue(
            sampleBackup.copy(authorizations = emptyList(), modules = emptyList())
                .excludedRestoreSections().isEmpty(),
        )
    }

    @Test
    fun backupPreviewOmitsSectionsThatAreNeverRestored() {
        val current = sampleBackup.copy(authorizations = emptyList(), modules = emptyList())
        val diff = sampleBackup.previewDiff(current)
        assertTrue(diff.none { it.contains("Authorization") || it.contains("Module inventory") })
        assertTrue(sampleBackup.previewDiff(sampleBackup.copy(settings = emptyMap())).any { it.contains("Settings") })
    }

    @Test
    fun updateCheckerParsesAndComparesVersions() {
        val release = UpdateChecker.parseRelease(
            """{"tag_name":"v0.2","body":"Notes","html_url":"https://github.com/Ragnarok93/PhantomSU/releases/tag/v0.2","assets":[]}""",
        )
        assertEquals("0.2", release.version)
        assertEquals("Notes", release.notes)
        assertTrue(release.releaseUrl != null)
        assertTrue(!release.prerelease)
        val update = kotlinx.coroutines.runBlocking {
            UpdateChecker.check("0.1") {
                """{"tag_name":"v0.2","body":"Notes","html_url":"https://github.com/Ragnarok93/PhantomSU/releases/tag/v0.2"}"""
            }
        }
        assertEquals(UpdateState.UPDATE_AVAILABLE, update.state)
        val current = kotlinx.coroutines.runBlocking {
            UpdateChecker.check("0.2") { throw java.io.IOException("offline") }
        }
        assertEquals(UpdateState.OFFLINE, current.state)
        val malformed = kotlinx.coroutines.runBlocking {
            UpdateChecker.check("0.2") { """{"tag_name":""}""" }
        }
        assertEquals(UpdateState.MISSING_METADATA, malformed.state)
        val signer = "a".repeat(64)
        assertTrue(UpdateChecker.isUpgradeCompatible(1, signer, 2, signer))
        assertTrue(!UpdateChecker.isUpgradeCompatible(2, signer, 2, signer))
        assertTrue(!UpdateChecker.isUpgradeCompatible(1, signer, 2, "b".repeat(64)))
    }
}
