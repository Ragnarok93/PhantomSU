package com.srm.manager.ui

import android.app.Application
import android.content.Context
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DecisionJournalIntegrityTest {
    private val context: Application = RuntimeEnvironment.getApplication()
    private val prefs = context.getSharedPreferences("phantomsu_decisions", Context.MODE_PRIVATE)
    private val journal = DecisionJournal(context)

    @Before
    fun clear() {
        assertTrue(prefs.edit().clear().commit())
    }

    private fun pending(id: String) = DecisionRecord(
        operationId = id,
        action = ConsentAction.GRANT,
        uid = 10123,
        packageName = "org.example.notes",
        scopeAtConfirmation = listOf("org.example.notes"),
        confirmedAtMs = 100L,
    )

    @Test
    fun malformedOrPartlyCorruptRecordsSurviveBothWritePaths() {
        val good = DecisionRecordCodec.encode(listOf(pending("prior")))
        val invalid = listOf(
            "", "{", "{}", """{"records":null}""", """{"records":{}}""",
            good.dropLast(2) + ",{}]}",
            good.replace("10123", "4294977419"),
            good.replace("10123", "10123.5"),
            good.replace("PENDING", "NEW_STATE"),
            good.replace("GRANT", "INVALID"),
            good.replace("prior", " "),
            good.replace("prior", "a".repeat(81)),
            good.replace("[\"org.example.notes\"]", "[false,\"org.example.notes\"]"),
            DecisionRecordCodec.encode(listOf(pending("prior"), pending("prior"))),
        )
        for (raw in invalid) {
            assertTrue(prefs.edit().putString("records", raw).commit())
            assertFalse(journal.record(pending("new")))
            assertFalse(journal.update("prior", DecisionOutcome.FAILED, "failed", 200L))
            assertEquals(raw, prefs.getString("records", null))
        }
        assertTrue(prefs.edit().putInt("records", 42).commit())
        assertFalse(journal.record(pending("new")))
        assertFalse(journal.update("prior", DecisionOutcome.FAILED, "failed", 200L))
        assertEquals(42, prefs.getInt("records", 0))
    }

    @Test
    fun clockCorrectionInLegacyRecordDoesNotFreezeHistory() {
        val raw = """
            {"records":[{"operationId":"old","action":"GRANT","uid":10123,
            "packageName":"org.example.notes","scopeAtConfirmation":["org.example.notes"],
            "confirmedAtMs":100,"updatedAtMs":95,"outcome":"FAILED","detail":"Stopped"}]}
        """.trimIndent()
        assertTrue(prefs.edit().putString("records", raw).commit())
        assertTrue(journal.record(pending("next")))
        val old = pending("old").copy(updatedAtMs = 95L, outcome = DecisionOutcome.FAILED, detail = "Stopped")
        assertEquals(listOf(old, pending("next")), DecisionJournal(context).records())
    }

    @Test
    fun priorRecordsAndOptionalFieldsSurviveNewDecisions() {
        val old = pending("prior").copy(
            requestId = 2,
            durationSpec = "600",
            actorUid = 2000,
            sessionId = 5_000_000_000L,
            updatedAtMs = 105L,
            outcome = DecisionOutcome.UNKNOWN,
            detail = "No result",
        )
        val raw = DecisionRecordCodec.encode(listOf(old))
        assertTrue(prefs.edit().putString("records", raw).commit())
        val next = pending("next")
        assertTrue(journal.record(next))
        assertTrue(journal.update("next", DecisionOutcome.FAILED, "failed", 102L))
        assertEquals(
            listOf(old, next.copy(outcome = DecisionOutcome.FAILED, detail = "failed", updatedAtMs = 102L)),
            DecisionJournal(context).records(),
        )
    }

    @Test
    fun duplicateOrInvalidAppendCannotReplaceConfirmedIdentity() {
        val first = pending("same")
        assertTrue(journal.record(first))
        val copy = DecisionJournal(context)
        assertFalse(copy.record(first.copy(uid = 10124)))
        assertFalse(copy.record(pending(" ")))
        assertFalse(copy.record(pending("other").copy(outcome = DecisionOutcome.SUCCEEDED)))
        assertEquals(listOf(first), copy.records())
        assertTrue(journal.update("same", DecisionOutcome.UNKNOWN, "No result", 200L))
        assertFalse(copy.record(first))
        assertEquals(DecisionOutcome.UNKNOWN, copy.records().single().outcome)
    }

    @Test
    fun onlyTheFirstValidSettlementWrites() {
        assertFalse(journal.update("absent", DecisionOutcome.FAILED, "failed", 200L))
        assertFalse(prefs.contains("records"))
        val first = pending("first")
        assertTrue(journal.record(first))
        assertFalse(journal.update("first", DecisionOutcome.PENDING, "pending", 101L))
        assertTrue(journal.update("first", DecisionOutcome.SUCCEEDED, "ok", 110L))
        assertFalse(journal.update("first", DecisionOutcome.FAILED, "late", 200L))
        assertEquals(
            first.copy(outcome = DecisionOutcome.SUCCEEDED, detail = "ok", updatedAtMs = 110L),
            journal.records().single(),
        )
        val second = pending("second")
        assertTrue(journal.record(second))
        assertFalse(DecisionJournal(context) { false }.update("second", DecisionOutcome.FAILED, "failed", 103L))
        assertEquals(second, journal.records().last())
        assertTrue(journal.update("second", DecisionOutcome.SUCCEEDED, "ok", 105L))
        assertEquals(
            second.copy(outcome = DecisionOutcome.SUCCEEDED, detail = "ok", updatedAtMs = 105L),
            journal.records().last(),
        )
    }

    @Test
    fun backwardsClockCorrectionSettlesPendingDecisionWithoutLoweringTimestamp() {
        val first = pending("first")
        assertTrue(journal.record(first))
        // The backend finished after the wall clock moved behind confirmedAtMs.
        assertTrue(journal.update("first", DecisionOutcome.SUCCEEDED, "completed after clock correction", 99L))
        assertEquals(
            first.copy(
                outcome = DecisionOutcome.SUCCEEDED,
                detail = "completed after clock correction",
                updatedAtMs = 100L,
            ),
            journal.records().single(),
        )
        assertFalse(journal.update("first", DecisionOutcome.FAILED, "late", 200L))
    }

    @Test
    fun evictedIdsCannotSettleAnotherRecord() {
        val full = List(50) { pending("op-$it") }
        assertTrue(prefs.edit().putString("records", DecisionRecordCodec.encode(full)).commit())
        val newest = pending("newest")
        assertTrue(journal.record(newest))
        assertFalse(journal.update("op-0", DecisionOutcome.SUCCEEDED, "late", 200L))
        assertEquals(full.drop(1) + newest, journal.records())
    }

    @Test
    fun concurrentInstancesKeepIndependentEntriesAndSettleOnce() {
        val count = 6
        val journals = List(count) { DecisionJournal(context) }
        val executor = Executors.newFixedThreadPool(count)
        fun race(write: (Int) -> Boolean): Int {
            val start = CountDownLatch(1)
            val attempts = journals.indices.map { index ->
                executor.submit<Boolean> {
                    start.await()
                    write(index)
                }
            }
            start.countDown()
            return attempts.count { it.get(15, TimeUnit.SECONDS) }
        }
        try {
            assertEquals(count, race { journals[it].record(pending("item-$it")) })
            assertEquals(1, race { journals[it].record(pending("shared")) })
            assertEquals(1, race { journals[it].update("shared", DecisionOutcome.UNKNOWN, "result-$it", 110L) })
            val records = journal.records()
            assertEquals(count + 1, records.size)
            assertEquals(DecisionOutcome.UNKNOWN, records.single { it.operationId == "shared" }.outcome)
        } finally {
            executor.shutdownNow()
        }
    }
}
