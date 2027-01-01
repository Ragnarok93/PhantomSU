package com.srm.manager.ui

import android.content.Context
import com.srm.manager.data.CommandResult
import com.typesafe.config.ConfigException
import com.typesafe.config.ConfigFactory
import com.typesafe.config.ConfigParseOptions
import com.typesafe.config.ConfigRenderOptions
import com.typesafe.config.ConfigSyntax
import com.typesafe.config.ConfigValueFactory
import java.util.concurrent.atomic.AtomicBoolean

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

    private val fields = setOf(
        "operationId", "action", "uid", "packageName", "scopeAtConfirmation", "confirmedAtMs",
        "updatedAtMs", "outcome", "detail", "requestId", "durationSpec", "actorUid", "sessionId",
    )

    private fun validate(record: DecisionRecord) {
        require(record.operationId.isNotBlank() && record.operationId.length <= 80)
        require(record.uid >= 0 && record.packageName.isNotBlank())
        require(record.scopeAtConfirmation.all { it.isNotBlank() })
        // Legacy entries used wall time, which can move backwards between callbacks.
        require(record.confirmedAtMs >= 0 && record.updatedAtMs >= 0)
    }

    fun encode(records: List<DecisionRecord>): String = ConfigValueFactory.fromMap(
        mapOf(
            "records" to records.takeLast(MAX_RECORDS).map { record ->
                validate(record)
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

    /** A partial decode would drop evidence on the next read-modify-write. */
    fun decode(raw: String): List<DecisionRecord> {
        val root = try {
            ConfigFactory.parseString(raw, ConfigParseOptions.defaults().setSyntax(ConfigSyntax.JSON)).root()
        } catch (_: ConfigException) {
            throw IllegalArgumentException("Invalid decision journal.")
        }
        require(root.keys == setOf("records"))
        val items = requireNotNull(root["records"]?.unwrapped() as? List<*>)
        require(items.size <= MAX_RECORDS)
        val ids = mutableSetOf<String>()
        return items.map { item ->
            val map = requireNotNull(item as? Map<*, *>)
            require(map.keys.all { it is String && it in fields })
            val id = requireNotNull(map["operationId"] as? String)
            require(ids.add(id))
            val scope = requireNotNull(map["scopeAtConfirmation"] as? List<*>)
            DecisionRecord(
                operationId = id,
                action = ConsentAction.valueOf(requireNotNull(map["action"] as? String)),
                uid = requireNotNull(map["uid"] as? Int),
                packageName = requireNotNull(map["packageName"] as? String),
                scopeAtConfirmation = scope.map { requireNotNull(it as? String) }.distinct().sorted(),
                requestId = map["requestId"] as Int?,
                durationSpec = map["durationSpec"] as String?,
                actorUid = map["actorUid"] as Int?,
                sessionId = map["sessionId"]?.let(::timestampOrId),
                confirmedAtMs = timestampOrId(map["confirmedAtMs"]),
                updatedAtMs = timestampOrId(map["updatedAtMs"]),
                outcome = DecisionOutcome.valueOf(requireNotNull(map["outcome"] as? String)),
                detail = requireNotNull(map["detail"] as? String).also { require(it.length <= MAX_DETAIL) },
            ).also(::validate)
        }
    }

    private fun timestampOrId(value: Any?): Long = when (value) {
        is Int -> value.toLong()
        is Long -> value
        else -> throw IllegalArgumentException("Invalid decision journal number.")
    }
}

internal class DecisionJournal(
    context: Context,
    private val persist: ((String) -> Boolean)? = null,
) {
    private val prefs = context.applicationContext
        .getSharedPreferences("phantomsu_decisions", Context.MODE_PRIVATE)

    fun records(): List<DecisionRecord> = load().orEmpty()

    // A missing key is a new journal. An unreadable value must survive for recovery.
    private fun load(): List<DecisionRecord>? = try {
        prefs.getString(KEY_RECORDS, null)?.let(DecisionRecordCodec::decode) ?: emptyList()
    } catch (_: Exception) {
        null
    }

    /** Synchronous commit before dispatch. False means the decision must not be sent. */
    fun record(record: DecisionRecord): Boolean = synchronized(mutationLock) {
        val current = load() ?: return false
        if (record.outcome != DecisionOutcome.PENDING || record.updatedAtMs < record.confirmedAtMs ||
            current.any { it.operationId == record.operationId }
        ) {
            return false
        }
        save(current + record)
    }

    fun update(
        operationId: String,
        outcome: DecisionOutcome,
        detail: String,
        nowMs: Long = System.currentTimeMillis(),
    ): Boolean = synchronized(mutationLock) {
        val current = load()?.toMutableList() ?: return false
        val index = current.indexOfFirst { it.operationId == operationId }
        if (index < 0 || outcome == DecisionOutcome.PENDING) return false
        val record = current[index]
        if (record.outcome != DecisionOutcome.PENDING) return false
        // A backwards wall-clock correction must not discard the only outcome.
        val updatedAtMs = maxOf(nowMs, record.updatedAtMs, record.confirmedAtMs)
        current[index] = record.copy(outcome = outcome, detail = detail, updatedAtMs = updatedAtMs)
        save(current)
    }

    private fun save(records: List<DecisionRecord>): Boolean = try {
        val encoded = DecisionRecordCodec.encode(records)
        if (persist != null) persist(encoded)
        else prefs.edit().putString(KEY_RECORDS, encoded).commit()
    } catch (_: Exception) {
        false
    }

    private companion object {
        // Each dialog creates a journal instance over the same process-local preferences.
        val mutationLock = Any()
        const val KEY_RECORDS = "records"
    }
}
