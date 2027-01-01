package com.srm.manager.ui

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.BitmapFactory
import android.graphics.drawable.Icon
import android.util.Base64
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.ghostlock.app.R
import com.ghostlock.app.ui.MainActivity
import com.srm.manager.UiState
import com.srm.manager.data.ModuleInfo
import com.srm.manager.data.PinRequestStatus
import com.srm.manager.data.SHORTCUT_PIN_FALLBACK_TIMEOUT_MS
import com.srm.manager.data.SHORTCUT_PIN_RETURN_GRACE_MS
import com.srm.manager.data.ShortcutAvailability
import com.srm.manager.data.ShortcutConfirmResult
import com.srm.manager.data.ShortcutContract
import com.srm.manager.data.ShortcutKind
import com.srm.manager.data.ShortcutNameError
import com.srm.manager.data.ShortcutPinAttempt
import com.srm.manager.data.ShortcutPinCallbacks
import com.srm.manager.data.ShortcutPinPhase
import com.srm.manager.data.shortcutPinRetryEligible
import com.srm.manager.data.ShortcutPinSession
import com.srm.manager.data.ShortcutPinSpec
import com.srm.manager.data.ShortcutPublisher
import com.srm.manager.data.ShortcutRequest
import com.srm.manager.data.ShortcutUnavailableReason
import com.srm.manager.data.acceptPinCallback
import com.srm.manager.data.confirmShortcutRequest
import com.srm.manager.data.evaluateShortcut
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

internal object ShortcutPinBus {
    val callbacks = ShortcutPinCallbacks()
}

/**
 * Platform publisher. It only builds and submits one pin request. Attempt
 * identity and callback registration/cleanup stay in [ShortcutPinSession].
 */
internal class AndroidShortcutPublisher(private val context: Context) : ShortcutPublisher {
    private fun findPinned(shortcutId: String): ShortcutInfo? {
        val manager = context.getSystemService(ShortcutManager::class.java) ?: return null
        return runCatching {
            manager.getPinnedShortcuts().firstOrNull { it.id == shortcutId }
        }.getOrNull()
    }

    override fun hasPinnedShortcut(shortcutId: String): Boolean? {
        val manager = context.getSystemService(ShortcutManager::class.java) ?: return null
        return runCatching {
            manager.getPinnedShortcuts().any { it.id == shortcutId }
        }.getOrNull()
    }

    override fun pinnedAttemptId(shortcutId: String): String? =
        findPinned(shortcutId)?.intent?.getStringExtra(ShortcutContract.EXTRA_ATTEMPT_ID)

    override fun requestPin(attempt: ShortcutPinAttempt): PinRequestStatus {
        val manager = context.getSystemService(ShortcutManager::class.java)
            ?: return PinRequestStatus.FAILED
        if (!manager.isRequestPinShortcutSupported) return PinRequestStatus.UNSUPPORTED
        val spec = attempt.spec
        val request = spec.request
        val launch = Intent(context, MainActivity::class.java).apply {
            action = ShortcutContract.ACTION_OPEN_SHORTCUT
            putExtra(ShortcutContract.EXTRA_KIND, request.kind.extraValue)
            putExtra(ShortcutContract.EXTRA_MODULE_ID, request.moduleId)
            putExtra(ShortcutContract.EXTRA_ATTEMPT_ID, attempt.attemptId)
            if (request.actorUid != null) putExtra(ShortcutContract.EXTRA_ACTOR_UID, request.actorUid)
            addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        val info = ShortcutInfo.Builder(context, attempt.shortcutId)
            .setShortLabel(spec.name)
            .setLongLabel(spec.name)
            .setIntent(launch)
            .apply {
                val custom = spec.iconPngBase64?.let { raw ->
                    runCatching {
                        val bytes = Base64.decode(raw, Base64.DEFAULT)
                        BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                    }.getOrNull()
                }
                when {
                    custom != null -> setIcon(Icon.createWithBitmap(custom))
                    spec.includeIcon -> setIcon(Icon.createWithResource(context, R.mipmap.ic_launcher))
                }
            }
            .build()
        val callbackIntent = Intent(context, ShortcutPinReceiver::class.java).apply {
            action = ShortcutContract.ACTION_PIN_RESULT
            putExtra(ShortcutContract.EXTRA_SHORTCUT_ID, attempt.shortcutId)
            putExtra(ShortcutContract.EXTRA_ATTEMPT_ID, attempt.attemptId)
        }
        val callback = PendingIntent.getBroadcast(
            context,
            ShortcutContract.callbackRequestCode(attempt.attemptId),
            callbackIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
        )
        return try {
            if (manager.requestPinShortcut(info, callback.intentSender)) {
                PinRequestStatus.REQUESTED
            } else {
                PinRequestStatus.FAILED
            }
        } catch (_: SecurityException) {
            PinRequestStatus.FAILED
        } catch (_: IllegalArgumentException) {
            PinRequestStatus.FAILED
        } catch (_: RuntimeException) {
            PinRequestStatus.FAILED
        }
    }
}

/** Receives the launcher's pin result after the request call has returned. */
class ShortcutPinReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context?, intent: Intent?) {
        acceptPinCallback(
            resultCode = resultCode,
            action = intent?.action,
            attemptId = intent?.getStringExtra(ShortcutContract.EXTRA_ATTEMPT_ID),
            callbacks = ShortcutPinBus.callbacks,
        )
    }
}

