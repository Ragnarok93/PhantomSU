package com.srm.manager.data

/**
 * Provisional Manager-only model for the proposed live risk prompt. It consumes
 * simulated status events with an injected clock and is not wired to production
 * reads, writes or the shell gateway. The cross-layer contract is pending
 * approval; production behavior is unchanged.
 */
internal const val RISK_PROMPT_TIMEOUT_MS = 5000L
internal const val RISK_PROMPT_GRACE_CAP_MS = 1000L
internal const val RISK_PROMPT_SCAN_STALE_MS = 30_000L

internal enum class RiskPromptPhase {
    SCANNING,
    WAITING_CONFIRMATION,
    BLOCKED,
    EXPIRED,
    CANCELLED,
    FAILED,
    COMPLETE,
    COMPLETE_CONFIRMED,
    ;

    val isFinal: Boolean
        get() = this != SCANNING && this != WAITING_CONFIRMATION
}

internal data class RiskStatusEvent(
    val version: Int = 1,
    val sessionId: String = "session-1",
    val requestId: String,
    val item: String,
    val phase: RiskPromptPhase,
    val severity: String? = null,
    val reason: String? = null,
    val startedElapsedMs: Long,
    val deadlineElapsedMs: Long = 0L,
    val timeoutMs: Long = RISK_PROMPT_TIMEOUT_MS,
    val confirmed: Boolean = false,
    /** Monotonic time of the real Volume Down read, when one is claimed. */
    val confirmedElapsedMs: Long? = null,
) {
    internal fun validForContract(
        now: Long,
        expectedSessionId: String?,
        maxScanAgeMs: Long,
    ): Boolean {
        if (version != 1 || sessionId.isBlank() || requestId.isBlank() || item.isBlank()) return false
        if (expectedSessionId != null && sessionId != expectedSessionId) return false
        if (timeoutMs != RISK_PROMPT_TIMEOUT_MS || startedElapsedMs < 0L) return false
        if (startedElapsedMs > Long.MAX_VALUE - timeoutMs) return false
        if (startedElapsedMs > now) return false
        if (phase != RiskPromptPhase.WAITING_CONFIRMATION &&
            phase != RiskPromptPhase.COMPLETE_CONFIRMED
        ) {
            if (confirmed || confirmedElapsedMs != null) return false
        }
        if (confirmed) {
            val confirmedAt = confirmedElapsedMs ?: return false
            if (confirmedAt < startedElapsedMs) return false
        } else if (confirmedElapsedMs != null) {
            return false
        }
        return when (phase) {
            RiskPromptPhase.WAITING_CONFIRMATION,
            RiskPromptPhase.COMPLETE_CONFIRMED,
            -> deadlineElapsedMs == startedElapsedMs + timeoutMs
            RiskPromptPhase.SCANNING -> now - startedElapsedMs <= maxScanAgeMs
            else -> deadlineElapsedMs == 0L ||
                deadlineElapsedMs == startedElapsedMs + timeoutMs
        }
    }

    internal fun hasOnTimeConfirmation(): Boolean {
        if (!confirmed || confirmedElapsedMs == null) return false
        if (phase != RiskPromptPhase.WAITING_CONFIRMATION &&
            phase != RiskPromptPhase.COMPLETE_CONFIRMED
        ) {
            return false
        }
        return confirmedElapsedMs >= startedElapsedMs &&
            confirmedElapsedMs < deadlineElapsedMs &&
            confirmedElapsedMs < startedElapsedMs + timeoutMs
    }
}

/**
 * Simulated timing view for review only. The baseline keeps the existing
 * five-second deadline. The grace model caps a one-time render delay extension
 * and never treats a render acknowledgement as consent.
 */
internal data class RiskRenderTiming(
    val startedElapsedMs: Long,
    val deadlineElapsedMs: Long,
    val firstFrameElapsedMs: Long?,
    val graceAppliedMs: Long,
) {
    val effectiveDeadlineElapsedMs: Long get() = deadlineElapsedMs + graceAppliedMs
    val maxTotalWaitMs: Long get() = effectiveDeadlineElapsedMs - startedElapsedMs
    val lostBeforeFirstFrameMs: Long?
        get() = firstFrameElapsedMs?.let { frame ->
            (minOf(frame, deadlineElapsedMs) - startedElapsedMs).coerceAtLeast(0L)
        }
    val remainingAfterFirstFrameMs: Long?
        get() = firstFrameElapsedMs?.let { frame ->
            if (frame >= deadlineElapsedMs) 0L
            else (effectiveDeadlineElapsedMs - frame).coerceAtLeast(0L)
        }
}

