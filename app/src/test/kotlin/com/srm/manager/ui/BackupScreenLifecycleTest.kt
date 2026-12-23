package com.srm.manager.ui

import android.app.Activity
import android.app.Application
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.compose.setContent
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.core.app.ActivityOptionsCompat
import androidx.test.core.app.ActivityScenario
import com.ghostlock.app.R
import com.ghostlock.app.data.AppearancePreferences
import com.srm.manager.data.BackupCodec
import com.srm.manager.data.BackupJournal
import com.srm.manager.data.BackupJournalCodec
import com.srm.manager.data.SettingsBackup
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.OutputStream
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.asCoroutineDispatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
class BackupScreenLifecycleTest {
    @get:Rule
    val composeRule = createEmptyComposeRule()

    private val context get() = RuntimeEnvironment.getApplication()
    private val journal get() = File(context.filesDir, "phantomsu-backup-journal.json")
    private val createdActivities = CopyOnWriteArrayList<ComponentActivity>()
    private var lifecycleCallbacks: Application.ActivityLifecycleCallbacks? = null

    @Before
    fun clearToasts() {
        ShadowToast.reset()
    }

    private fun label(id: Int, vararg args: Any): String = context.getString(id, *args)

    private class FakeActivityResultRegistry : ActivityResultRegistry() {
        var launches = 0
        var lastRequestCode = -1

        override fun <I, O> onLaunch(
            requestCode: Int,
            contract: ActivityResultContract<I, O>,
            input: I,
            options: ActivityOptionsCompat?,
        ) {
            launches++
            lastRequestCode = requestCode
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

        override fun dispatch(context: kotlin.coroutines.CoroutineContext, block: Runnable) {
            delegate.dispatch(context) {
                if (dispatches.incrementAndGet() == heldTask) {
                    started.countDown()
                    release.await(10, TimeUnit.SECONDS)
                }
                block.run()
            }
        }
    }

    private class CaptureOutputStream : OutputStream() {
        val bytes = ByteArrayOutputStream()
        val opens = AtomicInteger(0)
        val writeCalls = AtomicInteger(0)
        val closeCalls = AtomicInteger(0)

        override fun write(b: Int) {
            writeCalls.incrementAndGet()
            bytes.write(b)
        }

        override fun write(b: ByteArray, off: Int, len: Int) {
            writeCalls.incrementAndGet()
            bytes.write(b, off, len)
        }

        override fun close() {
            closeCalls.incrementAndGet()
            super.close()
        }

        fun text(): String = bytes.toString(Charsets.UTF_8.name())
    }

    private class BlockingOutputStream : OutputStream() {
        val writeStarted = CountDownLatch(1)
        val releaseWrite = CountDownLatch(1)
        val bytes = ByteArrayOutputStream()
        val writeCalls = AtomicInteger(0)
        val closeCalls = AtomicInteger(0)

        override fun write(b: Int) {
            writeCalls.incrementAndGet()
            bytes.write(b)
        }

        override fun write(b: ByteArray, off: Int, len: Int) {
            writeCalls.incrementAndGet()
            writeStarted.countDown()
            releaseWrite.await(10, TimeUnit.SECONDS)
            bytes.write(b, off, len)
        }

        override fun close() {
            closeCalls.incrementAndGet()
            super.close()
        }

        fun text(): String = bytes.toString(Charsets.UTF_8.name())
    }

    private fun launchHost(
        dispatcher: CoroutineDispatcher,
        registry: FakeActivityResultRegistry,
    ): ActivityScenario<ComponentActivity> {
        createdActivities.clear()
        val callbacks = object : Application.ActivityLifecycleCallbacks {
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {
                if (activity is ComponentActivity && !activity.isFinishing) {
                    createdActivities += activity
                    activity.setContent {
                        CompositionLocalProvider(
                            LocalActivityResultRegistryOwner provides FakeRegistryOwner(registry),
                        ) {
                            BackupSettingsScreen(ioDispatcher = dispatcher)
                        }
                    }
                }
            }

            override fun onActivityStarted(activity: Activity) {}
            override fun onActivityResumed(activity: Activity) {}
            override fun onActivityPaused(activity: Activity) {}
            override fun onActivityStopped(activity: Activity) {}
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
            override fun onActivityDestroyed(activity: Activity) {}
        }
        context.registerActivityLifecycleCallbacks(callbacks)
        lifecycleCallbacks = callbacks
        return ActivityScenario.launch(ComponentActivity::class.java)
    }

    private fun cleanupHost(scenario: ActivityScenario<ComponentActivity>?) {
        lifecycleCallbacks?.let { context.unregisterActivityLifecycleCallbacks(it) }
        lifecycleCallbacks = null
        scenario?.close()
    }

    private fun clickText(text: String) {
        composeRule.onNodeWithText(text).performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
    }

