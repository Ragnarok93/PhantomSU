package com.srm.manager.ui

import android.app.Activity
import android.app.Application
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.test.core.app.ActivityScenario
import com.ghostlock.app.R
import com.ghostlock.app.ui.PhantomSuTheme
import com.srm.manager.data.RISK_PROMPT_SCAN_STALE_MS
import com.srm.manager.data.RISK_PROMPT_TIMEOUT_MS
import com.srm.manager.data.RiskPromptPhase
import com.srm.manager.data.RiskPromptTracker
import com.srm.manager.data.RiskStatusEvent
import com.srm.manager.data.baselineRiskRenderTiming
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Inert event source for host tests. It replays the supplied records
 * synchronously and counts reads; it has no connection to srmd, the shell
 * gateway or a live install.
 */
private class InertRiskEventSource(
    initial: List<RiskStatusEvent> = emptyList(),
    val expectedSessionId: String? = null,
    val unavailable: Boolean = false,
    val maxScanAgeMs: Long = RISK_PROMPT_SCAN_STALE_MS,
) {
    private val events = initial.toMutableList()
    var reads = 0
        private set

    fun add(event: RiskStatusEvent) {
        events += event
    }

    fun read(now: Long, tracker: RiskPromptTracker) {
        reads++
        if (unavailable) tracker.onStatusUnavailable()
        else events.forEach { tracker.onEvent(it, now) }
    }
}

private fun waitingEvent(
    id: String = "req-1",
    item: String = "Probe module",
    reason: String = "Requested root install while scanner rule matched",
    started: Long = 0L,
    deadline: Long = started + RISK_PROMPT_TIMEOUT_MS,
    sessionId: String = "session-1",
    confirmed: Boolean = false,
    confirmedAt: Long? = null,
) = RiskStatusEvent(
    sessionId = sessionId,
    requestId = id,
    item = item,
    phase = RiskPromptPhase.WAITING_CONFIRMATION,
    severity = "high",
    reason = reason,
    startedElapsedMs = started,
    deadlineElapsedMs = deadline,
    confirmed = confirmed,
    confirmedElapsedMs = confirmedAt,
)

private fun finalRiskEvent(
    id: String = "req-1",
    item: String = "Probe module",
    phase: RiskPromptPhase = RiskPromptPhase.EXPIRED,
    reason: String = "final result",
    started: Long = 0L,
    deadline: Long = 0L,
    confirmed: Boolean = false,
    confirmedAt: Long? = null,
) = RiskStatusEvent(
    requestId = id,
    item = item,
    phase = phase,
    severity = "high",
    reason = reason,
    startedElapsedMs = started,
    deadlineElapsedMs = deadline,
    confirmed = confirmed,
    confirmedElapsedMs = confirmedAt,
)

