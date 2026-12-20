package com.ghostlock.app.ui

import android.app.KeyguardManager
import android.content.Context
import android.content.ContextWrapper
import android.hardware.biometrics.BiometricPrompt
import android.os.SystemClock
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver

/**
 * Gates Manager access behind the device credential/biometric prompt. Process
 * recreation starts locked because the unlocked flag is intentionally not
 * saveable. Background relock follows the selected timeout.
 */
@Composable
internal fun ManagerLockGate(
    enabled: Boolean,
    relockSeconds: Int,
    content: @Composable () -> Unit,
) {
    if (!enabled) {
        content()
        return
    }
    val context = LocalContext.current
    val activity = context.findLockActivity() ?: context
    val keyguard = context.getSystemService(KeyguardManager::class.java)
    val credentialAvailable = keyguard?.isDeviceSecure == true
    var locked by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var promptActive by remember { mutableStateOf(false) }
    var backgroundAt by remember { mutableLongStateOf(0L) }
    val lifecycleOwner = LocalLifecycleOwner.current

    DisposableEffect(lifecycleOwner, relockSeconds) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> {
                    backgroundAt = SystemClock.elapsedRealtime()
                    if (relockSeconds == 0) locked = true
                }
                Lifecycle.Event.ON_START -> {
                    if (backgroundAt > 0L && SystemClock.elapsedRealtime() - backgroundAt >= relockSeconds * 1000L) {
                        locked = true
                    }
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    if (!locked) {
        content()
        return
    }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            Modifier.fillMaxSize().padding(24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text("PhantomSU is locked", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
            Text(
                if (credentialAvailable) "Unlock with your device credential or biometric."
                else "No device credential is configured. Set a screen lock in Android settings, then unlock.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp, bottom = 16.dp),
            )
            error?.let {
                Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(bottom = 12.dp))
            }
            Button(
                enabled = !promptActive,
                onClick = {
                    if (!credentialAvailable) {
                        error = "Device credential unavailable."
                        return@Button
                    }
                    promptActive = true
                    error = null
                    try {
                        @Suppress("DEPRECATION")
                        val prompt = BiometricPrompt.Builder(activity)
                            .setTitle("Unlock PhantomSU")
                            .setDeviceCredentialAllowed(true)
                            .build()
                        prompt.authenticate(
                            android.os.CancellationSignal(),
                            context.mainExecutor,
                            object : BiometricPrompt.AuthenticationCallback() {
                                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult?) {
                                    locked = false
                                    promptActive = false
                                    error = null
                                }
                                override fun onAuthenticationError(errorCode: Int, errString: CharSequence?) {
                                    promptActive = false
                                    error = errString?.toString() ?: "Authentication was cancelled."
                                }
                                override fun onAuthenticationFailed() {
                                    error = "Not recognised. Try again."
                                }
                            },
                        )
                    } catch (failure: RuntimeException) {
                        promptActive = false
                        error = failure.message ?: "Authentication unavailable."
                    }
                },
            ) { Text(if (promptActive) "Waiting for authentication…" else "Unlock") }
        }
    }
}

private tailrec fun Context.findLockActivity(): android.app.Activity? = when (this) {
    is android.app.Activity -> this
    is ContextWrapper -> baseContext.findLockActivity()
    else -> null
}
