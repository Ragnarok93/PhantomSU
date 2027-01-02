package com.srm.manager.ui

import android.app.Activity
import android.app.Application
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import com.ghostlock.app.R
import com.ghostlock.app.ui.PhantomSuTheme
import com.srm.manager.ManagerController
import com.srm.manager.PackageInstallFailure
import com.srm.manager.UiMessage
import com.srm.manager.data.ManagerRepository
import com.srm.manager.data.ModuleUpdateCheckResult
import com.srm.manager.data.RecoveryDiagnostic
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "w411dp-h891dp")
class ModuleUpdateReviewTest {
    @get:Rule
    val composeRule = createEmptyComposeRule()

    private val context get() = RuntimeEnvironment.getApplication()
    private val createdActivities = CopyOnWriteArrayList<ComponentActivity>()
    private var lifecycleCallbacks: Application.ActivityLifecycleCallbacks? = null
    private var controller: ManagerController? = null
    private var openDownloads = 0
    private var reviewDialogsShown = 0

    @Before
    fun setUp() {
        openDownloads = 0
        reviewDialogsShown = 0
    }

    @After
    fun tearDown() {
        lifecycleCallbacks?.let { context.unregisterActivityLifecycleCallbacks(it) }
        lifecycleCallbacks = null
        controller?.dispose()
        controller = null
        createdActivities.clear()
    }

    private fun label(id: Int, vararg args: Any): String = context.getString(id, *args)

    private fun cacheZips(): List<File> {
        val dir = File(context.cacheDir, "module-updates")
        return dir.listFiles().orEmpty().filter { it.name.endsWith(".zip") }
    }

    private fun waitFor(predicate: () -> Boolean, message: String) {
        val deadline = System.currentTimeMillis() + 15_000
        while (System.currentTimeMillis() < deadline) {
            testIdleMain()
            composeRule.waitForIdle()
            if (runCatching(predicate).getOrDefault(false)) return
            Thread.sleep(20)
        }
        throw AssertionError(message)
    }

    private fun waitForText(text: String) {
        waitFor({
            composeRule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
        }, "Missing text: $text")
    }