internal fun baselineRiskRenderTiming(
    startedElapsedMs: Long,
    deadlineElapsedMs: Long,
    firstFrameElapsedMs: Long?,
): RiskRenderTiming = RiskRenderTiming(
    startedElapsedMs = startedElapsedMs,
    deadlineElapsedMs = deadlineElapsedMs,
    firstFrameElapsedMs = firstFrameElapsedMs,
    graceAppliedMs = 0L,
)

internal fun graceRiskRenderTiming(
    startedElapsedMs: Long,
    deadlineElapsedMs: Long,
    firstFrameElapsedMs: Long?,
    graceCapMs: Long = RISK_PROMPT_GRACE_CAP_MS,
): RiskRenderTiming {
    require(graceCapMs >= 0L)
    val frame = firstFrameElapsedMs
    val grace = if (frame == null || frame < startedElapsedMs || frame >= deadlineElapsedMs) {
        0L
    } else {
        minOf(frame - startedElapsedMs, graceCapMs)
    }
    return RiskRenderTiming(
        startedElapsedMs = startedElapsedMs,
        deadlineElapsedMs = deadlineElapsedMs,
        firstFrameElapsedMs = frame,
        graceAppliedMs = grace,
    )
}

internal sealed interface RiskPromptUiState {
    /** No active request and no recent outcome. The prompt is hidden. */
    data object Idle : RiskPromptUiState

    /** Missing, unreadable, stale, prior-session or invalid status. Never safe or approved. */
    data object Unknown : RiskPromptUiState

    data class Pending(
        val requestId: String,
        val item: String,
        val severity: String?,
        val reason: String?,
        val phase: RiskPromptPhase,
        val remainingMs: Long,
    ) : RiskPromptUiState

    /**
     * The response window ended or an on-time confirmation was recorded, but no
     * final result is available. This is not an approval or a completion.
     */
    data class WindowClosed(
        val requestId: String,
        val item: String,
        val severity: String?,
        val reason: String?,
        val confirmedOnTime: Boolean,
        val closedAtElapsedMs: Long,
    ) : RiskPromptUiState

    data class Outcome(
        val requestId: String,
        val item: String,
        val severity: String?,
        val reason: String?,
        val phase: RiskPromptPhase,
    ) : RiskPromptUiState

    /** The Manager never offers an approval control; physical Volume Down is external. */
    val canConfirm: Boolean get() = false
}

/**
 * Provisional tracker for review simulation. It consumes inert events and a
 * fake clock. Late records, a prior session, stale scans, invalid deadlines,
 * malformed records, expiry and unknown status can never become approval.
 */
