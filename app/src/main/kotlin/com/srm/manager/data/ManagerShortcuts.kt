package com.srm.manager.data

import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

enum class ShortcutKind {
    WEBUI, ACTION;

    val extraValue: String get() = name

    companion object {
        fun fromExtra(raw: String?): ShortcutKind? =
            entries.firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) }
    }
}

/** Everything a pinned shortcut carries. It contains no credentials or policy data. */
data class ShortcutRequest(
    val kind: ShortcutKind,
    val moduleId: String,
    val actorUid: Int? = null,
)

internal enum class ShortcutNameError { EMPTY, TOO_LONG, CONTROL_CHARACTER }

/**
 * Extras and rules shared by the launcher shortcut publisher and the activity.
 * The launcher shortcut id is stable for one kind and module; repinning replaces it.
 * Every pin attempt has a separate attempt id used by its callback PendingIntent.
 */
internal object ShortcutContract {
    const val ACTION_OPEN_SHORTCUT = "com.phantomsu.app.action.OPEN_SHORTCUT"
    const val ACTION_PIN_RESULT = "com.phantomsu.app.action.PIN_RESULT"
    const val EXTRA_KIND = "com.phantomsu.app.extra.SHORTCUT_KIND"
    const val EXTRA_MODULE_ID = "com.phantomsu.app.extra.SHORTCUT_MODULE_ID"
    const val EXTRA_ACTOR_UID = "com.phantomsu.app.extra.SHORTCUT_ACTOR_UID"
    const val EXTRA_SHORTCUT_ID = "com.phantomsu.app.extra.SHORTCUT_ID"
    const val EXTRA_ATTEMPT_ID = "com.phantomsu.app.extra.SHORTCUT_ATTEMPT_ID"
    const val MAX_NAME_LENGTH = 40
    const val MAX_MODULE_ID_LENGTH = 128

    private val moduleIdPattern = Regex("^[A-Za-z0-9][A-Za-z0-9._-]*$")

    fun isValidModuleId(raw: String): Boolean =
        raw.length in 1..MAX_MODULE_ID_LENGTH && moduleIdPattern.matches(raw)

    fun shortcutNameError(raw: String): ShortcutNameError? {
        val name = raw.trim()
        if (name.isEmpty()) return ShortcutNameError.EMPTY
        if (name.length > MAX_NAME_LENGTH) return ShortcutNameError.TOO_LONG
        if (name.any { it.isISOControl() || it == '\n' || it == '\r' }) {
            return ShortcutNameError.CONTROL_CHARACTER
        }
        return null
    }

    fun shortcutId(request: ShortcutRequest): String =
        "phantomsu-${request.kind.name.lowercase()}-${request.moduleId.lowercase()}"

    /** Distinct PendingIntent request code for one attempt; the launcher shortcut id stays stable. */
    fun callbackRequestCode(attemptId: String): Int = attemptId.hashCode()

    fun parse(kindRaw: String?, moduleIdRaw: String?, actorUidRaw: Int? = null): ShortcutRequest? {
        val kind = ShortcutKind.fromExtra(kindRaw) ?: return null
        val moduleId = moduleIdRaw?.trim().orEmpty()
        if (!isValidModuleId(moduleId)) return null
        val actorUid = actorUidRaw?.takeIf { it >= 0 }
        return ShortcutRequest(kind, moduleId, actorUid)
    }
}

internal enum class ShortcutUnavailableReason {
    INVALID_MODULE_ID,
    SERVICE_UNAVAILABLE,
    MODULE_INVENTORY_UNAVAILABLE,
    SESSION_EXPIRED,
    IDENTITY_CHANGED,
    MODULE_NOT_INSTALLED,
    MODULE_PENDING_REMOVAL,
    MODULE_DISABLED,
    NO_WEBUI,
    NO_ACTION,
    NO_ACTIVE_REVIEW,
}

internal sealed interface ShortcutAvailability {
    data class Ready(val module: ModuleInfo) : ShortcutAvailability
    data class Unavailable(val reason: ShortcutUnavailableReason) : ShortcutAvailability
}

/**
 * Rechecks identity, lock-independent session state and module availability.
 * The caller must hold the Manager lock before showing this result.
 */
