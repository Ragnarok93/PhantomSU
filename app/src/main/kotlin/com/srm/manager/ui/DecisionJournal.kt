package com.srm.manager.ui

import android.content.Context
import com.srm.manager.data.CommandResult
import java.util.concurrent.atomic.AtomicBoolean
import com.typesafe.config.ConfigException
import com.typesafe.config.ConfigFactory
import com.typesafe.config.ConfigParseOptions
import com.typesafe.config.ConfigRenderOptions
import com.typesafe.config.ConfigSyntax
import com.typesafe.config.ConfigValueType
import com.typesafe.config.ConfigValueFactory

internal enum class DecisionOutcome { PENDING, SUCCEEDED, FAILED, REJECTED, UNKNOWN }

/**
 * Keeps Manager intent, backend acknowledgement and observed outcome separate.
 * A missing result is UNKNOWN and is never silently replayed.
 */
internal fun decisionOutcomeFor(result: CommandResult?, failure: Throwable?): Pair<DecisionOutcome, String> {
    val outcome = when {
        result != null && result.exit == 0 && failure == null -> DecisionOutcome.SUCCEEDED
        failure is java.util.concurrent.CancellationException -> DecisionOutcome.FAILED
        result != null -> DecisionOutcome.FAILED
        failure != null -> DecisionOutcome.FAILED
        else -> DecisionOutcome.UNKNOWN
    }
    val detail = when {
        result != null -> "Command exit=${result.exit}"
        failure is java.util.concurrent.CancellationException -> "Operation cancelled"
        failure != null -> "Operation failed before a result was recorded"
        else -> "Outcome unknown; no backend acknowledgement was received"
    }
    return outcome to detail
}

/** Accepts only the first completion callback for one confirmation. */
internal class DecisionSettlementTracker {
    private val settled = AtomicBoolean(false)

    fun settle(apply: () -> Unit): Boolean {
        if (!settled.compareAndSet(false, true)) return false
        apply()
        return true
    }
}

/**
 * Nonsecret correlation record for one reviewed Manager decision. It never
 * stores session credentials, tokens or command payloads. The device audit log
 * does not accept a Manager operation id, so correlation with the backend
 * record is limited to exit status and the refreshed policy.
 */
internal data class DecisionRecord(
    val operationId: String,
    val action: ConsentAction,
    val uid: Int,
    val packageName: String,
    val scopeAtConfirmation: List<String>,
    val requestId: Int? = null,
    val durationSpec: String? = null,
    val actorUid: Int? = null,
    val sessionId: Long? = null,
    val confirmedAtMs: Long,
    val updatedAtMs: Long = confirmedAtMs,
    val outcome: DecisionOutcome = DecisionOutcome.PENDING,
    val detail: String = "",
)

internal object DecisionRecordCodec {
    private const val MAX_RECORDS = 50
    private const val MAX_DETAIL = 240
    private val JSON = ConfigRenderOptions.concise().setJson(true)

    fun encode(records: List<DecisionRecord>): String = ConfigValueFactory.fromMap(
        mapOf(
            "records" to records.takeLast(MAX_RECORDS).map { record ->
                linkedMapOf<String, Any>(
                    "operationId" to record.operationId,
                    "action" to record.action.name,
                    "uid" to record.uid,
                    "packageName" to record.packageName,
                    "scopeAtConfirmation" to record.scopeAtConfirmation,
                    "confirmedAtMs" to record.confirmedAtMs,
                    "updatedAtMs" to record.updatedAtMs,
                    "outcome" to record.outcome.name,
                    "detail" to record.detail.take(MAX_DETAIL),
                ).apply {
                    if (record.requestId != null) put("requestId", record.requestId)
                    if (!record.durationSpec.isNullOrEmpty()) put("durationSpec", record.durationSpec)
                    if (record.actorUid != null) put("actorUid", record.actorUid)
                    if (record.sessionId != null) put("sessionId", record.sessionId)
                }
            },
        ),
    ).render(JSON)

    fun decode(raw: String): List<DecisionRecord> {
        if (raw.isBlank()) return emptyList()
        val root = try {
            ConfigFactory.parseString(raw, ConfigParseOptions.defaults().setSyntax(ConfigSyntax.JSON)).resolve()
        } catch (_: ConfigException) {
            throw IllegalArgumentException("Invalid decision journal.")
        }
        if (!root.hasPath("records") || root.getValue("records").valueType() != ConfigValueType.LIST) return emptyList()
        return root.getList("records").take(MAX_RECORDS).mapNotNull { item ->
            val map = item.unwrapped() as? Map<*, *> ?: return@mapNotNull null
            val operationId = (map["operationId"] as? String)?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val action = runCatching { ConsentAction.valueOf(map["action"] as String) }.getOrNull() ?: return@mapNotNull null
            val outcome = runCatching { DecisionOutcome.valueOf(map["outcome"] as String) }.getOrNull()
                ?: DecisionOutcome.UNKNOWN
            DecisionRecord(
                operationId = operationId.take(80),
                action = action,
                uid = (map["uid"] as? Number)?.toInt() ?: -1,
                packageName = (map["packageName"] as? String).orEmpty().take(180),
                scopeAtConfirmation = (map["scopeAtConfirmation"] as? List<*>)
                    .orEmpty().mapNotNull { it as? String }.map { it.take(180) }.distinct().sorted(),
                requestId = (map["requestId"] as? Number)?.toInt(),
                durationSpec = (map["durationSpec"] as? String)?.take(32),
                actorUid = (map["actorUid"] as? Number)?.toInt(),
                sessionId = (map["sessionId"] as? Number)?.toLong(),
                confirmedAtMs = (map["confirmedAtMs"] as? Number)?.toLong() ?: 0L,
                updatedAtMs = (map["updatedAtMs"] as? Number)?.toLong() ?: 0L,
                outcome = outcome,
                detail = (map["detail"] as? String).orEmpty().take(MAX_DETAIL),
            )
        }
    }
}

internal class DecisionJournal(
    context: Context,
    private val persist: ((String) -> Boolean)? = null,
) {
    private val prefs = context.applicationContext
        .getSharedPreferences("phantomsu_decisions", Context.MODE_PRIVATE)

    fun records(): List<DecisionRecord> = runCatching {
        DecisionRecordCodec.decode(prefs.getString(KEY_RECORDS, "").orEmpty())
    }.getOrDefault(emptyList())

    /** Synchronous commit before dispatch. False means the decision must not be sent. */
    fun record(record: DecisionRecord): Boolean {
        val existing = records().filterNot { it.operationId == record.operationId }
        return save((existing + record).takeLast(50))
    }

    fun update(operationId: String, outcome: DecisionOutcome, detail: String, nowMs: Long = System.currentTimeMillis()): Boolean {
        val current = records()
        val updated = current.map { record ->
            if (record.operationId == operationId) {
                record.copy(outcome = outcome, detail = detail.take(240), updatedAtMs = nowMs)
            } else {
                record
            }
        }
        return save(updated)
    }

    private fun save(records: List<DecisionRecord>): Boolean = try {
        val encoded = DecisionRecordCodec.encode(records)
        if (persist != null) persist(encoded)
        else prefs.edit().putString(KEY_RECORDS, encoded).commit()
    } catch (_: Exception) {
        false
    }

    private companion object {
        const val KEY_RECORDS = "records"
    }
}
