package com.ghostlock.app.ui

import android.annotation.SuppressLint
import android.app.Activity
import android.app.KeyguardManager
import android.app.LocaleManager
import android.content.ContextWrapper
import android.os.Build
import android.os.LocaleList
import android.view.WindowInsetsController
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.AdminPanelSettings
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.PowerSettingsNew
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Storefront
import androidx.compose.material.icons.rounded.CheckCircleOutline
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ghostlock.app.R
import com.ghostlock.app.data.AppearancePreferences
import com.ghostlock.app.data.ManagerLockPreferences
import com.ghostlock.app.domain.model.ShizukuStatus
import com.srm.manager.ManagerController
import com.srm.manager.data.ManagerSettingsStore
import com.srm.manager.data.supportsCatalog
import com.srm.manager.ui.BackupSettingsScreen
import com.srm.manager.ui.RepositoryScreen
import com.srm.manager.ui.TemplateSettingsScreen

// Feature routes, not embedded applications. The host owns navigation and insets.
internal enum class PhantomPage {
    Home, Apps, Modules, Settings,
    Repositories, Audit, Diagnostics,
    About, Profile, RunLogs, Backup,
    Templates,
}

@Composable
internal fun phantomPageTitle(page: PhantomPage): String = stringResource(
    when (page) {
        PhantomPage.Home -> R.string.mgr_host_page_home
        PhantomPage.Apps -> R.string.mgr_host_page_superuser
        PhantomPage.Modules -> R.string.mgr_host_page_modules
        PhantomPage.Settings -> R.string.mgr_host_page_settings
        PhantomPage.Repositories -> R.string.mgr_host_page_repositories
        PhantomPage.Audit -> R.string.mgr_host_page_audit
        PhantomPage.Diagnostics -> R.string.mgr_host_page_diagnostics
        PhantomPage.About -> R.string.mgr_host_page_about
        PhantomPage.Profile -> R.string.mgr_host_page_profile
        PhantomPage.RunLogs -> R.string.mgr_host_page_run_logs
        PhantomPage.Backup -> R.string.mgr_host_page_backup
        PhantomPage.Templates -> R.string.mgr_host_page_templates
    },
)

internal val LocalNavigate = compositionLocalOf<(PhantomPage) -> Unit> { {} }
internal val LocalPhantomPage = compositionLocalOf<PhantomPage?> { null }

