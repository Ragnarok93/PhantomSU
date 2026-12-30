package com.srm.manager.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import com.ghostlock.app.R
import com.srm.manager.data.WebUiDownloadPhase
import com.srm.manager.data.WebUiDownloadProgress
import com.srm.manager.data.WebUiDownloadRequest
import com.srm.manager.data.formatByteSize
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class WebUiDownloadDialogTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val context get() = RuntimeEnvironment.getApplication()

    private fun label(id: Int, vararg args: Any): String = context.getString(id, *args)

    private val request = WebUiDownloadRequest(
        path = "files/report.zip",
        url = "https://phantomsu.local/files/report.zip",
        suggestedFilename = "report.zip",
    )

    @Test
    fun confirmationValidatesNameBeforeAndroidPicker() {
        val confirmed = AtomicReference<String?>(null)
        val cancelled = AtomicInteger()
        composeRule.setContent {
            MaterialTheme {
                WebUiDownloadConfirmDialog(
                    request = request,
                    onCancel = { cancelled.incrementAndGet() },
                    onConfirm = { confirmed.set(it) },
                )
            }
        }
        composeRule.onNodeWithText(label(R.string.mgr_webui_download_title)).assertIsDisplayed()
        composeRule.onNodeWithText(label(R.string.mgr_webui_download_source, request.path)).assertIsDisplayed()
        composeRule.onNodeWithText(label(R.string.mgr_webui_download_note)).assertIsDisplayed()
        composeRule.onNode(hasSetTextAction()).performTextReplacement("bad/name")
        composeRule.waitForIdle()
        composeRule.onNodeWithText(label(R.string.mgr_webui_download_err_chars)).assertIsDisplayed()
        composeRule.onNodeWithText(label(R.string.mgr_webui_download_choose)).assertIsNotEnabled()

        composeRule.onNode(hasSetTextAction()).performTextReplacement("  ")
        composeRule.waitForIdle()
        composeRule.onNodeWithText(label(R.string.mgr_webui_download_err_empty)).assertIsDisplayed()
        composeRule.onNodeWithText(label(R.string.mgr_webui_download_choose)).assertIsNotEnabled()

        composeRule.onNode(hasSetTextAction()).performTextReplacement("  final.zip  ")
        composeRule.waitForIdle()
        composeRule.onNodeWithText(label(R.string.mgr_webui_download_err_empty)).assertDoesNotExist()
        composeRule.onNodeWithText(label(R.string.mgr_webui_download_choose)).assertIsEnabled().performClick()
        composeRule.waitForIdle()
        assertEquals("final.zip", confirmed.get())
        assertEquals(0, cancelled.get())

        composeRule.onNodeWithText(label(R.string.mgr_common_cancel)).performClick()
        composeRule.waitForIdle()
        assertEquals(1, cancelled.get())
    }

    @Test
    fun progressDialogShowsIndeterminateThenDeterminateProgressAndCancels() {
        val progress = AtomicReference(
            WebUiDownloadProgress(WebUiDownloadPhase.FETCHING, 0L, -1L),
        )
        val cancelled = AtomicInteger()
        composeRule.setContent {
            MaterialTheme {
                WebUiDownloadProgressDialog(
                    progress = progress.get(),
                    filename = "report.zip",
                    onCancel = { cancelled.incrementAndGet() },
                )
            }
        }
        composeRule.onNodeWithText(label(R.string.mgr_webui_download_progress_title)).assertIsDisplayed()
        composeRule.onNodeWithText("report.zip").assertIsDisplayed()
        composeRule.onNodeWithText(label(R.string.mgr_webui_download_fetching)).assertIsDisplayed()
        composeRule.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo))
            .assert(
                SemanticsMatcher.expectValue(
                    SemanticsProperties.ProgressBarRangeInfo,
                    ProgressBarRangeInfo.Indeterminate,
                ),
            )
        composeRule.onNodeWithText(label(R.string.mgr_webui_download_cancel)).assertIsEnabled().performClick()
        composeRule.waitForIdle()
        assertEquals(1, cancelled.get())
    }

    @Test
    fun determinateProgressTextMatchesWrittenBytes() {
        composeRule.setContent {
            MaterialTheme {
                WebUiDownloadProgressDialog(
                    progress = WebUiDownloadProgress(WebUiDownloadPhase.SAVING, 512L, 1024L),
                    filename = "report.zip",
                    onCancel = {},
                )
            }
        }
        composeRule.onNodeWithText(
            label(
                R.string.mgr_webui_download_saving,
                formatByteSize(512L),
                formatByteSize(1024L),
            ),
        ).assertIsDisplayed()
        composeRule.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo))
            .assert(
                SemanticsMatcher.expectValue(
                    SemanticsProperties.ProgressBarRangeInfo,
                    ProgressBarRangeInfo(0.5f, 0f..1f, 0),
                ),
            )
        composeRule.onNodeWithText(label(R.string.mgr_webui_download_fetching)).assertDoesNotExist()
    }
}