@Composable
private fun PromptHost(
    source: InertRiskEventSource,
    now: State<Long>,
    refreshKey: Int = 0,
) {
    val tracker = remember(source) {
        RiskPromptTracker(
            clock = { now.value },
            expectedSessionId = source.expectedSessionId,
            maxScanAgeMs = source.maxScanAgeMs,
        ).also { source.read(now.value, it) }
    }
    val processedRefresh = remember { intArrayOf(refreshKey) }
    if (refreshKey != processedRefresh[0]) {
        source.read(now.value, tracker)
        processedRefresh[0] = refreshKey
    }
    RiskStatusPromptDialog(state = tracker.state(now.value))
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class RiskStatusPromptComposeTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val context get() = RuntimeEnvironment.getApplication()

    private fun label(id: Int, vararg args: Any): String = context.getString(id, *args)

    private fun assertNoApprovalAction() {
        composeRule.onAllNodesWithText(label(R.string.mgr_review_install)).assertCountEquals(0)
        composeRule.onAllNodesWithText(label(R.string.mgr_review_title)).assertCountEquals(0)
    }

    private fun waitForText(text: String) {
        val deadline = System.currentTimeMillis() + 15_000
        while (System.currentTimeMillis() < deadline) {
            composeRule.waitForIdle()
            if (runCatching {
                    composeRule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
                }.getOrDefault(false)
            ) return
            Thread.sleep(20)
        }
        throw AssertionError("Missing text: $text")
    }

    private fun waitForDisplayedText(text: String) {
        val deadline = System.currentTimeMillis() + 15_000
        while (System.currentTimeMillis() < deadline) {
            composeRule.waitForIdle()
            if (runCatching {
                    composeRule.onNodeWithText(text).assertIsDisplayed()
                    true
                }.getOrDefault(false)
            ) return
            Thread.sleep(20)
        }
        throw AssertionError("Not displayed: $text")
    }

    @Test
    fun firstFrameAt1200ShowsAtMost3800ThenClosedWindowAndFinalExpiry() {
        val now = mutableStateOf(1200L)
        var refreshKey by mutableStateOf(0)
        val source = InertRiskEventSource(listOf(waitingEvent()))
        composeRule.setContent {
            PhantomSuTheme { PromptHost(source, now, refreshKey) }
        }
        composeRule.waitForIdle()

        val timing = baselineRiskRenderTiming(0L, 5000L, 1200L)
        assertEquals(1200L, timing.lostBeforeFirstFrameMs)
        assertEquals(3800L, timing.remainingAfterFirstFrameMs)

        composeRule.onNodeWithText(label(R.string.mgr_risk_prompt_waiting_title)).assertIsDisplayed()
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
        composeRule.onNodeWithText(label(R.string.mgr_risk_prompt_item, "Probe module")).assertExists()
        composeRule.onNodeWithText(
            label(R.string.mgr_risk_prompt_reason, "Requested root install while scanner rule matched"),
        ).assertExists()
        composeRule.onNodeWithText(label(R.string.mgr_risk_prompt_remaining, "0:03"))
            .assertIsDisplayed()
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion))
        composeRule.onAllNodesWithText(label(R.string.mgr_risk_prompt_remaining, "0:04"))
            .assertCountEquals(0)
        composeRule.onAllNodes(hasClickAction()).assertCountEquals(0)
        assertNoApprovalAction()

        composeRule.runOnIdle { now.value = 5000L }
        composeRule.waitForIdle()
        composeRule.onAllNodesWithText(label(R.string.mgr_risk_prompt_waiting_title))
            .assertCountEquals(0)
        composeRule.onNodeWithText(label(R.string.mgr_risk_prompt_window_closed_title))
            .assertIsDisplayed()
        val closedText = label(R.string.mgr_risk_prompt_window_closed_text)
        composeRule.onNodeWithText(closedText).assertExists()
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Error))
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion))
        composeRule.onAllNodesWithText(label(R.string.mgr_risk_prompt_remaining, "0:00"))
            .assertCountEquals(0)
        // The window is closed, but no final outcome has arrived yet.
        composeRule.onAllNodesWithText(label(R.string.mgr_risk_prompt_expired_title))
            .assertCountEquals(0)
        composeRule.onNodeWithText(label(R.string.mgr_common_close)).assertExists()
            .assert(hasClickAction())
        composeRule.onAllNodes(hasClickAction()).assertCountEquals(1)
        assertNoApprovalAction()

        composeRule.runOnIdle {
            source.add(finalRiskEvent(reason = "timed out"))
            refreshKey++
        }
        composeRule.waitForIdle()
        waitForDisplayedText(label(R.string.mgr_risk_prompt_expired_title))
        composeRule.onNodeWithText(label(R.string.mgr_risk_prompt_expired_text)).assertExists()
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Error))
        composeRule.onAllNodesWithText(label(R.string.mgr_risk_prompt_window_closed_title))
            .assertCountEquals(0)
        waitForText(label(R.string.mgr_risk_prompt_item, "Probe module"))
        assertNoApprovalAction()
    }

    @Test
    fun eventAtOrAfterDeadlineShowsClosedWindowWithNoPromptOrRestartedTimer() {
        val now = mutableStateOf(5000L)
        var refreshKey by mutableStateOf(0)
        val source = InertRiskEventSource(listOf(waitingEvent()))
        composeRule.setContent {
            PhantomSuTheme { PromptHost(source, now, refreshKey) }
        }
        composeRule.waitForIdle()

        composeRule.onAllNodesWithText(label(R.string.mgr_risk_prompt_waiting_title))
            .assertCountEquals(0)
        composeRule.onNodeWithText(label(R.string.mgr_risk_prompt_window_closed_title))
            .assertIsDisplayed()
        composeRule.onAllNodesWithText(label(R.string.mgr_risk_prompt_remaining, "0:05"))
            .assertCountEquals(0)
        composeRule.onAllNodesWithText(label(R.string.mgr_risk_prompt_remaining, "0:00"))
            .assertCountEquals(0)
        composeRule.onAllNodesWithText(label(R.string.mgr_risk_prompt_expired_title))
            .assertCountEquals(0)
        composeRule.onAllNodes(hasClickAction()).assertCountEquals(1)
        assertNoApprovalAction()

        composeRule.runOnIdle { now.value = 6500L }
        composeRule.waitForIdle()
        composeRule.onNodeWithText(label(R.string.mgr_risk_prompt_window_closed_title))
            .assertExists()
        composeRule.onAllNodesWithText(label(R.string.mgr_risk_prompt_waiting_title))
            .assertCountEquals(0)

        composeRule.runOnIdle {
            source.add(finalRiskEvent(reason = "backend expired"))
            refreshKey++
        }
        composeRule.waitForIdle()
        waitForDisplayedText(label(R.string.mgr_risk_prompt_expired_title))
        composeRule.onAllNodesWithText(label(R.string.mgr_risk_prompt_window_closed_title))
            .assertCountEquals(0)
        waitForText(label(R.string.mgr_risk_prompt_item, "Probe module"))
    }

    @Test
    fun lateConfirmationAt4900DeliveredAt5400ShowsRecordedThenEstablishedCompletion() {
        val now = mutableStateOf(5400L)
        var refreshKey by mutableStateOf(0)
        val source = InertRiskEventSource(
            listOf(waitingEvent(confirmed = true, confirmedAt = 4900L)),
        )
        composeRule.setContent {
            PhantomSuTheme { PromptHost(source, now, refreshKey) }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText(label(R.string.mgr_risk_prompt_window_confirmed_title))
            .assertIsDisplayed()
        val confirmedText = label(R.string.mgr_risk_prompt_window_confirmed_text)
        composeRule.onNodeWithText(confirmedText).assertExists()
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion))
        composeRule.onAllNodesWithText(label(R.string.mgr_risk_prompt_expired_title))
            .assertCountEquals(0)
        composeRule.onAllNodesWithText(label(R.string.mgr_risk_prompt_confirmed_title))
            .assertCountEquals(0)
        composeRule.onAllNodes(hasClickAction()).assertCountEquals(1)
        assertNoApprovalAction()

        composeRule.runOnIdle {
            source.add(
                finalRiskEvent(
                    phase = RiskPromptPhase.COMPLETE_CONFIRMED,
                    reason = "confirmed install",
                    deadline = 5000L,
                    confirmed = true,
                    confirmedAt = 4900L,
                ),
            )
            refreshKey++
        }
        composeRule.waitForIdle()
        waitForDisplayedText(label(R.string.mgr_risk_prompt_confirmed_title))
        composeRule.onNodeWithText(label(R.string.mgr_risk_prompt_confirmed_title))
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
        waitForText(label(R.string.mgr_risk_prompt_item, "Probe module"))
        composeRule.onAllNodesWithText(label(R.string.mgr_risk_prompt_expired_title))
            .assertCountEquals(0)
        composeRule.onAllNodesWithText(label(R.string.mgr_risk_prompt_window_confirmed_title))
            .assertCountEquals(0)
        assertNoApprovalAction()
    }

    @Test
    fun confirmationAt5000ShowsClosedWindowAndNeverCompletion() {
        val now = mutableStateOf(5400L)
        val source = InertRiskEventSource(
            listOf(
                finalRiskEvent(
                    phase = RiskPromptPhase.COMPLETE_CONFIRMED,
                    reason = "late confirmation",
                    deadline = 5000L,
                    confirmed = true,
                    confirmedAt = 5000L,
                ),
            ),
        )
        composeRule.setContent {
            PhantomSuTheme { PromptHost(source, now) }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText(label(R.string.mgr_risk_prompt_window_closed_title))
            .assertIsDisplayed()
        composeRule.onAllNodesWithText(label(R.string.mgr_risk_prompt_confirmed_title))
            .assertCountEquals(0)
        composeRule.onAllNodesWithText(label(R.string.mgr_risk_prompt_expired_title))
            .assertCountEquals(0)
        composeRule.onAllNodes(hasClickAction()).assertCountEquals(1)
        assertNoApprovalAction()
    }

    @Test
    fun twoQueuedItemsAndDelayedFirstEventShowOnlyActiveItemWithOwnReasonAndCountdown() {
        val now = mutableStateOf(3000L)
        var refreshKey by mutableStateOf(0)
        val source = InertRiskEventSource(
            listOf(
                waitingEvent(id = "a", item = "First module", reason = "first reason", started = 0L),
                waitingEvent(id = "b", item = "Second module", reason = "second reason", started = 3000L),
                waitingEvent(id = "c", item = "Third module", reason = "third reason", started = 3000L),
            ),
        )
        composeRule.setContent {
            PhantomSuTheme { PromptHost(source, now, refreshKey) }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText(label(R.string.mgr_risk_prompt_item, "First module")).assertExists()
        composeRule.onNodeWithText(label(R.string.mgr_risk_prompt_reason, "first reason")).assertExists()
        composeRule.onNodeWithText(label(R.string.mgr_risk_prompt_remaining, "0:02")).assertExists()
        composeRule.onAllNodesWithText(label(R.string.mgr_risk_prompt_item, "Second module"))
            .assertCountEquals(0)
        composeRule.onAllNodesWithText(label(R.string.mgr_risk_prompt_item, "Third module"))
            .assertCountEquals(0)

        composeRule.runOnIdle { now.value = 5000L }
        composeRule.waitForIdle()
        composeRule.onNodeWithText(label(R.string.mgr_risk_prompt_item, "Second module")).assertExists()
        composeRule.onNodeWithText(label(R.string.mgr_risk_prompt_reason, "second reason")).assertExists()
        composeRule.onNodeWithText(label(R.string.mgr_risk_prompt_remaining, "0:03")).assertExists()
        composeRule.onAllNodesWithText(label(R.string.mgr_risk_prompt_item, "First module"))
            .assertCountEquals(0)
        composeRule.onAllNodesWithText(label(R.string.mgr_risk_prompt_reason, "first reason"))
            .assertCountEquals(0)
        composeRule.onAllNodesWithText(label(R.string.mgr_risk_prompt_item, "Third module"))
            .assertCountEquals(0)

        composeRule.runOnIdle {
            now.value = 5500L
            source.add(
                finalRiskEvent(
                    id = "a",
                    item = "First module",
                    phase = RiskPromptPhase.BLOCKED,
                    reason = "first blocked",
                ),
            )
            refreshKey++
        }
        composeRule.waitForIdle()
        waitForText(label(R.string.mgr_risk_prompt_item, "Second module"))
        composeRule.onNodeWithText(label(R.string.mgr_risk_prompt_item, "Second module")).assertExists()
        composeRule.onNodeWithText(label(R.string.mgr_risk_prompt_reason, "second reason")).assertExists()
        composeRule.onNodeWithText(label(R.string.mgr_risk_prompt_remaining, "0:02")).assertExists()
        composeRule.onAllNodesWithText(label(R.string.mgr_risk_prompt_item, "First module"))
            .assertCountEquals(0)
        composeRule.onAllNodesWithText(label(R.string.mgr_risk_prompt_reason, "first blocked"))
            .assertCountEquals(0)
        composeRule.onAllNodesWithText(label(R.string.mgr_risk_prompt_reason, "first reason"))
            .assertCountEquals(0)
        composeRule.onAllNodesWithText(label(R.string.mgr_risk_prompt_blocked_title))
            .assertCountEquals(0)

        composeRule.runOnIdle { now.value = 8000L }
        composeRule.waitForIdle()
        composeRule.onNodeWithText(label(R.string.mgr_risk_prompt_window_closed_title))
            .assertIsDisplayed()
        composeRule.onNodeWithText(label(R.string.mgr_risk_prompt_item, "Second module")).assertExists()
        composeRule.onNodeWithText(label(R.string.mgr_risk_prompt_reason, "second reason")).assertExists()
        composeRule.onAllNodesWithText(label(R.string.mgr_risk_prompt_item, "First module"))
            .assertCountEquals(0)
        composeRule.onAllNodesWithText(label(R.string.mgr_risk_prompt_item, "Third module"))
            .assertCountEquals(0)
        composeRule.onAllNodesWithText(label(R.string.mgr_risk_prompt_blocked_title))
            .assertCountEquals(0)
    }

    @Test
    fun staleScanClearsVisiblePromptAndShowsUnavailable() {
        val now = mutableStateOf(1000L)
        val source = InertRiskEventSource(
            listOf(
                RiskStatusEvent(
                    requestId = "scan-1",
                    item = "Scanning module",
                    phase = RiskPromptPhase.SCANNING,
                    reason = "scanning",
                    startedElapsedMs = 0L,
                ),
            ),
        )
        composeRule.setContent {
            PhantomSuTheme { PromptHost(source, now) }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText(label(R.string.mgr_risk_prompt_scanning_title)).assertIsDisplayed()
        composeRule.onNodeWithText(label(R.string.mgr_risk_prompt_scanning_text)).assertExists()

        composeRule.runOnIdle { now.value = 30_001L }
        composeRule.waitForIdle()
        composeRule.onNodeWithText(label(R.string.mgr_risk_prompt_unknown_title)).assertIsDisplayed()
        val unknownText = label(R.string.mgr_risk_prompt_unknown_text)
        composeRule.onNodeWithText(unknownText).assertExists()
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Error))
        composeRule.onAllNodesWithText(label(R.string.mgr_risk_prompt_scanning_title))
            .assertCountEquals(0)
        composeRule.onAllNodesWithText(label(R.string.mgr_risk_prompt_item, "Scanning module"))
            .assertCountEquals(0)
        composeRule.onNodeWithText(label(R.string.mgr_common_close)).assertExists()
            .assert(hasClickAction())
        assertNoApprovalAction()
    }

    @Test
    fun priorSessionRecordClearsVisiblePromptAndShowsUnknown() {
        val now = mutableStateOf(1000L)
        var refreshKey by mutableStateOf(0)
        val source = InertRiskEventSource(
            initial = listOf(waitingEvent(id = "live", sessionId = "session-current")),
            expectedSessionId = "session-current",
        )
        composeRule.setContent {
            PhantomSuTheme { PromptHost(source, now, refreshKey) }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText(label(R.string.mgr_risk_prompt_waiting_title)).assertIsDisplayed()

        composeRule.runOnIdle {
            now.value = 1500L
            source.add(waitingEvent(id = "old", sessionId = "session-prior"))
            refreshKey++
        }
        composeRule.waitForIdle()
        waitForDisplayedText(label(R.string.mgr_risk_prompt_unknown_title))
        composeRule.onAllNodesWithText(label(R.string.mgr_risk_prompt_waiting_title))
            .assertCountEquals(0)
        composeRule.onAllNodesWithText(label(R.string.mgr_risk_prompt_item, "Probe module"))
            .assertCountEquals(0)
        composeRule.onNodeWithText(label(R.string.mgr_common_close)).assertExists()
            .assert(hasClickAction())
        assertNoApprovalAction()
    }

    @Test
    fun malformedRecordClearsVisiblePromptAndShowsUnknown() {
        val now = mutableStateOf(1000L)
        var refreshKey by mutableStateOf(0)
        val source = InertRiskEventSource(listOf(waitingEvent(id = "live")))
        composeRule.setContent {
            PhantomSuTheme { PromptHost(source, now, refreshKey) }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText(label(R.string.mgr_risk_prompt_waiting_title)).assertIsDisplayed()

        composeRule.runOnIdle {
            now.value = 1500L
            source.add(waitingEvent(id = "bad", deadline = 5001L))
            refreshKey++
        }
        composeRule.waitForIdle()
        waitForDisplayedText(label(R.string.mgr_risk_prompt_unknown_title))
        composeRule.onAllNodesWithText(label(R.string.mgr_risk_prompt_waiting_title))
            .assertCountEquals(0)
        composeRule.onAllNodesWithText(label(R.string.mgr_risk_prompt_remaining, "0:04"))
            .assertCountEquals(0)
        composeRule.onNodeWithText(label(R.string.mgr_common_close)).assertExists()
            .assert(hasClickAction())
        assertNoApprovalAction()
    }

    @Test
    fun blockedItemShowsItemAndReasonWithoutConfirmationControl() {
        val now = mutableStateOf(1000L)
        val blocked = RiskStatusEvent(
            requestId = "req-blocked",
            item = "Dangerous probe",
            phase = RiskPromptPhase.BLOCKED,
            severity = "critical",
            reason = "Blocks suspicious binaries",
            startedElapsedMs = 0L,
        )
        val source = InertRiskEventSource(listOf(blocked))
        composeRule.setContent {
            PhantomSuTheme { PromptHost(source, now) }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText(label(R.string.mgr_risk_prompt_blocked_title)).assertIsDisplayed()
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
        composeRule.onNodeWithText(label(R.string.mgr_risk_prompt_item, "Dangerous probe")).assertExists()
        composeRule.onNodeWithText(label(R.string.mgr_risk_prompt_reason, "Blocks suspicious binaries"))
            .assertExists()
        val blockedText = label(R.string.mgr_risk_prompt_blocked_text)
        composeRule.onNodeWithText(blockedText).assertExists()
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Error))
        composeRule.onNodeWithText(label(R.string.mgr_common_close)).assertExists()
            .assert(hasClickAction())
        composeRule.onAllNodes(hasClickAction()).assertCountEquals(1)
        assertNoApprovalAction()
        assertEquals(false, RiskPromptTracker(clock = { 0L }).apply {
            onEvent(blocked, now = 1000L)
        }.state(1000L).canConfirm)
    }

    @Test
    fun unknownStatusNeverLooksSafeOrOffersConfirmation() {
        val now = mutableStateOf(1000L)
        val source = InertRiskEventSource(unavailable = true)
        composeRule.setContent {
            PhantomSuTheme { PromptHost(source, now) }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText(label(R.string.mgr_risk_prompt_unknown_title)).assertIsDisplayed()
        val unknownText = label(R.string.mgr_risk_prompt_unknown_text)
        composeRule.onNodeWithText(unknownText).assertExists()
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Error))
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion))
        composeRule.onAllNodesWithText(label(R.string.mgr_risk_prompt_waiting_title))
            .assertCountEquals(0)
        composeRule.onAllNodesWithText(label(R.string.mgr_risk_prompt_item, "Probe module"))
            .assertCountEquals(0)
        composeRule.onNodeWithText(label(R.string.mgr_common_close)).assertExists()
            .assert(hasClickAction())
        composeRule.onAllNodes(hasClickAction()).assertCountEquals(1)
        assertNoApprovalAction()
    }

    @Test
    @Config(fontScale = 2.0f)
    fun largeFontLongEnglishPromptKeepsTextAndSemantics() {
        val longItem = "Long module name ".repeat(12).trim()
        val longReason = "The risk scanner matched a long explanation ".repeat(10).trim()
        val now = mutableStateOf(1000L)
        val source = InertRiskEventSource(
            listOf(waitingEvent(item = longItem, reason = longReason)),
        )
        composeRule.setContent {
            PhantomSuTheme { PromptHost(source, now) }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText(label(R.string.mgr_risk_prompt_waiting_title))
            .assertIsDisplayed()
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
        composeRule.onNodeWithText(label(R.string.mgr_risk_prompt_item, longItem)).assertExists()
        composeRule.onNodeWithText(label(R.string.mgr_risk_prompt_reason, longReason)).assertExists()
        composeRule.onNodeWithText(label(R.string.mgr_risk_prompt_remaining, "0:04"))
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion))
        assertNoApprovalAction()
    }

    @Test
    @Config(fontScale = 2.0f, qualifiers = "zh-rCN")
    fun largeFontLongSimplifiedChineseBlockedPromptKeepsTextAndSemantics() {
        val longItem = "危险模块名称很长".repeat(12)
        val longReason = "风险扫描器匹配了一条很长的规则说明".repeat(10)
        val now = mutableStateOf(1000L)
        val source = InertRiskEventSource(
            listOf(
                RiskStatusEvent(
                    requestId = "zh",
                    item = longItem,
                    phase = RiskPromptPhase.BLOCKED,
                    reason = longReason,
                    startedElapsedMs = 0L,
                ),
            ),
        )
        composeRule.setContent {
            PhantomSuTheme { PromptHost(source, now) }
        }
        composeRule.waitForIdle()
        assertEquals("安装已阻止", context.getString(R.string.mgr_risk_prompt_blocked_title))
        composeRule.onNodeWithText(context.getString(R.string.mgr_risk_prompt_blocked_title))
            .assertIsDisplayed()
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
        composeRule.onNodeWithText(context.getString(R.string.mgr_risk_prompt_item, longItem))
            .assertExists()
        composeRule.onNodeWithText(context.getString(R.string.mgr_risk_prompt_reason, longReason))
            .assertExists()
        composeRule.onNodeWithText(context.getString(R.string.mgr_risk_prompt_blocked_text))
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Error))
        assertNoApprovalAction()
    }
}