internal class RiskPromptTracker(
    private val clock: () -> Long,
    private val maxPending: Int = 2,
    private val expectedSessionId: String? = null,
    private val maxScanAgeMs: Long = RISK_PROMPT_SCAN_STALE_MS,
) {
    private data class PendingEntry(
        var event: RiskStatusEvent,
    )

    private data class Ended(
        val event: RiskStatusEvent,
        val isFinal: Boolean,
        val confirmedOnTime: Boolean = false,
        val closedAtElapsedMs: Long = event.deadlineElapsedMs,
        var acceptLateFinal: Boolean = false,
    )

    private val pending = ArrayDeque<PendingEntry>()
    private val ended = LinkedHashMap<String, Ended>()
    private val ignoredRequestIds = LinkedHashSet<String>()
    private var displayedEndedId: String? = null
    private var unavailable = false

    fun clear() {
        pending.clear()
        ended.clear()
        ignoredRequestIds.clear()
        displayedEndedId = null
        unavailable = false
    }

    fun onStatusUnavailable() {
        unavailable = true
        pending.clear()
        ended.clear()
        ignoredRequestIds.clear()
        displayedEndedId = null
    }

    fun onEvent(event: RiskStatusEvent, now: Long = clock()) {
        if (!event.validForContract(now, expectedSessionId, maxScanAgeMs)) {
            onStatusUnavailable()
            return
        }
        if (ignoredRequestIds.contains(event.requestId)) return
        unavailable = false
        val existing = pending.firstOrNull { it.event.requestId == event.requestId }
        if (existing != null) {
            val current = existing.event
            // A late scanning event cannot regress a waiting prompt.
            if (current.phase == RiskPromptPhase.WAITING_CONFIRMATION &&
                event.phase == RiskPromptPhase.SCANNING
            ) return
            // Duplicate waiting records keep the earlier deadline and any on-time confirmation.
            val merged = if (current.phase == RiskPromptPhase.WAITING_CONFIRMATION &&
                event.phase == RiskPromptPhase.WAITING_CONFIRMATION
            ) {
                val chosen = if (current.hasOnTimeConfirmation()) current else event
                chosen.copy(
                    deadlineElapsedMs = minOf(current.deadlineElapsedMs, event.deadlineElapsedMs),
                )
            } else {
                event
            }
            existing.event = merged
            processPending(existing, now)
            return
        }
        val settled = ended[event.requestId]
        if (settled != null) {
            if (settled.isFinal) return
            if (!settled.acceptLateFinal || pending.isNotEmpty()) return
            if (event.phase == RiskPromptPhase.SCANNING ||
                event.phase == RiskPromptPhase.WAITING_CONFIRMATION
            ) return
            if (event.phase == RiskPromptPhase.COMPLETE_CONFIRMED &&
                !event.hasOnTimeConfirmation()
            ) return
            recordEnded(
                event.requestId,
                Ended(event = event, isFinal = true),
            )
            return
        }
        if (event.phase.isFinal) {
            if (pending.isEmpty() && ended.isEmpty()) {
                if (event.phase == RiskPromptPhase.COMPLETE_CONFIRMED &&
                    !event.hasOnTimeConfirmation()
                ) {
                    recordEnded(
                        event.requestId,
                        Ended(
                            event = event,
                            isFinal = false,
                            confirmedOnTime = false,
                            closedAtElapsedMs = event.deadlineElapsedMs,
                            acceptLateFinal = true,
                        ),
                    )
                } else {
                    recordEnded(event.requestId, Ended(event = event, isFinal = true))
                }
            } else {
                ignore(event.requestId)
            }
            return
        }
        // A new request supersedes late results from older closed records.
        ended.values.forEach { it.acceptLateFinal = false }
        if (event.phase == RiskPromptPhase.WAITING_CONFIRMATION &&
            (now >= event.deadlineElapsedMs || event.confirmed)
        ) {
            val onTime = event.hasOnTimeConfirmation()
            if (pending.isEmpty()) {
                recordEnded(
                    event.requestId,
                    Ended(
                        event = event,
                        isFinal = false,
                        confirmedOnTime = onTime,
                        closedAtElapsedMs = if (onTime) {
                            event.confirmedElapsedMs ?: event.deadlineElapsedMs
                        } else {
                            event.deadlineElapsedMs
                        },
                        acceptLateFinal = true,
                    ),
                )
            } else {
                ignore(event.requestId)
            }
            return
        }
        if (pending.size >= maxPending) {
            ignore(event.requestId)
            return
        }
        val entry = PendingEntry(event)
        pending.addLast(entry)
        processPending(entry, now)
    }

    private fun ignore(requestId: String) {
        ignoredRequestIds += requestId
        while (ignoredRequestIds.size > MAX_IGNORED_REQUESTS) {
            ignoredRequestIds.remove(ignoredRequestIds.first())
        }
    }

    private fun processPending(entry: PendingEntry, now: Long) {
        val event = entry.event
        when (event.phase) {
            RiskPromptPhase.SCANNING -> Unit
            RiskPromptPhase.WAITING_CONFIRMATION -> {
                val onTime = event.hasOnTimeConfirmation()
                if (onTime) {
                    closeWindow(
                        entry,
                        confirmedOnTime = true,
                        closedAtElapsedMs = event.confirmedElapsedMs ?: event.deadlineElapsedMs,
                    )
                } else if (event.confirmed || now >= event.deadlineElapsedMs) {
                    closeWindow(
                        entry,
                        confirmedOnTime = false,
                        closedAtElapsedMs = event.deadlineElapsedMs,
                    )
                }
            }
            RiskPromptPhase.COMPLETE_CONFIRMED -> {
                if (event.hasOnTimeConfirmation()) {
                    finishOutcome(entry)
                } else {
                    closeWindow(
                        entry,
                        confirmedOnTime = false,
                        closedAtElapsedMs = event.deadlineElapsedMs,
                    )
                }
            }
            else -> finishOutcome(entry)
        }
    }

    private fun closeWindow(
        entry: PendingEntry,
        confirmedOnTime: Boolean,
        closedAtElapsedMs: Long,
    ) {
        pending.remove(entry)
        recordEnded(
            entry.event.requestId,
            Ended(
                event = entry.event,
                isFinal = false,
                confirmedOnTime = confirmedOnTime,
                closedAtElapsedMs = closedAtElapsedMs,
                acceptLateFinal = pending.isEmpty(),
            ),
        )
    }

    private fun finishOutcome(entry: PendingEntry) {
        pending.remove(entry)
        recordEnded(entry.event.requestId, Ended(event = entry.event, isFinal = true))
    }

    private fun recordEnded(requestId: String, entry: Ended) {
        ended.values.forEach { if (it !== entry) it.acceptLateFinal = false }
        ended[requestId] = entry
        displayedEndedId = requestId
        while (ended.size > MAX_ENDED_REQUESTS) {
            val oldest = ended.keys.first()
            ended.remove(oldest)
            if (displayedEndedId == oldest) displayedEndedId = ended.keys.lastOrNull()
        }
    }

    fun state(now: Long = clock()): RiskPromptUiState {
        if (unavailable) return RiskPromptUiState.Unknown
        while (true) {
            val active = pending.firstOrNull() ?: break
            val event = active.event
            if (event.phase == RiskPromptPhase.SCANNING) {
                if (now < event.startedElapsedMs ||
                    now - event.startedElapsedMs > maxScanAgeMs
                ) {
                    onStatusUnavailable()
                    return RiskPromptUiState.Unknown
                }
                break
            }
            if (event.phase == RiskPromptPhase.WAITING_CONFIRMATION) {
                val onTime = event.hasOnTimeConfirmation()
                if (onTime) {
                    closeWindow(
                        active,
                        confirmedOnTime = true,
                        closedAtElapsedMs = event.confirmedElapsedMs ?: event.deadlineElapsedMs,
                    )
                    continue
                }
                if (now >= event.deadlineElapsedMs) {
                    closeWindow(
                        active,
                        confirmedOnTime = false,
                        closedAtElapsedMs = event.deadlineElapsedMs,
                    )
                    continue
                }
            }
            break
        }
        val active = pending.firstOrNull()
        if (active != null) {
            val event = active.event
            val remaining = if (event.phase == RiskPromptPhase.WAITING_CONFIRMATION) {
                (event.deadlineElapsedMs - now).coerceAtLeast(0L)
            } else {
                0L
            }
            return RiskPromptUiState.Pending(
                requestId = event.requestId,
                item = event.item,
                severity = event.severity,
                reason = event.reason,
                phase = event.phase,
                remainingMs = remaining,
            )
        }
        val settled = displayedEndedId?.let { ended[it] } ?: return RiskPromptUiState.Idle
        val event = settled.event
        if (settled.isFinal) {
            return RiskPromptUiState.Outcome(
                requestId = event.requestId,
                item = event.item,
                severity = event.severity,
                reason = event.reason,
                phase = event.phase,
            )
        }
        return RiskPromptUiState.WindowClosed(
            requestId = event.requestId,
            item = event.item,
            severity = event.severity,
            reason = event.reason,
            confirmedOnTime = settled.confirmedOnTime,
            closedAtElapsedMs = settled.closedAtElapsedMs,
        )
    }

    private companion object {
        const val MAX_ENDED_REQUESTS = 8
        const val MAX_IGNORED_REQUESTS = 32
    }
}