internal fun evaluateShortcut(
    request: ShortcutRequest,
    snapshot: ManagerSnapshot,
    sessionId: Long?,
): ShortcutAvailability {
    if (!ShortcutContract.isValidModuleId(request.moduleId)) {
        return ShortcutAvailability.Unavailable(ShortcutUnavailableReason.INVALID_MODULE_ID)
    }
    if (snapshot.serviceDown) {
        return ShortcutAvailability.Unavailable(ShortcutUnavailableReason.SERVICE_UNAVAILABLE)
    }
    if (snapshot.moduleError != null) {
        return ShortcutAvailability.Unavailable(ShortcutUnavailableReason.MODULE_INVENTORY_UNAVAILABLE)
    }
    if (sessionId == null || !snapshot.sessionLive) {
        return ShortcutAvailability.Unavailable(ShortcutUnavailableReason.SESSION_EXPIRED)
    }
    if (request.actorUid != null && snapshot.actorUid != request.actorUid) {
        return ShortcutAvailability.Unavailable(ShortcutUnavailableReason.IDENTITY_CHANGED)
    }
    val module = snapshot.modules.firstOrNull { it.id == request.moduleId }
        ?: return ShortcutAvailability.Unavailable(ShortcutUnavailableReason.MODULE_NOT_INSTALLED)
    if (module.removePending) {
        return ShortcutAvailability.Unavailable(ShortcutUnavailableReason.MODULE_PENDING_REMOVAL)
    }
    if (!module.enabled) {
        return ShortcutAvailability.Unavailable(ShortcutUnavailableReason.MODULE_DISABLED)
    }
    when (request.kind) {
        ShortcutKind.WEBUI -> if (!module.hasWebroot) {
            return ShortcutAvailability.Unavailable(ShortcutUnavailableReason.NO_WEBUI)
        }
        ShortcutKind.ACTION -> if (!module.hasAction) {
            return ShortcutAvailability.Unavailable(ShortcutUnavailableReason.NO_ACTION)
        }
    }
    return ShortcutAvailability.Ready(module)
}

internal enum class ShortcutEffect { NONE, OPEN_WEBUI, RUN_ACTION }

/** Opening a shortcut always stops at review; it never executes anything on launch. */
internal fun shortcutEffectOnLaunch(
    request: ShortcutRequest?,
    snapshot: ManagerSnapshot,
    sessionId: Long?,
): ShortcutEffect {
    if (request == null) return ShortcutEffect.NONE
    evaluateShortcut(request, snapshot, sessionId)
    return ShortcutEffect.NONE
}

internal sealed interface ShortcutConfirmResult {
    data class Execute(val kind: ShortcutKind, val moduleId: String) : ShortcutConfirmResult
    data class Refuse(val reason: ShortcutUnavailableReason) : ShortcutConfirmResult
}

/** Re-evaluates every boundary at confirm time; stale reviews and double confirms refuse. */
internal fun confirmShortcutRequest(
    request: ShortcutRequest?,
    snapshot: ManagerSnapshot,
    sessionId: Long?,
): ShortcutConfirmResult {
    if (request == null) {
        return ShortcutConfirmResult.Refuse(ShortcutUnavailableReason.NO_ACTIVE_REVIEW)
    }
    return when (val availability = evaluateShortcut(request, snapshot, sessionId)) {
        is ShortcutAvailability.Unavailable -> ShortcutConfirmResult.Refuse(availability.reason)
        is ShortcutAvailability.Ready -> ShortcutConfirmResult.Execute(request.kind, availability.module.id)
    }
}

internal data class ShortcutPinSpec(
    val request: ShortcutRequest,
    val name: String,
    val includeIcon: Boolean = false,
    /** Optional PNG bytes (base64) for a module webuiIcon shortcut icon. */
    val iconPngBase64: String? = null,
)

internal enum class PinRequestStatus { REQUESTED, UNSUPPORTED, FAILED }

/** One deliberate pin attempt. The launcher shortcut id is stable; attemptId is unique. */
internal data class ShortcutPinAttempt(
    val attemptId: String,
    val shortcutId: String,
    val spec: ShortcutPinSpec,
)

/** Only builds and submits a platform pin request. Callback ownership stays in ShortcutPinSession. */
internal interface ShortcutPublisher {
    fun requestPin(attempt: ShortcutPinAttempt): PinRequestStatus
    /** Present, absent or unknown pin state for the shortcut id. */
    fun hasPinnedShortcut(shortcutId: String): Boolean? = null
    /** Attempt id stored in the pinned shortcut launch intent, when the launcher keeps it. */
    fun pinnedAttemptId(shortcutId: String): String? = null
}

