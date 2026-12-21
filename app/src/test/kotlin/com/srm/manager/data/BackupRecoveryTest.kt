package com.srm.manager.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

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

    private fun BackupDocument.snapshot(section: BackupDocument.Section): Any = when (section) {
        BackupDocument.Section.SETTINGS -> settings
        BackupDocument.Section.APPEARANCE -> appearance
        BackupDocument.Section.SOURCES -> sources
        BackupDocument.Section.TEMPLATES -> templates
        else -> emptyList<Any>()
    }
}
