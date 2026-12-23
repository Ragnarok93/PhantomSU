package com.srm.manager.data

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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
}