@Composable
private fun shortcutKindLabel(kind: ShortcutKind): String = stringResource(
    when (kind) {
        ShortcutKind.WEBUI -> R.string.mgr_shortcut_kind_webui
        ShortcutKind.ACTION -> R.string.mgr_shortcut_kind_action
    },
)

@Composable
private fun shortcutUnavailableLabel(reason: ShortcutUnavailableReason): String = stringResource(
    when (reason) {
        ShortcutUnavailableReason.INVALID_MODULE_ID -> R.string.mgr_shortcut_unavailable_invalid
        ShortcutUnavailableReason.SERVICE_UNAVAILABLE -> R.string.mgr_shortcut_unavailable_service
        ShortcutUnavailableReason.MODULE_INVENTORY_UNAVAILABLE -> R.string.mgr_shortcut_unavailable_inventory
        ShortcutUnavailableReason.SESSION_EXPIRED -> R.string.mgr_shortcut_unavailable_session
        ShortcutUnavailableReason.IDENTITY_CHANGED -> R.string.mgr_shortcut_unavailable_identity
        ShortcutUnavailableReason.MODULE_NOT_INSTALLED -> R.string.mgr_shortcut_unavailable_missing
        ShortcutUnavailableReason.MODULE_PENDING_REMOVAL -> R.string.mgr_shortcut_unavailable_removal
        ShortcutUnavailableReason.MODULE_DISABLED -> R.string.mgr_shortcut_unavailable_disabled
        ShortcutUnavailableReason.NO_WEBUI -> R.string.mgr_shortcut_unavailable_webui
        ShortcutUnavailableReason.NO_ACTION -> R.string.mgr_shortcut_unavailable_action
        ShortcutUnavailableReason.NO_ACTIVE_REVIEW -> R.string.mgr_shortcut_unavailable_review
    },
)

@Composable
private fun shortcutNameErrorLabel(error: ShortcutNameError, maxLength: Int): String = when (error) {
    ShortcutNameError.EMPTY -> stringResource(R.string.mgr_shortcut_name_error_empty)
    ShortcutNameError.TOO_LONG -> pluralStringResource(R.plurals.mgr_shortcut_name_error_too_long, maxLength, maxLength)
    ShortcutNameError.CONTROL_CHARACTER -> stringResource(R.string.mgr_shortcut_name_error_control)
}

