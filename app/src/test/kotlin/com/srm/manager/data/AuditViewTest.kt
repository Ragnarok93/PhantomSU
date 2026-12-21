package com.srm.manager.data

import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class AuditViewTest {
    private val entries = listOf(
        AuditEntry("1700000000", 10001, 10, "auth", "allow", "com.example.one uid=10001"),
        AuditEntry("1700086400", 10002, 11, "open", "allow", "com.example.two"),
        AuditEntry("1700172800", 10001, 12, "auth", "deny", "com.example.one denied"),
    )

    @Test
    fun filtersByQueryApplicationOperationRangeAndOrder() {
        assertEquals(3, filterAuditEvents(entries).size)
        assertEquals("1700172800", filterAuditEvents(entries).first().timestamp)
        assertEquals("1700000000", filterAuditEvents(entries, newestFirst = false).first().timestamp)
        assertEquals(2, filterAuditEvents(entries, query = "auth").size)
        assertEquals(1, filterAuditEvents(entries, application = "two").size)
        assertEquals(2, filterAuditEvents(entries, operation = "auth").size)
        assertEquals(1, filterAuditEvents(entries, fromEpochSeconds = 1700086400, toEpochSeconds = 1700086400).size)
        assertEquals(0, filterAuditEvents(entries, query = "missing").size)
        // Entries with non-numeric timestamps cannot match an explicit date range.
        val weird = listOf(AuditEntry("not-a-time", 1, 1, "auth", "allow", "x"))
        assertEquals(0, filterAuditEvents(weird, fromEpochSeconds = 1).size)
    }

    @Test
    fun parsesInclusiveDateBoundaries() {
        val zone = ZoneId.of("UTC")
        val start = parseAuditDate("2026-12-20", endOfDay = false, zone = zone)
        val end = parseAuditDate("2026-12-20", endOfDay = true, zone = zone)
        assertTrue(start != null && end != null)
        assertEquals(86_399L, end!! - start!!)
        assertNull(parseAuditDate("", endOfDay = false, zone = zone))
        assertNull(parseAuditDate("2026-13-40", endOfDay = false, zone = zone))
        assertNull(parseAuditDate("20-12-2026", endOfDay = true, zone = zone))
    }

    @Test
    fun exportsTextAndStructuredJsonWithOrigin() {
        val text = auditText(entries)
        assertEquals(3, text.lines().size)
        val json = auditJson(entries.take(1).map { it.copy(detail = "say \"hi\"\\now") })
        assertTrue(json.contains("\"schema\":1"))
        assertTrue(json.contains("\"origin\":\"device-audit-log\""))
        assertTrue(json.contains("\"timestamp\":1700000000"))
        assertTrue(json.contains("say \\\"hi\\\"\\\\now"))
        assertTrue(auditJson(emptyList()).contains("\"entries\":[]"))
    }

    @Test
    fun tailWindowLimitDuplicatesAndDroppedEventsStayExplicit() {
        assertFalse(auditWindowMayBeTruncated(AUDIT_TAIL_LIMIT - 1))
        assertTrue(auditWindowMayBeTruncated(AUDIT_TAIL_LIMIT))
        assertTrue(auditWindowMayBeTruncated(AUDIT_TAIL_LIMIT + 25))
        val json = auditJson(entries)
        assertTrue(json.contains("\"coverage\":\"tail-200-window\""))

        // Duplicate source lines are preserved, not collapsed as if they were one event.
        val duplicated = listOf(entries[0], entries[0].copy(), entries[1])
        val filtered = filterAuditEvents(duplicated, query = "auth")
        assertEquals(2, filtered.size)
        assertEquals(listOf(entries[0].timestamp, entries[0].timestamp), filtered.map { it.timestamp })

        // Filtering changes the view only; the source snapshot and its count stay intact.
        assertEquals(3, entries.size)
        assertEquals(2, filterAuditEvents(entries, operation = "auth").size)

        // A partial tail never invents older events and marks truncation at the 200-line limit.
        val tail = (1..AUDIT_TAIL_LIMIT).map { index ->
            AuditEntry("${1_700_000_000 + index}", 10001, index, "auth", "allow", "event $index")
        }
        assertTrue(auditWindowMayBeTruncated(tail.size))
        assertEquals(AUDIT_TAIL_LIMIT, filterAuditEvents(tail).size)
        // A simulated dropped/duplicate line does not shift or silently reorder other rows.
        val withDropped = tail.filterIndexed { index, _ -> index != 100 }
        assertEquals(AUDIT_TAIL_LIMIT - 1, filterAuditEvents(withDropped, newestFirst = false).size)
        assertEquals("1700000001", filterAuditEvents(withDropped, newestFirst = false).first().timestamp)
        assertEquals("${1_700_000_000 + AUDIT_TAIL_LIMIT}", filterAuditEvents(withDropped, newestFirst = false).last().timestamp)
    }

    @Test
    fun repositoryConfigImportValidatesAndPreservesOrder() {
        val custom = "https://example.org/custom.json"
        val raw = "-$NON_FREE_INDEX\n+$DEFAULT_INDEX\n+$custom"
        val imported = importSourceConfig(raw)
        assertEquals(listOf(NON_FREE_INDEX, DEFAULT_INDEX, custom), imported.map { it.url })
        assertEquals(listOf(false, true, true), imported.map { it.enabled })
        assertTrue(importSourceConfig("+$custom").first().url == custom)
        assertThrows(IllegalArgumentException::class.java) { importSourceConfig("") }
        assertThrows(IllegalArgumentException::class.java) { importSourceConfig("http://example.org/x") }
        assertThrows(IllegalArgumentException::class.java) { importSourceConfig("+$custom\n+$custom") }
        assertThrows(IllegalArgumentException::class.java) { importSourceConfig("x$custom") }
    }
}