    private fun launchModules(
        gateway: FakeManagerGateway,
        client: FakeUpdateClient,
    ): ActivityScenario<ComponentActivity> {
        lifecycleCallbacks?.let { context.unregisterActivityLifecycleCallbacks(it) }
        lifecycleCallbacks = null
        controller?.dispose()
        val newController = refreshedController(gateway)
        controller = newController
        val callbacks = object : Application.ActivityLifecycleCallbacks {
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {
                if (activity is ComponentActivity && !activity.isFinishing) {
                    createdActivities += activity
                    activity.setContent {
                        PhantomSuTheme {
                            val state by newController.state.collectAsState()
                            Column(
                                Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
                            ) {
                                ModulesScreen(state, newController, client)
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

    private fun dialogButton(text: String) = composeRule.onNode(
        hasText(text) and hasAnyAncestor(isDialog()),
    )

    private fun waitForRowUpdateButton() {
        waitFor({
            composeRule.onAllNodesWithText(label(R.string.mgr_modules_update_action))
                .fetchSemanticsNodes().isNotEmpty()
        }, "Update action never appeared")
    }

    private fun openUpdateAndStartDownload() {
        waitForRowUpdateButton()
        composeRule.onAllNodesWithText(label(R.string.mgr_modules_update_action))[0].performClick()
        composeRule.waitForIdle()
        waitForText(label(R.string.mgr_modules_update_title, "probe"))
        dialogButton(label(R.string.mgr_modules_update_action)).performClick()
    }

    private fun waitForReviewTitle(blocked: Boolean) {
        val title = label(
            if (blocked) R.string.mgr_review_title_blocked else R.string.mgr_review_title,
        )
        waitForText(title)
        reviewDialogsShown++
        composeRule.onAllNodesWithText(title).assertCountEquals(1)
    }

    private fun waitForReviewClosed() {
        waitFor({
            composeRule.onAllNodesWithText(label(R.string.mgr_review_title)).fetchSemanticsNodes().isEmpty() &&
                composeRule.onAllNodesWithText(label(R.string.mgr_review_title_blocked))
                    .fetchSemanticsNodes().isEmpty()
        }, "Review dialog did not close")
    }

    private fun assertBlockedReplacementReported() {
        waitFor({
            controller?.state?.value?.message is UiMessage.RepositoryInstall
        }, "Blocked replacement result never arrived")
        val message = controller!!.state.value.message as UiMessage.RepositoryInstall
        assertFalse(message.result.ok)
        val failure = message.result.failure as PackageInstallFailure.Safety
        assertEquals(RecoveryDiagnostic.PRESERVATION_UNKNOWN, failure.diagnostic)
    }

    private fun testClient(
        outcomes: List<ModuleUpdateCheckResult> = emptyList(),
        body: () -> java.io.InputStream,
    ): FakeUpdateClient {
        val downloader = fakeDownloader {
            openDownloads++
            body()
        }
        return FakeUpdateClient(
            downloader = downloader,
            outcomes = ArrayDeque(outcomes),
            fallback = FakeUpdateClient.defaultUpdate(),
        )
    }

    @Test
    // Existing regression-test name retained; the expected outcome is now a blocked replacement.
    fun remoteReviewShowsOriginAndKnownUpgradeThenConfirmsOneHandoffAndCleansArchive() {
        val gateway = FakeManagerGateway()
        val client = testClient { moduleZip().inputStream() }
        val scenario = launchModules(gateway, client)
        try {
            openUpdateAndStartDownload()
            waitForReviewTitle(blocked = false)
            assertEquals(1, openDownloads)
            assertEquals(1, cacheZips().size)

            composeRule.onNodeWithText(
                label(R.string.mgr_review_source_host, "cdn.example.org"),
                substring = true,
            ).assertExists()
            composeRule.onAllNodesWithText("2.0.0", substring = true)
                .fetchSemanticsNodes().also { assertTrue(it.isNotEmpty()) }
            composeRule.onAllNodesWithText("1.0.3", substring = true)
                .fetchSemanticsNodes().also { assertTrue(it.isNotEmpty()) }
            composeRule.onAllNodesWithText("versionCode 2", substring = true)
                .fetchSemanticsNodes().also { assertTrue(it.isNotEmpty()) }
            composeRule.onAllNodesWithText("versionCode 1", substring = true)
                .fetchSemanticsNodes().also { assertTrue(it.isNotEmpty()) }

            // The replacement warning is visible before confirmation.
            composeRule.onAllNodesWithText(
                label(R.string.mgr_review_warn_unsafe_replacement),
                substring = true,
            ).fetchSemanticsNodes().also { assertTrue(it.isNotEmpty()) }
            val confirm = dialogButton(label(R.string.mgr_review_install))
            confirm.assertIsEnabled().performClick()
            waitForReviewClosed()
            waitFor({ cacheZips().isEmpty() && gateway.installCalls == 0 }, "Install did not finish")
            assertBlockedReplacementReported()
            assertTrue(cacheZips().isEmpty())
            assertEquals(0, gateway.installCalls)
            assertEquals(1, reviewDialogsShown)
            assertEquals(1, openDownloads)
            // The dialog is gone; there is no second confirmation control to hand off again.
            composeRule.onAllNodesWithText(label(R.string.mgr_review_install)).assertCountEquals(0)
        } finally {
            scenario.close()
        }
    }

    @Test
    fun doubleTapConfirmHandsOffOnceAndCleansArchive() {
        val gateway = FakeManagerGateway()
        val client = testClient { moduleZip().inputStream() }
        val scenario = launchModules(gateway, client)
        try {
            openUpdateAndStartDownload()
            waitForReviewTitle(blocked = false)
            assertEquals(1, cacheZips().size)
            val confirm = dialogButton(label(R.string.mgr_review_install))
            confirm.assertIsEnabled()
            val click = confirm.fetchSemanticsNode().config[SemanticsActions.OnClick]
            // Invoke the same confirm action twice before recomposition, like a double tap.
            composeRule.runOnUiThread {
                click.action?.invoke()
                click.action?.invoke()
            }
            waitForReviewClosed()
            waitFor({ cacheZips().isEmpty() && gateway.installCalls == 0 }, "Install did not finish")
            assertBlockedReplacementReported()
            Thread.sleep(150)
            testIdleMain()
            composeRule.waitForIdle()
            assertEquals(0, gateway.installCalls)
            assertEquals(1, reviewDialogsShown)
            assertTrue(cacheZips().isEmpty())
            composeRule.onAllNodesWithText(label(R.string.mgr_review_install)).assertCountEquals(0)
        } finally {
            scenario.close()
        }
    }

    @Test
    fun mismatchedIdArchiveIsBlockedWithZeroHandoffsAndNoArchive() {
        val gateway = FakeManagerGateway()
        val client = testClient { moduleZip(id = "other", versionCode = "2").inputStream() }
        val scenario = launchModules(gateway, client)
        try {
            openUpdateAndStartDownload()
            waitForReviewTitle(blocked = true)
            assertEquals(1, openDownloads)
            assertEquals(1, cacheZips().size)
            composeRule.onNodeWithText(
                label(R.string.mgr_review_source_host, "cdn.example.org"),
                substring = true,
            ).assertExists()
            composeRule.onAllNodesWithText(label(R.string.mgr_review_installation_blocked))
                .fetchSemanticsNodes().also { assertTrue(it.isNotEmpty()) }
            dialogButton(label(R.string.mgr_review_install)).assertIsNotEnabled()
            dialogButton(label(R.string.mgr_common_cancel)).performClick()
            waitForReviewClosed()
            assertEquals(0, gateway.installCalls)
            assertTrue(cacheZips().isEmpty())
            assertEquals(1, reviewDialogsShown)
        } finally {
            scenario.close()
        }
    }

    @Test
    fun mismatchedAndOlderArchiveCodesAreBlockedWithZeroHandoffs() {
        for (code in listOf("3", "1", "0")) {
            openDownloads = 0
            val gateway = FakeManagerGateway()
            val client = testClient { moduleZip(versionCode = code).inputStream() }
            val scenario = launchModules(gateway, client)
            try {
                openUpdateAndStartDownload()
                waitForReviewTitle(blocked = true)
                assertEquals(1, cacheZips().size)
                dialogButton(label(R.string.mgr_review_install)).assertIsNotEnabled()
                composeRule.onAllNodesWithText("Version code conflict", substring = true)
                    .fetchSemanticsNodes().also {
                        assertTrue("Expected code conflict for $code", it.isNotEmpty())
                    }
                dialogButton(label(R.string.mgr_common_cancel)).performClick()
                waitForReviewClosed()
                assertEquals(0, gateway.installCalls)
                assertTrue(cacheZips().isEmpty())
                assertEquals(1, openDownloads)
            } finally {
                scenario.close()
            }
        }
    }

    @Test
    fun unknownArchiveVersionStaysUnknownNotUpgradeAndCancellationRemovesArchive() {
        val gateway = FakeManagerGateway()
        val client = testClient { moduleZip(versionCode = null).inputStream() }
        val scenario = launchModules(gateway, client)
        try {
            openUpdateAndStartDownload()
            waitForReviewTitle(blocked = false)
            assertEquals(1, cacheZips().size)
            composeRule.onNodeWithText(
                label(R.string.mgr_review_change, label(R.string.mgr_version_unknown)),
            ).assertExists()
            composeRule.onAllNodesWithText(label(R.string.mgr_version_upgrade))
                .assertCountEquals(0)
            dialogButton(label(R.string.mgr_common_cancel)).performClick()
            waitForReviewClosed()
            assertEquals(0, gateway.installCalls)
            assertTrue(cacheZips().isEmpty())
            assertEquals(1, reviewDialogsShown)
        } finally {
            scenario.close()
        }
    }

    @Test
    fun transportFailureRetryReviewsOnceAndHandsOffOnce() {
        val gateway = FakeManagerGateway()
        val client = testClient(
            outcomes = listOf(ModuleUpdateCheckResult.TransportFailure("HTTP 503")),
        ) { moduleZip().inputStream() }
        val scenario = launchModules(gateway, client)
        try {
            waitForText(label(R.string.mgr_update_check_transport, "HTTP 503"))
            assertEquals(1, client.checkCalls)
            composeRule.onNodeWithText(label(R.string.mgr_update_check_retry)).performClick()
            waitForRowUpdateButton()
            assertTrue(client.checkCalls >= 2)
            openUpdateAndStartDownload()
            waitForReviewTitle(blocked = false)
            dialogButton(label(R.string.mgr_review_install)).performClick()
            waitForReviewClosed()
            waitFor({ cacheZips().isEmpty() && gateway.installCalls == 0 }, "Retry install did not finish")
            assertBlockedReplacementReported()
            assertEquals(1, openDownloads)
            assertEquals(0, gateway.installCalls)
            assertTrue(cacheZips().isEmpty())
        } finally {
            scenario.close()
        }
    }

    @Test
    fun cancelledDownloadLeavesNoReviewHandoffOrTemporaryArchive() {
        val gateway = FakeManagerGateway()
        val stream = GatedInputStream(moduleZip())
        val client = testClient { stream }
        val scenario = launchModules(gateway, client)
        try {
            openUpdateAndStartDownload()
            waitForText(label(R.string.mgr_modules_update_cancel_download))
            assertEquals(1, cacheZips().size)
            dialogButton(label(R.string.mgr_modules_update_cancel_download)).performClick()
            stream.release = true
            waitForText(label(R.string.mgr_modules_update_cancelled))
            waitFor({
                composeRule.onAllNodesWithText(label(R.string.mgr_modules_update_cancel_download))
                    .fetchSemanticsNodes().isEmpty()
            }, "Update download dialog did not close after cancel")
            composeRule.onAllNodesWithText(label(R.string.mgr_review_title)).assertCountEquals(0)
            composeRule.onAllNodesWithText(label(R.string.mgr_review_title_blocked)).assertCountEquals(0)
            assertEquals(0, gateway.installCalls)
            assertTrue(cacheZips().isEmpty())
            assertEquals(0, reviewDialogsShown)
        } finally {
            scenario.close()
        }
    }

    @Test
    fun staleSelectionAtConfirmDiscardsArchiveWithZeroHandoffs() {
        val gateway = FakeManagerGateway()
        val client = testClient { moduleZip().inputStream() }
        val scenario = launchModules(gateway, client)
        try {
            openUpdateAndStartDownload()
            waitForReviewTitle(blocked = false)
            assertEquals(1, cacheZips().size)
            gateway.modulePresent = false
            controller!!.refresh()
            waitFor({
                val state = controller!!.state.value
                state.snapshot.modules.isEmpty() && !state.busy
            }, "Module list did not refresh")
            dialogButton(label(R.string.mgr_review_install)).performClick()
            waitForReviewClosed()
            waitForText(label(R.string.mgr_modules_update_stale))
            assertEquals(0, gateway.installCalls)
            assertTrue(cacheZips().isEmpty())
            assertEquals(1, reviewDialogsShown)
        } finally {
            scenario.close()
        }
    }

    @Test
    fun versionCodeChangeWithSameVersionAtConfirmDiscardsArchiveWithZeroHandoffs() {
        val gateway = FakeManagerGateway()
        val client = testClient { moduleZip().inputStream() }
        val scenario = launchModules(gateway, client)
        try {
            openUpdateAndStartDownload()
            waitForReviewTitle(blocked = false)
            assertEquals(1, cacheZips().size)
            gateway.moduleVersionCode = 2
            controller!!.refresh()
            waitFor({
                val state = controller!!.state.value
                state.snapshot.modules.size == 1 && !state.busy
            }, "Module list did not refresh")
            assertEquals("1.0.3", controller!!.state.value.snapshot.modules.single().version)

            dialogButton(label(R.string.mgr_review_install)).performClick()
            waitForReviewClosed()
            waitForText(label(R.string.mgr_modules_update_stale))
            assertEquals(0, gateway.installCalls)
            waitFor({ cacheZips().isEmpty() }, "Stale archive was not removed")
            assertEquals(1, reviewDialogsShown)
        } finally {
            scenario.close()
        }
    }

    @Test
    fun versionCodeChangeDuringDownloadDiscardsArchiveBeforeReview() {
        val gateway = FakeManagerGateway()
        val stream = GatedInputStream(moduleZip())
        val client = testClient { stream }
        val scenario = launchModules(gateway, client)
        try {
            openUpdateAndStartDownload()
            waitForText(label(R.string.mgr_modules_update_cancel_download))
            assertEquals(1, cacheZips().size)
            gateway.moduleVersionCode = 2
            controller!!.refresh()
            waitFor({
                val state = controller!!.state.value
                state.snapshot.modules.size == 1 && !state.busy
            }, "Module list did not refresh")
            stream.release = true
            waitForText(label(R.string.mgr_modules_update_stale))
            waitFor({
                composeRule.onAllNodesWithText(label(R.string.mgr_modules_update_cancel_download))
                    .fetchSemanticsNodes().isEmpty()
            }, "Update download dialog did not close")
            composeRule.onAllNodesWithText(label(R.string.mgr_review_title)).assertCountEquals(0)
            composeRule.onAllNodesWithText(label(R.string.mgr_review_title_blocked)).assertCountEquals(0)
            assertEquals(0, gateway.installCalls)
            assertTrue(cacheZips().isEmpty())
            assertEquals(0, reviewDialogsShown)
        } finally {
            scenario.close()
        }
    }

    @Test
    fun recreationBeforeConfirmDeletesPendingArchiveAndNeverReopensReview() {
        val gateway = FakeManagerGateway()
        val client = testClient { moduleZip().inputStream() }
        val scenario = launchModules(gateway, client)
        try {
            openUpdateAndStartDownload()
            waitForReviewTitle(blocked = false)
            assertEquals(1, cacheZips().size)
            assertEquals(1, createdActivities.size)
            scenario.recreate()
            waitFor({ createdActivities.size >= 2 }, "Activity was not recreated")
            waitForReviewClosed()
            waitFor({ cacheZips().isEmpty() }, "Pending archive was not removed on recreation")
            assertEquals(0, gateway.installCalls)
            assertEquals(1, reviewDialogsShown)
            assertFalse(cacheZips().isNotEmpty())
        } finally {
            scenario.close()
        }
    }
}
