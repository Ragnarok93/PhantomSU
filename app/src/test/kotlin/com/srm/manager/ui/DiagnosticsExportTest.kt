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
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.core.app.ActivityOptionsCompat
import androidx.test.core.app.ActivityScenario
import com.ghostlock.app.R
import com.srm.manager.data.AuditEntry
import com.srm.manager.data.KernelInventory
import com.srm.manager.data.ManagerSnapshot
import com.srm.manager.data.ServiceState
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.OutputStream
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
class DiagnosticsExportTest {
    @get:Rule
    val composeRule = createEmptyComposeRule()

    private val context get() = RuntimeEnvironment.getApplication()
    private val createdActivities = CopyOnWriteArrayList<ComponentActivity>()
    private var lifecycleCallbacks: Application.ActivityLifecycleCallbacks? = null

    private fun label(id: Int, vararg args: Any): String = context.getString(id, *args)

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

    private class HoldDispatcher(
        private val delegate: CoroutineDispatcher,
    ) : CoroutineDispatcher() {
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val threads = CopyOnWriteArrayList<String>()

        override fun dispatch(context: kotlin.coroutines.CoroutineContext, block: Runnable) {
            delegate.dispatch(context) {
                threads += Thread.currentThread().name
                started.countDown()
                release.await(10, TimeUnit.SECONDS)
                block.run()
            }
        }
    }

    private fun entry(n: Int, detail: String = "SYNTH-ENTRY-%03d".format(n)) = AuditEntry(
        timestamp = "2026-12-23T00:00:00Z",
        uid = 10000 + (n % 7),
        pid = 3000 + n,
        op = "auth",
        decision = "allow",
        detail = detail,
    )

    private fun snapshot(entries: List<AuditEntry>) = ManagerSnapshot(
        service = ServiceState.READY,
        audit = entries,
        kernel = KernelInventory(release = "4.19.113-synthetic"),
    )

