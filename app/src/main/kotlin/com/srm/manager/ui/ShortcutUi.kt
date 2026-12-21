package com.srm.manager.ui

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.drawable.Icon
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.ghostlock.app.R
import com.ghostlock.app.ui.MainActivity
import com.srm.manager.UiState
import com.srm.manager.data.ModuleInfo
import com.srm.manager.data.PinRequestStatus
import com.srm.manager.data.ShortcutAvailability
import com.srm.manager.data.ShortcutConfirmResult
import com.srm.manager.data.ShortcutContract
import com.srm.manager.data.ShortcutKind
import com.srm.manager.data.ShortcutPinCallbacks
import com.srm.manager.data.ShortcutPinCoordinator
import com.srm.manager.data.ShortcutPinSpec
import com.srm.manager.data.ShortcutPublisher
import com.srm.manager.data.ShortcutRequest
import com.srm.manager.data.confirmShortcutRequest
import com.srm.manager.data.evaluateShortcut

internal object ShortcutPinBus {
    val callbacks = ShortcutPinCallbacks()
}

/** Platform publisher. It only requests a pin; the launcher owns the final result. */
internal class AndroidShortcutPublisher(private val context: Context) : ShortcutPublisher {
    override fun requestPin(spec: ShortcutPinSpec, onResult: (Boolean) -> Unit): PinRequestStatus {
        val manager = context.getSystemService(ShortcutManager::class.java)
            ?: return PinRequestStatus.FAILED
        if (!manager.isRequestPinShortcutSupported) return PinRequestStatus.UNSUPPORTED
        val request = spec.request
        val id = ShortcutContract.shortcutId(request)
        val launch = Intent(context, MainActivity::class.java).apply {
            action = ShortcutContract.ACTION_OPEN_SHORTCUT
            putExtra(ShortcutContract.EXTRA_KIND, request.kind.extraValue)
            putExtra(ShortcutContract.EXTRA_MODULE_ID, request.moduleId)
            if (request.actorUid != null) putExtra(ShortcutContract.EXTRA_ACTOR_UID, request.actorUid)
            addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        val info = ShortcutInfo.Builder(context, id)
            .setShortLabel(spec.name)
            .setLongLabel(spec.name)
            .setIntent(launch)
            .apply {
                if (spec.includeIcon) setIcon(Icon.createWithResource(context, R.mipmap.ic_launcher))
            }
            .build()
        val callbackIntent = Intent(context, ShortcutPinReceiver::class.java).apply {
            action = ShortcutContract.ACTION_PIN_RESULT
            putExtra(ShortcutContract.EXTRA_SHORTCUT_ID, id)
        }
        val callback = android.app.PendingIntent.getBroadcast(
            context,
            id.hashCode(),
            callbackIntent,
            android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_MUTABLE,
        )
        val unregister = ShortcutPinBus.callbacks.register(id, onResult)
        return try {
            if (manager.requestPinShortcut(info, callback.intentSender)) {
                PinRequestStatus.REQUESTED
            } else {
                unregister()
                PinRequestStatus.FAILED
            }
        } catch (_: SecurityException) {
            unregister()
            PinRequestStatus.FAILED
        } catch (_: IllegalArgumentException) {
            unregister()
            PinRequestStatus.FAILED
        } catch (_: RuntimeException) {
            unregister()
            PinRequestStatus.FAILED
        }
    }
}

/** Receives the launcher's pin result after the request call has returned. */
class ShortcutPinReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context?, intent: Intent?) {
        if (intent?.action != ShortcutContract.ACTION_PIN_RESULT) return
        val id = intent.getStringExtra(ShortcutContract.EXTRA_SHORTCUT_ID) ?: return
        ShortcutPinBus.callbacks.deliver(id, resultCode == Activity.RESULT_OK)
    }
}

