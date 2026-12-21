package com.srm.manager.data

import java.time.LocalDate
import java.time.ZoneId

/** Number of trailing lines Manager requests from srmd. */
internal const val AUDIT_TAIL_LIMIT = 200

internal enum class AuditCategory {
    EXPLICIT_POLICY_CHANGE, SYSTEM_BOOKKEEPING, APP_REQUEST, OTHER,
}

/**
 * Separates events that changed policy from automatic Manager session
 * bookkeeping and app requests. The source log has no Manager operation id or
 * human-confirmation field, so an explicit event is not proof of who confirmed it.
 */
internal fun AuditEntry.auditCategory(): AuditCategory {
    val op = op.lowercase()
    return when {
        op in setOf("grant", "deny", "revoke", "approve", "reject", "undeny") -> {
            if (op == "grant" && uid == 2000 && detail.startsWith("com.phantomsu.app")) {
                AuditCategory.SYSTEM_BOOKKEEPING
            } else {
                AuditCategory.EXPLICIT_POLICY_CHANGE
            }
        }
        op in setOf("auth", "request") -> AuditCategory.APP_REQUEST
        op in setOf("open", "close", "session", "ping", "refresh", "read", "tail", "poll", "start", "stop") ->
            AuditCategory.SYSTEM_BOOKKEEPING
        else -> AuditCategory.OTHER
    }
}

internal fun AuditCategory.label(): String = when (this) {
    AuditCategory.EXPLICIT_POLICY_CHANGE -> "Explicit policy-change event"
    AuditCategory.SYSTEM_BOOKKEEPING -> "System bookkeeping (not a user decision)"
    AuditCategory.APP_REQUEST -> "App request"
    AuditCategory.OTHER -> "Other audit event"
}

/** True when the loaded window reached the tail limit and older history may exist. */
internal fun auditWindowMayBeTruncated(loaded: Int): Boolean = loaded >= AUDIT_TAIL_LIMIT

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
    append("{\"schema\":1,\"origin\":\"device-audit-log\",\"coverage\":\"tail-200-window\",\"fields\":")
    append("[\"timestamp\",\"uid\",\"pid\",\"op\",\"decision\",\"detail\",\"category\"],\"entries\":[")
    entries.forEachIndexed { index, entry ->
        if (index > 0) append(',')
        append("{\"timestamp\":").append(entry.timestamp.toLongOrNull()?.toString() ?: "null")
        append(",\"timestampRaw\":").append(jsonString(entry.timestamp))
        append(",\"uid\":").append(entry.uid)
        append(",\"pid\":").append(entry.pid)
        append(",\"op\":").append(jsonString(entry.op))
        append(",\"decision\":").append(jsonString(entry.decision))
        append(",\"detail\":").append(jsonString(entry.detail))
        append(",\"category\":").append(jsonString(entry.auditCategory().name))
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
