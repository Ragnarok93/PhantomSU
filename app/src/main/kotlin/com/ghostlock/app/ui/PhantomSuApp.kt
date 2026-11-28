package com.ghostlock.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.AdminPanelSettings
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ghostlock.app.domain.model.ShizukuStatus

// Feature routes, not embedded applications. The host owns navigation and insets.
internal enum class PhantomPage(val title: String) {
    Home("PhantomSU"), Apps("Superuser"), Modules("Modules"), Settings("Settings"),
    Diagnostics("Diagnostics"), About("About"), Profile("Advanced profile")
}

internal val LocalPhantomPage = compositionLocalOf<PhantomPage?> { null }

private val primaryPages = listOf(
    Triple(PhantomPage.Home, "Home", Icons.Outlined.Shield),
    Triple(PhantomPage.Apps, "Superuser", Icons.Outlined.AdminPanelSettings),
    Triple(PhantomPage.Modules, "Modules", Icons.Outlined.Memory),
    Triple(PhantomPage.Settings, "Settings", Icons.Outlined.Settings),
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PhantomSuApp(
    state: GhostlockUiState,
    onRun: () -> Unit,
    manager: @Composable () -> Unit,
    legacyTools: @Composable () -> Unit,
) {
    PhantomSuTheme {
        var page by rememberSaveable { mutableStateOf(PhantomPage.Home) }
        val detail = page == PhantomPage.Diagnostics || page == PhantomPage.About ||
            page == PhantomPage.Profile
        val selected = if (detail) PhantomPage.Settings else page
        BackHandler(enabled = page != PhantomPage.Home) {
            page = if (detail) PhantomPage.Settings else PhantomPage.Home
        }

        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            topBar = {
                TopAppBar(
                    title = { Text(page.title, fontWeight = FontWeight.SemiBold) },
                    navigationIcon = {
                        if (detail) IconButton(onClick = { page = PhantomPage.Settings }) {
                            Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Back to settings")
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.background,
                    ),
                )
            },
            bottomBar = {
                if (!detail) NavigationBar(
                    containerColor = MaterialTheme.colorScheme.surface,
                    tonalElevation = 0.dp,
                ) {
                    primaryPages.forEach { (route, label, icon) ->
                        NavigationBarItem(
                            selected = selected == route,
                            onClick = { page = route },
                            icon = { Icon(icon, contentDescription = null) },
                            label = { Text(label) },
                        )
                    }
                }
            },
        ) { padding ->
            CompositionLocalProvider(LocalPhantomPage provides page) {
                // The unavailable legacy profile source owns its own scrolling.
                // Keep it reachable as an advanced detail until its controls are extracted.
                if (page == PhantomPage.Profile) {
                    Box(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding)) {
                        legacyTools()
                    }
                } else key(page) {
                    Column(
                        Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding)
                            .verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        when (page) {
                            PhantomPage.Home -> {
                                RootStatus(state, onRun)
                                manager()
                                PhantomGroup("Device information") {
                                    PhantomDetail("Device", state.deviceName.ifBlank { "Unknown device" })
                                    HorizontalDivider()
                                    PhantomDetail("Kernel", state.kernelRelease.ifBlank { "Unavailable" })
                                }
                            }
                            PhantomPage.Apps, PhantomPage.Modules, PhantomPage.Diagnostics, PhantomPage.About -> manager()
                            PhantomPage.Settings -> {
                                PhantomGroup("Root configuration") {
                                    PhantomDetail("Shizuku", shizukuLine(state))
                                    HorizontalDivider()
                                    PhantomDetail("CPU pair", state.cpuPairLabels.getOrNull(state.cpuPairIndex) ?: "Not selected")
                                    TextButton(onClick = { page = PhantomPage.Profile }, enabled = !state.running) {
                                        Text("Advanced profile settings")
                                    }
                                }
                                PhantomGroup("System") {
                                    TextButton(onClick = { page = PhantomPage.Diagnostics }) { Text("Diagnostics and audit log") }
                                    HorizontalDivider()
                                    TextButton(onClick = { page = PhantomPage.About }) { Text("About PhantomSU") }
                                }
                                PhantomGroup("Compatibility") {
                                    Text("Root access on this stock kernel requires explicit application integration. System-wide su interception is unavailable.",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                            PhantomPage.Profile -> Unit
                        }
                        Spacer(Modifier.height(8.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun RootStatus(state: GhostlockUiState, onRun: () -> Unit) {
    PhantomGroup("Root access") {
        Text(
            when {
                state.running -> "Operation in progress"
                !state.kernelSupported -> "No matching device profile"
                else -> "Device profile available"
            },
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.SemiBold,
        )
        Text("Device-wide root status requires a verified gateway. A supported profile or ready Shizuku connection alone does not mean root is active.",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        PhantomDetail("Shizuku", shizukuLine(state))
        Button(
            onClick = onRun,
            enabled = state.kernelSupported && !state.running,
            modifier = Modifier.fillMaxWidth(),
        ) { Text("Start root session") }
        Text("Do not start another session if a chain is already active.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
internal fun PhantomGroup(title: String?, content: @Composable () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    ) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (title != null) Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            content()
        }
    }
}

@Composable
private fun PhantomDetail(label: String, value: String) {
    Column(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyLarge)
    }
}

private fun shizukuLine(state: GhostlockUiState): String = when {
    !state.shizukuEnabled -> "Not enabled for Ghostlock"
    state.shizukuStatus == ShizukuStatus.READY -> "Ready"
    state.shizukuStatus == ShizukuStatus.PERMISSION_REQUIRED -> "Permission required"
    state.shizukuStatus == ShizukuStatus.NOT_INSTALLED -> "Not installed"
    state.shizukuStatus == ShizukuStatus.NOT_RUNNING -> "Not running"
    else -> "Checking"
}

@Composable
internal fun PhantomSuTheme(content: @Composable () -> Unit) {
    val colors = if (isSystemInDarkTheme()) darkColorScheme(
        primary = Color(0xFF83B5FF), onPrimary = Color(0xFF00305F),
        primaryContainer = Color(0xFF243D5D), onPrimaryContainer = Color(0xFFD5E5FF),
        secondaryContainer = Color(0xFF273B53), onSecondaryContainer = Color(0xFFD7E6FB),
        background = Color(0xFF101012), onBackground = Color(0xFFF1F1F4),
        surface = Color(0xFF1C1C20), onSurface = Color(0xFFF1F1F4),
        surfaceVariant = Color(0xFF292A30), onSurfaceVariant = Color(0xFFBFC0C8),
        surfaceContainer = Color(0xFF202025), outline = Color(0xFF82848D),
        error = Color(0xFFFFB4AB), errorContainer = Color(0xFF532422),
        onErrorContainer = Color(0xFFFFDAD6),
    ) else lightColorScheme(
        primary = Color(0xFF1263D8), onPrimary = Color.White,
        primaryContainer = Color(0xFFDCEAFF), onPrimaryContainer = Color(0xFF12417C),
        secondaryContainer = Color(0xFFE1ECFC), onSecondaryContainer = Color(0xFF203D62),
        background = Color(0xFFF4F4F7), onBackground = Color(0xFF16171B),
        surface = Color.White, onSurface = Color(0xFF16171B),
        surfaceVariant = Color(0xFFE9E9EF), onSurfaceVariant = Color(0xFF60626C),
        surfaceContainer = Color(0xFFF0F0F4), outline = Color(0xFF777983),
        error = Color(0xFFB3261E), errorContainer = Color(0xFFFFDAD6),
        onErrorContainer = Color(0xFF410002),
    )
    MaterialTheme(colorScheme = colors, content = content)
}
