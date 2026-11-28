package com.ghostlock.app.ui

import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AdminPanelSettings
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import com.ghostlock.app.domain.model.ShizukuStatus

private enum class PhantomDestination(val label: String, val icon: ImageVector) {
    Overview("Overview", Icons.Outlined.Shield),
    Root("Root", Icons.Outlined.AdminPanelSettings),
    Manager("Manager", Icons.Outlined.Memory),
    Tools("Tools", Icons.Outlined.Build),
}

/**
 * A One UI-influenced Material 3 shell: a large contextual title, restrained
 * rounded groups, and four persistent destinations. The legacy profile editor
 * stays available under Tools while it is migrated in focused batches.
 */
@Composable
fun PhantomSuApp(
    state: GhostlockUiState,
    onRun: () -> Unit,
    manager: @Composable () -> Unit,
    legacyTools: @Composable () -> Unit,
) {
    PhantomSuTheme {
        var destination by rememberSaveable { mutableStateOf(PhantomDestination.Overview) }
        /* Every destination keeps the shell's bottom bar: an early return for
         * Manager or Tools used to drop the only way back out of those screens. */
        Scaffold(
            bottomBar = {
                NavigationBar {
                    PhantomDestination.entries.forEach { item ->
                        NavigationBarItem(
                            selected = destination == item,
                            onClick = { destination = item },
                            icon = { androidx.compose.material3.Icon(item.icon, item.label) },
                            label = { Text(item.label) },
                        )
                    }
                }
            },
        ) { padding ->
            when (destination) {
                PhantomDestination.Manager -> Box(Modifier.fillMaxSize().padding(padding)) { manager() }
                PhantomDestination.Tools -> Box(Modifier.fillMaxSize().padding(padding)) { legacyTools() }
                PhantomDestination.Overview, PhantomDestination.Root -> Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(padding)
                        .statusBarsPadding()
                        .padding(horizontal = 24.dp),
                ) {
                    Text(
                        text = if (destination == PhantomDestination.Overview) "PhantomSU" else "Root access",
                        style = MaterialTheme.typography.headlineLarge,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(top = 24.dp, bottom = 20.dp),
                    )
                    if (destination == PhantomDestination.Overview) Overview(state) else RootAccess(state, onRun)
                }
            }
        }
    }
}

@Composable
private fun Overview(state: GhostlockUiState) {
    val status = when {
        state.running -> "Working"
        state.kernelSupported -> "Profile available"
        else -> "Profile required"
    }
    StatusGroup("Device status", status) {
        Detail("Device", state.deviceName.ifBlank { "Unknown device" })
        Detail("Kernel", state.kernelRelease.ifBlank { "Unavailable" })
        Detail("App session", if (state.running) "Operation in progress" else "Idle")
        Detail("Shizuku", shizukuLine(state))
        Detail("Device chain", "Needs the root gateway")
    }
    Spacer(Modifier.height(16.dp))
    StatusGroup("PhantomSU Manager", "Direct gateway pending") {
        Text(
            "The manager is integrated into this APK. It will remain fail-closed until the GhostLock uid 0 gateway is verified.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun RootAccess(state: GhostlockUiState, onRun: () -> Unit) {
    StatusGroup(
        title = "This app's session",
        status = if (state.running) "Running" else "Not armed",
    ) {
        Detail("Supported profile", if (state.kernelSupported) "Available" else "No matching profile")
        Detail("CPU pair", state.cpuPairLabels.getOrNull(state.cpuPairIndex) ?: "Not selected")
        Spacer(Modifier.height(8.dp))
        TextButton(onClick = onRun, enabled = state.kernelSupported && !state.running) {
            Text("Start GhostLock")
        }
    }
    Spacer(Modifier.height(16.dp))
    StatusGroup("Compatibility", "Explicit integration only") {
        Text(
            "KernelSU and Magisk style system su interception is unavailable on this stock kernel. Apps must use the future PhantomSU API.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun StatusGroup(title: String, status: String, content: @Composable () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHighest),
    ) {
        Column(Modifier.padding(PaddingValues(horizontal = 20.dp, vertical = 18.dp))) {
            Row(verticalAlignment = Alignment.Top, modifier = Modifier.fillMaxWidth()) {
                Text(
                    title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(12.dp))
                Text(
                    status,
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                    textAlign = TextAlign.End,
                    modifier = Modifier.widthIn(max = 150.dp),
                )
            }
            Spacer(Modifier.height(14.dp))
            content()
        }
    }
}

@Composable
private fun Detail(label: String, value: String) {
    Column(Modifier.padding(vertical = 4.dp)) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyLarge)
    }
}

/* Reports what this APK actually observed, not a device-wide claim: the chain an
 * earlier build armed is not readable from the app uid, so silence beats a
 * guessed "rooted" or "not rooted". */
private fun shizukuLine(state: GhostlockUiState): String = when {
    !state.shizukuEnabled -> "Not enabled for Ghostlock"
    state.shizukuStatus == ShizukuStatus.READY -> "Ready"
    state.shizukuStatus == ShizukuStatus.PERMISSION_REQUIRED -> "Permission required"
    state.shizukuStatus == ShizukuStatus.NOT_INSTALLED -> "Not installed"
    state.shizukuStatus == ShizukuStatus.NOT_RUNNING -> "Not running"
    else -> "Checking"
}

@Composable
private fun PhantomSuTheme(content: @Composable () -> Unit) {
    val dark = androidx.compose.foundation.isSystemInDarkTheme()
    val context = LocalContext.current
    val colors: ColorScheme = when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && dark -> dynamicDarkColorScheme(context)
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> dynamicLightColorScheme(context)
        dark -> darkColorScheme()
        else -> lightColorScheme()
    }
    MaterialTheme(colorScheme = colors, content = content)
}
