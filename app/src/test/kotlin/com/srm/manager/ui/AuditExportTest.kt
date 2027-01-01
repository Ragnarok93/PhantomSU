package com.srm.manager.ui

import android.app.Activity
import android.app.Application
import android.content.ClipboardManager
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
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.core.app.ActivityOptionsCompat
import androidx.test.core.app.ActivityScenario
import com.ghostlock.app.R
import com.srm.manager.data.AuditEntry
import com.srm.manager.data.ManagerSettingsStore
import com.srm.manager.data.ManagerSnapshot
import com.srm.manager.data.ServiceState
import com.srm.manager.data.auditJson
import com.srm.manager.data.auditText
import com.srm.manager.data.filterAuditEvents
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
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
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class AuditExportTest {
    @get:Rule
    val composeRule = createEmptyComposeRule()

    private val context get() = RuntimeEnvironment.getApplication()
    private val createdActivities = CopyOnWriteArrayList<ComponentActivity>()
    private var lifecycleCallbacks: Application.ActivityLifecycleCallbacks? = null

    private fun label(id: Int, vararg args: Any): String = context.getString(id, *args)
    private fun pluralLabel(id: Int, quantity: Int, vararg args: Any): String =
        context.resources.getQuantityString(id, quantity, *args)

    private class FakeActivityResultRegistry : ActivityResultRegistry() {
        var launches = 0
        var lastContract = ""
        var lastInput = ""
        private var lastRequestCode = -1

        override fun <I, O> onLaunch(
            requestCode: Int,
            contract: ActivityResultContract<I, O>,
            input: I,
            options: ActivityOptionsCompat?,
        ) {
            launches++
            lastContract = contract::class.java.simpleName
            lastInput = input?.toString().orEmpty()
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
        val writeThreads = CopyOnWriteArrayList<String>()

        override fun write(b: Int) {
            writeThreads += Thread.currentThread().name
            writeCalls.incrementAndGet()
            bytes.write(b)
        }

        override fun write(b: ByteArray, off: Int, len: Int) {
            writeThreads += Thread.currentThread().name
            writeCalls.incrementAndGet()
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

    private fun entry(
        n: Int,
        op: String = "auth",
        decision: String = "allow",
        detail: String = "SYNTH-AUDIT-%03d".format(n),
        timestamp: String = (1_700_000_000L + n).toString(),
    ) = AuditEntry(
        timestamp = timestamp,
        uid = 10000 + (n % 7),
        pid = 3000 + n,
        op = op,
        decision = decision,
        detail = detail,
    )

    private fun snapshot(entries: List<AuditEntry>) = ManagerSnapshot(
        service = ServiceState.READY,
        audit = entries,
    )

    private fun launchHost(
        snapshotState: MutableState<ManagerSnapshot>,
        registry: FakeActivityResultRegistry,
        ioDispatcher: CoroutineDispatcher? = Dispatchers.Unconfined,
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
                            if (ioDispatcher == null) {
                                AuditLog(snapshot = snapshotState.value)
                            } else {
                                AuditLog(snapshot = snapshotState.value, ioDispatcher = ioDispatcher)
                            }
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

    private fun waitForText(text: String) {
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun hasText(text: String): Boolean =
        composeRule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()

    private fun setField(index: Int, text: String) {
        composeRule.onAllNodes(hasSetTextAction())[index].performTextReplacement(text)
        composeRule.waitForIdle()
    }

    private fun assertNoPersistedText(marker: String) {
        val directories = listOf(
            File(context.applicationInfo.dataDir, "shared_prefs"),
            context.filesDir,
        )
        directories.filter { it.isDirectory }.forEach { directory ->
            directory.walkTopDown().filter { it.isFile }.forEach { file ->
                assertFalse(
                    "synthetic audit text persisted in ${file.name}",
                    file.readText().contains(marker),
                )
            }
        }
    }

    @Test
    fun textAndJsonSaveAndShareMatchFilteredEvents() {
        val entries = listOf(
            entry(0, op = "open", detail = "com.example.two SYNTH-AUDIT-000"),
            entry(1, op = "auth", detail = "com.example.one SYNTH-AUDIT-001"),
            entry(2, op = "auth", decision = "deny", detail = "com.example.one denied SYNTH-AUDIT-002"),
        )
        val expected = filterAuditEvents(entries)
        val snapshotState = mutableStateOf(snapshot(entries))
        val registry = FakeActivityResultRegistry()
        val textStream = CaptureOutputStream()
        val textUri = Uri.parse("content://com.srm.manager.test/audit.log")
        Shadows.shadowOf(context.contentResolver).registerOutputStreamSupplier(textUri) {
            textStream.opens.incrementAndGet()
            textStream
        }
        val jsonStream = CaptureOutputStream()
        val jsonUri = Uri.parse("content://com.srm.manager.test/audit.json")
        Shadows.shadowOf(context.contentResolver).registerOutputStreamSupplier(jsonUri) {
            jsonStream.opens.incrementAndGet()
            jsonStream
        }
        var scenario: ActivityScenario<ComponentActivity>? = null
        try {
            scenario = launchHost(snapshotState, registry)
            composeRule.waitForIdle()

            clickText(label(R.string.mgr_audit_save_text))
            assertEquals(1, registry.launches)
            assertEquals("CreateDocument", registry.lastContract)
            assertEquals("phantomsu-audit.log", registry.lastInput)
            registry.deliver(textUri)
            composeRule.waitUntil(5_000) { textStream.closeCalls.get() == 1 }
            waitForText(label(R.string.mgr_audit_saved))
            assertEquals(1, textStream.opens.get())
            assertEquals(1, textStream.writeCalls.get())
            assertEquals(1, textStream.closeCalls.get())
            assertEquals(auditText(expected), textStream.text())
            assertEquals(
                auditText(expected).toByteArray(Charsets.UTF_8).toList(),
                textStream.bytes.toByteArray().toList(),
            )

            clickText(label(R.string.mgr_audit_share))
            val chooser = Shadows.shadowOf(createdActivities.last()).nextStartedActivity
            assertEquals(Intent.ACTION_CHOOSER, chooser.action)
            @Suppress("DEPRECATION")
            val send = chooser.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)!!
            assertEquals(Intent.ACTION_SEND, send.action)
            assertEquals("text/plain", send.type)
            assertEquals(label(R.string.mgr_audit_share_subject), send.getStringExtra(Intent.EXTRA_SUBJECT))
            assertEquals(auditText(expected), send.getStringExtra(Intent.EXTRA_TEXT))

            clickText(label(R.string.mgr_audit_json_export))
            clickText(label(R.string.mgr_audit_save_json))
            assertEquals(2, registry.launches)
            assertEquals("CreateDocument", registry.lastContract)
            assertEquals("phantomsu-audit.json", registry.lastInput)
            registry.deliver(jsonUri)
            composeRule.waitUntil(5_000) { jsonStream.closeCalls.get() == 1 }
            assertEquals(1, jsonStream.opens.get())
            assertEquals(auditJson(expected), jsonStream.text())
            assertEquals(
                auditJson(expected).toByteArray(Charsets.UTF_8).toList(),
                jsonStream.bytes.toByteArray().toList(),
            )

            clickText(label(R.string.mgr_audit_share))
            val jsonChooser = Shadows.shadowOf(createdActivities.last()).nextStartedActivity
            assertEquals(Intent.ACTION_CHOOSER, jsonChooser.action)
            @Suppress("DEPRECATION")
            val jsonSend = jsonChooser.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)!!
            assertEquals(Intent.ACTION_SEND, jsonSend.action)
            assertEquals("application/json", jsonSend.type)
            assertEquals(label(R.string.mgr_audit_share_subject), jsonSend.getStringExtra(Intent.EXTRA_SUBJECT))
            assertEquals(auditJson(expected), jsonSend.getStringExtra(Intent.EXTRA_TEXT))
        } finally {
            cleanupHost(scenario)
        }
    }

    @Test
    fun filtersOrderDateRangeAndCopyUseSameFilteredEvents() {
        val base = 1_700_000_000L
        val entries = listOf(
            AuditEntry("$base", 10001, 10, "auth", "allow", "com.example.one SYNTH-AUDIT-000"),
            AuditEntry("${base + 86_400}", 10002, 11, "open", "allow", "com.example.two SYNTH-AUDIT-001"),
            AuditEntry("${base + 172_800}", 10001, 12, "auth", "deny", "com.example.one denied SYNTH-AUDIT-002"),
        )
        val snapshotState = mutableStateOf(snapshot(entries))
        val registry = FakeActivityResultRegistry()
        val stream = CaptureOutputStream()
        val uri = Uri.parse("content://com.srm.manager.test/filtered.log")
        Shadows.shadowOf(context.contentResolver).registerOutputStreamSupplier(uri) {
            stream.opens.incrementAndGet()
            stream
        }
        var scenario: ActivityScenario<ComponentActivity>? = null
        try {
            scenario = launchHost(snapshotState, registry)
            composeRule.waitForIdle()
            assertTrue(hasText(pluralLabel(R.plurals.mgr_audit_showing, 3, 3, 50)))

            clickText("auth")
            assertTrue(hasText(label(R.string.mgr_audit_copy, 2)))
            clickText(label(R.string.mgr_audit_copy, 2))
            val clipboard = context.getSystemService(ClipboardManager::class.java)
            val clip = clipboard.primaryClip
            val expectedOperation = filterAuditEvents(entries, operation = "auth")
            assertEquals(auditText(expectedOperation), clip?.getItemAt(0)?.text)
            assertEquals(
                true,
                clip?.description?.extras?.getBoolean("android.content.extra.IS_SENSITIVE"),
            )

            clickText(label(R.string.mgr_audit_all))
            setField(0, "com.example.two")
            assertTrue(hasText(label(R.string.mgr_audit_copy, 1)))
            clickText(label(R.string.mgr_audit_copy, 1))
            val queryClip = clipboard.primaryClip
            assertEquals(
                auditText(filterAuditEvents(entries, query = "com.example.two")),
                queryClip?.getItemAt(0)?.text,
            )

            setField(0, "")
            setField(1, "one")
            clickText("auth")
            clickText(label(R.string.mgr_audit_newest))
            assertTrue(hasText(label(R.string.mgr_audit_oldest)))
            val expectedFiltered = filterAuditEvents(
                entries,
                application = "one",
                operation = "auth",
                newestFirst = false,
            )
            clickText(label(R.string.mgr_audit_copy, 2))
            val orderedClip = clipboard.primaryClip
            assertEquals(auditText(expectedFiltered), orderedClip?.getItemAt(0)?.text)
            assertTrue(expectedFiltered.first().detail.contains("SYNTH-AUDIT-000"))

            clickText(label(R.string.mgr_audit_save_text))
            registry.deliver(uri)
            composeRule.waitUntil(5_000) { stream.closeCalls.get() == 1 }
            waitForText(label(R.string.mgr_audit_saved))
            assertEquals(auditText(expectedFiltered), stream.text())

            setField(1, "")
            clickText(label(R.string.mgr_audit_all))
            setField(2, "2026-12-31")
            setField(3, "2026-12-01")
            waitForText(label(R.string.mgr_audit_date_range_error))
            assertTrue(hasText(label(R.string.mgr_audit_no_events)))
            composeRule.onNodeWithText(label(R.string.mgr_audit_copy, 0)).assertIsNotEnabled()
            composeRule.onNodeWithText(label(R.string.mgr_audit_save_text)).assertIsNotEnabled()
            composeRule.onNodeWithText(label(R.string.mgr_audit_save_json)).assertIsNotEnabled()
            composeRule.onNodeWithText(label(R.string.mgr_audit_share)).assertIsNotEnabled()

            setField(2, "2026-13-40")
            setField(3, "")
            waitForText(label(R.string.mgr_audit_date_format_error))

            val date = LocalDate.ofInstant(Instant.ofEpochSecond(base), ZoneId.systemDefault()).toString()
            setField(2, date)
            setField(3, date)
            assertTrue(hasText(label(R.string.mgr_audit_copy, 1)))
            assertTrue(hasText(pluralLabel(R.plurals.mgr_audit_showing, 1, 1, 50)))
        } finally {
            cleanupHost(scenario)
        }
    }

    @Test
    fun paginationKeepsPageSize50AndExportsAllFilteredEvents() {
        val entries = (0 until 55).map { entry(it, op = if (it % 2 == 0) "auth" else "open") }
        val expected = filterAuditEvents(entries)
        val snapshotState = mutableStateOf(snapshot(entries))
        val registry = FakeActivityResultRegistry()
        val stream = CaptureOutputStream()
        val uri = Uri.parse("content://com.srm.manager.test/paged.log")
        Shadows.shadowOf(context.contentResolver).registerOutputStreamSupplier(uri) {
            stream.opens.incrementAndGet()
            stream
        }
        var scenario: ActivityScenario<ComponentActivity>? = null
        try {
            scenario = launchHost(snapshotState, registry)
            composeRule.waitForIdle()
            assertTrue(hasText(label(R.string.mgr_audit_page, 1, 2)))
            clickText(label(R.string.mgr_audit_next))
            assertTrue(hasText(label(R.string.mgr_audit_page, 2, 2)))

            clickText(label(R.string.mgr_audit_save_text))
            registry.deliver(uri)
            composeRule.waitUntil(5_000) { stream.closeCalls.get() == 1 }
            waitForText(label(R.string.mgr_audit_saved))
            assertEquals(auditText(expected), stream.text())
            assertEquals(55, stream.text().lines().size)
        } finally {
            cleanupHost(scenario)
        }
    }

    @Test
    fun timeWindowChipsAndRetentionFilterOnlyTheView() {
        val now = System.currentTimeMillis() / 1000L
        val ages = listOf(1800L, 7200L, 2 * 86_400L, 10 * 86_400L, 40 * 86_400L, 100 * 86_400L)
        val entries = ages.mapIndexed { index, age ->
            AuditEntry(
                timestamp = (now - age).toString(),
                uid = 10000 + index,
                pid = 3000 + index,
                op = "auth",
                decision = "allow",
                detail = "SYNTH-AGE-$index",
            )
        }
        val snapshotState = mutableStateOf(snapshot(entries))
        val registry = FakeActivityResultRegistry()
        var scenario: ActivityScenario<ComponentActivity>? = null
        try {
            scenario = launchHost(snapshotState, registry)
            composeRule.waitForIdle()
            assertTrue(hasText(pluralLabel(R.plurals.mgr_audit_showing, 6, 6, 50)))

            val windows = listOf(
                label(R.string.mgr_audit_last_hour) to 3600L,
                label(R.string.mgr_audit_last_24h) to 86_400L,
                label(R.string.mgr_audit_last_7d) to 7 * 86_400L,
                label(R.string.mgr_audit_last_30d) to 30 * 86_400L,
                label(R.string.mgr_audit_last_90d) to 90 * 86_400L,
            )
            windows.forEach { (chip, seconds) ->
                clickText(chip)
                val expected = ages.count { it <= seconds }
                assertTrue("window $chip expected $expected", hasText(pluralLabel(R.plurals.mgr_audit_showing, expected, expected, 50)))
            }
            val retentionDays = ManagerSettingsStore(context).settings.auditRetentionDays
            clickText(label(R.string.mgr_audit_retention, retentionDays))
            val retained = ages.count { it <= retentionDays * 86_400L }
            assertTrue(hasText(pluralLabel(R.plurals.mgr_audit_showing, retained, retained, 50)))
            assertTrue(pluralLabel(R.plurals.mgr_audit_showing, retained, retained, 50).contains("filters this view only"))

            clickText(label(R.string.mgr_audit_any_time))
            assertTrue(hasText(pluralLabel(R.plurals.mgr_audit_showing, 6, 6, 50)))
        } finally {
            cleanupHost(scenario)
        }
    }

    @Test
    fun laterScreenDataDoesNotChangePendingExport() {
        val entries = listOf(entry(0), entry(1))
        val expected = auditText(filterAuditEvents(entries))
        val snapshotState = mutableStateOf(snapshot(entries))
        val registry = FakeActivityResultRegistry()
        val stream = CaptureOutputStream()
        val uri = Uri.parse("content://com.srm.manager.test/pending.log")
        Shadows.shadowOf(context.contentResolver).registerOutputStreamSupplier(uri) {
            stream.opens.incrementAndGet()
            stream
        }
        var scenario: ActivityScenario<ComponentActivity>? = null
        try {
            scenario = launchHost(snapshotState, registry)
            composeRule.waitForIdle()
            clickText(label(R.string.mgr_audit_save_text))
            assertEquals(1, registry.launches)

            snapshotState.value = snapshot(entries + entry(99))
            composeRule.waitForIdle()
            setField(0, "SYNTH-AUDIT-099")
            assertTrue(hasText(label(R.string.mgr_audit_copy, 1)))

            registry.deliver(uri)
            composeRule.waitUntil(5_000) { stream.closeCalls.get() == 1 }
            waitForText(label(R.string.mgr_audit_saved))
            assertEquals(expected, stream.text())
            assertFalse(stream.text().contains("SYNTH-AUDIT-099"))
        } finally {
            cleanupHost(scenario)
        }
    }

    @Test
    fun cancellationWritesNothingAndShowsCancelledNotice() {
        val entries = listOf(entry(0))
        val snapshotState = mutableStateOf(snapshot(entries))
        val registry = FakeActivityResultRegistry()
        var opens = 0
        val uri = Uri.parse("content://com.srm.manager.test/cancelled.log")
        Shadows.shadowOf(context.contentResolver).registerOutputStreamSupplier(uri) {
            opens++
            CaptureOutputStream()
        }
        var scenario: ActivityScenario<ComponentActivity>? = null
        try {
            scenario = launchHost(snapshotState, registry)
            composeRule.waitForIdle()
            clickText(label(R.string.mgr_audit_save_text))
            registry.cancel()
            waitForText(label(R.string.mgr_audit_export_cancelled))
            assertEquals(0, opens)
            assertFalse(hasText(label(R.string.mgr_audit_saved)))
        } finally {
            cleanupHost(scenario)
        }
    }

    @Test
    fun failedWriteReportsErrorAndReviewedRetrySavesOnce() {
        val entries = listOf(entry(0))
        val expected = auditText(filterAuditEvents(entries))
        val snapshotState = mutableStateOf(snapshot(entries))
        val registry = FakeActivityResultRegistry()
        var opens = 0
        var writeAttempts = 0
        val failing = object : OutputStream() {
            override fun write(b: Int) {
                writeAttempts++
                throw IOException("provider write failed")
            }
        }
        val badUri = Uri.parse("content://com.srm.manager.test/failing.log")
        Shadows.shadowOf(context.contentResolver).registerOutputStreamSupplier(badUri) {
            opens++
            failing
        }
        val goodStream = CaptureOutputStream()
        val goodUri = Uri.parse("content://com.srm.manager.test/good.log")
        Shadows.shadowOf(context.contentResolver).registerOutputStreamSupplier(goodUri) {
            opens++
            goodStream
        }
        var scenario: ActivityScenario<ComponentActivity>? = null
        try {
            scenario = launchHost(snapshotState, registry)
            composeRule.waitForIdle()
            clickText(label(R.string.mgr_audit_save_text))
            registry.deliver(badUri)
            waitForText(label(R.string.mgr_audit_save_failed, "provider write failed"))
            assertFalse(hasText(label(R.string.mgr_audit_saved)))
            assertEquals(1, opens)
            assertTrue(writeAttempts >= 1)

            clickText(label(R.string.mgr_audit_save_text))
            registry.deliver(goodUri)
            waitForText(label(R.string.mgr_audit_saved))
            assertEquals(2, opens)
            assertEquals(expected, goodStream.text())
        } finally {
            cleanupHost(scenario)
        }
    }

    @Test
    fun recreationDuringPendingExportShowsInterruptedAndRequiresFreshExport() {
        val marker = "SYNTH-AUDIT-MARKER-000"
        val entries = listOf(AuditEntry("1700000000", 10001, 10, "auth", "allow", marker))
        val expected = auditText(filterAuditEvents(entries))
        val snapshotState = mutableStateOf(snapshot(entries))
        val registry = FakeActivityResultRegistry()
        var opens = 0
        val lostUri = Uri.parse("content://com.srm.manager.test/lost.log")
        Shadows.shadowOf(context.contentResolver).registerOutputStreamSupplier(lostUri) {
            opens++
            CaptureOutputStream()
        }
        val freshStream = CaptureOutputStream()
        val freshUri = Uri.parse("content://com.srm.manager.test/fresh.log")
        Shadows.shadowOf(context.contentResolver).registerOutputStreamSupplier(freshUri) {
            freshStream.opens.incrementAndGet()
            freshStream
        }
        var scenario: ActivityScenario<ComponentActivity>? = null
        try {
            scenario = launchHost(snapshotState, registry)
            composeRule.waitForIdle()
            clickText(label(R.string.mgr_audit_save_text))
            assertEquals(1, registry.launches)

            scenario.recreate()
            assertEquals(2, createdActivities.size)
            assertTrue(createdActivities[0] !== createdActivities[1])
            composeRule.waitForIdle()

            registry.deliver(lostUri)
            waitForText(label(R.string.mgr_audit_save_interrupted))
            assertEquals(0, opens)
            assertFalse(hasText(label(R.string.mgr_audit_saved)))
            assertNoPersistedText(marker)

            clickText(label(R.string.mgr_audit_save_text))
            assertEquals(2, registry.launches)
            registry.deliver(freshUri)
            composeRule.waitUntil(5_000) { freshStream.closeCalls.get() == 1 }
            waitForText(label(R.string.mgr_audit_saved))
            assertEquals(1, freshStream.opens.get())
            assertEquals(expected, freshStream.text())
            assertFalse(freshStream.text().contains("SYNTH-AUDIT-099"))
        } finally {
            cleanupHost(scenario)
        }
    }

    @Test
    fun saveRunsOffMainThread() {
        val entries = listOf(entry(0))
        val expected = auditText(filterAuditEvents(entries))
        val snapshotState = mutableStateOf(snapshot(entries))
        val registry = FakeActivityResultRegistry()
        val stream = CaptureOutputStream()
        val openThreads = CopyOnWriteArrayList<String>()
        val uri = Uri.parse("content://com.srm.manager.test/thread.log")
        Shadows.shadowOf(context.contentResolver).registerOutputStreamSupplier(uri) {
            openThreads += Thread.currentThread().name
            stream.opens.incrementAndGet()
            stream
        }
        val mainThread = Thread.currentThread().name
        var scenario: ActivityScenario<ComponentActivity>? = null
        try {
            scenario = launchHost(snapshotState, registry, ioDispatcher = null)
            composeRule.waitForIdle()
            clickText(label(R.string.mgr_audit_save_text))
            registry.deliver(uri)
            waitForText(label(R.string.mgr_audit_saved))
            assertEquals(1, stream.opens.get())
            assertTrue(openThreads.isNotEmpty())
            assertTrue(stream.writeThreads.isNotEmpty())
            assertTrue("open ran on main thread: $openThreads", openThreads.none { it == mainThread })
            assertTrue("write ran on main thread: ${stream.writeThreads}", stream.writeThreads.none { it == mainThread })
            assertEquals(expected, stream.text())
        } finally {
            cleanupHost(scenario)
        }
    }

    @Test
    fun slowSaveRunsOffMainThreadShowsWorkingRowAndSettlesAfterRelease() {
        val executor = Executors.newSingleThreadExecutor()
        val io = executor.asCoroutineDispatcher()
        val hold = HoldDispatcher(io)
        val mainThread = Thread.currentThread().name
        val entries = listOf(entry(0))
        val expected = auditText(filterAuditEvents(entries))
        val snapshotState = mutableStateOf(snapshot(entries))
        val registry = FakeActivityResultRegistry()
        val stream = CaptureOutputStream()
        val uri = Uri.parse("content://com.srm.manager.test/slow-audit.log")
        Shadows.shadowOf(context.contentResolver).registerOutputStreamSupplier(uri) {
            stream.opens.incrementAndGet()
            stream
        }
        var scenario: ActivityScenario<ComponentActivity>? = null
        try {
            scenario = launchHost(snapshotState, registry, hold)
            composeRule.waitForIdle()
            clickText(label(R.string.mgr_audit_save_text))
            registry.deliver(uri)
            assertTrue(hold.started.await(5, TimeUnit.SECONDS))
            assertTrue(hold.threads.isNotEmpty())
            assertTrue(hold.threads.none { it == mainThread })
            assertEquals(0, stream.opens.get())
            composeRule.waitForIdle()
            composeRule.onNodeWithText(label(R.string.mgr_action_working)).assertExists()
            assertFalse(hasText(label(R.string.mgr_audit_saved)))

            hold.release.countDown()
            waitForText(label(R.string.mgr_audit_saved))
            composeRule.onNodeWithText(label(R.string.mgr_action_working)).assertDoesNotExist()
            assertEquals(1, stream.opens.get())
            assertEquals(1, stream.writeCalls.get())
            assertEquals(expected, stream.text())
        } finally {
            hold.release.countDown()
            cleanupHost(scenario)
            io.close()
            executor.shutdownNow()
        }
    }

    @Test
    fun emptyFilteredStateDisablesActionsAndClearingStaysUnavailable() {
        val snapshotState = mutableStateOf(snapshot(emptyList()))
        val registry = FakeActivityResultRegistry()
        var scenario: ActivityScenario<ComponentActivity>? = null
        try {
            scenario = launchHost(snapshotState, registry)
            composeRule.waitForIdle()
            assertTrue(hasText(label(R.string.mgr_audit_empty)))
            assertFalse(hasText(label(R.string.mgr_audit_save_text)))

            snapshotState.value = snapshot(listOf(entry(0)))
            composeRule.waitForIdle()
            assertTrue(hasText(label(R.string.mgr_audit_copy, 1)))
            setField(0, "missing")
            assertTrue(hasText(label(R.string.mgr_audit_no_events)))
            composeRule.onNodeWithText(label(R.string.mgr_audit_copy, 0)).assertIsNotEnabled()
            composeRule.onNodeWithText(label(R.string.mgr_audit_save_text)).assertIsNotEnabled()
            composeRule.onNodeWithText(label(R.string.mgr_audit_save_json)).assertIsNotEnabled()
            composeRule.onNodeWithText(label(R.string.mgr_audit_share)).assertIsNotEnabled()
            val showing = pluralLabel(R.plurals.mgr_audit_showing, 0, 0, 50)
            assertTrue(hasText(showing))
            assertTrue(showing.contains("cannot clear device audit records"))
        } finally {
            cleanupHost(scenario)
        }
    }

    @Test
    @Config(qualifiers = "zh-rCN", fontScale = 2.0f)
    fun chineseLargeFontExportStaysLocalizedAndComplete() {
        val longDetail = "com.example.one SYNTH-LONG-" + "x".repeat(700)
        val entries = listOf(entry(0, detail = longDetail))
        val expected = auditText(filterAuditEvents(entries))
        val snapshotState = mutableStateOf(snapshot(entries))
        val registry = FakeActivityResultRegistry()
        val stream = CaptureOutputStream()
        val uri = Uri.parse("content://com.srm.manager.test/zh-long.log")
        Shadows.shadowOf(context.contentResolver).registerOutputStreamSupplier(uri) {
            stream.opens.incrementAndGet()
            stream
        }
        var scenario: ActivityScenario<ComponentActivity>? = null
        try {
            scenario = launchHost(snapshotState, registry)
            composeRule.waitForIdle()
            val saveText = label(R.string.mgr_audit_save_text)
            assertTrue(saveText.contains("保存"))
            assertTrue(label(R.string.mgr_audit_save_interrupted).contains("审计"))
            assertTrue(hasText(saveText))
            assertTrue(hasText(label(R.string.mgr_audit_share)))
            assertTrue(hasText(label(R.string.mgr_audit_copy, 1)))
            assertTrue(hasText(pluralLabel(R.plurals.mgr_audit_showing, 1, 1, 50)))

            clickText(saveText)
            registry.deliver(uri)
            composeRule.waitUntil(5_000) { stream.closeCalls.get() == 1 }
            waitForText(label(R.string.mgr_audit_saved))
            assertEquals(1, stream.opens.get())
            assertEquals(expected, stream.text())
            assertTrue(stream.text().contains(longDetail))
        } finally {
            cleanupHost(scenario)
        }
    }
}
