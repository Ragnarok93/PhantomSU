package com.srm.manager.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RiskPromptTrackerTest {
    private fun waiting(
        id: String = "req-1",
        item: String = "module probe",
        reason: String = "matches high risk rule",
        started: Long = 0L,
        deadline: Long = started + RISK_PROMPT_TIMEOUT_MS,
        sessionId: String = "session-1",
        version: Int = 1,
        confirmed: Boolean = false,
        confirmedAt: Long? = null,
    ) = RiskStatusEvent(
        version = version,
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

    private fun finalEvent(
        id: String = "req-1",
        item: String = "module probe",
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

    @Test
    fun firstFrameAt1200ShowsAtMost3800RemainingAndClosesWindowAtDeadline() {
        val tracker = RiskPromptTracker(clock = { 0L })
        assertTrue(tracker.state(0L) is RiskPromptUiState.Idle)
        tracker.onEvent(waiting(), now = 1200L)

        val active = tracker.state(1200L)
        assertTrue(active is RiskPromptUiState.Pending)
        active as RiskPromptUiState.Pending
        assertEquals("req-1", active.requestId)
        assertEquals("module probe", active.item)
        assertEquals("matches high risk rule", active.reason)
        assertEquals("high", active.severity)
        assertEquals(RiskPromptPhase.WAITING_CONFIRMATION, active.phase)
        assertEquals(3800L, active.remainingMs)
        assertFalse(active.canConfirm)

        val lastMoment = tracker.state(4999L)
        assertTrue(lastMoment is RiskPromptUiState.Pending)
        assertEquals(1L, (lastMoment as RiskPromptUiState.Pending).remainingMs)

        val closed = tracker.state(5000L)
        assertTrue(closed is RiskPromptUiState.WindowClosed)
        closed as RiskPromptUiState.WindowClosed
        assertEquals("module probe", closed.item)
        assertEquals("matches high risk rule", closed.reason)
        assertEquals(5000L, closed.closedAtElapsedMs)
        assertFalse(closed.confirmedOnTime)
        assertFalse(closed.canConfirm)
        // Time passing does not invent a final result.
        assertTrue(tracker.state(7000L) is RiskPromptUiState.WindowClosed)

        tracker.onEvent(finalEvent(reason = "timed out"), now = 7001L)
        val outcome = tracker.state(7001L)
        assertTrue(outcome is RiskPromptUiState.Outcome)
        outcome as RiskPromptUiState.Outcome
        assertEquals(RiskPromptPhase.EXPIRED, outcome.phase)
        assertEquals("timed out", outcome.reason)
        assertFalse(outcome.canConfirm)
    }

    @Test
    fun eventAtOrAfterDeadlineClosesWindowAndOutcomeStaysUnknownUntilValidResult() {
        for (arrival in listOf(5000L, 5001L, 7000L)) {
            val tracker = RiskPromptTracker(clock = { arrival })
            tracker.onEvent(waiting(), now = arrival)
            val state = tracker.state(arrival)
            assertTrue("arrival $arrival must not be actionable", state is RiskPromptUiState.WindowClosed)
            state as RiskPromptUiState.WindowClosed
            assertFalse(state.confirmedOnTime)
            assertEquals(5000L, state.closedAtElapsedMs)
            assertFalse(state.canConfirm)
            assertFalse(tracker.state(arrival + 2000L) is RiskPromptUiState.Pending)

            tracker.onEvent(finalEvent(reason = "valid timeout result"), now = arrival + 2001L)
            val outcome = tracker.state(arrival + 2001L) as RiskPromptUiState.Outcome
            assertEquals(RiskPromptPhase.EXPIRED, outcome.phase)
            assertEquals("valid timeout result", outcome.reason)
        }
    }

    @Test
    fun confirmedAt4900DeliveredAt5400PreservesOnTimeConfirmationAndRealCompletion() {
        val completed = RiskPromptTracker(clock = { 0L })
        completed.onEvent(
            finalEvent(
                phase = RiskPromptPhase.COMPLETE_CONFIRMED,
                reason = "confirmed install",
                deadline = 5000L,
                confirmed = true,
                confirmedAt = 4900L,
            ),
            now = 5400L,
        )
        val done = completed.state(5400L)
        assertTrue(done is RiskPromptUiState.Outcome)
        assertEquals(
            RiskPromptPhase.COMPLETE_CONFIRMED,
            (done as RiskPromptUiState.Outcome).phase,
        )
        assertFalse(done.canConfirm)

        // A confirmation record without a completion result does not report completion.
        val confirmation = RiskPromptTracker(clock = { 0L })
        confirmation.onEvent(waiting(confirmed = true, confirmedAt = 4900L), now = 5400L)
        val closed = confirmation.state(5400L)
        assertTrue(closed is RiskPromptUiState.WindowClosed)
        closed as RiskPromptUiState.WindowClosed
        assertTrue(closed.confirmedOnTime)
        assertEquals(4900L, closed.closedAtElapsedMs)
        assertFalse(closed.canConfirm)

        confirmation.onEvent(
            finalEvent(
                phase = RiskPromptPhase.COMPLETE_CONFIRMED,
                reason = "confirmed install",
                deadline = 5000L,
                confirmed = true,
                confirmedAt = 4900L,
            ),
            now = 5500L,
        )
        val completedLater = confirmation.state(5500L)
        assertTrue(completedLater is RiskPromptUiState.Outcome)
        assertEquals(
            RiskPromptPhase.COMPLETE_CONFIRMED,
            (completedLater as RiskPromptUiState.Outcome).phase,
        )
    }

    @Test
    fun confirmationBoundaryAccepts4999AndClosesWindowAt5000And5001() {
        for (confirmedAt in listOf(4999L, 5000L, 5001L)) {
            val tracker = RiskPromptTracker(clock = { 0L })
            tracker.onEvent(
                waiting(confirmed = true, confirmedAt = confirmedAt),
                now = 5100L,
            )
            val closed = tracker.state(5100L)
            assertTrue(closed is RiskPromptUiState.WindowClosed)
            closed as RiskPromptUiState.WindowClosed
            assertEquals(confirmedAt < 5000L, closed.confirmedOnTime)
            assertFalse(closed.canConfirm)

            val completed = RiskPromptTracker(clock = { 0L })
            completed.onEvent(
                finalEvent(
                    phase = RiskPromptPhase.COMPLETE_CONFIRMED,
                    deadline = 5000L,
                    confirmed = true,
                    confirmedAt = confirmedAt,
                ),
                now = 5400L,
            )
            val result = completed.state(5400L)
            if (confirmedAt < 5000L) {
                assertTrue(result is RiskPromptUiState.Outcome)
                assertEquals(
                    RiskPromptPhase.COMPLETE_CONFIRMED,
                    (result as RiskPromptUiState.Outcome).phase,
                )
            } else {
                assertTrue("confirmation at $confirmedAt must not complete", result is RiskPromptUiState.WindowClosed)
                assertFalse((result as RiskPromptUiState.WindowClosed).confirmedOnTime)
            }
        }
    }

    @Test
    fun twoQueuedItemsAndDelayedFirstEventNeverTransferResultReasonOrCountdown() {
        val tracker = RiskPromptTracker(clock = { 0L })
        tracker.onEvent(
            waiting(id = "a", item = "item A", reason = "reason A", started = 0L, deadline = 5000L),
            now = 100L,
        )
        tracker.onEvent(
            waiting(id = "b", item = "item B", reason = "reason B", started = 3000L, deadline = 8000L),
            now = 3000L,
        )
        // A third pending item is not inferred or shown.
        tracker.onEvent(
            waiting(id = "c", item = "item C", reason = "reason C", started = 3000L, deadline = 8000L),
            now = 3500L,
        )

        val first = tracker.state(3500L) as RiskPromptUiState.Pending
        assertEquals("a", first.requestId)
        assertEquals(1500L, first.remainingMs)

        // A reaches its deadline; B becomes active with B's own deadline and reason.
        val second = tracker.state(5000L)
        assertTrue(second is RiskPromptUiState.Pending)
        second as RiskPromptUiState.Pending
        assertEquals("b", second.requestId)
        assertEquals("item B", second.item)
        assertEquals("reason B", second.reason)
        assertEquals(3000L, second.remainingMs)

        // A delayed result from the first item must not change B or replace its display.
        tracker.onEvent(
            finalEvent(
                id = "a",
                item = "item A",
                phase = RiskPromptPhase.BLOCKED,
                reason = "A blocked",
            ),
            now = 5500L,
        )
        tracker.onEvent(
            waiting(
                id = "a",
                item = "item A",
                reason = "A reopened?",
                started = 0L,
                deadline = 5000L,
                confirmed = true,
                confirmedAt = 4900L,
            ),
            now = 5600L,
        )
        val stillSecond = tracker.state(5600L)
        assertTrue(stillSecond is RiskPromptUiState.Pending)
        stillSecond as RiskPromptUiState.Pending
        assertEquals("b", stillSecond.requestId)
        assertEquals("item B", stillSecond.item)
        assertEquals("reason B", stillSecond.reason)
        assertEquals(2400L, stillSecond.remainingMs)

        val bClosed = tracker.state(8000L)
        assertTrue(bClosed is RiskPromptUiState.WindowClosed)
        bClosed as RiskPromptUiState.WindowClosed
        assertEquals("item B", bClosed.item)
        assertEquals("reason B", bClosed.reason)
        assertEquals(8000L, bClosed.closedAtElapsedMs)

        // A snapshot replay must not admit an item that was dropped when the queue was full.
        tracker.onEvent(
            waiting(
                id = "c",
                item = "item C",
                reason = "reason C",
                started = 3000L,
                deadline = 8000L,
            ),
            now = 8100L,
        )
        val afterReplayC = tracker.state(8100L) as RiskPromptUiState.WindowClosed
        assertEquals("item B", afterReplayC.item)
        assertEquals("reason B", afterReplayC.reason)

        // Even after B closes, the superseded item A cannot replace B's display.
        tracker.onEvent(
            finalEvent(
                id = "a",
                item = "item A",
                phase = RiskPromptPhase.EXPIRED,
                reason = "A expired",
            ),
            now = 8100L,
        )
        val afterLateA = tracker.state(8100L) as RiskPromptUiState.WindowClosed
        assertEquals("item B", afterLateA.item)
        assertEquals("reason B", afterLateA.reason)
        assertEquals("b", afterLateA.requestId)
        assertFalse(afterLateA.canConfirm)
    }

    @Test
    fun blockedItemShowsReasonAndLateRecordsCannotReopenOrApprove() {
        val tracker = RiskPromptTracker(clock = { 0L })
        val blocked = RiskStatusEvent(
            requestId = "req-blocked",
            item = "blocked module",
            phase = RiskPromptPhase.BLOCKED,
            severity = "critical",
            reason = "matches borrow rules",
            startedElapsedMs = 100L,
        )
        tracker.onEvent(blocked, now = 1000L)
        val state = tracker.state(1000L)
        assertTrue(state is RiskPromptUiState.Outcome)
        state as RiskPromptUiState.Outcome
        assertEquals(RiskPromptPhase.BLOCKED, state.phase)
        assertEquals("blocked module", state.item)
        assertEquals("matches borrow rules", state.reason)
        assertFalse(state.canConfirm)

        tracker.onEvent(waiting(id = "req-blocked"), now = 1100L)
        tracker.onEvent(
            finalEvent(
                id = "unknown-late",
                phase = RiskPromptPhase.COMPLETE_CONFIRMED,
                deadline = 5000L,
                confirmed = true,
                confirmedAt = 4900L,
            ),
            now = 1200L,
        )
        val stillBlocked = tracker.state(1200L) as RiskPromptUiState.Outcome
        assertEquals(RiskPromptPhase.BLOCKED, stillBlocked.phase)
        assertEquals("req-blocked", stillBlocked.requestId)
    }

    @Test
    fun staleScanAndPriorSessionClearPromptAndShowUnknown() {
        val scanning = RiskPromptTracker(clock = { 0L })
        scanning.onEvent(
            RiskStatusEvent(
                requestId = "scan-1",
                item = "scanning module",
                phase = RiskPromptPhase.SCANNING,
                startedElapsedMs = 0L,
            ),
            now = 1000L,
        )
        assertTrue(scanning.state(30_000L) is RiskPromptUiState.Pending)
        assertEquals(RiskPromptUiState.Unknown, scanning.state(30_001L))
        assertFalse(scanning.state(30_001L).canConfirm)
        assertTrue(scanning.state(30_001L) !is RiskPromptUiState.Pending)

        val priorSession = RiskPromptTracker(
            clock = { 0L },
            expectedSessionId = "session-current",
        )
        priorSession.onEvent(
            waiting(id = "live", sessionId = "session-current"),
            now = 1000L,
        )
        assertTrue(priorSession.state(1000L) is RiskPromptUiState.Pending)
        priorSession.onEvent(
            waiting(id = "old", sessionId = "session-prior"),
            now = 1100L,
        )
        assertEquals(RiskPromptUiState.Unknown, priorSession.state(1100L))
        assertFalse(priorSession.state(1100L) is RiskPromptUiState.Pending)
    }

    @Test
    fun missingFieldsInvalidDeadlineAndMalformedRecordShowUnknownNeverApproval() {
        data class Case(
            val name: String,
            val event: RiskStatusEvent,
        )

        val cases = listOf(
            Case("blank request id", waiting(id = "")),
            Case("blank item", waiting(item = " ")),
            Case("blank session", waiting(sessionId = "")),
            Case("missing confirmation time", waiting(confirmed = true, confirmedAt = null)),
            Case("invalid deadline", waiting(deadline = 5001L)),
            Case("unsupported version", waiting().copy(version = 2)),
            Case("wrong timeout", waiting().copy(timeoutMs = 6000L)),
            Case("future start", waiting(started = 2000L, deadline = 7000L)),
        )
        for (case in cases) {
            val tracker = RiskPromptTracker(clock = { 0L })
            tracker.onEvent(waiting(id = "live"), now = 1000L)
            assertTrue("setup ${case.name}", tracker.state(1000L) is RiskPromptUiState.Pending)

            tracker.onEvent(case.event, now = 1100L)
            assertEquals("case ${case.name}", RiskPromptUiState.Unknown, tracker.state(1100L))
            assertFalse(tracker.state(1100L).canConfirm)
            assertTrue(tracker.state(1100L) !is RiskPromptUiState.Pending)
        }
    }

    @Test
    fun unknownUnavailableStatusClearsPendingAndNeverApproves() {
        val tracker = RiskPromptTracker(clock = { 0L })
        tracker.onEvent(waiting(), now = 1000L)
        assertTrue(tracker.state(1000L) is RiskPromptUiState.Pending)

        tracker.onStatusUnavailable()
        assertEquals(RiskPromptUiState.Unknown, tracker.state(1000L))
        assertFalse(tracker.state(1000L).canConfirm)

        tracker.onEvent(waiting(version = 2, id = "bad"), now = 2000L)
        assertEquals(RiskPromptUiState.Unknown, tracker.state(2000L))
        assertEquals(RiskPromptUiState.Unknown, tracker.state(9000L))

        val missingDeadline = waiting(id = "no-deadline", started = 10L, deadline = 10L)
        tracker.onEvent(missingDeadline, now = 2000L)
        assertEquals(RiskPromptUiState.Unknown, tracker.state(2000L))

        // A fresh, valid record can recover the prompt; it is not an approval.
        tracker.onEvent(
            waiting(id = "fresh", item = "fresh item", started = 7000L, deadline = 12_000L),
            now = 7100L,
        )
        val recovered = tracker.state(7100L)
        assertTrue(recovered is RiskPromptUiState.Pending)
        recovered as RiskPromptUiState.Pending
        assertEquals("fresh", recovered.requestId)
        assertEquals(4900L, recovered.remainingMs)
        assertFalse(recovered.canConfirm)
    }

    @Test
    fun recreatedTrackerUsesOriginalDeadlineWithoutExtension() {
        // Simulates rotation/recreation: a new tracker re-reads the same record at t=3000.
        val recreated = RiskPromptTracker(clock = { 3000L })
        recreated.onEvent(waiting(deadline = 5000L), now = 3000L)
        val active = recreated.state(3000L) as RiskPromptUiState.Pending
        assertEquals(2000L, active.remainingMs)
        val closed = recreated.state(5000L)
        assertTrue(closed is RiskPromptUiState.WindowClosed)
        assertEquals(5000L, (closed as RiskPromptUiState.WindowClosed).closedAtElapsedMs)
        recreated.onEvent(finalEvent(), now = 5001L)
        assertEquals(
            RiskPromptPhase.EXPIRED,
            (recreated.state(5001L) as RiskPromptUiState.Outcome).phase,
        )
    }

    @Test
    fun conflictingWaitingDeadlinesKeepLateConfirmationClosedAndUnconfirmed() {
        val tracker = RiskPromptTracker(clock = { 0L })
        // Earlier record sets a 6,000 ms deadline with no confirmation.
        tracker.onEvent(waiting(id = "req-conflict", started = 1000L), now = 1500L)
        assertTrue(tracker.state(1500L) is RiskPromptUiState.Pending)

        // A conflicting duplicate claims a later 7,000 ms deadline and a
        // confirmation at 6,500 ms. It is valid alone but not against the
        // earlier deadline that the tracker already displayed.
        tracker.onEvent(
            waiting(
                id = "req-conflict",
                started = 2000L,
                deadline = 7000L,
                confirmed = true,
                confirmedAt = 6500L,
            ),
            now = 7600L,
        )
        val closed = tracker.state(7600L)
        assertTrue(closed is RiskPromptUiState.WindowClosed)
        closed as RiskPromptUiState.WindowClosed
        assertFalse(closed.confirmedOnTime)
        assertEquals(6000L, closed.closedAtElapsedMs)
        assertTrue(closed.closedAtElapsedMs <= 6500L)
        assertFalse(closed.canConfirm)

        tracker.onEvent(
            finalEvent(
                id = "req-conflict",
                phase = RiskPromptPhase.COMPLETE_CONFIRMED,
                started = 1000L,
                deadline = 6000L,
                confirmed = true,
                confirmedAt = 6500L,
            ),
            now = 7700L,
        )
        val stillClosed = tracker.state(7700L)
        assertTrue(stillClosed is RiskPromptUiState.WindowClosed)
        assertFalse((stillClosed as RiskPromptUiState.WindowClosed).confirmedOnTime)
    }

    @Test
    fun renderGraceSimulationCapsExtensionAndNeverAppliesWithoutFrame() {
        val baseline = baselineRiskRenderTiming(0L, 5000L, 1200L)
        assertEquals(5000L, baseline.maxTotalWaitMs)
        assertEquals(1200L, baseline.lostBeforeFirstFrameMs)
        assertEquals(3800L, baseline.remainingAfterFirstFrameMs)
        assertEquals(0L, baseline.graceAppliedMs)

        val grace = graceRiskRenderTiming(0L, 5000L, 1200L)
        assertEquals(1000L, grace.graceAppliedMs)
        assertEquals(6000L, grace.effectiveDeadlineElapsedMs)
        assertEquals(6000L, grace.maxTotalWaitMs)
        assertEquals(1200L, grace.lostBeforeFirstFrameMs)
        assertEquals(4800L, grace.remainingAfterFirstFrameMs)

        val atStart = graceRiskRenderTiming(0L, 5000L, 0L)
        assertEquals(0L, atStart.graceAppliedMs)
        assertEquals(5000L, atStart.maxTotalWaitMs)
        assertEquals(5000L, atStart.remainingAfterFirstFrameMs)

        val atDeadline = graceRiskRenderTiming(0L, 5000L, 5000L)
        assertEquals(0L, atDeadline.graceAppliedMs)
        assertEquals(5000L, atDeadline.maxTotalWaitMs)
        assertEquals(5000L, atDeadline.lostBeforeFirstFrameMs)
        assertEquals(0L, atDeadline.remainingAfterFirstFrameMs)

        val lateFrame = graceRiskRenderTiming(0L, 5000L, 5400L)
        assertEquals(0L, lateFrame.graceAppliedMs)
        assertEquals(5000L, lateFrame.maxTotalWaitMs)
        assertEquals(0L, lateFrame.remainingAfterFirstFrameMs)

        val noFrame = graceRiskRenderTiming(0L, 5000L, null)
        assertEquals(0L, noFrame.graceAppliedMs)
        assertEquals(5000L, noFrame.maxTotalWaitMs)
        assertNull(noFrame.lostBeforeFirstFrameMs)
        assertNull(noFrame.remainingAfterFirstFrameMs)

        val almostExpired = graceRiskRenderTiming(0L, 5000L, 4999L)
        assertEquals(1000L, almostExpired.graceAppliedMs)
        assertEquals(6000L, almostExpired.maxTotalWaitMs)
        assertEquals(1001L, almostExpired.remainingAfterFirstFrameMs)
    }
}
