package com.srm.manager.data

import java.time.LocalDate
import java.time.ZoneId

/** Filters the loaded audit window without changing the device-maintained log. */
internal fun filterAuditEvents(
    entries: List<AuditEntry>,
    query: String = "",
    application: String = "",
    operation: String? = null,
    fromEpochSeconds: Long? = null,
    toEpochSeconds: Long? = null,
    newestFirst: Boolean = true,
): List<AuditEntry> {
    val needle = query.trim()
    val appNeedle = application.trim()
    val filtered = entries.filter { entry ->
        val timestamp = entry.timestamp.toLongOrNull()
        val matchesQuery = needle.isEmpty() || listOf(
            entry.op, entry.decision, entry.detail, entry.uid.toString(), entry.pid.toString(),
        ).any { it.contains(needle, ignoreCase = true) }
        val matchesApp = appNeedle.isEmpty() || entry.detail.contains(appNeedle, ignoreCase = true)
        val matchesOp = operation == null || entry.op == operation
        val matchesRange = (fromEpochSeconds == null || (timestamp != null && timestamp >= fromEpochSeconds)) &&
            (toEpochSeconds == null || (timestamp != null && timestamp <= toEpochSeconds))
        matchesQuery && matchesApp && matchesOp && matchesRange
    }
    return if (newestFirst) filtered.reversed() else filtered
}

/**
 * Converts a `YYYY-MM-DD` date field to epoch seconds. [endOfDay] selects the
 * last second of that day so the range is inclusive.
 */
internal fun parseAuditDate(text: String, endOfDay: Boolean, zone: ZoneId = ZoneId.systemDefault()): Long? {
    val trimmed = text.trim()
    if (trimmed.isEmpty()) return null
    return try {
        val date = LocalDate.parse(trimmed)
        val start = date.atStartOfDay(zone).toEpochSecond()
        if (endOfDay) start + 86_399 else start
    } catch (_: Exception) {
        null
    }
}

internal fun AuditEntry.auditLine(): String =
    "$timestamp uid=$uid pid=$pid op=$op decision=$decision $detail".trimEnd()

internal fun auditText(entries: List<AuditEntry>): String = entries.joinToString("\n") { it.auditLine() }

/** Structured export with explicit schema, timestamp units and origin. */
internal fun auditJson(entries: List<AuditEntry>): String = buildString {
    append("{\"schema\":1,\"origin\":\"device-audit-log\",\"fields\":")
    append("[\"timestamp\",\"uid\",\"pid\",\"op\",\"decision\",\"detail\"],\"entries\":[")
    entries.forEachIndexed { index, entry ->
        if (index > 0) append(',')
        append("{\"timestamp\":").append(entry.timestamp.toLongOrNull()?.toString() ?: "null")
        append(",\"timestampRaw\":").append(jsonString(entry.timestamp))
        append(",\"uid\":").append(entry.uid)
        append(",\"pid\":").append(entry.pid)
        append(",\"op\":").append(jsonString(entry.op))
        append(",\"decision\":").append(jsonString(entry.decision))
        append(",\"detail\":").append(jsonString(entry.detail))
        append('}')
    }
    append("]}")
}

private fun jsonString(value: String): String = buildString {
    append('"')
    for (c in value) {
        when (c) {
            '"' -> append("\\\"")
            '\\' -> append("\\\\")
            '\n' -> append("\\n")
            '\r' -> append("\\r")
            '\t' -> append("\\t")
            else -> if (c.code < 0x20) append("\\u%04x".format(c.code)) else append(c)
        }
    }
    append('"')
}
