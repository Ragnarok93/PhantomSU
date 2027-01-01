package com.srm.manager.ui

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.ghostlock.app.R
import com.srm.manager.UiState
import com.srm.manager.data.ManagerSnapshot
import com.srm.manager.data.ServiceState
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class DecisionReviewDialogTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun failedSaveKeepsReviewOpenAndAnnouncesThatNothingWasSent() {
        val activity = compose.activity
        val prefs = activity.getSharedPreferences("phantomsu_decisions", Context.MODE_PRIVATE)
        val original = "{broken"
        prefs.edit().putString("records", original).commit()
        val pkg = "org.example.notes"
        val app = InstalledApp(pkg, "Notes", 10123, enabled = true, system = false, sharedUidPackages = listOf(pkg))
        shadowOf(activity.packageManager).setPackagesForUid(app.uid, pkg)
        val review = PendingConsent(app, action = ConsentAction.REJECT)
        val state = UiState(snapshot = ManagerSnapshot(service = ServiceState.READY, sessionLive = true))
        var dismissals = 0
        var submissions = 0
        var confirmations = 0
        compose.setContent {
            DecisionReviewDialog(
                pending = review,
                state = state,
                onDismiss = { dismissals++ },
                onSubmitted = { submissions++ },
                onConfirmed = { _, _ -> confirmations++ },
            )
        }
        val action = activity.getString(R.string.mgr_consent_action_reject)
        val message = activity.getString(R.string.mgr_consent_journal_save_failed)
        compose.onNode(hasText(action) and hasClickAction()).performClick()
        compose.onNodeWithText(message).performScrollTo().assertIsDisplayed()
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Error))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
        assertEquals(0, confirmations)
        assertEquals(0, submissions)
        assertEquals(0, dismissals)
        assertEquals(original, prefs.getString("records", null))
        compose.onNodeWithText(activity.getString(R.string.mgr_common_cancel)).performClick()
        compose.runOnIdle { assertEquals(1, dismissals) }
    }
}
