package com.ghostlock.app.ui

import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.content.ContextWrapper
import android.hardware.biometrics.BiometricPrompt
import android.os.CancellationSignal
import android.os.SystemClock
import android.view.WindowManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.ghostlock.app.R

private sealed interface LockError {
    data object CredentialUnavailable : LockError
    data object RequiresActiveScreen : LockError
    data object Cancelled : LockError
    data object NotRecognised : LockError
    data class AuthMessage(val message: String?) : LockError
    data class ExceptionMessage(val message: String?) : LockError
}

@Composable
private fun lockErrorText(error: LockError): String = when (error) {
    LockError.CredentialUnavailable -> stringResource(R.string.mgr_lock_credential_unavailable)
    LockError.RequiresActiveScreen -> stringResource(R.string.mgr_lock_requires_screen)
    LockError.Cancelled -> stringResource(R.string.mgr_lock_auth_cancelled)
    LockError.NotRecognised -> stringResource(R.string.mgr_lock_not_recognised)
    is LockError.AuthMessage -> error.message?.takeIf { it.isNotBlank() }
        ?: stringResource(R.string.mgr_lock_auth_cancelled)
    is LockError.ExceptionMessage -> error.message?.takeIf { it.isNotBlank() }
        ?: stringResource(R.string.mgr_lock_auth_unavailable)
}

/** Main-thread prompt ownership. Invalidate before cancellation can dispatch a callback. */
internal class LockPromptState {
    private var current by mutableStateOf<CancellationSignal?>(null)
    val active: Boolean get() = current != null

    fun begin(): CancellationSignal? {
        if (active) return null
        return CancellationSignal().also { current = it }
    }

    fun owns(signal: CancellationSignal): Boolean = current === signal && !signal.isCanceled

    fun finish(signal: CancellationSignal): Boolean {
        if (!owns(signal)) return false
        current = null
        return true
    }

    fun cancel() {
        val old = current
        current = null
        old?.cancel()
    }
}

internal fun relockElapsed(relockSeconds: Int, elapsedMillis: Long): Boolean =
    relockSeconds <= 0 || elapsedMillis < 0L || elapsedMillis >= relockSeconds * 1000L

private fun KeyguardManager?.hasCredential(): Boolean = try {
    this?.isDeviceSecure == true
} catch (_: RuntimeException) {
    false
}

/** Settings can stay composed while the user changes the screen lock in Android. */
@Composable
internal fun rememberDeviceCredentialAvailable(): Boolean {
    val keyguard = LocalContext.current.getSystemService(KeyguardManager::class.java)
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var available by remember(keyguard) { mutableStateOf(keyguard.hasCredential()) }
    DisposableEffect(lifecycle, keyguard) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) available = keyguard.hasCredential()
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    return available
}

/**
 * Gates Manager access behind the device credential/biometric prompt. Process
 * recreation starts locked because the unlocked flag is intentionally not
 * saveable. Background relock follows the selected timeout.
 */
@Composable
internal fun ManagerLockGate(
    enabled: Boolean,
    relockSeconds: Int,
    clock: () -> Long = SystemClock::elapsedRealtime,
    content: @Composable () -> Unit,
) {
    if (!enabled) {
        content()
        return
    }
    val context = LocalContext.current
    val activity: Activity? = context.findLockActivity()
    val keyguard = context.getSystemService(KeyguardManager::class.java)
    var credentialAvailable by remember(keyguard) { mutableStateOf(keyguard.hasCredential()) }
    var locked by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<LockError?>(null) }
    val promptState = remember(activity) { LockPromptState() }
    var backgroundAt by remember { mutableStateOf<Long?>(null) }
    val currentClock = rememberUpdatedState(clock)
    val lifecycleOwner = LocalLifecycleOwner.current
    val promptTitle = stringResource(R.string.mgr_lock_prompt_title)

    fun refreshCredential(): Boolean {
        val available = keyguard.hasCredential()
        if (credentialAvailable != available) error = null
        credentialAvailable = available
        if (!available) {
            locked = true
            promptState.cancel()
        }
        return available
    }

    // Keep the locked screen out of Recents thumbnails and screenshots while the
    // Manager lock is enabled. Existing window flags are preserved on exit.
    DisposableEffect(activity) {
        val window = activity?.window
        if (window == null) {
            onDispose {}
        } else {
            val hadSecure = (window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE) != 0
            if (!hadSecure) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            onDispose {
                if (!hadSecure) window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
            }
        }
    }
    DisposableEffect(lifecycleOwner, relockSeconds, promptState, keyguard) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> {
                    if (backgroundAt == null) backgroundAt = currentClock.value()
                    promptState.cancel()
                    if (relockSeconds <= 0) locked = true
                }
                Lifecycle.Event.ON_START -> {
                    refreshCredential()
                    val stoppedAt = backgroundAt
                    if (stoppedAt != null &&
                        relockElapsed(relockSeconds, currentClock.value() - stoppedAt)
                    ) {
                        locked = true
                    }
                    backgroundAt = null
                }
                Lifecycle.Event.ON_RESUME -> refreshCredential()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            promptState.cancel()
        }
    }

    if (!locked) {
        content()
        return
    }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                stringResource(R.string.mgr_lock_title),
                modifier = Modifier.semantics { heading() },
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
            )
            Text(
                stringResource(
                    if (credentialAvailable) R.string.mgr_lock_unlock_biometric
                    else R.string.mgr_lock_no_credential,
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = 8.dp, bottom = 16.dp),
            )
            error?.let {
                val message = lockErrorText(it)
                Text(
                    message,
                    color = MaterialTheme.colorScheme.error,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(bottom = 12.dp).semantics {
                        this.error(message)
                        liveRegion = LiveRegionMode.Polite
                    },
                )
            }
            Button(
                enabled = !promptState.active,
                onClick = {
                    if (!refreshCredential()) {
                        error = LockError.CredentialUnavailable
                        return@Button
                    }
                    val host = activity ?: run {
                        error = LockError.RequiresActiveScreen
                        return@Button
                    }
                    val signal = promptState.begin() ?: return@Button
                    error = null
                    try {
                        @Suppress("DEPRECATION")
                        val prompt = BiometricPrompt.Builder(host)
                            .setTitle(promptTitle)
                            .setDeviceCredentialAllowed(true)
                            .build()
                        prompt.authenticate(
                            signal,
                            context.mainExecutor,
                            object : BiometricPrompt.AuthenticationCallback() {
                                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult?) {
                                    if (!promptState.finish(signal) || !refreshCredential()) return
                                    locked = false
                                    error = null
                                }
                                override fun onAuthenticationError(errorCode: Int, errString: CharSequence?) {
                                    if (!promptState.finish(signal)) return
                                    error = LockError.AuthMessage(errString?.toString())
                                }
                                override fun onAuthenticationFailed() {
                                    if (promptState.owns(signal)) error = LockError.NotRecognised
                                }
                            },
                        )
                    } catch (failure: RuntimeException) {
                        if (promptState.finish(signal)) error = LockError.ExceptionMessage(failure.message)
                    }
                },
            ) {
                Text(
                    stringResource(
                        if (promptState.active) R.string.mgr_lock_waiting else R.string.mgr_lock_unlock,
                    ),
                )
            }
        }
    }
}

private tailrec fun Context.findLockActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findLockActivity()
    else -> null
}
