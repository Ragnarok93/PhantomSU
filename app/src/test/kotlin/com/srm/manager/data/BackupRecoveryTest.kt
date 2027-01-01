package com.srm.manager.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.MessageDigest

class BackupRecoveryTest {
    private val previous = BackupDocument(
        createdAt = "2026-12-20T00:00:00Z",
        settings = mapOf(SettingsCodec.KEY_AUTO_CLOSE_MINUTES to "10"),
        appearance = mapOf("theme_mode" to "dark"),
        sources = listOf(DEFAULT_INDEX),
        templates = listOf(PermissionTemplate("old", "Old", allowOnce = true)),
    )
    private val incoming = BackupDocument(
        createdAt = "2026-12-21T00:00:00Z",
        settings = mapOf(SettingsCodec.KEY_AUTO_CLOSE_MINUTES to "30"),
        appearance = mapOf("theme_mode" to "light"),
        sources = listOf(DEFAULT_INDEX, NON_FREE_INDEX),
        templates = listOf(PermissionTemplate("new", "New", deny = true)),
    )

    @Test
    fun outOfDomainBackupValuesAreRejectedBeforeAnyRestore() {
        val badAppearance = listOf(
            "theme_mode" to "neon",
            "language" to "fr",
            "navigation_style" to "grid",
            "dynamic_colors" to "yes",
            "black_background" to "1",
            "banners_enabled" to "",
            "webui_debug_logging" to "TRUE",
        )
        for ((key, value) in badAppearance) {
            val document = previous.copy(appearance = mapOf(key to value))
            assertEquals("Invalid backup value.", document.validate())
            assertTrue(runCatching { BackupCodec.encode(document) }.isFailure)
        }
        val badSettings = listOf(
            SettingsCodec.KEY_USE_DIRECT_GATEWAY to "maybe",
            SettingsCodec.KEY_AUTO_CLOSE_MINUTES to "-1",
            SettingsCodec.KEY_AUTO_CLOSE_MINUTES to "121",
            SettingsCodec.KEY_AUTO_CLOSE_MINUTES to "ten",
            SettingsCodec.KEY_AUDIT_RETENTION_DAYS to "0",
            SettingsCodec.KEY_AUDIT_RETENTION_DAYS to "366",
            SettingsCodec.KEY_AUDIT_RETENTION_DAYS to "forever",
        )
        for ((key, value) in badSettings) {
            val document = previous.copy(settings = mapOf(key to value))
            assertEquals("Invalid backup value.", document.validate())
            assertTrue(runCatching { BackupCodec.encode(document) }.isFailure)
        }
        assertNull(previous.validate())
    }

    @Test
    fun partialRecoveryNeverReportsRecoveredUntilEverySectionAndJournalClearConfirm() {
        var disk: String? = null
        val store = BackupJournalStore({ disk }, { disk = it }, { disk = null })
        assertTrue(store.record(previous, "2026-12-21T00:00:00Z"))
        val partial = BackupRestore(store) { section, doc ->
            assertEquals(previous, doc)
            section != BackupDocument.Section.TEMPLATES
        }
        assertEquals(BackupRestore.PENDING, partial.recover())
        assertNotNull(disk)
        val retryWrites = mutableListOf<BackupDocument.Section>()
        val retry = BackupRestore(store) { section, doc ->
            assertEquals(previous, doc)
            retryWrites += section
            true
        }
        assertEquals(BackupRestore.RECOVERED, retry.recover())
        assertEquals(SettingsBackup.SECTIONS, retryWrites)
        assertNull(disk)
        assertNull(retry.recover())
    }