internal enum class ShortcutPinPhase { IDLE, REQUESTING, CONFIRMED, ALREADY_PINNED, NOT_CONFIRMED, UNSUPPORTED, FAILED }

/**
 * One source of truth for the "Pin again" affordance. Both the visible button
 * label and the forced retry decision are derived from the settled phase and the
 * exact shortcut id it belongs to. A retry is eligible only when the settled
 * state is ALREADY_PINNED for the same stable id the user is currently looking
 * at; a stale or inherited state for another id never forces a request.
 */
internal fun shortcutPinRetryEligible(
    phase: ShortcutPinPhase,
    settledShortcutId: String?,
    currentShortcutId: String,
): Boolean =
    phase == ShortcutPinPhase.ALREADY_PINNED &&
        !settledShortcutId.isNullOrBlank() &&
        settledShortcutId == currentShortcutId

internal data class ShortcutPinState(
    val phase: ShortcutPinPhase = ShortcutPinPhase.IDLE,
    val attemptId: String? = null,
    val shortcutId: String? = null,
)

/** A bounded fallback settles a request when no lifecycle transition occurs. */
internal const val SHORTCUT_PIN_RETURN_GRACE_MS = 600L
internal const val SHORTCUT_PIN_FALLBACK_TIMEOUT_MS = 10_000L

/**
 * Owns the pin attempt lifecycle and callback registration. Request acceptance is
 * not confirmation. A matching platform success callback confirms a pin. Some
 * launchers (observed on Samsung One UI) pin the shortcut without delivering the
 * callback; on return or timeout, a newly pinned shortcut id or a pinned intent
 * carrying this attempt id also confirms. Otherwise the state stays neutral and
 * retryable, never inferred as rejection or success from an older shortcut.
 */
