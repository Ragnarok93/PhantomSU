package com.srm.manager.data

import java.util.concurrent.ConcurrentHashMap

enum class ShortcutKind {
    WEBUI, ACTION;

    val label: String
        get() = when (this) {
            WEBUI -> "WebUI"
            ACTION -> "Module action"
        }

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

/**
 * Extras and rules shared by the launcher shortcut publisher and the activity.
 * The shortcut id is stable for one kind and module; repinning replaces it.
 */
internal object ShortcutContract {
    const val ACTION_OPEN_SHORTCUT = "com.phantomsu.app.action.OPEN_SHORTCUT"
    const val ACTION_PIN_RESULT = "com.phantomsu.app.action.PIN_RESULT"
    const val EXTRA_KIND = "com.phantomsu.app.extra.SHORTCUT_KIND"
    const val EXTRA_MODULE_ID = "com.phantomsu.app.extra.SHORTCUT_MODULE_ID"
    const val EXTRA_ACTOR_UID = "com.phantomsu.app.extra.SHORTCUT_ACTOR_UID"
    const val EXTRA_SHORTCUT_ID = "com.phantomsu.app.extra.SHORTCUT_ID"
    const val MAX_NAME_LENGTH = 40
    const val MAX_MODULE_ID_LENGTH = 128

    private val moduleIdPattern = Regex("^[A-Za-z0-9][A-Za-z0-9._-]*$")

    fun isValidModuleId(raw: String): Boolean =
        raw.length in 1..MAX_MODULE_ID_LENGTH && moduleIdPattern.matches(raw)

    fun validateName(raw: String): String? {
        val name = raw.trim()
        if (name.isEmpty()) return "Enter a shortcut name."
        if (name.length > MAX_NAME_LENGTH) return "Use $MAX_NAME_LENGTH characters or fewer."
        if (name.any { it.isISOControl() || it == '\n' || it == '\r' }) {
            return "The shortcut name contains an unsupported character."
        }
        return null
    }

    fun shortcutId(request: ShortcutRequest): String =
        "phantomsu-${request.kind.name.lowercase()}-${request.moduleId.lowercase()}"

    fun parse(kindRaw: String?, moduleIdRaw: String?, actorUidRaw: Int? = null): ShortcutRequest? {
        val kind = ShortcutKind.fromExtra(kindRaw) ?: return null
        val moduleId = moduleIdRaw?.trim().orEmpty()
        if (!isValidModuleId(moduleId)) return null
        val actorUid = actorUidRaw?.takeIf { it >= 0 }
        return ShortcutRequest(kind, moduleId, actorUid)
    }
}

internal sealed interface ShortcutAvailability {
    data class Ready(val module: ModuleInfo) : ShortcutAvailability
    data class Unavailable(val reason: String) : ShortcutAvailability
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
        return ShortcutAvailability.Unavailable("This shortcut has an invalid module identity.")
    }
    if (snapshot.serviceDown) {
        return ShortcutAvailability.Unavailable("The root service is unavailable. Reconnect and try again.")
    }
    if (snapshot.moduleError != null) {
        return ShortcutAvailability.Unavailable("Module inventory is unavailable. Refresh and try again.")
    }
    if (sessionId == null || !snapshot.sessionLive) {
        return ShortcutAvailability.Unavailable("The Manager session has expired. Open a session and try again.")
    }
    if (request.actorUid != null && snapshot.actorUid != request.actorUid) {
        return ShortcutAvailability.Unavailable("The Manager identity changed. Create the shortcut again.")
    }
    val module = snapshot.modules.firstOrNull { it.id == request.moduleId }
        ?: return ShortcutAvailability.Unavailable("The module is no longer installed.")
    if (module.removePending) {
        return ShortcutAvailability.Unavailable("The module is pending removal.")
    }
    if (!module.enabled) {
        return ShortcutAvailability.Unavailable("The module is disabled.")
    }
    when (request.kind) {
        ShortcutKind.WEBUI -> if (!module.hasWebroot) {
            return ShortcutAvailability.Unavailable("The module no longer provides a WebUI.")
        }
        ShortcutKind.ACTION -> if (!module.hasAction) {
            return ShortcutAvailability.Unavailable("The module no longer provides an action.")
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
    data class Refuse(val reason: String) : ShortcutConfirmResult
}

/** Re-evaluates every boundary at confirm time; stale reviews and double confirms refuse. */
internal fun confirmShortcutRequest(
    request: ShortcutRequest?,
    snapshot: ManagerSnapshot,
    sessionId: Long?,
): ShortcutConfirmResult {
    if (request == null) {
        return ShortcutConfirmResult.Refuse("This shortcut review is no longer active. Nothing was run.")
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
)

internal enum class PinRequestStatus { REQUESTED, UNSUPPORTED, FAILED }

internal interface ShortcutPublisher {
    fun requestPin(spec: ShortcutPinSpec, onResult: (Boolean) -> Unit): PinRequestStatus
}

/** Validates user input and wraps the platform pin request in a testable boundary. */
internal class ShortcutPinCoordinator(private val publisher: ShortcutPublisher) {
    fun pin(spec: ShortcutPinSpec, onResult: (Boolean) -> Unit): PinRequestStatus {
        if (ShortcutContract.validateName(spec.name) != null ||
            !ShortcutContract.isValidModuleId(spec.request.moduleId)
        ) {
            onResult(false)
            return PinRequestStatus.FAILED
        }
        val normalized = spec.copy(name = spec.name.trim())
        return runCatching { publisher.requestPin(normalized, onResult) }
            .getOrDefault(PinRequestStatus.FAILED)
    }
}

/** Callback registry used when a launcher delivers the pin result after the request returns. */
internal class ShortcutPinCallbacks {
    private val callbacks = ConcurrentHashMap<String, (Boolean) -> Unit>()

    fun register(shortcutId: String, callback: (Boolean) -> Unit): () -> Unit {
        callbacks[shortcutId] = callback
        return { callbacks.remove(shortcutId, callback) }
    }

    fun deliver(shortcutId: String, pinned: Boolean): Boolean {
        val callback = callbacks.remove(shortcutId) ?: return false
        return runCatching { callback(pinned) }.isSuccess
    }
}