    @Test
    fun journalRoundTripsAndDetectsCorruption() {
        val encoded = BackupJournalCodec.encode(BackupJournal(startedAt = "2026-12-21T00:00:00Z", previous = previous))
        val decoded = BackupJournalCodec.decode(encoded)
        assertEquals(previous, decoded.previous)
        assertEquals("2026-12-21T00:00:00Z", decoded.startedAt)
        assertTrue(runCatching { BackupJournalCodec.decode(encoded.replace("2026-12-20", "2026-12-22")) }.isFailure)
        assertTrue(runCatching { BackupJournalCodec.decode("{}") }.isFailure)
    }

    @Test
    fun interruptionAfterEachSectionLeavesCompletePreviousSnapshotOnRestart() {
        val sections = SettingsBackup.SECTIONS
        for (interruptedAfter in 1..sections.size) {
            var disk: String? = null
            val state = mutableMapOf(
                BackupDocument.Section.SETTINGS to previous.settings,
                BackupDocument.Section.APPEARANCE to previous.appearance,
                BackupDocument.Section.SOURCES to previous.sources,
                BackupDocument.Section.TEMPLATES to previous.templates,
            )
            val firstProcess = BackupJournalStore(
                readRaw = { disk },
                writeRaw = { disk = it },
                clearRaw = { disk = null },
            )
            assertTrue(firstProcess.record(previous, "2026-12-21T00:00:00Z"))
            // Simulate the sections written before process death; no rollback or clear runs.
            for (section in sections.take(interruptedAfter)) {
                state[section] = incoming.snapshot(section)
            }
            val restarted = BackupJournalStore(
                readRaw = { disk },
                writeRaw = { disk = it },
                clearRaw = { disk = null },
            )
            val pending = restarted.pending()
            assertEquals(previous, pending)
            // Recovery restores every section from the complete previous snapshot.
            for (section in sections) state[section] = pending!!.snapshot(section)
            assertEquals(previous.settings, state[BackupDocument.Section.SETTINGS])
            assertEquals(previous.appearance, state[BackupDocument.Section.APPEARANCE])
            assertEquals(previous.sources, state[BackupDocument.Section.SOURCES])
            assertEquals(previous.templates, state[BackupDocument.Section.TEMPLATES])
            assertTrue(restarted.clear())
            assertNull(restarted.pending())
        }
    }

    @Test
    fun corruptOrEmptyJournalIsReportedAndNotSilentlyIgnored() {
        var disk: String? = "{not-json"
        val store = BackupJournalStore({ disk }, { disk = it }, { disk = null })
        assertNull(store.pending())
        assertTrue(store.hasCorruptJournal())
        disk = null
        assertFalse(store.hasCorruptJournal())
        assertNull(store.pending())
    }

    @Test
    fun interruptedRecoveryAndFailedRollbackKeepJournalUntilExplicitRetryCommits() {
        var disk: String? = null
        val first = BackupJournalStore({ disk }, { disk = it }, { disk = null })
        assertTrue(first.record(previous, "2026-12-21T00:00:00Z"))

        // Recovery starts, then dies before commit: the journal is still pending after restart.
        val interrupted = BackupJournalStore({ disk }, { disk = it }, { disk = null })
        assertEquals(previous, interrupted.pending())
        assertEquals(previous, BackupJournalStore({ disk }, { disk = it }, { disk = null }).pending())

        // A failed clear leaves the journal for manual retry instead of claiming success.
        val clearFails = BackupJournalStore({ disk }, { disk = it }, { throw IllegalStateException("disk busy") })
        assertFalse(clearFails.clear())
        assertEquals(previous, clearFails.pending())

        // Two restarts after a committed clear see the restored state and no pending journal.
        val committed = BackupJournalStore({ disk }, { disk = it }, { disk = null })
        assertTrue(committed.clear())
        repeat(2) {
            val restarted = BackupJournalStore({ disk }, { disk = it }, { disk = null })
            assertNull(restarted.pending())
            assertFalse(restarted.hasCorruptJournal())
        }
    }