@Composable
private fun LifecyclePromptHost(
    source: InertRiskEventSource,
    now: State<Long>,
) {
    val lifecycleOwner = LocalLifecycleOwner.current
    val tracker = remember(source) {
        RiskPromptTracker(
            clock = { now.value },
            expectedSessionId = source.expectedSessionId,
            maxScanAgeMs = source.maxScanAgeMs,
        ).also { source.read(now.value, it) }
    }
    var snapshot by remember { mutableStateOf(tracker.state(now.value)) }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_START) {
                source.read(now.value, tracker)
                snapshot = tracker.state(now.value)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    RiskStatusPromptDialog(state = snapshot)
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class RiskPromptLifecycleTest {
    @get:Rule
    val composeRule = createEmptyComposeRule()

    private val context get() = RuntimeEnvironment.getApplication()
    private var lifecycleCallbacks: Application.ActivityLifecycleCallbacks? = null

    @After
    fun tearDown() {
        lifecycleCallbacks?.let { context.unregisterActivityLifecycleCallbacks(it) }
        lifecycleCallbacks = null
    }

    private fun label(id: Int, vararg args: Any): String = context.getString(id, *args)

    private fun idleAll() {
        testIdleMain()
        composeRule.waitForIdle()
    }

    private fun waitFor(predicate: () -> Boolean, message: String) {
        val deadline = System.currentTimeMillis() + 15_000
        while (System.currentTimeMillis() < deadline) {
            idleAll()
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

    private fun waitForDisplayedText(text: String) {
        waitFor({
            composeRule.onNodeWithText(text).assertIsDisplayed()
            true
        }, "Not displayed: $text")
    }

    private fun launchPromptHost(
        source: InertRiskEventSource,
        now: MutableState<Long>,
    ): ActivityScenario<ComponentActivity> {
        if (lifecycleCallbacks == null) {
            val callbacks = object : Application.ActivityLifecycleCallbacks {
                override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {
                    if (activity is ComponentActivity && !activity.isFinishing) {
                        activity.setContent {
                            PhantomSuTheme { LifecyclePromptHost(source, now) }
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
        }
        return ActivityScenario.launch(ComponentActivity::class.java)
    }

    @Test
    fun backgroundingStopsReadsAndUpdatesThenReturnUsesOriginalDeadlineWithoutReplay() {
        val now = mutableStateOf(1000L)
        val source = InertRiskEventSource(
            listOf(waitingEvent(id = "lifecycle-1", item = "Lifecycle module", started = 0L, deadline = 5000L)),
        )
        val scenario = launchPromptHost(source, now)
        try {
            waitForText(label(R.string.mgr_risk_prompt_item, "Lifecycle module"))
            composeRule.onNodeWithText(label(R.string.mgr_risk_prompt_remaining, "0:04"))
                .assertExists()
            composeRule.onAllNodes(hasClickAction()).assertCountEquals(0)
            val readsBeforeHide = source.reads
            assertTrue(readsBeforeHide >= 1)

            scenario.moveToState(Lifecycle.State.CREATED)
            idleAll()
            val readsWhileHidden = source.reads
            composeRule.runOnIdle { now.value = 3000L }
            idleAll()
            assertEquals("hidden host must not read or update", readsWhileHidden, source.reads)

            scenario.moveToState(Lifecycle.State.RESUMED)
            waitForText(label(R.string.mgr_risk_prompt_remaining, "0:02"))
            composeRule.onNodeWithText(label(R.string.mgr_risk_prompt_item, "Lifecycle module"))
                .assertExists()
            composeRule.onAllNodesWithText(label(R.string.mgr_risk_prompt_remaining, "0:05"))
                .assertCountEquals(0)
            assertTrue("return must refresh from the inert source", source.reads > readsWhileHidden)
            composeRule.onAllNodes(hasClickAction()).assertCountEquals(0)
            composeRule.onAllNodesWithText(label(R.string.mgr_review_install)).assertCountEquals(0)

            val readsBeforeSecondHide = source.reads
            scenario.moveToState(Lifecycle.State.CREATED)
            idleAll()
            composeRule.runOnIdle { now.value = 6000L }
            idleAll()
            assertEquals(readsBeforeSecondHide, source.reads)
            scenario.moveToState(Lifecycle.State.RESUMED)
            waitForText(label(R.string.mgr_risk_prompt_window_closed_title))
            composeRule.onNodeWithText(label(R.string.mgr_risk_prompt_window_closed_text))
                .assertExists()
            composeRule.onAllNodesWithText(label(R.string.mgr_risk_prompt_expired_title))
                .assertCountEquals(0)
            composeRule.onAllNodesWithText(label(R.string.mgr_risk_prompt_remaining, "0:05"))
                .assertCountEquals(0)
            composeRule.onNodeWithText(label(R.string.mgr_risk_prompt_item, "Lifecycle module"))
                .assertExists()
            composeRule.onAllNodesWithText(label(R.string.mgr_review_install)).assertCountEquals(0)
            composeRule.onAllNodes(hasClickAction()).assertCountEquals(1)
        } finally {
            scenario.close()
        }
    }

    @Test
    fun rotationRecreationAndProcessRestartKeepOriginalDeadlineWithoutReplay() {
        val now = mutableStateOf(1000L)
        val source = InertRiskEventSource(
            listOf(waitingEvent(id = "lifecycle-2", item = "Rotation module", started = 0L, deadline = 5000L)),
        )
        var scenario = launchPromptHost(source, now)
        try {
            waitForText(label(R.string.mgr_risk_prompt_item, "Rotation module"))
            composeRule.onNodeWithText(label(R.string.mgr_risk_prompt_remaining, "0:04"))
                .assertExists()

            composeRule.runOnIdle { now.value = 3000L }
            scenario.recreate()
            waitForText(label(R.string.mgr_risk_prompt_remaining, "0:02"))
            composeRule.onNodeWithText(label(R.string.mgr_risk_prompt_item, "Rotation module"))
                .assertExists()
            composeRule.onAllNodesWithText(label(R.string.mgr_risk_prompt_remaining, "0:05"))
                .assertCountEquals(0)
            composeRule.onAllNodes(hasClickAction()).assertCountEquals(0)
            composeRule.onAllNodesWithText(label(R.string.mgr_review_install)).assertCountEquals(0)

            val readsBeforeRestart = source.reads
            scenario.close()
            scenario = launchPromptHost(source, now)
            waitForText(label(R.string.mgr_risk_prompt_item, "Rotation module"))
            waitForText(label(R.string.mgr_risk_prompt_remaining, "0:02"))
            composeRule.onAllNodesWithText(label(R.string.mgr_risk_prompt_remaining, "0:05"))
                .assertCountEquals(0)
            assertTrue("fresh host must re-read the inert source", source.reads > readsBeforeRestart)
            composeRule.onAllNodes(hasClickAction()).assertCountEquals(0)
            composeRule.onAllNodesWithText(label(R.string.mgr_review_install)).assertCountEquals(0)
        } finally {
            scenario.close()
        }
    }
}