    @Test
    fun exportResultAfterActivityRecreationQueuesBehindRecoveryAndWritesRecoveredSnapshotOnce() {
        val executor = Executors.newSingleThreadExecutor()
        val io = executor.asCoroutineDispatcher()
        val hold = HoldTaskDispatcher(io, heldTask = 2)
        val registry = FakeActivityResultRegistry()
        val stream = CaptureOutputStream()
        val uri = Uri.parse("content://com.srm.manager.test/recreated-export.json")
        Shadows.shadowOf(context.contentResolver).registerOutputStreamSupplier(uri) {
            stream.opens.incrementAndGet()
            stream
        }
        val prefs = AppearancePreferences(context)
        prefs.themeMode = "light"
        var scenario: ActivityScenario<ComponentActivity>? = null
        try {
            scenario = launchHost(hold, registry)
            composeRule.waitUntil(5_000) {
                composeRule.onAllNodesWithText(label(R.string.mgr_bak_contents_title))
                    .fetchSemanticsNodes().isNotEmpty()
            }
            clickText(label(R.string.mgr_bak_export_settings))
            assertEquals(1, registry.launches)
            assertTrue(registry.lastRequestCode >= 0)

            // Simulate an interrupted restore that must be recovered before the queued export reads settings.
            val previous = SettingsBackup.current(context)
            prefs.themeMode = "dark"
            journal.writeText(
                BackupJournalCodec.encode(
                    BackupJournal(startedAt = "2026-12-23T00:00:00Z", previous = previous),
                ),
            )
            assertEquals(1, createdActivities.size)
            scenario.recreate()
            assertTrue(hold.started.await(5, TimeUnit.SECONDS))
            composeRule.waitForIdle()
            assertEquals(2, createdActivities.size)
            assertTrue(createdActivities[0] !== createdActivities[1])
            composeRule.onNodeWithText(label(R.string.mgr_action_working)).assertExists()
            composeRule.onNodeWithText(label(R.string.mgr_bak_export_settings)).assertExists()

            registry.deliver(uri)
            composeRule.waitForIdle()
            assertEquals(0, stream.opens.get())
            assertEquals(0, stream.writeCalls.get())
            composeRule.onNodeWithText(label(R.string.mgr_bak_restore_title)).assertDoesNotExist()

            hold.release.countDown()
            composeRule.waitUntil(5_000) {
                composeRule.onAllNodesWithText(label(R.string.mgr_bak_exported))
                    .fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithText(label(R.string.mgr_action_working)).assertDoesNotExist()
            composeRule.onNodeWithText(label(R.string.mgr_bak_export_settings)).assertExists()

            assertEquals(1, registry.launches)
            assertEquals(1, stream.opens.get())
            assertEquals(1, stream.writeCalls.get())
            assertEquals(1, stream.closeCalls.get())
            assertEquals("light", prefs.themeMode)
            assertFalse(journal.exists())
            val exported = BackupCodec.decode(stream.text())
            assertEquals(previous.appearance, exported.appearance)
            assertEquals(previous.settings, exported.settings)
            assertEquals("light", exported.appearance["theme_mode"])
            assertEquals(0, ShadowToast.shownToastCount())
        } finally {
            hold.release.countDown()
            cleanupHost(scenario)
            io.close()
            executor.shutdownNow()
        }
    }

    @Test
    fun activityRecreationDuringSlowWriteSettlesWithoutExtraDocumentRequestOrWrite() {
        val executor = Executors.newSingleThreadExecutor()
        val io = executor.asCoroutineDispatcher()
        val registry = FakeActivityResultRegistry()
        val stream = BlockingOutputStream()
        val opens = AtomicInteger(0)
        val uri = Uri.parse("content://com.srm.manager.test/slow-export.json")
        Shadows.shadowOf(context.contentResolver).registerOutputStreamSupplier(uri) {
            opens.incrementAndGet()
            stream
        }
        val prefs = AppearancePreferences(context)
        prefs.themeMode = "light"
        var scenario: ActivityScenario<ComponentActivity>? = null
        try {
            scenario = launchHost(io, registry)
            composeRule.waitUntil(5_000) {
                composeRule.onAllNodesWithText(label(R.string.mgr_bak_contents_title))
                    .fetchSemanticsNodes().isNotEmpty()
            }
            clickText(label(R.string.mgr_bak_export_settings))
            assertEquals(1, registry.launches)
            registry.deliver(uri)
            assertTrue(stream.writeStarted.await(5, TimeUnit.SECONDS))
            assertEquals(1, createdActivities.size)
            val firstActivity = createdActivities[0]

            scenario.recreate()
            assertEquals(2, createdActivities.size)
            assertTrue(firstActivity !== createdActivities[1])
            composeRule.waitForIdle()
            assertEquals(1, registry.launches)
            assertEquals(1, opens.get())
            assertTrue(stream.writeCalls.get() <= 1)

            stream.releaseWrite.countDown()
            composeRule.waitUntil(5_000) {
                composeRule.onAllNodesWithText(label(R.string.mgr_bak_contents_title))
                    .fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithText(label(R.string.mgr_action_working)).assertDoesNotExist()
            composeRule.onNodeWithText(label(R.string.mgr_bak_export_settings)).assertExists()
            composeRule.onNodeWithText(label(R.string.mgr_bak_exported)).assertDoesNotExist()

            assertEquals(1, registry.launches)
            assertEquals(1, opens.get())
            assertEquals(1, stream.writeCalls.get())
            assertEquals(1, stream.closeCalls.get())
            val exported = BackupCodec.decode(stream.text())
            assertEquals("light", exported.appearance["theme_mode"])
            assertEquals("light", prefs.themeMode)
            assertFalse(journal.exists())
            assertEquals(0, ShadowToast.shownToastCount())
        } finally {
            stream.releaseWrite.countDown()
            cleanupHost(scenario)
            io.close()
            executor.shutdownNow()
        }
    }

}