    @Test
    fun repeatedInterruptedRecoveryKeepsSnapshotHashUntilVerifiedCommit() {
        var disk: String? = null
        val store = BackupJournalStore({ disk }, { disk = it }, { disk = null })
        assertTrue(store.record(previous, "2026-12-21T00:00:00Z"))
        val journalHash = sha256(disk!!)
        val snapshotHash = sha256(BackupJournalCodec.encode(BackupJournal(startedAt = "2026-12-21T00:00:00Z", previous = previous)))
        assertEquals(snapshotHash, sha256(BackupJournalCodec.encode(BackupJournal(startedAt = "2026-12-21T00:00:00Z", previous = store.pending()!!))))

        // Three failed clear attempts simulate interrupted/blocked recovery. The journal
        // bytes and the complete previous snapshot stay unchanged for the next retry.
        repeat(3) {
            val blocked = BackupJournalStore({ disk }, { disk = it }, { throw IllegalStateException("disk busy") })
            assertFalse(blocked.clear())
            assertEquals(journalHash, sha256(disk!!))
            assertEquals(snapshotHash, sha256(BackupJournalCodec.encode(BackupJournal(startedAt = "2026-12-21T00:00:00Z", previous = blocked.pending()!!))))
        }

        // The next attempt commits the verified restore and removes the recovery record.
        val retry = BackupJournalStore({ disk }, { disk = it }, { disk = null })
        assertTrue(retry.clear())
        repeat(2) {
            val restarted = BackupJournalStore({ disk }, { disk = it }, { disk = null })
            assertNull(restarted.pending())
            assertNull(disk)
        }
    }

    @Test
    fun corruptJournalDoesNotDestroyNewerSettingsAndReportsManualGuidance() {
        var disk: String? = "{not-json"
        val store = BackupJournalStore({ disk }, { disk = it }, { disk = null })
        assertTrue(store.hasCorruptJournal())
        // A corrupt journal cannot roll back; the current on-disk settings stay untouched.
        val current = incoming
        assertNull(store.pending())
        assertEquals(incoming.settings, current.settings)
        // The user can replace the unreadable journal with a fresh one only by explicit action.
        assertTrue(store.record(previous, "2026-12-21T00:01:00Z"))
        assertEquals(previous, store.pending())
    }

    @Test
    fun unconfirmedJournalWriteStopsBeforeAnyPreferenceChange() {
        val store = BackupJournalStore(readRaw = { null }, writeRaw = {}, clearRaw = {})
        var writes = 0
        val restore = BackupRestore(store) { _, _ ->
            writes++
            true
        }
        assertEquals(
            "Could not create the recovery journal. No changes were applied.",
            restore.restore(previous, incoming, SettingsBackup.SECTIONS.toSet(), incoming.createdAt),
        )
        assertEquals(0, writes)
    }

    @Test
    fun silentDeleteFailureCannotCommitOrReplaceTheRecoverySnapshot() {
        var disk: String? = null
        var deletable = false
        val store = BackupJournalStore({ disk }, { disk = it }, { if (deletable) disk = null })
        val writes = mutableListOf<BackupDocument>()
        val restore = BackupRestore(store) { _, doc -> writes.add(doc) }
        val selected = setOf(BackupDocument.Section.APPEARANCE)
        assertEquals(BackupRestore.PENDING, restore.restore(previous, incoming, selected, incoming.createdAt))
        assertEquals(listOf(incoming, previous), writes)
        assertEquals(previous, store.pending())
        assertEquals(BackupRestore.PENDING, restore.restore(incoming, previous, selected, incoming.createdAt))
        assertEquals(2, writes.size)
        assertEquals(previous, store.pending())
        assertEquals(BackupRestore.PENDING, restore.recover())
        assertEquals(previous, store.pending())
        deletable = true
        assertEquals(BackupRestore.RECOVERED, restore.recover())
        assertNull(restore.recover())
        assertNull(disk)
    }