@Composable
internal fun CreateShortcutDialog(
    module: ModuleInfo,
    actorUid: Int?,
    onDismiss: () -> Unit,
    publisher: ShortcutPublisher? = null,
    initialSession: ShortcutPinSession? = null,
    loadIcon: (suspend (ShortcutKind) -> String?)? = null,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val session = initialSession ?: remember(module.id) {
        ShortcutPinSession(
            publisher = publisher ?: AndroidShortcutPublisher(context.applicationContext),
            callbacks = ShortcutPinBus.callbacks,
        )
    }
    val availableKinds = buildList {
        if (module.hasWebroot) add(ShortcutKind.WEBUI)
        if (module.hasAction) add(ShortcutKind.ACTION)
    }
    var name by remember(module.id) { mutableStateOf(module.id.take(ShortcutContract.MAX_NAME_LENGTH)) }
    var kind by remember(module.id) { mutableStateOf(availableKinds.firstOrNull()) }
    var includeIcon by remember(module.id) { mutableStateOf(false) }
    var iconBase64 by remember(module.id) { mutableStateOf<String?>(null) }
    var pinState by remember(module.id) { mutableStateOf(session.state) }
    var nameError by remember(module.id) { mutableStateOf<ShortcutNameError?>(null) }
    var resumeGeneration by remember(module.id) { mutableIntStateOf(0) }
    var dispatchResumeGeneration by remember(module.id) { mutableIntStateOf(0) }
    val pinning = pinState.phase == ShortcutPinPhase.REQUESTING
    LaunchedEffect(kind, module.id) {
        val selected = kind
        val load = loadIcon
        iconBase64 = if (selected == null || load == null) null else try {
            load(selected)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
    }
    val currentShortcutId = kind?.let { ShortcutContract.shortcutId(ShortcutRequest(it, module.id, actorUid)) }
    val retryEligible = currentShortcutId != null &&
        shortcutPinRetryEligible(pinState.phase, pinState.shortcutId, currentShortcutId)
    val dismissDialog = {
        session.dismiss()
        pinState = session.state
        onDismiss()
    }
    DisposableEffect(session) {
        onDispose { session.dismiss() }
    }
    DisposableEffect(lifecycleOwner, session) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) resumeGeneration += 1
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    // Returning from the launcher releases the busy state after a short grace
    // period for a success callback. The timeout is the bounded fallback when
    // no lifecycle transition occurs. Both settle the neutral retryable state.
    LaunchedEffect(pinState.phase, pinState.attemptId, resumeGeneration) {
        if (pinState.phase == ShortcutPinPhase.REQUESTING && resumeGeneration > dispatchResumeGeneration) {
            val attemptId = pinState.attemptId
            delay(SHORTCUT_PIN_RETURN_GRACE_MS)
            session.settleNotConfirmed(attemptId)
            pinState = session.state
        }
    }
    LaunchedEffect(pinState.phase, pinState.attemptId) {
        if (pinState.phase == ShortcutPinPhase.REQUESTING) {
            val attemptId = pinState.attemptId
            delay(SHORTCUT_PIN_FALLBACK_TIMEOUT_MS)
            session.settleNotConfirmed(attemptId)
            pinState = session.state
        }
    }
    AlertDialog(
        onDismissRequest = { dismissDialog() },
        title = { Text(stringResource(R.string.mgr_shortcut_add_title)) },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    stringResource(R.string.mgr_shortcut_module, module.id),
                    style = MaterialTheme.typography.bodyMedium,
                )
                if (availableKinds.isEmpty()) {
                    Text(stringResource(R.string.mgr_shortcut_none_available))
                } else {
                    Text(
                        stringResource(R.string.mgr_shortcut_type),
                        style = MaterialTheme.typography.labelLarge,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        availableKinds.forEach { option ->
                            FilterChip(
                                selected = kind == option,
                                onClick = {
                                    if (kind != option) {
                                        kind = option
                                        session.dismiss()
                                        pinState = session.state
                                        nameError = null
                                    }
                                },
                                enabled = !pinning,
                                label = { Text(shortcutKindLabel(option)) },
                            )
                        }
                    }
                }
                OutlinedTextField(
                    value = name,
                    onValueChange = {
                        name = it.take(ShortcutContract.MAX_NAME_LENGTH + 1)
                        nameError = null
                    },
                    enabled = !pinning,
                    singleLine = true,
                    label = { Text(stringResource(R.string.mgr_shortcut_name)) },
                    modifier = Modifier,
                )
                Row(
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .toggleable(
                            value = includeIcon,
                            enabled = !pinning,
                            role = Role.Switch,
                            onValueChange = { includeIcon = it },
                        ),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            stringResource(R.string.mgr_shortcut_icon_label),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Text(
                            stringResource(R.string.mgr_shortcut_icon_summary),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = includeIcon,
                        onCheckedChange = null,
                        enabled = !pinning,
                    )
                }
                Text(
                    stringResource(R.string.mgr_shortcut_open_notice),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                val status = when {
                    nameError != null -> shortcutNameErrorLabel(nameError!!, ShortcutContract.MAX_NAME_LENGTH)
                    pinState.phase == ShortcutPinPhase.REQUESTING ->
                        stringResource(R.string.mgr_shortcut_status_waiting)
                    pinState.phase == ShortcutPinPhase.CONFIRMED ->
                        stringResource(R.string.mgr_shortcut_status_pinned)
                    pinState.phase == ShortcutPinPhase.ALREADY_PINNED ->
                        stringResource(R.string.mgr_shortcut_status_already_pinned)
                    pinState.phase == ShortcutPinPhase.NOT_CONFIRMED ->
                        stringResource(R.string.mgr_shortcut_status_unconfirmed)
                    pinState.phase == ShortcutPinPhase.UNSUPPORTED ->
                        stringResource(R.string.mgr_shortcut_status_unsupported)
                    pinState.phase == ShortcutPinPhase.FAILED ->
                        stringResource(R.string.mgr_shortcut_status_failed)
                    else -> null
                }
                status?.let {
                    Text(
                        text = it,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                Spacer(Modifier.height(2.dp))
            }
        },
        confirmButton = {
            Button(
                enabled = !pinning && kind != null,
                onClick = {
                    val selectedKind = kind ?: return@Button
                    val error = ShortcutContract.shortcutNameError(name)
                    if (error != null) {
                        nameError = error
                        return@Button
                    }
                    nameError = null
                    dispatchResumeGeneration = resumeGeneration
                    val request = ShortcutRequest(selectedKind, module.id, actorUid)
                    val shortcutId = ShortcutContract.shortcutId(request)
                    // One source of truth: both the label and the forced retry are
                    // derived from the settled phase and the exact current shortcut
                    // id. No separate armed flag is kept, so an asynchronous
                    // transition into ALREADY_PINNED arms the next explicit tap.
                    val forceRetry = shortcutPinRetryEligible(
                        pinState.phase,
                        pinState.shortcutId,
                        shortcutId,
                    )
                    val customIcon = if (includeIcon) iconBase64 else null
                    session.start(
                        ShortcutPinSpec(
                            request = request,
                            name = name,
                            includeIcon = includeIcon && customIcon == null,
                            iconPngBase64 = customIcon,
                        ),
                        forceRetry,
                    ) { next -> pinState = next }
                    pinState = session.state
                },
            ) {
                Text(
                    stringResource(
                        when {
                            pinning -> R.string.mgr_shortcut_requesting
                            retryEligible -> R.string.mgr_shortcut_pin_again
                            else -> R.string.mgr_shortcut_pin
                        },
                    ),
                )
            }
        },
        dismissButton = {
            // Close and Back stay usable while a request is pending. Dismissal
            // disposes the callback; a late launcher callback is then ignored.
            TextButton(onClick = { dismissDialog() }) {
                Text(stringResource(R.string.mgr_shortcut_close))
            }
        },
    )
}

