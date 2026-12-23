package com.srm.manager.ui

import android.app.Activity
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.core.app.ActivityOptionsCompat
import com.ghostlock.app.R
import com.ghostlock.app.data.AppearancePreferences
import com.ghostlock.app.ui.PhantomSuTheme
import com.srm.manager.data.BackupCodec
import com.srm.manager.data.BackupDocument
import com.srm.manager.data.BackupJournal
import com.srm.manager.data.BackupJournalCodec
import com.srm.manager.data.BackupRecoveryOutcome
import com.srm.manager.data.BackupRestore
import com.srm.manager.RecoveryResult
import com.srm.manager.UiMessage
import com.srm.manager.data.SettingsBackup
import com.srm.manager.data.SettingsCodec
import com.srm.manager.data.backupRecoveryOutcome
import java.io.ByteArrayInputStream
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowToast

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class BackupScreenTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val context get() = RuntimeEnvironment.getApplication()
    private val journal get() = File(context.filesDir, "phantomsu-backup-journal.json")

    private fun label(id: Int, vararg args: Any): String = context.getString(id, *args)

    @Before
    fun clearToasts() {
        ShadowToast.reset()
    }

    private class FakeActivityResultRegistry : ActivityResultRegistry() {
        var launches = 0
        var lastContract = ""
        private var lastRequestCode = -1

        override fun <I, O> onLaunch(
            requestCode: Int,
            contract: ActivityResultContract<I, O>,
            input: I,
            options: ActivityOptionsCompat?,
        ) {
            launches++
            lastContract = contract::class.java.simpleName
            lastRequestCode = requestCode
        }

        fun cancel() {
            check(lastRequestCode >= 0)
            dispatchResult(lastRequestCode, Activity.RESULT_CANCELED, Intent())
        }

        fun deliver(uri: Uri) {
            check(lastRequestCode >= 0)
            dispatchResult(lastRequestCode, Activity.RESULT_OK, Intent().setData(uri))
        }
    }

    private class FakeRegistryOwner(registry: ActivityResultRegistry) : ActivityResultRegistryOwner {
        override val activityResultRegistry: ActivityResultRegistry = registry
    }

    private class HoldTaskDispatcher(
        private val delegate: CoroutineDispatcher,
        private val heldTask: Int,
    ) : CoroutineDispatcher() {
        private val dispatches = AtomicInteger(0)
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val threads = CopyOnWriteArrayList<String>()

        override fun dispatch(context: kotlin.coroutines.CoroutineContext, block: Runnable) {
            delegate.dispatch(context) {
                threads += Thread.currentThread().name
                if (dispatches.incrementAndGet() == heldTask) {
                    started.countDown()
                    release.await(10, TimeUnit.SECONDS)
                }
                block.run()
            }
        }
    }

    private fun setScreen(
        dispatcher: CoroutineDispatcher = Dispatchers.Unconfined,
        registry: FakeActivityResultRegistry? = null,
    ) {
        var captured: ActivityResultRegistry? = null
        composeRule.setContent {
            val content: @Composable () -> Unit = {
                BackupSettingsScreen(ioDispatcher = dispatcher)
            }
            if (registry == null) {
                content()
            } else {
                CompositionLocalProvider(
                    LocalActivityResultRegistryOwner provides FakeRegistryOwner(registry),
                ) {
                    captured = LocalActivityResultRegistryOwner.current?.activityResultRegistry
                    content()
                }
            }
        }
        composeRule.waitForIdle()
        if (registry != null) {
            composeRule.runOnIdle { assertTrue(captured === registry) }
        }
    }

    private fun clickText(text: String) {
        composeRule.onNodeWithText(text).performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
    }

    private fun registerInput(uri: Uri, text: String) {
        Shadows.shadowOf(context.contentResolver)
            .registerInputStream(uri, ByteArrayInputStream(text.toByteArray(Charsets.UTF_8)))
    }

    @Test
    fun unreadableJournalShowsErrorWithoutToastOrSettingsChange() {
        val appearance = AppearancePreferences(context)
        appearance.themeMode = "dark"
        journal.writeText("{invalid")

        setScreen()
        composeRule.waitForIdle()

        val expected = label(R.string.mgr_bak_recovery_unreadable)
        composeRule.onNodeWithText(expected)
            .assertExists()
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Error))
        assertEquals(BackupRecoveryOutcome.UNREADABLE, backupRecoveryOutcome(BackupRestore.UNREADABLE))
        assertEquals("{invalid", journal.readText())
        assertEquals("dark", AppearancePreferences(context).themeMode)
        assertEquals(0, ShadowToast.shownToastCount())
    }

    @Test
    @Config(qualifiers = "zh-rCN")
    fun unreadableJournalShowsErrorInSimplifiedChinese() {
        val appearance = AppearancePreferences(context)
        appearance.themeMode = "dark"
        journal.writeText("{invalid")
        assertEquals(label(R.string.mgr_msg_recovery_corrupt), label(R.string.mgr_bak_recovery_unreadable))

        setScreen()
        composeRule.waitForIdle()

        val expected = label(R.string.mgr_bak_recovery_unreadable)
        composeRule.onNodeWithText(expected)
            .assertExists()
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Error))
        assertEquals("{invalid", journal.readText())
        assertEquals("dark", AppearancePreferences(context).themeMode)
        assertEquals(0, ShadowToast.shownToastCount())
    }

    @Test
    fun recoveredJournalRestoresOnceAndDoesNotReplayOnRestart() {
        val appearance = AppearancePreferences(context)
        appearance.themeMode = "light"
        val previous = SettingsBackup.current(context).copy(
            appearance = SettingsBackup.current(context).appearance + ("theme_mode" to "dark"),
        )
        journal.writeText(BackupJournalCodec.encode(BackupJournal(startedAt = "2026-12-21T00:00:00Z", previous = previous)))
        val revisionBefore = AppearancePreferences.revision.value

        val shown = mutableStateOf(true)
        composeRule.setContent {
            if (shown.value) BackupSettingsScreen(ioDispatcher = Dispatchers.Unconfined)
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText(label(R.string.mgr_bak_recovered)).assertExists()
        assertEquals("dark", AppearancePreferences(context).themeMode)
        assertTrue(AppearancePreferences.revision.value > revisionBefore)
        assertFalse(journal.exists())
        assertEquals(0, ShadowToast.shownToastCount())

        composeRule.runOnIdle { shown.value = false }
        composeRule.waitForIdle()
        composeRule.runOnIdle { shown.value = true }
        composeRule.waitForIdle()

        composeRule.onNodeWithText(label(R.string.mgr_bak_recovered)).assertDoesNotExist()
        composeRule.onNodeWithText(label(R.string.mgr_bak_recovery_unreadable)).assertDoesNotExist()
        assertEquals("dark", AppearancePreferences(context).themeMode)
        assertEquals(0, ShadowToast.shownToastCount())
    }

    @Test
    fun importCancellationLeavesSettingsUnchanged() {
        val registry = FakeActivityResultRegistry()
        val themeBefore = AppearancePreferences(context).themeMode
        setScreen(registry = registry)
        composeRule.onNodeWithText(label(R.string.mgr_bak_import_settings)).assertIsEnabled()
        clickText(label(R.string.mgr_bak_import_settings))
        assertEquals(1, registry.launches)
        assertEquals("OpenDocument", registry.lastContract)
        registry.cancel()
        composeRule.waitForIdle()

        composeRule.onNodeWithText(label(R.string.mgr_bak_import_cancelled)).assertExists()
        composeRule.onNodeWithText(label(R.string.mgr_bak_restore_title)).assertDoesNotExist()
        assertEquals(themeBefore, AppearancePreferences(context).themeMode)
        assertEquals(0, ShadowToast.shownToastCount())
    }

    @Test
    fun selectiveAppearanceRestoreUpdatesAppearanceOnlyAndShowsToast() {
        val registry = FakeActivityResultRegistry()
        val before = SettingsBackup.current(context)
        val newTheme = if (before.appearance["theme_mode"] == "dark") "light" else "dark"
        val newAutoClose = if (before.settings[SettingsCodec.KEY_AUTO_CLOSE_MINUTES] == "30") "45" else "30"
        val incoming = before.copy(
            appearance = before.appearance + ("theme_mode" to newTheme),
            settings = before.settings + (SettingsCodec.KEY_AUTO_CLOSE_MINUTES to newAutoClose),
        )
        val uri = Uri.parse("content://com.srm.manager.test/backup.json")
        registerInput(uri, BackupCodec.encode(incoming))
        setScreen(registry = registry)
        composeRule.waitForIdle()

        composeRule.onNodeWithText(label(R.string.mgr_bak_import_settings)).assertIsEnabled()
        clickText(label(R.string.mgr_bak_import_settings))
        assertEquals("OpenDocument", registry.lastContract)
        registry.deliver(uri)
        composeRule.waitForIdle()
        composeRule.onNodeWithText(label(R.string.mgr_bak_restore_title)).assertExists()

        val settingsLabel = label(R.string.mgr_bak_section_settings, incoming.settings.size)
        composeRule.onNodeWithText(settingsLabel).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText(settingsLabel).assertIsOff()
        val revisionBefore = AppearancePreferences.revision.value
        clickText(label(R.string.mgr_bak_restore_selected))
        composeRule.waitForIdle()

        composeRule.onNodeWithText(label(R.string.mgr_bak_restored)).assertExists()
        assertEquals(newTheme, AppearancePreferences(context).themeMode)
        assertEquals(before.settings, SettingsBackup.current(context).settings)
        assertTrue(AppearancePreferences.revision.value > revisionBefore)
        assertFalse(journal.exists())
        assertEquals(1, ShadowToast.shownToastCount())
        assertEquals(label(R.string.mgr_bak_restored_toast), ShadowToast.getTextOfLatestToast())
    }

    @Test
    fun staleAppearancePreviewPreservesNewerValueUntilReviewedAgain() {
        val registry = FakeActivityResultRegistry()
        val prefs = AppearancePreferences(context)
        prefs.themeMode = "system"
        val before = SettingsBackup.current(context)
        val incoming = before.copy(appearance = before.appearance + ("theme_mode" to "dark"))
        val uri = Uri.parse("content://com.srm.manager.test/theme.json")
        registerInput(uri, BackupCodec.encode(incoming))
        setScreen(registry = registry)
        clickText(label(R.string.mgr_bak_import_settings))
        registry.deliver(uri)
        composeRule.waitForIdle()
        composeRule.onNodeWithText(label(R.string.mgr_bak_restore_title)).assertExists()
        prefs.themeMode = "light"
        clickText(label(R.string.mgr_bak_restore_selected))
        composeRule.onNodeWithText(label(R.string.mgr_bak_stale_preview))
            .assertExists()
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Error))
        assertEquals("light", prefs.themeMode)
        assertFalse(journal.exists())
        assertEquals(0, ShadowToast.shownToastCount())

        registerInput(uri, BackupCodec.encode(incoming))
        clickText(label(R.string.mgr_bak_import_settings))
        registry.deliver(uri)
        composeRule.waitForIdle()
        clickText(label(R.string.mgr_bak_restore_selected))
        assertEquals("dark", prefs.themeMode)
        assertEquals(1, ShadowToast.shownToastCount())
    }

    @Test
    fun emptyDocumentDoesNotSelectAllSections() {
        val registry = FakeActivityResultRegistry()
        val uri = Uri.parse("content://com.srm.manager.test/empty.json")
        registerInput(uri, BackupCodec.encode(BackupDocument(createdAt = "2026-12-23T00:00:00Z")))
        setScreen(registry = registry)
        clickText(label(R.string.mgr_bak_import_settings))
        registry.deliver(uri)
        composeRule.waitForIdle()
        composeRule.onNodeWithText(label(R.string.mgr_bak_restore_selected)).assertIsNotEnabled()
        assertFalse(journal.exists())
        assertEquals(0, ShadowToast.shownToastCount())
    }

    @Test
    fun unrelatedChangeDoesNotInvalidateSelectedSection() {
        val prefs = AppearancePreferences(context)
        val reviewed = SettingsBackup.current(context)
        val incoming = reviewed.copy(settings = reviewed.settings + (SettingsCodec.KEY_AUTO_CLOSE_MINUTES to "30"))
        prefs.themeMode = if (prefs.themeMode == "dark") "light" else "dark"
        val newer = prefs.themeMode
        val result = SettingsBackup.apply(context, incoming, setOf(BackupDocument.Section.SETTINGS), reviewed)
        assertTrue(result == null)
        assertEquals(newer, prefs.themeMode)
        assertEquals("30", SettingsBackup.current(context).settings[SettingsCodec.KEY_AUTO_CLOSE_MINUTES])
        assertFalse(journal.exists())
    }

    @Test
    fun remountWithOpenPreviewDoesNotLaunchImportAgain() {
        val registry = FakeActivityResultRegistry()
        val before = SettingsBackup.current(context)
        val incoming = before.copy(
            appearance = before.appearance + (
                "theme_mode" to if (before.appearance["theme_mode"] == "dark") "light" else "dark"
                ),
        )
        val uri = Uri.parse("content://com.srm.manager.test/backup.json")
        registerInput(uri, BackupCodec.encode(incoming))
        val shown = mutableStateOf(true)
        composeRule.setContent {
            if (shown.value) {
                CompositionLocalProvider(
                    LocalActivityResultRegistryOwner provides FakeRegistryOwner(registry),
                ) {
                    BackupSettingsScreen(ioDispatcher = Dispatchers.Unconfined)
                }
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText(label(R.string.mgr_bak_import_settings)).assertIsEnabled()
        clickText(label(R.string.mgr_bak_import_settings))
        registry.deliver(uri)
        composeRule.waitForIdle()
        composeRule.onNodeWithText(label(R.string.mgr_bak_restore_title)).assertExists()
        assertEquals(1, registry.launches)

        composeRule.runOnIdle { shown.value = false }
        composeRule.waitForIdle()
        composeRule.runOnIdle { shown.value = true }
        composeRule.waitForIdle()

        assertEquals(1, registry.launches)
        composeRule.onNodeWithText(label(R.string.mgr_bak_restore_title)).assertDoesNotExist()
        assertEquals(before.appearance, SettingsBackup.current(context).appearance)
        assertEquals(0, ShadowToast.shownToastCount())
    }

    @Test
    fun importWithUnreadableJournalFailsWithoutSuccessToast() {
        val registry = FakeActivityResultRegistry()
        val appearance = AppearancePreferences(context)
        appearance.themeMode = "dark"
        journal.writeText("{invalid")
        val incoming = SettingsBackup.current(context).copy(
            appearance = SettingsBackup.current(context).appearance + ("theme_mode" to "light"),
        )
        val uri = Uri.parse("content://com.srm.manager.test/backup.json")
        registerInput(uri, BackupCodec.encode(incoming))
        setScreen(registry = registry)
        composeRule.waitForIdle()
        composeRule.onNodeWithText(label(R.string.mgr_bak_import_settings)).assertIsEnabled()
        clickText(label(R.string.mgr_bak_import_settings))
        registry.deliver(uri)
        composeRule.waitForIdle()
        composeRule.onNodeWithText(label(R.string.mgr_bak_restore_title)).assertExists()
        clickText(label(R.string.mgr_bak_restore_selected))
        composeRule.waitForIdle()

        composeRule.onNodeWithText(label(R.string.mgr_bak_recovery_unreadable))
            .assertExists()
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Error))
        composeRule.onNodeWithText(label(R.string.mgr_bak_restored)).assertDoesNotExist()
        assertEquals("dark", AppearancePreferences(context).themeMode)
        assertEquals("{invalid", journal.readText())
        assertEquals(0, ShadowToast.shownToastCount())
    }

    @Test
    fun slowRecoveryShowsProgressOffMainThreadAndBlocksActions() {
        val executor = Executors.newSingleThreadExecutor()
        val io = executor.asCoroutineDispatcher()
        val hold = HoldTaskDispatcher(io, heldTask = 1)
        val mainThread = Thread.currentThread().name
        val registry = FakeActivityResultRegistry()
        try {
            setScreen(dispatcher = hold, registry = registry)
            composeRule.waitForIdle()
            assertTrue(hold.started.await(5, TimeUnit.SECONDS))
            composeRule.waitForIdle()

            assertTrue(hold.threads.isNotEmpty())
            assertNotEquals(mainThread, hold.threads.first())
            composeRule.onNodeWithText(label(R.string.mgr_action_working)).assertExists()
            composeRule.onNodeWithText(label(R.string.mgr_bak_export_settings)).assertIsNotEnabled()
            composeRule.onNodeWithText(label(R.string.mgr_bak_import_settings)).assertIsNotEnabled()
            composeRule.onNodeWithText(label(R.string.mgr_bak_contents_title)).assertDoesNotExist()
            assertEquals(0, registry.launches)
        } finally {
            hold.release.countDown()
        }
        try {
            composeRule.waitUntil(5_000) {
                composeRule.onAllNodesWithText(label(R.string.mgr_bak_contents_title))
                    .fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithText(label(R.string.mgr_action_working)).assertDoesNotExist()
            composeRule.onNodeWithText(label(R.string.mgr_bak_export_settings)).assertIsEnabled()
        } finally {
            io.close()
            executor.shutdownNow()
        }
    }

    @Test
    fun slowImportShowsProgressAndBlocksCompetingActions() {
        val executor = Executors.newSingleThreadExecutor()
        val io = executor.asCoroutineDispatcher()
        val hold = HoldTaskDispatcher(io, heldTask = 2)
        val registry = FakeActivityResultRegistry()
        val before = SettingsBackup.current(context)
        val incoming = before.copy(
            appearance = before.appearance + (
                "theme_mode" to if (before.appearance["theme_mode"] == "dark") "light" else "dark"
                ),
        )
        val uri = Uri.parse("content://com.srm.manager.test/backup.json")
        registerInput(uri, BackupCodec.encode(incoming))
        try {
            setScreen(dispatcher = hold, registry = registry)
            composeRule.waitForIdle()
            composeRule.onNodeWithText(label(R.string.mgr_bak_contents_title)).assertExists()

            clickText(label(R.string.mgr_bak_import_settings))
            composeRule.runOnIdle { registry.deliver(uri) }
            assertTrue(hold.started.await(5, TimeUnit.SECONDS))
            composeRule.waitForIdle()

            composeRule.onNodeWithText(label(R.string.mgr_action_working)).assertExists()
            composeRule.onNodeWithText(label(R.string.mgr_bak_export_settings)).assertIsNotEnabled()
            composeRule.onNodeWithText(label(R.string.mgr_bak_import_settings)).assertIsNotEnabled()
            composeRule.onNodeWithText(label(R.string.mgr_bak_restore_title)).assertDoesNotExist()
            assertEquals(1, registry.launches)
        } finally {
            hold.release.countDown()
        }
        try {
            composeRule.waitUntil(5_000) {
                composeRule.onAllNodesWithText(label(R.string.mgr_bak_restore_title))
                    .fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithText(label(R.string.mgr_bak_restore_title)).assertExists()
            composeRule.onNodeWithText(label(R.string.mgr_action_working)).assertDoesNotExist()
        } finally {
            io.close()
            executor.shutdownNow()
        }
    }

    @Test
    fun recoveryOutcomeAndNoticeStringsAgree() {
        assertEquals(BackupRecoveryOutcome.NONE, backupRecoveryOutcome(null))
        assertEquals(BackupRecoveryOutcome.RECOVERED, backupRecoveryOutcome(BackupRestore.RECOVERED))
        assertEquals(BackupRecoveryOutcome.PENDING, backupRecoveryOutcome(BackupRestore.PENDING))
        assertEquals(BackupRecoveryOutcome.UNREADABLE, backupRecoveryOutcome(BackupRestore.UNREADABLE))
        assertEquals(BackupRecoveryOutcome.FAILED, backupRecoveryOutcome("Could not open journal"))
        assertEquals(label(R.string.mgr_bak_recovered), label(R.string.mgr_msg_recovery_recovered))
        assertEquals(label(R.string.mgr_bak_recovery_unreadable), label(R.string.mgr_msg_recovery_corrupt))
        assertTrue(label(R.string.mgr_bak_recovery_pending).isNotBlank())
    }

    @Test
    fun managerRecoveryNoticesMatchBackupScreen() {
        val observed = mutableMapOf<RecoveryResult, Pair<String, Boolean>>()
        composeRule.setContent {
            for (result in RecoveryResult.values()) {
                val message = UiMessage.Recovery(result)
                observed[result] = uiMessageText(message) to uiMessageIsError(message)
            }
        }
        composeRule.waitForIdle()
        assertEquals(label(R.string.mgr_bak_recovered) to false, observed[RecoveryResult.RECOVERED])
        assertEquals(label(R.string.mgr_bak_recovery_unreadable) to true, observed[RecoveryResult.CORRUPT_JOURNAL])
        assertEquals(label(R.string.mgr_bak_recovery_pending) to true, observed[RecoveryResult.PENDING])
        assertEquals(label(R.string.mgr_msg_recovery_failed) to true, observed[RecoveryResult.FAILED])
    }

    @Test
    @Config(qualifiers = "zh-rCN")
    fun chineseRecoveryNoticeStringsAgree() {
        assertEquals(label(R.string.mgr_bak_recovered), label(R.string.mgr_msg_recovery_recovered))
        assertEquals(label(R.string.mgr_bak_recovery_unreadable), label(R.string.mgr_msg_recovery_corrupt))
        assertTrue(label(R.string.mgr_bak_recovery_pending).isNotBlank())
    }

    @Test
    fun appearanceRestoreBumpsRevisionAndRefreshesHostTheme() {
        val appearance = AppearancePreferences(context)
        appearance.themeMode = "light"
        var observed: Color? = null
        composeRule.setContent {
            PhantomSuTheme {
                observed = MaterialTheme.colorScheme.background
            }
        }
        composeRule.waitForIdle()
        val initial = composeRule.runOnIdle { observed }
        val revisionBefore = AppearancePreferences.revision.value
        composeRule.runOnIdle {
            assertTrue(appearance.restoreBackup(mapOf("theme_mode" to "dark")))
        }
        composeRule.waitForIdle()

        assertEquals("dark", AppearancePreferences(context).themeMode)
        assertEquals(revisionBefore + 1, AppearancePreferences.revision.value)
        composeRule.runOnIdle {
            assertTrue(observed != initial)
        }
        val afterRestore = AppearancePreferences.revision.value
        composeRule.runOnIdle { assertTrue(appearance.restoreBackup(emptyMap())) }
        assertEquals(afterRestore, AppearancePreferences.revision.value)
    }
}