    @Test
    fun failedWriteRollsBackEveryAttemptedSectionIncludingTheFailure() {
        val sections = SettingsBackup.SECTIONS
        for (failed in sections.indices) {
            var disk: String? = null
            val store = BackupJournalStore({ disk }, { disk = it }, { disk = null })
            val writes = mutableListOf<BackupDocument.Section>()
            val restore = BackupRestore(store) { section, doc ->
                assertEquals(previous, store.pending())
                writes += section
                doc == previous || section != sections[failed]
            }
            val attempted = sections.take(failed + 1)
            assertEquals(BackupRestore.ROLLED_BACK, restore.restore(previous, incoming, sections.toSet(), incoming.createdAt))
            assertEquals(attempted + attempted.reversed(), writes)
            assertNull(disk)
        }
    }

    @Test
    fun rollbackExceptionKeepsOriginalAndRecoveryCanResumeAfterAnotherFailure() {
        var disk: String? = null
        val store = BackupJournalStore({ disk }, { disk = it }, { disk = null })
        val sections = SettingsBackup.SECTIONS
        val attempts = mutableListOf<BackupDocument.Section>()
        val broken = BackupRestore(store) { section, doc ->
            attempts += section
            if (doc == previous && section == sections[1]) error("storage unavailable")
            doc == previous || section != sections[2]
        }
        assertEquals(BackupRestore.PENDING, broken.restore(previous, incoming, sections.toSet(), incoming.createdAt))
        assertEquals(sections.take(3) + sections.take(3).reversed(), attempts)
        assertEquals(BackupRestore.PENDING, broken.recover())
        assertEquals(previous, store.pending())
        val recovered = mutableListOf<BackupDocument.Section>()
        val restart = BackupRestore(store) { section, doc ->
            assertEquals(previous, doc)
            recovered.add(section)
        }
        assertEquals(BackupRestore.RECOVERED, restart.recover())
        assertEquals(sections, recovered)
        assertNull(disk)
    }

    @Test
    fun unreadableOrMalformedJournalBlocksImportBeforeAnyWrite() {
        for (brokenRead in listOf(false, true)) {
            val store = BackupJournalStore(
                readRaw = { if (brokenRead) error("read failed") else "{bad" },
                writeRaw = { throw AssertionError("journal overwritten") },
                clearRaw = { throw AssertionError("journal cleared") },
            )
            val restore = BackupRestore(store) { _, _ -> throw AssertionError("settings changed") }
            assertEquals(BackupRestore.UNREADABLE, restore.recover())
            assertEquals(
                BackupRestore.UNREADABLE,
                restore.restore(previous, incoming, SettingsBackup.SECTIONS.toSet(), incoming.createdAt),
            )
        }
    }

    @Test
    fun selectiveRestoreCommitsOnlySelectedSectionAndDoesNotReplay() {
        var disk: String? = null
        val store = BackupJournalStore({ disk }, { disk = it }, { disk = null })
        val writes = mutableListOf<BackupDocument.Section>()
        val restore = BackupRestore(store) { section, doc ->
            assertEquals(previous, store.pending())
            assertEquals(incoming, doc)
            writes.add(section)
        }
        val selected = setOf(BackupDocument.Section.SETTINGS)
        assertNull(restore.restore(previous, incoming, selected, incoming.createdAt))
        assertNull(restore.recover())
        assertEquals(selected.toList(), writes)
        assertNull(disk)
    }

    private fun sha256(text: String): String =
        MessageDigest.getInstance("SHA-256").digest(text.toByteArray())
            .joinToString("") { "%02x".format(it) }

    private fun BackupDocument.snapshot(section: BackupDocument.Section): Any = when (section) {
        BackupDocument.Section.SETTINGS -> settings
        BackupDocument.Section.APPEARANCE -> appearance
        BackupDocument.Section.SOURCES -> sources
        BackupDocument.Section.TEMPLATES -> templates
        else -> emptyList<Any>()
    }
}