@Composable
internal fun ShortcutReviewDialog(state: UiState, controller: com.srm.manager.ManagerController) {
    val request = state.shortcutRequest ?: return
    val availability = evaluateShortcut(request, state.snapshot, state.sessionId)
    val confirmation = confirmShortcutRequest(request, state.snapshot, state.sessionId)
    AlertDialog(
        onDismissRequest = { if (!state.busy) controller.dismissShortcut() },
        title = {
            Text(
                stringResource(
                    when (request.kind) {
                        ShortcutKind.WEBUI -> R.string.mgr_shortcut_review_title_webui
                        ShortcutKind.ACTION -> R.string.mgr_shortcut_review_title_action
                    },
                ),
            )
        },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    stringResource(R.string.mgr_shortcut_module, request.moduleId),
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(shortcutKindLabel(request.kind), style = MaterialTheme.typography.labelLarge)
                when (availability) {
                    is ShortcutAvailability.Unavailable -> Text(
                        stringResource(
                            R.string.mgr_shortcut_review_unavailable_format,
                            shortcutUnavailableLabel(availability.reason),
                        ),
                        color = MaterialTheme.colorScheme.error,
                    )
                    is ShortcutAvailability.Ready -> {
                        Text(stringResource(R.string.mgr_shortcut_review_checked))
                        Text(
                            stringResource(
                                if (request.kind == ShortcutKind.WEBUI) {
                                    R.string.mgr_shortcut_review_webui_hint
                                } else {
                                    R.string.mgr_shortcut_review_action_hint
                                },
                            ),
                        )
                    }
                }
                if (confirmation is ShortcutConfirmResult.Refuse && availability is ShortcutAvailability.Ready) {
                    Text(
                        shortcutUnavailableLabel(confirmation.reason),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            when (availability) {
                is ShortcutAvailability.Ready -> Button(
                    enabled = !state.busy,
                    onClick = { controller.confirmShortcut() },
                ) {
                    Text(
                        stringResource(
                            if (request.kind == ShortcutKind.WEBUI) {
                                R.string.mgr_shortcut_open_webui
                            } else {
                                R.string.mgr_shortcut_run_action
                            },
                        ),
                    )
                }
                is ShortcutAvailability.Unavailable -> Button(
                    onClick = { controller.dismissShortcut() },
                ) { Text(stringResource(R.string.mgr_shortcut_close)) }
            }
        },
        dismissButton = {
            if (availability is ShortcutAvailability.Ready) {
                TextButton(enabled = !state.busy, onClick = { controller.dismissShortcut() }) {
                    Text(stringResource(R.string.mgr_shortcut_cancel))
                }
            }
        },
    )
}
