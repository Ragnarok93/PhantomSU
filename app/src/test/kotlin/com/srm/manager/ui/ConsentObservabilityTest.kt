package com.srm.manager.ui

import android.app.Application
import com.srm.manager.data.CommandResult
import java.util.concurrent.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ConsentObservabilityTest {
    private val context: Application = RuntimeEnvironment.getApplication()

    private val app = InstalledApp(
        packageName = "com.termux",
        label = "Termux",
        uid = 10414,
        enabled = true,
        system = false,
        sharedUidPackages = listOf("com.termux", "com.termux.gui"),
    )

    private fun pending(now: Long = 1_000_000L) = PendingConsent(
        app = app,
        action = ConsentAction.GRANT,
        operationId = "op-boundary",
        sessionId = 42,
        actorUid = 2000,
        createdAtMs = now,
    )

    private fun confirm(
        pending: PendingConsent?,
        nowMs: Long,
        uidPackages: List<String>? = app.sharedUidPackages,
        existing: Set<Int> = emptySet(),
        serviceDown: Boolean = false,
        sessionLive: Boolean = true,
        busy: Boolean = false,
        inFlight: Boolean = false,
        sessionId: Long? = pending?.sessionId,
        actorUid: Int? = pending?.actorUid,
        userId: Int = 0,
        requestIds: Set<Int>? = null,
        write: (ConsentOutcome.Submitted) -> Unit = {},
    ): ConsentOutcome = confirmConsent(
        pending = pending,
        currentUidPackages = uidPackages,
        existingPolicyUids = existing,
        serviceDown = serviceDown,
        sessionLive = sessionLive,
        busy = busy,
        inFlight = inFlight,
        nowMs = nowMs,
        currentSessionId = sessionId,
        currentActorUid = actorUid,
        currentUserId = userId,
        currentRequestIds = requestIds,
        write = write,
    )

    @Test
    fun reviewLivesExactly120SecondsAcrossBackgroundingAndClockChanges() {
        val start = 5_000_000L
        val pending = pending(start)
        val writes = mutableListOf<ConsentOutcome.Submitted>()
        assertTrue(confirm(pending, start + PENDING_CONSENT_TTL_MS - 1, write = writes::add) is ConsentOutcome.Submitted)
        assertTrue(confirm(pending, start + PENDING_CONSENT_TTL_MS, write = writes::add) is ConsentOutcome.Submitted)
        val after = confirm(pending, start + PENDING_CONSENT_TTL_MS + 1, write = writes::add)
        assertTrue(after is ConsentOutcome.Rejected)
        assertEquals(ConsentRejectReason.EXPIRED, (after as ConsentOutcome.Rejected).reason)
        val rollback = confirm(pending, start - 1, write = writes::add)
        assertTrue(rollback is ConsentOutcome.Rejected)
        assertEquals(ConsentRejectReason.EXPIRED, (rollback as ConsentOutcome.Rejected).reason)
        assertEquals(2, writes.size)
        assertEquals(listOf(start + PENDING_CONSENT_TTL_MS - 1, start + PENDING_CONSENT_TTL_MS), writes.map { it.decidedAtMs })
    }

    @Test
    fun changedMembershipUserActorSessionAndRequestRejectWithoutWrite() {
        val pending = pending().copy(action = ConsentAction.APPROVE_TIMED, requestId = 7, durationSpec = "600")
        val writes = mutableListOf<ConsentOutcome.Submitted>()
        fun reject(outcome: ConsentOutcome) {
            assertTrue(outcome is ConsentOutcome.Rejected)
        }
        // Synthetic sibling package joins the shared UID scope.
        reject(confirm(pending, pending.createdAtMs + 1, uidPackages = listOf("com.termux", "com.termux.gui", "com.termux.sibling"), write = writes::add))
        // Sibling removed from the UID.
        reject(confirm(pending, pending.createdAtMs + 1, uidPackages = listOf("com.termux"), write = writes::add))
        // Package disappeared.
        reject(confirm(pending, pending.createdAtMs + 1, uidPackages = emptyList(), write = writes::add))
        reject(confirm(pending, pending.createdAtMs + 1, uidPackages = null, write = writes::add))
        // Android user, actor and session changed.
        reject(confirm(pending, pending.createdAtMs + 1, userId = 10, write = writes::add))
        reject(confirm(pending, pending.createdAtMs + 1, actorUid = 2001, write = writes::add))
        reject(confirm(pending, pending.createdAtMs + 1, sessionId = 43, write = writes::add))
        // Waiting request is gone.
        reject(confirm(pending, pending.createdAtMs + 1, requestIds = emptySet(), write = writes::add))
        // Shared UID is still accepted only when membership is unchanged.
        assertTrue(confirm(pending, pending.createdAtMs + 1, requestIds = setOf(7), write = writes::add) is ConsentOutcome.Submitted)
        assertEquals(1, writes.size)
        assertEquals(listOf("com.termux", "com.termux.gui"), writes.single().scope)
    }

    @Test
    fun rapidTapsProduceOneWriteAndUncertainResultsAreNotReplayed() {
        val pending = pending()
        val writes = mutableListOf<ConsentOutcome.Submitted>()
        val first = confirm(pending, pending.createdAtMs + 1, write = writes::add)
        assertTrue(first is ConsentOutcome.Submitted)
        val second = confirm(pending, pending.createdAtMs + 1, inFlight = true, write = writes::add)
        assertTrue(second is ConsentOutcome.Rejected)
        assertEquals(ConsentRejectReason.ALREADY_IN_PROGRESS, (second as ConsentOutcome.Rejected).reason)
        assertEquals(1, writes.size)

        // Failure before dispatch: service down or busy rejects before any callback.
        val backendCalls = mutableListOf<String>()
        assertTrue(confirm(pending, pending.createdAtMs + 1, serviceDown = true, write = { backendCalls += "write" }) is ConsentOutcome.Rejected)
        assertTrue(confirm(pending, pending.createdAtMs + 1, busy = true, write = { backendCalls += "write" }) is ConsentOutcome.Rejected)
        assertTrue(backendCalls.isEmpty())

        // Failure before dispatch / uncertain after dispatch / cancel / duplicate callbacks.
        assertEquals(DecisionOutcome.FAILED to "Operation failed before a result was recorded", decisionOutcomeFor(null, IllegalStateException("no dispatch")))
        val uncertain = decisionOutcomeFor(null, null)
        assertEquals(DecisionOutcome.UNKNOWN, uncertain.first)
        assertTrue(uncertain.second.contains("no backend acknowledgement"))
        assertEquals(DecisionOutcome.SUCCEEDED, decisionOutcomeFor(CommandResult(0, "ok", ""), null).first)
        assertEquals(DecisionOutcome.FAILED, decisionOutcomeFor(CommandResult(1, "", "ERR denied"), null).first)
        assertEquals(DecisionOutcome.FAILED, decisionOutcomeFor(null, CancellationException("cancelled")).first)

        val settlement = DecisionSettlementTracker()
        var applied = 0
        assertTrue(settlement.settle { applied++ })
        assertFalse(settlement.settle { applied++ })
        assertEquals(1, applied)
    }

    @Test
    fun journalCommitFailureBlocksRecordAndUpdateIsDurable() {
        context.getSharedPreferences("phantomsu_decisions", android.content.Context.MODE_PRIVATE)
            .edit().clear().commit()
        val broken = DecisionJournal(context.applicationContext, persist = { false })
        val record = DecisionRecord(
            operationId = "op-journal",
            action = ConsentAction.GRANT,
            uid = 10414,
            packageName = "com.termux",
            scopeAtConfirmation = listOf("com.termux", "com.termux.gui"),
            confirmedAtMs = 100L,
        )
        assertFalse(broken.record(record))
        assertTrue(broken.records().isEmpty())

        val working = DecisionJournal(context.applicationContext)
        assertTrue(working.record(record))
        working.record(record)
        assertEquals(1, working.records().size)
        assertTrue(working.update("op-journal", DecisionOutcome.UNKNOWN, "Outcome unknown; no backend acknowledgement was received", nowMs = 200L))
        assertEquals(DecisionOutcome.UNKNOWN, working.records().single().outcome)
        assertTrue(working.record(record.copy(operationId = "op-fail")))
        assertTrue(working.update("op-fail", DecisionOutcome.FAILED, "Command exit=1", nowMs = 300L))
        assertEquals(2, working.records().size)
    }
}
