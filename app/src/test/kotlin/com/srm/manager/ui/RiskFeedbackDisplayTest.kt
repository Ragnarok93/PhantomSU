package com.srm.manager.ui

import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import com.ghostlock.app.R
import com.srm.manager.data.PackageProvenance
import com.srm.manager.data.PackageProvenanceKind
import com.srm.manager.data.PackageReview
import com.srm.manager.data.RiskProtectionState
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class RiskFeedbackDisplayTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun scannerStatusAppearsOnceAndUnavailableProtectionIsAnnounced() = checkFeedback()

    @Test
    @Config(qualifiers = "zh-rCN", fontScale = 2.0f)
    fun scannerStatusAppearsOnceInLargeChineseText() = checkFeedback()

    private fun checkFeedback() {
        val scanner = mutableStateOf(RiskProtectionState.ENABLED)
        val busy = mutableStateOf(false)
        val review = PackageReview(
            provenance = PackageProvenance(PackageProvenanceKind.LOCAL_FILE, "Sample"),
            archiveName = "sample.zip",
            archiveBytes = 0L,
            computedSha256 = "",
        )
        compose.setContent {
            PackageReviewDialog(review, busy.value, scanner.value, onCancel = {}, onConfirm = { error("Unexpected action") })
        }
        val activity = compose.activity
        val note = activity.getString(R.string.mgr_review_installing_risk_note)
        val ready = activity.getString(R.string.mgr_review_status_ready)
        compose.onNodeWithText(activity.getString(R.string.mgr_review_unknown_evidence)).assertDoesNotExist()
        compose.onNodeWithText(activity.getString(R.string.mgr_review_risk_reasons)).assertDoesNotExist()
        compose.onNodeWithText(ready).assertExists()
        compose.onNodeWithText(note).assertDoesNotExist()
        compose.runOnIdle { busy.value = true }
        compose.onNodeWithText(ready).assertDoesNotExist()
        compose.onNodeWithText(note).assertExists()
        for ((state, id) in listOf(
            RiskProtectionState.ENABLED to R.string.mgr_risk_protection_enabled,
            RiskProtectionState.DISABLED to R.string.mgr_risk_protection_disabled,
            RiskProtectionState.UNKNOWN to R.string.mgr_risk_protection_unknown,
        )) {
            compose.runOnIdle { scanner.value = state }
            val message = activity.getString(id)
            compose.onAllNodesWithText(message, substring = true).assertCountEquals(1)
            val status = compose.onNodeWithText(activity.getString(R.string.mgr_review_risk_protection, message))
            status.assertExists()
            if (state != RiskProtectionState.ENABLED) {
                status.assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Error))
            }
        }
    }
}