internal class ShortcutPinSession(
    private val publisher: ShortcutPublisher,
    private val callbacks: ShortcutPinCallbacks,
    private val newAttemptToken: () -> String = { UUID.randomUUID().toString() },
) {
    var state: ShortcutPinState = ShortcutPinState()
        private set
    private var listener: ((ShortcutPinState) -> Unit)? = null
    private var unregister: (() -> Unit)? = null
    private var existedBefore: Boolean? = null

    fun start(
        spec: ShortcutPinSpec,
        force: Boolean = false,
        onState: (ShortcutPinState) -> Unit,
    ) {
        if (state.phase == ShortcutPinPhase.REQUESTING) return
        listener = onState
        val normalized = spec.copy(name = spec.name.trim())
        if (ShortcutContract.shortcutNameError(normalized.name) != null ||
            !ShortcutContract.isValidModuleId(normalized.request.moduleId)
        ) {
            publish(ShortcutPinState(phase = ShortcutPinPhase.FAILED))
            return
        }
        val shortcutId = ShortcutContract.shortcutId(normalized.request)
        val attemptId = "${shortcutId}_${newAttemptToken()}"
        val attempt = ShortcutPinAttempt(attemptId, shortcutId, normalized)
        val priorPinned = runCatching { publisher.hasPinnedShortcut(shortcutId) }.getOrNull()
        existedBefore = priorPinned
        // A shortcut that is already reported pinned is left in place unless the
        // user explicitly asks for another launcher prompt. Requesting it again
        // would only reuse the existing icon and can make the launcher report a
        // false approval for a cancelled prompt.
        if (priorPinned == true && !force) {
            publish(ShortcutPinState(ShortcutPinPhase.ALREADY_PINNED, null, shortcutId))
            listener = null
            return
        }
        unregister?.invoke()
        unregister = callbacks.register(attemptId) { settleConfirmed(attemptId) }
        // Set and publish pending state before dispatch. A synchronous callback can
        // then complete the attempt without the post-dispatch code overwriting it.
        publish(ShortcutPinState(ShortcutPinPhase.REQUESTING, attemptId, shortcutId))
        val status = runCatching { publisher.requestPin(attempt) }
            .getOrDefault(PinRequestStatus.FAILED)
        if (state.attemptId == attemptId && state.phase == ShortcutPinPhase.REQUESTING) {
            when (status) {
                PinRequestStatus.REQUESTED -> Unit
                PinRequestStatus.UNSUPPORTED -> finish(attemptId, ShortcutPinPhase.UNSUPPORTED)
                PinRequestStatus.FAILED -> finish(attemptId, ShortcutPinPhase.FAILED)
            }
        }
    }

    /** Settle on return from the launcher or timeout, confirming only this attempt's pinned shortcut. */
    fun settleNotConfirmed(attemptId: String?) {
        if (attemptId == null || state.attemptId != attemptId || state.phase != ShortcutPinPhase.REQUESTING) return
        val shortcutId = state.shortcutId.orEmpty()
        val nowPinned = runCatching { publisher.hasPinnedShortcut(shortcutId) }.getOrDefault(false) == true
        val attemptPinned = nowPinned && (
            existedBefore == false ||
                runCatching { publisher.pinnedAttemptId(shortcutId) }.getOrNull() == attemptId
            )
        when {
            attemptPinned -> settleConfirmed(attemptId)
            nowPinned && existedBefore != false ->
                finish(attemptId, ShortcutPinPhase.ALREADY_PINNED)
            else -> finish(attemptId, ShortcutPinPhase.NOT_CONFIRMED)
        }
    }

    /** Dismissal or lifecycle disposal releases any callback and never replays a request. */
    fun dismiss() {
        unregister?.invoke()
        unregister = null
        listener = null
        state = ShortcutPinState()
    }

    private fun settleConfirmed(attemptId: String) {
        if (state.attemptId != attemptId || state.phase != ShortcutPinPhase.REQUESTING) return
        val shortcutId = state.shortcutId.orEmpty()
        val nowPinned = runCatching { publisher.hasPinnedShortcut(shortcutId) }.getOrDefault(false) == true
        val attemptPinned = existedBefore == false || (
            nowPinned &&
                runCatching { publisher.pinnedAttemptId(shortcutId) }.getOrNull() == attemptId
            )
        when {
            attemptPinned -> finish(attemptId, ShortcutPinPhase.CONFIRMED)
            nowPinned && existedBefore != false ->
                finish(attemptId, ShortcutPinPhase.ALREADY_PINNED)
            else -> finish(attemptId, ShortcutPinPhase.NOT_CONFIRMED)
        }
    }

    private fun finish(attemptId: String, phase: ShortcutPinPhase) {
        if (state.attemptId != attemptId) return
        unregister?.invoke()
        unregister = null
        val next = state.copy(phase = phase)
        publish(next)
        listener = null
    }

    private fun publish(next: ShortcutPinState) {
        state = next
        listener?.invoke(next)
    }
}

/** Callback registry keyed by unique pin attempt id; a delivery is consumed once. */
internal class ShortcutPinCallbacks {
    private val callbacks = ConcurrentHashMap<String, () -> Unit>()

    fun register(attemptId: String, callback: () -> Unit): () -> Unit {
        callbacks[attemptId] = callback
        return {
            callbacks.remove(attemptId, callback)
        }
    }

    fun deliver(attemptId: String): Boolean {
        val callback = callbacks.remove(attemptId) ?: return false
        return runCatching { callback() }.isSuccess
    }

    internal fun pendingCount(): Int = callbacks.size
}

/**
 * A platform callback confirms only when it has the expected action and
 * approval result code for a registered attempt. Android's ShortcutManager
 * sends the result intent on approval and no response on denial. The standard
 * approval code is `Activity.RESULT_OK` (-1); Samsung One UI was observed
 * delivering approval with code 0. Both codes are accepted here. Unexpected
 * result codes, wrong actions and unknown, blank or stale attempts are ignored;
 * they never complete a retry attempt and never consume another attempt.
 */
internal fun acceptPinCallback(
    resultCode: Int,
    action: String?,
    attemptId: String?,
    callbacks: ShortcutPinCallbacks,
): Boolean {
    if (action != ShortcutContract.ACTION_PIN_RESULT) return false
    if (resultCode != PIN_RESULT_OK && resultCode != PIN_RESULT_APPROVED_SAMSUNG) return false
    val id = attemptId?.takeIf { it.isNotBlank() } ?: return false
    return callbacks.deliver(id)
}

internal const val PIN_RESULT_OK = -1
internal const val PIN_RESULT_APPROVED_SAMSUNG = 0