@Composable
internal fun CreateShortcutDialog(
    module: ModuleInfo,
    actorUid: Int?,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val coordinator = remember(context) { ShortcutPinCoordinator(AndroidShortcutPublisher(context.applicationContext)) }
    val availableKinds = buildList {
        if (module.hasWebroot) add(ShortcutKind.WEBUI)
        if (module.hasAction) add(ShortcutKind.ACTION)
    }
    var name by remember(module.id) { mutableStateOf(module.id.take(ShortcutContract.MAX_NAME_LENGTH)) }
    var kind by remember(module.id) { mutableStateOf(availableKinds.firstOrNull()) }
    var includeIcon by remember(module.id) { mutableStateOf(false) }
    var pinning by remember(module.id) { mutableStateOf(false) }
    var status by remember(module.id) { mutableStateOf<String?>(null) }
    var unregister by remember(module.id) { mutableStateOf<(() -> Unit)?>(null) }
    DisposableEffect(module.id) {
        onDispose {
            unregister?.invoke()
            unregister = null
        }
    }
    AlertDialog(
        onDismissRequest = { if (!pinning) onDismiss() },
        title = { Text("Add launcher shortcut") },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text("Module ${module.id}", style = MaterialTheme.typography.bodyMedium)
                if (availableKinds.isEmpty()) {
                    Text("This module has no WebUI or action to pin.")
                } else {
                    Text("Shortcut type", style = MaterialTheme.typography.labelLarge)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        availableKinds.forEach { option ->
                            FilterChip(
                                selected = kind == option,
                                onClick = { kind = option },
                                label = { Text(option.label) },
                            )
                        }
                    }
                }
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.take(ShortcutContract.MAX_NAME_LENGTH + 1) },
                    singleLine = true,
                    label = { Text("Shortcut name") },
                    modifier = Modifier,
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Use PhantomSU icon", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            "Optional. Without it, the launcher uses the app icon.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = includeIcon,
                        onCheckedChange = { includeIcon = it },
                        enabled = !pinning,
                    )
                }
                Text(
                    "The shortcut opens Manager at review. It never runs an action on launch. " +
                        "The Manager lock, identity and module availability are checked again on every open.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                status?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                Spacer(Modifier.height(2.dp))
            }
        },
        confirmButton = {
            Button(
                enabled = !pinning && kind != null,
                onClick = {
                    val selectedKind = kind ?: return@Button
                    val nameError = ShortcutContract.validateName(name)
                    if (nameError != null) {
                        status = nameError
                        return@Button
                    }
                    unregister?.invoke()
                    val request = ShortcutRequest(selectedKind, module.id, actorUid)
                    val id = ShortcutContract.shortcutId(request)
                    val callback: (Boolean) -> Unit = { pinned ->
                        status = if (pinned) "Shortcut pinned." else "Shortcut pinning was cancelled. No shortcut was added."
                        pinning = false
                        unregister?.invoke()
                        unregister = null
                    }
                    unregister = ShortcutPinBus.callbacks.register(id, callback)
                    val result = coordinator.pin(ShortcutPinSpec(request, name, includeIcon), callback)
                    when (result) {
                        PinRequestStatus.REQUESTED -> {
                            pinning = true
                            status = "Confirm the shortcut with your launcher."
                        }
                        PinRequestStatus.UNSUPPORTED -> {
                            unregister?.invoke()
                            unregister = null
                            pinning = false
                            status = "This launcher does not support pinned shortcuts."
                        }
                        PinRequestStatus.FAILED -> {
                            unregister?.invoke()
                            unregister = null
                            pinning = false
                            if (status == null) status = "Could not request a pinned shortcut."
                        }
                    }
                },
            ) {
                Text(if (pinning) "Requesting…" else "Pin shortcut")
            }
        },
        dismissButton = {
            TextButton(enabled = !pinning, onClick = onDismiss) { Text("Close") }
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
                when (request.kind) {
                    ShortcutKind.WEBUI -> "WebUI shortcut review"
                    ShortcutKind.ACTION -> "Action review shortcut"
                },
            )
        },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("Module ${request.moduleId}", style = MaterialTheme.typography.bodyMedium)
                Text(request.kind.label, style = MaterialTheme.typography.labelLarge)
                when (availability) {
                    is ShortcutAvailability.Unavailable -> Text(
                        availability.reason + " The shortcut did not run anything.",
                        color = MaterialTheme.colorScheme.error,
                    )
                    is ShortcutAvailability.Ready -> {
                        Text("Manager lock, identity and module availability were checked again now.")
                        Text(
                            if (request.kind == ShortcutKind.WEBUI) {
                                "Confirm to open this module's WebUI. Nothing runs on launch."
                            } else {
                                "No action has run. Confirm to run action.sh for this module now."
                            },
                        )
                    }
                }
                if (confirmation is ShortcutConfirmResult.Refuse && availability is ShortcutAvailability.Ready) {
                    Text(confirmation.reason, color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            when (availability) {
                is ShortcutAvailability.Ready -> Button(
                    enabled = !state.busy,
                    onClick = { controller.confirmShortcut() },
                ) {
                    Text(if (request.kind == ShortcutKind.WEBUI) "Open WebUI" else "Run action")
                }
                is ShortcutAvailability.Unavailable -> Button(
                    onClick = { controller.dismissShortcut() },
                ) { Text("Close") }
            }
        },
        dismissButton = {
            if (availability is ShortcutAvailability.Ready) {
                TextButton(enabled = !state.busy, onClick = { controller.dismissShortcut() }) { Text("Cancel") }
            }
        },
    )
}