    private fun launchHost(
        snapshotState: MutableState<ManagerSnapshot>,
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
                            DiagnosticsArchiveSection(
                                snapshot = snapshotState.value,
                                moduleInventoryAvailable = true,
                                ioDispatcher = dispatcher,
                            )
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

    private fun previewText(): String {
        val node = composeRule.onNodeWithText("PhantomSU diagnostics archive v1", substring = true)
            .fetchSemanticsNode()
        return node.config[SemanticsProperties.Text].joinToString("") { it.text }
    }

    private fun waitForText(text: String) {
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun hasText(text: String): Boolean =
        composeRule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()

    private fun recentRows(text: String): List<String> {
        if (!text.contains("[Recent logs]\n")) return emptyList()
        return text.substringAfter("[Recent logs]\n").trimEnd().lines()
    }

    private fun closedPreview() {
        if (hasText(label(R.string.mgr_common_close))) clickText(label(R.string.mgr_common_close))
    }

    private fun toggleLabel() = label(R.string.mgr_diag_include_audit, 50)

    private fun resetPrefsContainArchiveMarker() {
        val prefsDir = File(context.applicationInfo.dataDir, "shared_prefs")
        if (!prefsDir.isDirectory) return
        prefsDir.listFiles()?.forEach { file ->
            assertFalse(
                "raw archive persisted in ${file.name}",
                file.readText().contains("PhantomSU diagnostics archive"),
            )
        }
    }

    @Test
    fun previewMatchesSavedBytesAndShareTextAndRejectsLaterScreenData() {
        val entries = listOf(entry(0))
        val snapshotState = mutableStateOf(snapshot(entries))
        val registry = FakeActivityResultRegistry()
        val stream = CaptureOutputStream()
        val uri = Uri.parse("content://com.srm.manager.test/diagnostics.txt")
        Shadows.shadowOf(context.contentResolver).registerOutputStreamSupplier(uri) {
            stream.opens.incrementAndGet()
            stream
        }
        var scenario: ActivityScenario<ComponentActivity>? = null
        try {
            scenario = launchHost(snapshotState, Dispatchers.Unconfined, registry)
            composeRule.waitForIdle()
            composeRule.onNodeWithText(toggleLabel()).assertIsOff()
            clickText(toggleLabel())
            composeRule.onNodeWithText(toggleLabel()).assertIsOn()
            clickText(label(R.string.mgr_diag_preview_archive))
            val preview = previewText()
            assertTrue(preview.contains("SYNTH-ENTRY-000"))
            assertTrue(preview.contains("auditEntriesLoaded=1"))

            // Screen data changes after opening the preview must not enter the pending copy.
            snapshotState.value = snapshot(entries + entry(99))
            composeRule.waitForIdle()
            assertFalse(previewText().contains("SYNTH-ENTRY-099"))

            clickText(label(R.string.mgr_action_share))
            val chooser = Shadows.shadowOf(createdActivities.last()).nextStartedActivity
            assertEquals(Intent.ACTION_CHOOSER, chooser.action)
            @Suppress("DEPRECATION")
            val send = chooser.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)!!
            assertEquals(Intent.ACTION_SEND, send.action)
            assertEquals("text/plain", send.type)
            assertEquals(label(R.string.mgr_diag_share_subject), send.getStringExtra(Intent.EXTRA_SUBJECT))
            val shared = send.getStringExtra(Intent.EXTRA_TEXT)
            assertEquals(preview, shared)
            assertFalse(shared!!.contains("SYNTH-ENTRY-099"))

            clickText(label(R.string.mgr_action_save))
            assertEquals(1, registry.launches)
            assertEquals("CreateDocument", registry.lastContract)
            registry.deliver(uri)
            waitForText(label(R.string.mgr_diag_saved))
            assertEquals(1, stream.opens.get())
            assertEquals(1, stream.writeCalls.get())
            assertEquals(1, stream.closeCalls.get())
            assertEquals(preview, stream.text())
            assertEquals(preview.toByteArray(Charsets.UTF_8).toList(), stream.bytes.toByteArray().toList())
            assertFalse(stream.text().contains("SYNTH-ENTRY-099"))
            assertEquals(0, ShadowToast.shownToastCount())
        } finally {
            cleanupHost(scenario)
        }
    }

    @Test
    fun cancelledSaveWritesNothingAndNextPreviewStartsWithoutOptionalEntries() {
        val snapshotState = mutableStateOf(snapshot(listOf(entry(0))))
        val registry = FakeActivityResultRegistry()
        var opens = 0
        val uri = Uri.parse("content://com.srm.manager.test/cancelled.txt")
        Shadows.shadowOf(context.contentResolver).registerOutputStreamSupplier(uri) {
            opens++
            ByteArrayOutputStream()
        }
        var scenario: ActivityScenario<ComponentActivity>? = null
        try {
            scenario = launchHost(snapshotState, Dispatchers.Unconfined, registry)
            composeRule.waitForIdle()
            clickText(toggleLabel())
            composeRule.onNodeWithText(toggleLabel()).assertIsOn()
            clickText(label(R.string.mgr_diag_preview_archive))
            assertTrue(previewText().contains("SYNTH-ENTRY-000"))
            clickText(label(R.string.mgr_action_save))
            registry.cancel()
            waitForText(label(R.string.mgr_diag_save_cancelled))
            assertEquals(0, opens)
            assertFalse(hasText(label(R.string.mgr_diag_saved)))

            closedPreview()
            composeRule.onNodeWithText(toggleLabel()).assertIsOff()
            clickText(label(R.string.mgr_diag_preview_archive))
            assertFalse(previewText().contains("SYNTH-ENTRY-000"))
            assertTrue(recentRows(previewText()).isEmpty())
        } finally {
            cleanupHost(scenario)
        }
    }

    @Test
    fun failedWriteReportsErrorAndAReviewedRetrySavesOnce() {
        val snapshotState = mutableStateOf(snapshot(emptyList()))
        val registry = FakeActivityResultRegistry()
        var opens = 0
        var writeAttempts = 0
        val failing = object : OutputStream() {
            override fun write(b: Int) {
                writeAttempts++
                throw IOException("provider write failed")
            }
        }
        val badUri = Uri.parse("content://com.srm.manager.test/failing.txt")
        Shadows.shadowOf(context.contentResolver).registerOutputStreamSupplier(badUri) {
            opens++
            failing
        }
        val goodStream = CaptureOutputStream()
        val goodUri = Uri.parse("content://com.srm.manager.test/good.txt")
        Shadows.shadowOf(context.contentResolver).registerOutputStreamSupplier(goodUri) {
            opens++
            goodStream
        }
        var scenario: ActivityScenario<ComponentActivity>? = null
        try {
            scenario = launchHost(snapshotState, Dispatchers.Unconfined, registry)
            composeRule.waitForIdle()
            clickText(label(R.string.mgr_diag_preview_archive))
            val preview = previewText()
            clickText(label(R.string.mgr_action_save))
            registry.deliver(badUri)
            waitForText(label(R.string.mgr_diag_save_failed, "provider write failed"))
            assertFalse(hasText(label(R.string.mgr_diag_saved)))
            assertEquals(1, opens)
            assertTrue(writeAttempts >= 1)

            clickText(label(R.string.mgr_action_save))
            registry.deliver(goodUri)
            waitForText(label(R.string.mgr_diag_saved))
            assertEquals(2, opens)
            assertEquals(preview, goodStream.text())
        } finally {
            cleanupHost(scenario)
        }
    }

    @Test
    fun slowSaveRunsOffMainThreadAndSettlesAfterRelease() {
        val executor = Executors.newSingleThreadExecutor()
        val io = executor.asCoroutineDispatcher()
        val hold = HoldDispatcher(io)
        val mainThread = Thread.currentThread().name
        val registry = FakeActivityResultRegistry()
        val stream = CaptureOutputStream()
        val uri = Uri.parse("content://com.srm.manager.test/slow.txt")
        Shadows.shadowOf(context.contentResolver).registerOutputStreamSupplier(uri) {
            stream.opens.incrementAndGet()
            stream
        }
        val snapshotState = mutableStateOf(snapshot(emptyList()))
        var scenario: ActivityScenario<ComponentActivity>? = null
        try {
            scenario = launchHost(snapshotState, hold, registry)
            composeRule.waitForIdle()
            clickText(label(R.string.mgr_diag_preview_archive))
            val preview = previewText()
            clickText(label(R.string.mgr_action_save))
            registry.deliver(uri)
            assertTrue(hold.started.await(5, TimeUnit.SECONDS))
            assertTrue(hold.threads.isNotEmpty())
            assertNotEquals(mainThread, hold.threads.first())
            assertEquals(0, stream.opens.get())
            composeRule.waitForIdle()
            composeRule.onNodeWithText(label(R.string.mgr_action_working)).assertExists()
            assertFalse(hasText(label(R.string.mgr_diag_saved)))

            hold.release.countDown()
            waitForText(label(R.string.mgr_diag_saved))
            composeRule.onNodeWithText(label(R.string.mgr_action_working)).assertDoesNotExist()
            assertEquals(1, stream.opens.get())
            assertEquals(1, stream.writeCalls.get())
            assertEquals(preview, stream.text())
        } finally {
            hold.release.countDown()
            cleanupHost(scenario)
            io.close()
            executor.shutdownNow()
        }
    }

    @Test
    fun recreationDuringPendingSaveRequiresFreshReviewAndDoesNotWrite() {
        val snapshotState = mutableStateOf(snapshot(listOf(entry(0))))
        val registry = FakeActivityResultRegistry()
        var opens = 0
        val lostUri = Uri.parse("content://com.srm.manager.test/lost.txt")
        Shadows.shadowOf(context.contentResolver).registerOutputStreamSupplier(lostUri) {
            opens++
            CaptureOutputStream()
        }
        val freshStream = CaptureOutputStream()
        val freshUri = Uri.parse("content://com.srm.manager.test/fresh.txt")
        Shadows.shadowOf(context.contentResolver).registerOutputStreamSupplier(freshUri) {
            freshStream.opens.incrementAndGet()
            freshStream
        }
        var scenario: ActivityScenario<ComponentActivity>? = null
        try {
            scenario = launchHost(snapshotState, Dispatchers.Unconfined, registry)
            composeRule.waitForIdle()
            clickText(toggleLabel())
            clickText(label(R.string.mgr_diag_preview_archive))
            assertTrue(previewText().contains("SYNTH-ENTRY-000"))
            clickText(label(R.string.mgr_action_save))
            assertEquals(1, registry.launches)

            scenario.recreate()
            assertEquals(2, createdActivities.size)
            assertTrue(createdActivities[0] !== createdActivities[1])
            composeRule.waitForIdle()

            registry.deliver(lostUri)
            waitForText(label(R.string.mgr_diag_save_interrupted))
            assertEquals(0, opens)
            assertFalse(hasText(label(R.string.mgr_diag_saved)))
            assertFalse(hasText(label(R.string.mgr_diag_preview_title)))
            assertFalse(hasText(label(R.string.mgr_action_share)))
            resetPrefsContainArchiveMarker()

            // A new save requires a fresh preview and starts with optional audit entries off.
            composeRule.onNodeWithText(toggleLabel()).assertIsOff()
            clickText(label(R.string.mgr_diag_preview_archive))
            val freshPreview = previewText()
            assertFalse(freshPreview.contains("SYNTH-ENTRY-000"))
            clickText(label(R.string.mgr_action_save))
            assertEquals(2, registry.launches)
            registry.deliver(freshUri)
            waitForText(label(R.string.mgr_diag_saved))
            assertEquals(1, freshStream.opens.get())
            assertEquals(freshPreview, freshStream.text())
        } finally {
            cleanupHost(scenario)
        }
    }

    @Test
    fun zeroOneAndManyEntriesFollowDefaultExclusionAndSinglePreviewOptIn() {
        val snapshotState = mutableStateOf(snapshot(emptyList()))
        val registry = FakeActivityResultRegistry()
        var scenario: ActivityScenario<ComponentActivity>? = null
        try {
            scenario = launchHost(snapshotState, Dispatchers.Unconfined, registry)
            composeRule.waitForIdle()

            // 0 entries: no opt-in control, counts only.
            assertFalse(hasText(toggleLabel()))
            clickText(label(R.string.mgr_diag_preview_archive))
            assertTrue(recentRows(previewText()).isEmpty())
            assertTrue(previewText().contains("auditEntriesLoaded=0"))
            closedPreview()

            // 1 entry: excluded by default, included once, then off again.
            snapshotState.value = snapshot(listOf(entry(0)))
            composeRule.waitForIdle()
            composeRule.onNodeWithText(toggleLabel()).assertIsOff()
            clickText(label(R.string.mgr_diag_preview_archive))
            assertFalse(previewText().contains("SYNTH-ENTRY-000"))
            closedPreview()
            clickText(toggleLabel())
            composeRule.onNodeWithText(toggleLabel()).assertIsOn()
            clickText(label(R.string.mgr_diag_preview_archive))
            assertEquals(1, recentRows(previewText()).size)
            assertTrue(previewText().contains("SYNTH-ENTRY-000"))
            closedPreview()
            composeRule.onNodeWithText(toggleLabel()).assertIsOff()
            clickText(label(R.string.mgr_diag_preview_archive))
            assertFalse(previewText().contains("SYNTH-ENTRY-000"))
            closedPreview()

            // Over 50 entries: only the last 50 are included for one preview.
            snapshotState.value = snapshot((1..60).map { entry(it) })
            composeRule.waitForIdle()
            composeRule.onNodeWithText(toggleLabel()).assertIsOff()
            clickText(toggleLabel())
            clickText(label(R.string.mgr_diag_preview_archive))
            val preview = previewText()
            val rows = recentRows(preview)
            assertEquals(50, rows.size)
            assertFalse(preview.contains("SYNTH-ENTRY-010"))
            assertTrue(preview.contains("SYNTH-ENTRY-011"))
            assertTrue(preview.contains("SYNTH-ENTRY-060"))
            closedPreview()
            composeRule.onNodeWithText(toggleLabel()).assertIsOff()
            clickText(label(R.string.mgr_diag_preview_archive))
            assertTrue(recentRows(previewText()).isEmpty())
        } finally {
            cleanupHost(scenario)
        }
    }

    @Test
    @Config(qualifiers = "zh-rCN", fontScale = 2.0f)
    fun chineseLargeFontPreviewKeepsLongEntryBoundedAndSavesReviewedText() {
        val longDetail = "SYNTH-LONG-" + "x".repeat(700)
        val snapshotState = mutableStateOf(snapshot(listOf(entry(0, longDetail))))
        val registry = FakeActivityResultRegistry()
        val stream = CaptureOutputStream()
        val uri = Uri.parse("content://com.srm.manager.test/zh-long.txt")
        Shadows.shadowOf(context.contentResolver).registerOutputStreamSupplier(uri) {
            stream.opens.incrementAndGet()
            stream
        }
        var scenario: ActivityScenario<ComponentActivity>? = null
        try {
            scenario = launchHost(snapshotState, Dispatchers.Unconfined, registry)
            composeRule.waitForIdle()
            composeRule.onNodeWithText(toggleLabel()).assertIsOff()
            clickText(label(R.string.mgr_diag_preview_archive))
            assertFalse(previewText().contains("SYNTH-LONG-"))
            closedPreview()

            clickText(toggleLabel())
            clickText(label(R.string.mgr_diag_preview_archive))
            val preview = previewText()
            val rows = recentRows(preview)
            assertEquals(1, rows.size)
            assertTrue(rows.first().contains("SYNTH-LONG-"))
            assertTrue(rows.first().length <= 500)
            assertFalse(rows.first().contains("\n"))

            clickText(label(R.string.mgr_action_save))
            registry.deliver(uri)
            waitForText(label(R.string.mgr_diag_saved))
            assertEquals(1, stream.opens.get())
            assertEquals(preview, stream.text())
            assertTrue(stream.text().toByteArray(Charsets.UTF_8).size > 0)
            composeRule.onNodeWithText(label(R.string.mgr_diag_save_interrupted)).assertDoesNotExist()
        } finally {
            cleanupHost(scenario)
        }
    }
}