private val primaryPages = listOf(
    Triple(PhantomPage.Home, R.string.mgr_host_nav_home, Icons.Outlined.Home),
    Triple(PhantomPage.Apps, R.string.mgr_host_page_superuser, Icons.Outlined.AdminPanelSettings),
    Triple(PhantomPage.Modules, R.string.mgr_host_page_modules, Icons.Outlined.Layers),
    Triple(PhantomPage.Settings, R.string.mgr_host_page_settings, Icons.Outlined.Settings),
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PhantomSuApp(
    state: GhostlockUiState,
    actions: GhostlockActions,
    managerController: ManagerController,
    manager: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val appearance = remember(context) { AppearancePreferences(context) }
    val lockPreferences = remember(context) { ManagerLockPreferences(context) }
    val onboardingPrefs = remember(context) {
        context.applicationContext.getSharedPreferences(ONBOARDING_PREFS, android.content.Context.MODE_PRIVATE)
    }
    var showOnboarding by rememberSaveable {
        mutableStateOf(
            shouldShowOnboarding(
                onboardingPrefs.getBoolean(ONBOARDING_SEEN_KEY, false),
                onboardingPrefs.getInt(ONBOARDING_VERSION_KEY, 0),
            ),
        )
    }
    val managerState by managerController.state.collectAsState()
    val appearanceRevision by AppearancePreferences.revision.collectAsState()
    val managerSessionActive = managerState.snapshot.sessionLive && !managerState.snapshot.serviceDown
    var dynamicColors by remember(appearance, appearanceRevision) { mutableStateOf(appearance.dynamicColors) }
    var blackBackground by remember(appearance, appearanceRevision) { mutableStateOf(appearance.blackBackground) }
    var themeMode by remember(appearance, appearanceRevision) { mutableStateOf(appearance.themeMode) }
    var bannersEnabled by remember(appearance, appearanceRevision) { mutableStateOf(appearance.bannersEnabled) }
    var language by remember(appearance, appearanceRevision) { mutableStateOf(appearance.language) }
    var navigationStyle by remember(appearance, appearanceRevision) { mutableStateOf(appearance.navigationStyle) }
    val settingsStore = remember(context) { ManagerSettingsStore(context) }
    var auditRetentionDays by remember(settingsStore) { mutableStateOf(settingsStore.settings.auditRetentionDays) }
    var webUiDebug by remember(appearance, appearanceRevision) { mutableStateOf(appearance.webUiDebugLogging) }
    var lockEnabled by remember(lockPreferences) { mutableStateOf(lockPreferences.enabled) }
    var relockSeconds by remember(lockPreferences) { mutableStateOf(lockPreferences.relockSeconds) }
    LaunchedEffect(appearanceRevision) {
        if (appearanceRevision > 0) {
            dynamicColors = appearance.dynamicColors
            blackBackground = appearance.blackBackground
            themeMode = appearance.themeMode
            bannersEnabled = appearance.bannersEnabled
            language = appearance.language
            navigationStyle = appearance.navigationStyle
            webUiDebug = appearance.webUiDebugLogging
            applyLanguagePreference(context, appearance.language)
        }
    }
    val credentialAvailable = remember(context) {
        context.getSystemService(KeyguardManager::class.java)?.isDeviceSecure == true
    }
    PhantomSuTheme(dynamicColors, blackBackground, themeMode) {
        ManagerLockGate(enabled = lockEnabled, relockSeconds = relockSeconds) {
        val savedPages = rememberSaveableStateHolder()
        val hasCatalog = supportsCatalog(Build.MODEL, state.kernelRelease)
        var page by rememberSaveable { mutableStateOf(PhantomPage.Home) }
        var origin by rememberSaveable { mutableStateOf(PhantomPage.Home) }
        val detail = primaryPages.none { it.first == page }
        val navigate: (PhantomPage) -> Unit = { target ->
            if (!detail) origin = page
            page = target
        }
        val profileScreen = navigationPath(state).last()
        val navigateBack: () -> Unit = {
            if (page == PhantomPage.Profile && profileScreen != GhostlockScreen.Main &&
                profileScreen != GhostlockScreen.Advanced) {
                closeScreen(profileScreen, actions)
            } else {
                if (page == PhantomPage.Profile) actions.onCloseAdvanced()
                page = if (detail) origin else PhantomPage.Home
            }
        }
        BackHandler(enabled = page != PhantomPage.Home && !state.dialogVisible &&
            !state.overwriteDialogVisible && state.userProfileDeleteTarget == null &&
            !state.managerPickerVisible, onBack = navigateBack)
        // A launcher shortcut always lands on Modules for explicit review.
        LaunchedEffect(managerState.shortcutRequest) {
            if (managerState.shortcutRequest != null) navigate(PhantomPage.Modules)
        }

        Box(Modifier.fillMaxSize()) {
            Scaffold(
                containerColor = MaterialTheme.colorScheme.background,
                topBar = {
                    TopAppBar(
                        title = {
                            Text(
                                if (page == PhantomPage.Profile) profileTitle(profileScreen) else phantomPageTitle(page),
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        actions = {
                            if (page == PhantomPage.Home) SoftReboot(state.running)
                            if (hasCatalog && page == PhantomPage.Modules) {
                                IconButton(onClick = { navigate(PhantomPage.Repositories) }) {
                                    Icon(Icons.Outlined.Storefront, stringResource(R.string.mgr_host_page_repositories))
                                }
                            }
                        },
                        navigationIcon = {
                            if (detail) IconButton(onClick = navigateBack) {
                                Icon(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(R.string.mgr_host_back))
                            }
                        },
                        colors = TopAppBarDefaults.topAppBarColors(
                            containerColor = MaterialTheme.colorScheme.background,
                        ),
                    )
                },
            ) { padding ->
                CompositionLocalProvider(LocalPhantomPage provides page, LocalNavigate provides navigate) {
                    // Detail lists own their scroll state; the host owns bars and insets.
                    if (page == PhantomPage.Profile) {
                        Box(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding)) {
                            key(profileScreen) { ProfileDetail(profileScreen, state, actions) }
                        }
                    } else if (page == PhantomPage.Repositories) {
                        val body = Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding).imePadding()
                        savedPages.SaveableStateProvider(PhantomPage.Repositories.name) {
                            if (hasCatalog) {
                                RepositoryScreen(managerController, body)
                            } else {
                                Box(body.padding(16.dp), contentAlignment = Alignment.Center) {
                                    Text(stringResource(R.string.mgr_host_repositories_device_only))
                                }
                            }
                        }
                    } else if (page == PhantomPage.RunLogs) {
                        RunLogsPage(state, actions, Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding))
                    } else savedPages.SaveableStateProvider(page.name) {
                        Column(
                            Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding)
                                .verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            when (page) {
                                PhantomPage.Home -> {
                                    manager()
                                    RootStatus(state, managerSessionActive, actions::onRun) { navigate(PhantomPage.RunLogs) }
                                }
                                PhantomPage.Apps, PhantomPage.Modules, PhantomPage.Audit, PhantomPage.Diagnostics, PhantomPage.About -> manager()
                                PhantomPage.Backup -> BackupSettingsScreen()
                                PhantomPage.Templates -> TemplateSettingsScreen()
                                PhantomPage.Settings -> {
                                    PhantomGroup(stringResource(R.string.mgr_host_settings_appearance)) {
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            listOf(
                                                "system" to R.string.mgr_host_theme_system,
                                                "light" to R.string.mgr_host_theme_light,
                                                "dark" to R.string.mgr_host_theme_dark,
                                            ).forEach { (key, label) ->
                                                FilterChip(
                                                    selected = themeMode == key,
                                                    onClick = { themeMode = key; appearance.themeMode = key },
                                                    label = { Text(stringResource(label)) },
                                                )
                                            }
                                        }
                                        HorizontalDivider()
                                        AppearanceToggle(stringResource(R.string.mgr_host_use_wallpaper_colors), dynamicColors) {
                                            dynamicColors = it
                                            appearance.dynamicColors = it
                                        }
                                        HorizontalDivider()
                                        AppearanceToggle(stringResource(R.string.mgr_host_black_background), blackBackground) {
                                            blackBackground = it
                                            appearance.blackBackground = it
                                        }
                                        HorizontalDivider()
                                        AppearanceToggle(stringResource(R.string.mgr_host_show_banners), bannersEnabled) {
                                            bannersEnabled = it
                                            appearance.bannersEnabled = it
                                        }
                                    }
                                    PhantomGroup(stringResource(R.string.mgr_host_language)) {
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            listOf(
                                                "system" to R.string.mgr_host_theme_system,
                                                "en" to R.string.mgr_host_language_english,
                                                "zh" to R.string.mgr_host_language_chinese,
                                            ).forEach { (key, label) ->
                                                FilterChip(
                                                    selected = language == key,
                                                    onClick = {
                                                        language = key
                                                        appearance.language = key
                                                        applyLanguagePreference(context, key)
                                                    },
                                                    label = { Text(stringResource(label)) },
                                                )
                                            }
                                        }
                                        if (Build.VERSION.SDK_INT < 33) {
                                            Text(stringResource(R.string.mgr_host_language_android13),
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                    }
                                    PhantomGroup(stringResource(R.string.mgr_host_navigation)) {
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            listOf(
                                                "floating" to R.string.mgr_host_nav_floating,
                                                "standard" to R.string.mgr_host_nav_standard,
                                            ).forEach { (key, label) ->
                                                FilterChip(
                                                    selected = navigationStyle == key,
                                                    onClick = { navigationStyle = key; appearance.navigationStyle = key },
                                                    label = { Text(stringResource(label)) },
                                                )
                                            }
                                        }
                                        Text(
                                            stringResource(R.string.mgr_host_navigation_help),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    PhantomGroup(stringResource(R.string.mgr_host_security)) {
                                        AppearanceToggle(
                                            stringResource(R.string.mgr_host_require_unlock),
                                            lockEnabled,
                                            enabled = credentialAvailable || lockEnabled,
                                        ) { checked ->
                                            if (!checked || credentialAvailable) {
                                                lockEnabled = checked
                                                lockPreferences.enabled = checked
                                            }
                                        }
                                        if (!credentialAvailable) {
                                            Text(stringResource(R.string.mgr_host_set_screen_lock),
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                        if (lockEnabled) {
                                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                listOf(
                                                    0 to R.string.mgr_host_immediately,
                                                    60 to R.string.mgr_host_1_minute,
                                                    300 to R.string.mgr_host_5_minutes,
                                                ).forEach { (seconds, label) ->
                                                    FilterChip(
                                                        selected = relockSeconds == seconds,
                                                        onClick = {
                                                            relockSeconds = seconds
                                                            lockPreferences.relockSeconds = seconds
                                                        },
                                                        label = { Text(stringResource(label)) },
                                                    )
                                                }
                                            }
                                            Text(stringResource(R.string.mgr_host_relock_help), style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                    }
                                    PhantomGroup(stringResource(R.string.mgr_host_root_configuration)) {
                                        ProfileLink(stringResource(R.string.mgr_host_shizuku), actions::onStatusClick, shizukuLine(state), enabled = !state.running)
                                        HorizontalDivider()
                                        ProfileLink(stringResource(R.string.mgr_host_advanced_profile_settings), {
                                            actions.onOpenAdvanced()
                                            navigate(PhantomPage.Profile)
                                        }, stringResource(R.string.mgr_host_advanced_profile_summary), enabled = !state.running)
                                    }
                                    if (hasCatalog) PhantomGroup(stringResource(R.string.mgr_host_modules_group)) {
                                        ProfileLink(stringResource(R.string.mgr_host_module_repositories), { navigate(PhantomPage.Repositories) },
                                            stringResource(R.string.mgr_host_module_repositories_summary))
                                        HorizontalDivider()
                                        ProfileLink(stringResource(R.string.mgr_host_permission_templates), { navigate(PhantomPage.Templates) },
                                            stringResource(R.string.mgr_host_permission_templates_summary))
                                    }
                                    PhantomGroup(stringResource(R.string.mgr_host_backup_group)) {
                                        ProfileLink(stringResource(R.string.mgr_host_backup_restore), { navigate(PhantomPage.Backup) },
                                            stringResource(R.string.mgr_host_backup_restore_summary))
                                    }
                                    PhantomGroup(stringResource(R.string.mgr_host_audit_history)) {
                                        Text(
                                            stringResource(R.string.mgr_host_audit_history_help),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            listOf(
                                                7 to R.string.mgr_host_days_7,
                                                30 to R.string.mgr_host_days_30,
                                                90 to R.string.mgr_host_days_90,
                                            ).forEach { (days, label) ->
                                                FilterChip(
                                                    selected = auditRetentionDays == days,
                                                    onClick = {
                                                        auditRetentionDays = days
                                                        settingsStore.settings = settingsStore.settings.copy(auditRetentionDays = days)
                                                    },
                                                    label = { Text(stringResource(label)) },
                                                )
                                            }
                                        }
                                    }
                                    PhantomGroup(stringResource(R.string.mgr_host_developer_options)) {
                                        AppearanceToggle(stringResource(R.string.mgr_host_webui_debug_logging), webUiDebug) {
                                            webUiDebug = it
                                            appearance.webUiDebugLogging = it
                                        }
                                        Text(
                                            stringResource(R.string.mgr_host_webui_debug_summary),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    PhantomGroup(stringResource(R.string.mgr_host_system)) {
                                        ProfileLink(stringResource(R.string.mgr_host_run_logs), { navigate(PhantomPage.RunLogs) }, stringResource(R.string.mgr_host_run_logs_summary))
                                        HorizontalDivider()
                                        ProfileLink(stringResource(R.string.mgr_host_diagnostics_audit), { navigate(PhantomPage.Diagnostics) })
                                        HorizontalDivider()
                                        ProfileLink(stringResource(R.string.mgr_host_about_phantom_su), { navigate(PhantomPage.About) })
                                    }
                                    PhantomGroup(stringResource(R.string.mgr_host_compatibility)) {
                                        Text(stringResource(R.string.mgr_host_compatibility_text),
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                                PhantomPage.Profile, PhantomPage.RunLogs, PhantomPage.Repositories -> Unit
                            }
                            Spacer(Modifier.height(106.dp))
                        }
                    }
                }
            }
        if (!detail) {
            if (navigationStyle == "standard") {
                StandardNavigationBar(
                    page = page,
                    onNavigate = navigate,
                    modifier = Modifier.align(Alignment.BottomCenter),
                )
            } else {
                FloatingNavigationBar(
                    page = page,
                    onNavigate = navigate,
                    modifier = Modifier.align(Alignment.BottomCenter),
                )
            }
        }
        }
                                PhantomProfileDialogs(state, actions)
        }
        if (showOnboarding) {
            AlertDialog(
                onDismissRequest = {},
                title = { Text(stringResource(R.string.mgr_host_onboarding_title)) },
                text = {
                    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(stringResource(R.string.mgr_host_onboarding_supported))
                        Text(stringResource(R.string.mgr_host_onboarding_dependencies))
                        Text(stringResource(R.string.mgr_host_onboarding_sessions))
                        Text(stringResource(R.string.mgr_host_onboarding_security))
                        Text(stringResource(R.string.mgr_host_onboarding_data_loss))
                        Text(stringResource(R.string.mgr_host_onboarding_scope))
                        Text(stringResource(R.string.mgr_host_onboarding_diagnostics))
                        Text(stringResource(R.string.mgr_host_onboarding_confirm))
                    }
                },
                confirmButton = {
                    Button(onClick = {
                        onboardingPrefs.edit()
                            .putBoolean(ONBOARDING_SEEN_KEY, true)
                            .putInt(ONBOARDING_VERSION_KEY, ONBOARDING_VERSION)
                            .commit()
                        showOnboarding = false
                    }) { Text(stringResource(R.string.mgr_host_onboarding_accept)) }
                },
            )
        }
    }
}

@Composable
private fun StandardNavigationBar(
    page: PhantomPage,
    onNavigate: (PhantomPage) -> Unit,
    modifier: Modifier = Modifier,
) {
    val fontScale = LocalDensity.current.fontScale
    val largeFont = fontScale >= 1.5f
    if (!largeFont) {
        NavigationBar(modifier = modifier, containerColor = MaterialTheme.colorScheme.surfaceContainer) {
            primaryPages.forEach { (route, label, icon) ->
                NavigationBarItem(
                    selected = route == page,
                    onClick = { onNavigate(route) },
                    icon = { Icon(icon, contentDescription = null) },
                    label = { Text(stringResource(label), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis) },
                )
            }
        }
        return
    }
    val itemHeight = if (fontScale >= 1.9f) 76.dp else 68.dp
    Surface(modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.surfaceContainer) {
        Row(
            Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 4.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            primaryPages.forEach { (route, label, icon) ->
                val active = route == page
                Surface(
                    selected = active,
                    onClick = { onNavigate(route) },
                    modifier = Modifier.weight(1f).height(itemHeight),
                    shape = RoundedCornerShape(16.dp),
                    color = if (active) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent,
                ) {
                    Column(
                        Modifier.fillMaxWidth().padding(vertical = 8.dp, horizontal = 2.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Icon(
                            icon,
                            contentDescription = null,
                            modifier = Modifier.size(22.dp),
                            tint = if (active) MaterialTheme.colorScheme.onSecondaryContainer
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            stringResource(label),
                            fontSize = 8.sp,
                            lineHeight = 10.sp,
                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                            color = if (active) MaterialTheme.colorScheme.onSecondaryContainer
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun FloatingNavigationBar(
    page: PhantomPage,
    onNavigate: (PhantomPage) -> Unit,
    modifier: Modifier = Modifier,
) {
    // Detached from Scaffold's bottomBar so page content scrolls behind the pill.
    val fontScale = LocalDensity.current.fontScale
    val largeFont = fontScale >= 1.5f
    val itemHeight = when {
        fontScale >= 1.9f -> 76.dp
        largeFont -> 68.dp
        else -> 64.dp
    }
    val pillShape = RoundedCornerShape(26.dp)
    val itemShape = RoundedCornerShape(17.dp)
    val pillPadding = if (largeFont) 5.dp else 7.dp
    val itemSpacing = if (largeFont) 2.dp else 4.dp
    Box(
        modifier.fillMaxWidth().navigationBarsPadding()
            .padding(horizontal = if (largeFont) 4.dp else 8.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.widthIn(max = if (largeFont) 480.dp else 340.dp).fillMaxWidth().clip(pillShape)) {
            // Paint the pill and selected highlight together, then fade them as one
            // layer so every part of the navigation background has 90% opacity.
            Box(
                Modifier
                    .matchParentSize()
                    .graphicsLayer { alpha = 0.9f }
                    .background(MaterialTheme.colorScheme.surfaceContainer),
            ) {
                Row(
                    Modifier.fillMaxSize().padding(pillPadding),
                    horizontalArrangement = Arrangement.spacedBy(itemSpacing),
                ) {
                    primaryPages.forEach { (route, _, _) ->
                        Box(
                            Modifier
                                .weight(1f)
                                .height(itemHeight)
                                .clip(itemShape)
                                .background(
                                    if (route == page) MaterialTheme.colorScheme.secondaryContainer
                                    else Color.Transparent,
                                ),
                        )
                    }
                }
            }
            Row(
                Modifier.fillMaxWidth().padding(pillPadding),
                horizontalArrangement = Arrangement.spacedBy(itemSpacing),
            ) {
                primaryPages.forEach { (route, label, icon) ->
                    val active = route == page
                    Surface(
                        selected = active,
                        onClick = { onNavigate(route) },
                        modifier = Modifier.weight(1f).height(itemHeight),
                        shape = itemShape,
                        color = Color.Transparent,
                    ) {
                        Column(
                            Modifier.fillMaxSize().padding(vertical = 6.dp, horizontal = 2.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                        ) {
                            Icon(
                                icon,
                                contentDescription = null,
                                modifier = Modifier.size(22.dp),
                                tint = if (active) MaterialTheme.colorScheme.onSecondaryContainer
                                else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                stringResource(label),
                                fontSize = if (largeFont) 8.sp else 9.sp,
                                lineHeight = if (largeFont) 10.sp else 11.sp,
                                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                                color = if (active) MaterialTheme.colorScheme.onSecondaryContainer
                                else MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RootStatus(
    state: GhostlockUiState,
    managerSessionActive: Boolean,
    onRun: () -> Unit,
    onLogs: () -> Unit,
) {
    PhantomGroup(stringResource(R.string.mgr_host_root_access)) {
        Text(
            stringResource(
                when (val result = state.rootRunResult) {
                    RootRunResult.Running -> R.string.mgr_host_starting_root_session
                    is RootRunResult.Completed -> if (result.exitCode == 0) R.string.mgr_host_run_completed else R.string.mgr_host_run_failed
                    RootRunResult.Interrupted -> R.string.mgr_host_run_interrupted
                    RootRunResult.Idle -> when {
                        managerSessionActive -> R.string.mgr_host_root_session_active
                        state.kernelSupported -> R.string.mgr_host_no_active_root_session
                        else -> R.string.mgr_host_no_matching_device_profile
                    }
                },
            ),
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.SemiBold,
        )
        when (val result = state.rootRunResult) {
            RootRunResult.Running -> {
                LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(50)),
                    color = MaterialTheme.colorScheme.primary,
                    trackColor = MaterialTheme.colorScheme.primaryContainer,
                )
                Text(stringResource(R.string.mgr_host_operation_in_progress), color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium)
            }
            is RootRunResult.Completed -> {
                val successful = result.exitCode == 0
                Row(
                    modifier = Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    val tone = if (successful) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
                    Icon(if (successful) Icons.Rounded.CheckCircleOutline else Icons.Rounded.ErrorOutline, null, tint = tone)
                    Text(
                        if (successful) stringResource(R.string.mgr_host_success_exit)
                        else stringResource(R.string.mgr_host_failure_exit, result.exitCode),
                        color = tone,
                    )
                }
                TextButton(onClick = onLogs) { Text(stringResource(R.string.mgr_host_view_run_logs)) }
            }
            RootRunResult.Interrupted -> {
                Text(stringResource(R.string.mgr_host_no_result), color = MaterialTheme.colorScheme.error)
                TextButton(onClick = onLogs) { Text(stringResource(R.string.mgr_host_view_run_logs)) }
            }
            RootRunResult.Idle -> Unit
        }
        Text(
            stringResource(
                if (managerSessionActive) R.string.mgr_host_manager_session_warning
                else R.string.mgr_host_root_status_explanation,
            ),
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        PhantomDetail(stringResource(R.string.mgr_host_shizuku), shizukuLine(state))
        Button(
            onClick = onRun,
            enabled = state.kernelSupported && !state.running && !managerSessionActive,
            modifier = Modifier.fillMaxWidth(),
        ) { Text(stringResource(if (state.rootRunResult == RootRunResult.Running) R.string.mgr_host_starting else R.string.mgr_host_start_root_session)) }
        if (!managerSessionActive) {
            Text(stringResource(R.string.mgr_host_do_not_start_another),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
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

@Composable
private fun shizukuLine(state: GhostlockUiState): String = stringResource(
    when {
        !state.shizukuEnabled -> R.string.mgr_host_shizuku_not_enabled
        state.shizukuStatus == ShizukuStatus.READY -> R.string.mgr_host_shizuku_ready
        state.shizukuStatus == ShizukuStatus.PERMISSION_REQUIRED -> R.string.mgr_host_shizuku_permission_required
        state.shizukuStatus == ShizukuStatus.NOT_INSTALLED -> R.string.mgr_host_shizuku_not_installed
        state.shizukuStatus == ShizukuStatus.NOT_RUNNING -> R.string.mgr_host_shizuku_not_running
        else -> R.string.mgr_host_shizuku_checking
    },
)

@Composable
internal fun PhantomSuTheme(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val appearance = remember(context) { AppearancePreferences(context) }
    val revision by AppearancePreferences.revision.collectAsState()
    PhantomSuTheme(
        remember(appearance, revision) { appearance.dynamicColors },
        remember(appearance, revision) { appearance.blackBackground },
        remember(appearance, revision) { appearance.themeMode },
        content,
    )
}

@Composable
private fun AppearanceToggle(
    label: String,
    checked: Boolean,
    enabled: Boolean = true,
    onChange: (Boolean) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onChange),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        Switch(checked = checked, onCheckedChange = null, enabled = enabled)
    }
}

private fun applyLanguagePreference(context: android.content.Context, language: String) {
    if (Build.VERSION.SDK_INT >= 33) {
        val locales = when (language) {
            "en" -> LocaleList.forLanguageTags("en")
            "zh" -> LocaleList.forLanguageTags("zh")
            else -> LocaleList.getEmptyLocaleList()
        }
        runCatching {
            context.applicationContext.getSystemService(LocaleManager::class.java)?.applicationLocales = locales
        }
    }
}

@Composable
private fun PhantomSuTheme(
    dynamicColors: Boolean,
    blackBackground: Boolean,
    themeMode: String = "system",
    content: @Composable () -> Unit,
) {
    val dark = when (themeMode) {
        "light" -> false
        "dark" -> true
        else -> isSystemInDarkTheme()
    }
    val context = LocalContext.current
    val colors = if (dynamicColors) {
        if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
    } else if (dark) darkColorScheme(
        primary = Color(0xFF94B7FF), onPrimary = Color(0xFF00305F),
        primaryContainer = Color(0xFF243D5D), onPrimaryContainer = Color(0xFFD5E5FF),
        secondaryContainer = Color(0xFF404861), onSecondaryContainer = Color(0xFFD7E6FB),
        background = Color(0xFF1E1E21), onBackground = Color(0xFFF1F1F4),
        surface = Color(0xFF404044), onSurface = Color(0xFFF1F1F4),
        surfaceVariant = Color(0xFF292A30), onSurfaceVariant = Color(0xFFBFC0C8),
        surfaceContainer = Color(0xFF272A32), outline = Color(0xFF82848D),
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
    val palette = if (dark && blackBackground) colors.copy(background = Color.Black) else colors
    val view = LocalView.current
    val activity = LocalContext.current.findActivity()
    val lightStatusBar = palette.background.luminance() > 0.5f
    SideEffect {
        if (!view.isInEditMode) {
            activity?.window?.let { window ->
                applyStatusBarAppearance(window, palette.background.toArgb(), lightStatusBar)
            }
        }
    }
    MaterialTheme(colorScheme = palette, content = content)
}

@Suppress("DEPRECATION")
private fun applyStatusBarAppearance(
    window: android.view.Window,
    color: Int,
    lightIcons: Boolean,
) {
    window.statusBarColor = color
    window.navigationBarColor = color
    window.isNavigationBarContrastEnforced = false
    val mask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
        WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
    window.decorView.windowInsetsController?.setSystemBarsAppearance(
        if (lightIcons) mask else 0,
        mask,
    )
}

private tailrec fun android.content.Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}


@Composable
private fun profileTitle(screen: GhostlockScreen): String = when (screen) {
    GhostlockScreen.Main, GhostlockScreen.Advanced -> stringResource(R.string.advanced_settings)
    GhostlockScreen.Parameters -> stringResource(R.string.parameters)
    GhostlockScreen.LoadConfig -> stringResource(R.string.load_config_title)
    GhostlockScreen.Builtin -> stringResource(R.string.load_builtin_profile)
    is GhostlockScreen.UserProfileDetail -> stringResource(R.string.user_profile_detail)
    GhostlockScreen.ProfileOverride -> stringResource(R.string.override_title)
    GhostlockScreen.AdvancedOverride -> stringResource(R.string.debug_profile_override)
    GhostlockScreen.About -> stringResource(R.string.mgr_host_about_phantom_su)
}

@Composable
private fun ProfileDetail(screen: GhostlockScreen, state: GhostlockUiState, actions: GhostlockActions) {
    when (screen) {
        GhostlockScreen.Main, GhostlockScreen.Advanced -> AdvancedScreen(state, actions)
        GhostlockScreen.Parameters -> ParameterScreen(state, actions)
        GhostlockScreen.LoadConfig -> LoadConfigScreen(state, actions)
        GhostlockScreen.Builtin -> BuiltinProfileScreen(state, actions)
        is GhostlockScreen.UserProfileDetail -> UserProfileDetailScreen(state, actions, screen.name)
        GhostlockScreen.ProfileOverride -> ProfileOverrideScreen(state, actions)
        GhostlockScreen.AdvancedOverride -> AdvancedOverrideScreen(state, actions)
        GhostlockScreen.About -> Text(stringResource(R.string.mgr_host_brand))
    }
}

@Composable
private fun RunLogsPage(state: GhostlockUiState, actions: GhostlockActions, modifier: Modifier) {
    val listState = rememberLazyListState()
    var follow by rememberSaveable { mutableStateOf(true) }
    LaunchedEffect(state.logLines.size, follow) {
        if (!follow) return@LaunchedEffect
        if (state.logLines.isNotEmpty()) listState.scrollToItem(state.logLines.lastIndex)
    }
    Column(modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        PhantomGroup(stringResource(R.string.mgr_host_operation_output)) {
            Text(
                stringResource(
                    when {
                        state.running -> R.string.mgr_host_operation_progress
                        state.logLines.isEmpty() -> R.string.mgr_host_no_run_logs
                        else -> R.string.mgr_host_operation_output_session
                    },
                ),
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (state.running) LinearProgressIndicator(modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(50)))
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = actions::onCopyLogs, enabled = state.logLines.isNotEmpty(),
                    modifier = Modifier.weight(1f)) { Text(stringResource(R.string.mgr_host_copy_logs)) }
                FilterChip(selected = follow, onClick = { follow = !follow }, label = { Text(stringResource(R.string.mgr_host_auto_scroll)) })
            }
        }
        Card(Modifier.fillMaxWidth().weight(1f), shape = RoundedCornerShape(24.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
            if (state.logLines.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(stringResource(R.string.mgr_host_logs_placeholder), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            } else SelectionContainer {
                LazyColumn(state = listState, modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    items(state.logLines) { line ->
                        Text(line.text.trimEnd('\r', '\n'), fontFamily = FontFamily.Monospace,
                            style = MaterialTheme.typography.bodySmall, color = when (line.color) {
                                0xFFFF6B6B.toInt() -> MaterialTheme.colorScheme.error
                                0xFF5FD68A.toInt(), 0xFF60A5FA.toInt() -> MaterialTheme.colorScheme.primary
                                else -> MaterialTheme.colorScheme.onSurface
                            })
                    }
                }
            }
        }
    }
}

@Suppress("DEPRECATION")
@SuppressLint("MissingPermission") // REBOOT is checked at runtime above; normal installs stay unavailable.
@Composable
private fun SoftReboot(running: Boolean) {
    val context = LocalContext.current
    var open by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf<String?>(null) }
    var requesting by remember { mutableStateOf(false) }
    IconButton(enabled = !running, onClick = { failure = null; open = true }) {
        Icon(Icons.Outlined.PowerSettingsNew, stringResource(R.string.mgr_host_power_menu))
    }
    if (!open) return
    val power = context.getSystemService(android.os.PowerManager::class.java)
    val supported = power?.isRebootingUserspaceSupported == true
    val permitted = context.checkSelfPermission(android.Manifest.permission.REBOOT) ==
        android.content.pm.PackageManager.PERMISSION_GRANTED
    val unavailable = when {
        running -> stringResource(R.string.mgr_host_power_operation_wait)
        !supported -> stringResource(R.string.mgr_host_power_userspace_unsupported)
        !permitted -> stringResource(R.string.mgr_host_power_reboot_permission)
        else -> null
    }
    val availableText = stringResource(R.string.mgr_host_userspace_reboot_available)
    val returnedText = stringResource(R.string.mgr_host_restart_returned)
    val rejectedText = stringResource(R.string.mgr_host_restart_rejected)
    val close = { if (!requesting) { open = false; failure = null } }
    AlertDialog(onDismissRequest = close, title = { Text(stringResource(R.string.mgr_host_power_menu)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.mgr_host_userspace_reboot), fontWeight = FontWeight.SemiBold)
                Text(unavailable ?: failure ?: availableText)
                Text(
                    stringResource(R.string.mgr_host_soft_restart_unavailable),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        dismissButton = { TextButton(enabled = !requesting, onClick = close) { Text(stringResource(R.string.mgr_host_cancel)) } },
        confirmButton = {
            if (unavailable == null && power != null) Button(enabled = !requesting, onClick = {
                requesting = true
                try {
                    power.reboot("userspace")
                    requesting = false
                    failure = returnedText
                } catch (error: RuntimeException) {
                    requesting = false
                    failure = error.message ?: rejectedText
                }
            }) { Text(stringResource(if (requesting) R.string.mgr_host_restarting else R.string.mgr_host_restart_userspace)) }
        })
}
