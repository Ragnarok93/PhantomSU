package com.srm.manager.ui

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.IntentFilter
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.util.Base64
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.webkit.ConsoleMessage
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Wysiwyg
import androidx.compose.material.icons.outlined.AdminPanelSettings
import androidx.compose.material.icons.outlined.Android
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.MonitorHeart
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScaffoldDefaults
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.toBitmap
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.ghostlock.app.BuildConfig
import com.ghostlock.app.ui.LocalNavigate
import com.ghostlock.app.ui.LocalPhantomPage
import com.ghostlock.app.R
import com.ghostlock.app.data.AppearancePreferences
import com.ghostlock.app.ui.PhantomGroup
import com.srm.manager.data.DiagnosticsArchive
import com.srm.manager.data.DownloadProgress
import com.srm.manager.data.ManagerUpdateInstaller
import com.srm.manager.data.UpdateChecker
import com.srm.manager.data.UpdateDownloader
import com.srm.manager.data.UpdateResult
import com.srm.manager.data.auditLine
import com.srm.manager.data.formatByteSize
import com.srm.manager.data.selectUpdateAsset
import com.srm.manager.data.updateAssetLabel
import java.io.File
import com.srm.manager.data.supportsCatalog
import com.ghostlock.app.ui.PhantomPage
import com.ghostlock.app.ui.PhantomSuTheme
import com.srm.manager.ManagerController
import com.srm.manager.RecoveryResult
import com.srm.manager.data.BackupRecoveryOutcome
import com.srm.manager.data.backupRecoveryOutcome
import com.srm.manager.UiMessage
import com.srm.manager.UiState
import com.srm.manager.data.ManagerSnapshot
import com.srm.manager.data.ModuleDetail
import com.srm.manager.data.ModuleInfo
import com.srm.manager.data.ModuleUpdateCheckResult
import com.srm.manager.data.ModuleUpdateClient
import com.srm.manager.data.ModuleUpdateInfo
import com.srm.manager.data.RiskProtectionState
import com.srm.manager.data.SingleUpdateHandoff
import com.srm.manager.data.PackageProvenance
import com.srm.manager.data.PackageProvenanceKind
import com.srm.manager.data.reviewModulePackage
import com.srm.manager.data.ShortcutKind
import com.srm.manager.data.NavigationAction
import com.srm.manager.data.PackageReview
import com.srm.manager.data.prepareLocalPackageReview
import com.srm.manager.data.PhantomWebroot
import com.srm.manager.data.WEBUI_DOWNLOAD_MIME
import com.srm.manager.data.WebUiDownloadPhase
import com.srm.manager.data.WebUiDownloadPolicy
import com.srm.manager.data.WebUiDownloadProgress
import com.srm.manager.data.WebUiDownloadRequest
import com.srm.manager.data.WebUiDownloadSource
import com.srm.manager.data.transferWebUiDownload
import com.srm.manager.data.LocalPackageError
import com.srm.manager.data.LocalPackageException
import com.srm.manager.data.PolicyRule
import com.srm.manager.data.RootProfile
import com.srm.manager.data.RootProfileNamespace
import com.srm.manager.data.ServiceState
import com.srm.manager.data.SessionInfo
import com.srm.manager.data.UpdateState
import com.srm.manager.data.ZygiskPhase
import java.io.ByteArrayInputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext

// When hosted, inherit the one PhantomSU Material 3 theme.
@Composable
fun ManagerTheme(content: @Composable () -> Unit) {
    if (LocalPhantomPage.current != null) content() else PhantomSuTheme(content)
}

private enum class Page(val icon: ImageVector) {
    Superuser(Icons.Outlined.AdminPanelSettings),
    Modules(Icons.Outlined.Layers),
    Diagnostics(Icons.Outlined.MonitorHeart),
    About(Icons.Outlined.Info),
}

@Composable
private fun pageTitle(page: Page): String = stringResource(
    when (page) {
        Page.Superuser -> R.string.mgr_page_superuser
        Page.Modules -> R.string.mgr_page_modules
        Page.Diagnostics -> R.string.mgr_page_diagnostics
        Page.About -> R.string.mgr_page_about
    },
)

@Composable
private fun serviceHeadline(state: ServiceState): String = stringResource(
    when (state) {
        ServiceState.READY -> R.string.mgr_service_ready_headline
        ServiceState.DOWN -> R.string.mgr_service_down_headline
        ServiceState.GATEWAY_UNAVAILABLE -> R.string.mgr_service_gateway_headline
        ServiceState.SHIZUKU_UNAVAILABLE -> R.string.mgr_service_shizuku_headline
        ServiceState.PERMISSION_REQUIRED -> R.string.mgr_service_permission_headline
        ServiceState.VERIFICATION_FAILED -> R.string.mgr_service_verification_headline
        ServiceState.DENIED -> R.string.mgr_service_denied_headline
    },
)

@Composable
private fun serviceDetail(state: ServiceState, raw: String): String = when (state) {
    ServiceState.READY -> raw
    ServiceState.DOWN -> stringResource(R.string.mgr_service_down_detail)
    ServiceState.GATEWAY_UNAVAILABLE -> stringResource(R.string.mgr_service_gateway_detail)
    ServiceState.SHIZUKU_UNAVAILABLE -> stringResource(R.string.mgr_service_shizuku_detail)
    ServiceState.PERMISSION_REQUIRED -> stringResource(R.string.mgr_service_permission_detail)
    ServiceState.VERIFICATION_FAILED -> raw.ifBlank {
        stringResource(R.string.mgr_service_verification_detail)
    }
    ServiceState.DENIED -> stringResource(R.string.mgr_service_denied_detail)
}

@Composable
private fun wantText(want: String): String {
    val value = want.trim()
    if (value.isEmpty() || value == "permanent") return stringResource(R.string.mgr_want_always)
    if (value == "once") return stringResource(R.string.mgr_want_one_use)
    val seconds = Regex("""^(\d+)s$""").find(value)?.groupValues?.get(1)?.toLongOrNull()
        ?: return want
    return when {
        seconds <= 0L -> stringResource(R.string.mgr_want_expired)
        seconds < 90L -> stringResource(R.string.mgr_want_seconds, seconds)
        seconds < 5400L -> stringResource(R.string.mgr_want_minutes, (seconds + 30) / 60)
        seconds < 172800L -> stringResource(R.string.mgr_want_hours, (seconds + 1800) / 3600)
        else -> stringResource(R.string.mgr_want_days, (seconds + 43200) / 86400)
    }
}

@Composable
private fun updateStateMessage(state: UpdateState): String = stringResource(
    when (state) {
        UpdateState.UPDATE_AVAILABLE -> R.string.mgr_update_state_available
        UpdateState.CURRENT -> R.string.mgr_update_state_current
        UpdateState.MISSING_METADATA -> R.string.mgr_update_state_missing
        UpdateState.RATE_LIMITED -> R.string.mgr_update_state_rate_limited
        UpdateState.OFFLINE -> R.string.mgr_update_state_offline
        UpdateState.CANCELLED -> R.string.mgr_update_state_cancelled
        UpdateState.DNS_ERROR -> R.string.mgr_update_state_dns
        UpdateState.TIMEOUT -> R.string.mgr_update_state_timeout
        UpdateState.TLS_ERROR -> R.string.mgr_update_state_tls
        UpdateState.INVALID_ENDPOINT -> R.string.mgr_update_state_invalid
        UpdateState.NOT_FOUND -> R.string.mgr_update_state_not_found
        UpdateState.NO_RELEASE -> R.string.mgr_update_state_no_release
        UpdateState.SERVER_ERROR -> R.string.mgr_update_state_server
    },
)

private fun upgradeErrorText(context: Context, raw: String): String {
    val res = when (raw) {
        "The downloaded file is not a readable Android package." -> R.string.mgr_upgrade_unreadable
        "The downloaded package belongs to another application." -> R.string.mgr_upgrade_other_app
        "The downloaded package is not newer than the installed Manager." -> R.string.mgr_upgrade_not_newer
        "The downloaded package signing certificate does not match the installed Manager. Install it manually only if you trust the source." ->
            R.string.mgr_upgrade_signer_mismatch
        else -> return raw
    }
    return context.getString(res)
}

private fun localPackageErrorRes(error: LocalPackageError): Int = when (error) {
    LocalPackageError.CACHE_NOT_DIRECTORY -> R.string.mgr_local_error_cache_not_dir
    LocalPackageError.REVIEW_STORAGE_UNAVAILABLE -> R.string.mgr_local_error_storage
    LocalPackageError.ARCHIVE_TOO_LARGE -> R.string.mgr_local_error_too_large
    LocalPackageError.ARCHIVE_EMPTY -> R.string.mgr_local_error_empty
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ManagerApp(controller: ManagerController, embedded: Boolean = false) {
    val state by controller.state.collectAsState()
    UpdateLaunchEffect()
    val recoveryContext = LocalContext.current
    LaunchedEffect(recoveryContext) {
        val notice = withContext(Dispatchers.IO) {
            com.srm.manager.data.SettingsBackup.recover(recoveryContext)
        }
        if (notice != null) {
            val result = when (backupRecoveryOutcome(notice)) {
                BackupRecoveryOutcome.RECOVERED -> RecoveryResult.RECOVERED
                BackupRecoveryOutcome.UNREADABLE -> RecoveryResult.CORRUPT_JOURNAL
                BackupRecoveryOutcome.PENDING -> RecoveryResult.PENDING
                BackupRecoveryOutcome.NONE, BackupRecoveryOutcome.FAILED -> RecoveryResult.FAILED
            }
            controller.inform(UiMessage.Recovery(result))
        }
    }
    val hostPage = LocalPhantomPage.current
    if (state.webUiModule != null && hostPage == null) {
        ModuleWebUiScreen(state, controller)
        return
    }
    if (state.actionModule != null && hostPage == null) {
        ModuleActionScreen(state, controller)
        return
    }
    if (hostPage != null) {
        LaunchedEffect(hostPage) { controller.refresh() }
        ManagerFeedback(state, controller)
        when (hostPage) {
            PhantomPage.Home -> ManagerOverview(state, controller)
            PhantomPage.Apps -> SuperuserScreen(state, controller)
            PhantomPage.Modules -> ModulesScreen(state, controller)
            PhantomPage.Audit -> AuditLog(state.snapshot)
            PhantomPage.Diagnostics -> DiagnosticsScreen(state, controller)
            PhantomPage.About -> AboutScreen(state)
            else -> Unit
        }
        return
    }
    var page by rememberSaveable { mutableStateOf(Page.Superuser) }
    val pageScroll = rememberScrollState()

    // Re-query when a page is opened so a service that stopped while another page
    // was on screen cannot leave stale data (or hide the down banner) here.
    LaunchedEffect(page) {
        pageScroll.scrollTo(0)
        controller.refresh()
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = if (embedded) {
            {
                /* Hosted inside the PhantomSU shell, this screen has no bottom bar
                 * of its own, so the four pages get a header switcher instead of
                 * being unreachable. */
                ScrollableTabRow(selectedTabIndex = page.ordinal, edgePadding = 0.dp) {
                    Page.entries.forEach { item ->
                        Tab(
                            selected = page == item,
                            onClick = { page = item },
                            text = { Text(pageTitle(item), fontSize = 13.sp, maxLines = 1) },
                        )
                    }
                }
            }
        } else {
            {
                TopAppBar(
                    title = { Text(stringResource(R.string.mgr_app_name), fontWeight = FontWeight.SemiBold) },
                    actions = {
                        TextButton(onClick = { controller.refresh() }, enabled = !state.busy) {
                            Text(stringResource(R.string.mgr_action_refresh))
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.background,
                    ),
                )
            }
        },
        bottomBar = if (embedded) {
            {}
        } else {
            {
                NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                    Page.entries.forEach { item ->
                        NavigationBarItem(
                            selected = page == item,
                            onClick = {
                                // Re-tapping the open page is also a refresh, so a page that
                                // went stale while srmd stopped cannot hide the down state.
                                if (page == item) controller.refresh() else page = item
                            },
                            icon = { Icon(item.icon, contentDescription = null) },
                            label = { Text(pageTitle(item), fontSize = 11.sp) },
                        )
                    }
                }
            }
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(pageScroll)
                .padding(horizontal = 16.dp, vertical = 8.dp),
        ) {
            ManagerFeedback(state, controller)
            when (page) {
                Page.Superuser -> SuperuserScreen(state, controller)
                Page.Modules -> ModulesScreen(state, controller)
                Page.Diagnostics -> DiagnosticsScreen(state, controller)
                Page.About -> AboutScreen(state)
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun ManagerFeedback(state: UiState, controller: ManagerController) {
    state.message?.let { message ->
        MessageCard(uiMessageText(message), uiMessageIsError(message)) { controller.consumeMessage() }
        Spacer(Modifier.height(12.dp))
    }
    if (state.busy) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.mgr_action_working), Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant)
            TextButton(onClick = { controller.cancelOperation() }) { Text(stringResource(R.string.mgr_action_cancel)) }
        }
        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun currentGrants(snapshot: ManagerSnapshot): List<PolicyRule> {
    val now by produceState(System.currentTimeMillis() / 1000L, snapshot.policy) {
        while (true) {
            value = System.currentTimeMillis() / 1000L
            val next = snapshot.policy.map { it.expiresAt }.filter { it > value }.minOrNull() ?: break
            kotlinx.coroutines.delay((next - value).coerceIn(1L, 60L) * 1000L)
        }
    }
    return remember(snapshot.policy, now) {
        val vetoes = snapshot.vetoes.map { it.uid to it.pkg }.toSet()
        snapshot.authorized.filter {
            (it.uid to it.pkg) !in vetoes && (it.expiresAt == 0L || it.expiresAt > now)
        }.distinctBy { it.uid to it.pkg }
    }
}

@Composable
private fun ManagerOverview(state: UiState, controller: ManagerController) {
    val snapshot = state.snapshot
    val go = LocalNavigate.current
    val colors = MaterialTheme.colorScheme
    val live = snapshot.sessionLive && !snapshot.serviceDown
    Surface(color = if (live) colors.primary else colors.secondaryContainer,
        shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(when {
                snapshot.serviceDown -> serviceHeadline(snapshot.service)
                live -> stringResource(R.string.mgr_overview_active)
                else -> stringResource(R.string.mgr_overview_inactive)
            }, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            val managerSessions = snapshot.sessions.count {
                it.pkg == state.sessionPkg && it.uid == snapshot.actorUid
            }
            val pending = snapshot.requests.size
            val requests = pluralStringResource(R.plurals.pending_requests, pending, pending)
            Text(
                when {
                    snapshot.serviceDown -> serviceDetail(snapshot.service, snapshot.serviceDetail)
                    live && managerSessions > 0 -> stringResource(
                        R.string.mgr_overview_pending_sessions,
                        requests,
                        managerSessions,
                    )
                    else -> requests
                },
            )
        }
    }
    val largeFont = LocalDensity.current.fontScale >= 1.5f
    val grants = currentGrants(snapshot)
    val overviewCards = listOf(PhantomPage.Apps to grants.size,
        PhantomPage.Modules to snapshot.modules.size.takeIf {
            state.sessionId != null && snapshot.moduleError == null
        })
    fun cardCount(count: Int?): String =
        if (snapshot.serviceDown || count == null) "—" else count.toString()
    if (largeFont) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            overviewCards.forEach { (page, count) ->
                Surface(onClick = { go(page) }, modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp), color = colors.secondaryContainer) {
                    Row(Modifier.fillMaxWidth().padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            if (page == PhantomPage.Apps) stringResource(R.string.mgr_overview_superusers)
                            else pageTitle(Page.Modules),
                            modifier = Modifier.weight(1f), maxLines = 2,
                        )
                        Text(cardCount(count), style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    } else {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            overviewCards.forEach { (page, count) ->
                Surface(onClick = { go(page) }, modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(14.dp), color = colors.secondaryContainer) {
                    Column(Modifier.padding(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            if (page == PhantomPage.Apps) stringResource(R.string.mgr_overview_superusers)
                            else pageTitle(Page.Modules),
                        )
                        Text(cardCount(count), style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
    val modelName = if (Build.MODEL.isBlank()) stringResource(R.string.mgr_overview_unknown_device) else Build.MODEL
    SectionCard(stringResource(R.string.mgr_overview_device)) {
        InfoRow(stringResource(R.string.mgr_overview_model), modelName)
        InfoRow(stringResource(R.string.mgr_overview_android), "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
        InfoRow(stringResource(R.string.mgr_overview_kernel), snapshot.kernel.release ?: stringResource(R.string.mgr_overview_unavailable))
        ProviderStatus(snapshot)
        TextButton(onClick = { controller.refresh() }, enabled = !state.busy) {
            Text(stringResource(R.string.mgr_overview_refresh_status))
        }
    }
}

/** Device-wide controls stay in Diagnostics so Home remains compact. */
@Composable
private fun DeviceControls(state: UiState, controller: ManagerController) {
    val snapshot = state.snapshot
    val jb = snapshot.jailbreak
    /* SELinux is device-wide, so the control sits here and is inert until the
     * root service is reachable. The value shown is what the device reports
     * after the attempt (srmd's `selinux` op answers with it), so a refused
     * write leaves the old mode on screen and the message names the failure. */
    SectionCard(stringResource(R.string.mgr_selinux_title)) {
        InfoRow(
            stringResource(R.string.mgr_selinux_mode),
            if (snapshot.serviceDown) stringResource(R.string.mgr_overview_unavailable) else snapshot.selinux,
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(
                onClick = { controller.setSelinux("permissive") },
                enabled = !state.busy && !snapshot.serviceDown,
            ) { Text(stringResource(R.string.mgr_selinux_permissive)) }
            TextButton(
                onClick = { controller.setSelinux("enforcing") },
                enabled = !state.busy && !snapshot.serviceDown,
            ) { Text(stringResource(R.string.mgr_selinux_enforcing)) }
        }
    }
    Spacer(Modifier.height(12.dp))
    /* Reload module services: module state and services only. Android,
     * zygote, system_server and the root session are not restarted. */
    val softState = snapshot.softRestartState()
    var confirmSoftRestart by remember { mutableStateOf(false) }
    SectionCard(stringResource(R.string.mgr_provider_soft_restart)) {
        InfoRow(
            stringResource(R.string.mgr_diag_state),
            softRestartStatusText(snapshot),
            if (softState == SoftRestartState.FAILED) MaterialTheme.colorScheme.error
            else MaterialTheme.colorScheme.onSurface,
        )
        Text(
            stringResource(R.string.mgr_soft_restart_help),
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Button(
            onClick = { confirmSoftRestart = true },
            enabled = !state.busy && !snapshot.serviceDown &&
                softState in setOf(
                    SoftRestartState.READY,
                    SoftRestartState.COMPLETE,
                    SoftRestartState.FAILED,
                ),
            modifier = Modifier.fillMaxWidth(),
        ) { Text(stringResource(R.string.mgr_soft_restart_action)) }
    }
    if (confirmSoftRestart) {
        AlertDialog(
            onDismissRequest = { confirmSoftRestart = false },
            title = { Text(stringResource(R.string.mgr_soft_restart_confirm_title)) },
            text = { Text(stringResource(R.string.mgr_soft_restart_confirm_message)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmSoftRestart = false
                    controller.softRestart()
                }) { Text(stringResource(R.string.mgr_soft_restart_confirm)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmSoftRestart = false }) {
                    Text(stringResource(R.string.mgr_action_cancel))
                }
            },
        )
    }
    Spacer(Modifier.height(12.dp))
    /* Jailbreak mode follows what srmd measured: zygote readability, the
     * overlay mount in zygote's mount namespace, and the adbd uid/context. */
    SectionCard(stringResource(R.string.mgr_jailbreak_title)) {
        InfoRow(stringResource(R.string.mgr_selinux_mode), when {
            snapshot.serviceDown || !jb.available -> stringResource(R.string.mgr_overview_unavailable)
            jb.active -> stringResource(R.string.mgr_jailbreak_active)
            else -> stringResource(R.string.mgr_jailbreak_inactive)
        }, tone = if (!snapshot.serviceDown && jb.available && !jb.active) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
        InfoRow(stringResource(R.string.mgr_jailbreak_policy), when {
            snapshot.serviceDown || !jb.available -> stringResource(R.string.mgr_overview_unavailable)
            jb.policySaved && jb.firmwareMatches -> stringResource(R.string.mgr_jailbreak_policy_matches, jb.buildHash.take(12))
            jb.policySaved -> stringResource(R.string.mgr_jailbreak_policy_other)
            else -> stringResource(R.string.mgr_jailbreak_policy_not_saved)
        })
        InfoRow(stringResource(R.string.mgr_jailbreak_zygote_ns), when {
            snapshot.serviceDown || !jb.available -> stringResource(R.string.mgr_overview_unavailable)
            jb.zygoteAccessible -> stringResource(
                R.string.mgr_jailbreak_zygote_readable,
                jb.zygotePids.ifEmpty { jb.zygotePid },
                jb.zygoteCtx,
            )
            else -> stringResource(R.string.mgr_jailbreak_zygote_denied, jb.zygoteMaps, jb.zygoteNs)
        })
        InfoRow(stringResource(R.string.mgr_jailbreak_overlay), when {
            snapshot.serviceDown || !jb.available -> stringResource(R.string.mgr_overview_unavailable)
            jb.overlay -> pluralStringResource(
                R.plurals.mgr_jailbreak_overlay_mounted,
                jb.overlayModules,
                jb.overlayModules,
            )
            else -> stringResource(R.string.mgr_jailbreak_overlay_not_mounted, jb.overlayModules)
        })
        InfoRow(stringResource(R.string.mgr_jailbreak_adb_root), when {
            snapshot.serviceDown || !jb.available -> stringResource(R.string.mgr_overview_unavailable)
            jb.adbRoot -> stringResource(
                R.string.mgr_jailbreak_adb_on,
                jb.adbdUid.ifEmpty { "0" },
                jb.adbdCtx.ifEmpty { "-" },
            )
            else -> stringResource(
                R.string.mgr_jailbreak_adb_off,
                jb.adbdUid.ifEmpty { "?" },
                jb.adbdCtx.ifEmpty { "-" },
            )
        })
        InfoRow(stringResource(R.string.mgr_jailbreak_data_adb), when {
            snapshot.serviceDown || !jb.available -> stringResource(R.string.mgr_overview_unavailable)
            jb.dataAdb -> stringResource(R.string.mgr_jailbreak_readable)
            else -> stringResource(R.string.mgr_jailbreak_denied)
        })
        Button(
            onClick = {
                controller.jailbreak("activate", null)
            },
            enabled = !state.busy && !snapshot.serviceDown && jb.available,
            modifier = Modifier.fillMaxWidth(),
        ) { Text(stringResource(R.string.mgr_jailbreak_activate)) }
        if (!snapshot.serviceDown && jb.active && !jb.policySaved) {
            TextButton(
                onClick = { controller.jailbreak("save", null) },
                enabled = !state.busy && !snapshot.serviceDown,
            ) { Text(stringResource(R.string.mgr_jailbreak_save_for_reboot)) }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(
                onClick = { controller.jailbreak("overlay", "on") },
                enabled = !state.busy && !snapshot.serviceDown,
            ) { Text(stringResource(R.string.mgr_jailbreak_mount_modules)) }
            TextButton(
                onClick = { controller.jailbreak("overlay", "off") },
                enabled = !state.busy && !snapshot.serviceDown,
            ) { Text(stringResource(R.string.mgr_jailbreak_remove_overlay)) }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(
                onClick = { controller.jailbreak("adb-root", "on") },
                enabled = !state.busy && !snapshot.serviceDown,
            ) { Text(stringResource(R.string.mgr_jailbreak_adb_on_button)) }
            TextButton(
                onClick = { controller.jailbreak("adb-root", "off") },
                enabled = !state.busy && !snapshot.serviceDown,
            ) { Text(stringResource(R.string.mgr_jailbreak_adb_off_button)) }
        }
        Text(
            stringResource(R.string.mgr_jailbreak_help),
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
internal fun ProviderStatus(snapshot: ManagerSnapshot, detailed: Boolean = false) {
    val zygisk = snapshot.zygisk
    val colors = MaterialTheme.colorScheme
    val tone = when {
        snapshot.serviceDown -> colors.onSurfaceVariant
        zygisk.phase == ZygiskPhase.ACTIVE && zygisk.status.available && zygisk.injected -> colors.primary
        zygisk.phase == ZygiskPhase.CONFLICT || zygisk.phase == ZygiskPhase.DEGRADED -> colors.error
        else -> colors.onSurface
    }
        InfoRow(
            if (detailed) stringResource(R.string.mgr_diag_state) else stringResource(R.string.mgr_status_zygisk),
            providerSummaryText(snapshot.providerSummary()),
            tone,
        )
    if (snapshot.serviceDown) return
    if (zygisk.providerId.isNotBlank() && !zygisk.conflict) {
        InfoRow(
            stringResource(R.string.mgr_provider_label),
            listOf(zygisk.providerId, zygisk.providerVersion)
                .filter { it.isNotBlank() }.joinToString(" · "),
        )
    }
    if (detailed && zygisk.providerName.isNotBlank()) {
        val adapter = if (zygisk.adapter.isNotBlank()) {
            stringResource(R.string.mgr_provider_adapter, zygisk.adapter)
        } else {
            ""
        }
        InfoRow(
            stringResource(R.string.mgr_provider_name),
            listOf(zygisk.providerName, adapter).filter { it.isNotBlank() }.joinToString(" · "),
        )
    }
    if (detailed) {
        InfoRow(
            stringResource(R.string.mgr_provider_soft_restart),
            softRestartLabel(snapshot.softRestartState()),
        )
    }
    if (detailed && zygisk.phase in setOf(ZygiskPhase.DISABLED, ZygiskPhase.LEGACY_ONLY)) {
        zygisk.detail.takeIf { it.isNotBlank() }?.let {
            InfoRow(stringResource(R.string.mgr_diag_detail), it)
        }
    }
}

@Composable
private fun MessageCard(message: String, isError: Boolean, onDismiss: () -> Unit) {
    Card(shape = RoundedCornerShape(16.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                message,
                modifier = Modifier.weight(1f).semantics { if (isError) error(message) },
                fontSize = 13.sp,
                color = if (isError) MaterialTheme.colorScheme.error else Color.Unspecified,
            )
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.mgr_action_dismiss)) }
        }
    }
}

@Composable
private fun SectionCard(title: String?, content: @Composable () -> Unit) {
    PhantomGroup(title, content)
}

@Composable
private fun InfoRow(label: String, value: String, tone: Color = MaterialTheme.colorScheme.onSurface) {
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyLarge, color = tone)
    }
}

@Composable
private fun ServiceBanner(snapshot: ManagerSnapshot, onRetry: () -> Unit) {
    val context = LocalContext.current
    val resources = LocalResources.current

    val appearance = remember(context) { AppearancePreferences(context) }
    if (!snapshot.serviceDown || !appearance.bannersEnabled) return
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
    ) {
        Column(Modifier.padding(16.dp)) {
            Text(
                serviceHeadline(snapshot.service),
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.error,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                serviceDetail(snapshot.service, snapshot.serviceDetail),
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(10.dp))
            Button(onClick = onRetry) { Text(stringResource(R.string.mgr_action_retry)) }
        }
    }
    Spacer(Modifier.height(12.dp))
}

private fun untilText(epochSeconds: Long): String =
    SimpleDateFormat("MMM d, HH:mm", Locale.getDefault()).format(Date(epochSeconds * 1000L))

/** `allow until <epoch>` / `allow once` / `allow` in words, so a duration is visible. */
@Composable
private fun policyDurationText(rule: PolicyRule): String = when {
    !rule.allow -> stringResource(R.string.mgr_duration_deny_rule)
    rule.once -> stringResource(R.string.mgr_duration_one_use)
    rule.expiresAt > 0 -> stringResource(R.string.mgr_duration_until, untilText(rule.expiresAt))
    else -> stringResource(R.string.mgr_duration_always)
}

private fun labelFor(context: Context, pkg: String): String = try {
    val pm = context.packageManager
    pm.getApplicationInfo(pkg, 0).loadLabel(pm).toString()
} catch (t: Throwable) {
    pkg
}

// ---------------------------------------------------------------- Superuser

private fun consentReview(
    app: InstalledApp,
    action: ConsentAction,
    state: UiState,
    requestId: Int? = null,
    durationSpec: String? = null,
): PendingConsent = PendingConsent(
    app = app,
    action = action,
    requestId = requestId,
    durationSpec = durationSpec,
    sessionId = state.sessionId ?: -1L,
    actorUid = state.snapshot.actorUid.takeIf { it >= 0 },
)

private fun installedAppFor(context: android.content.Context, uid: Int, pkg: String): InstalledApp {
    val packages = runCatching { context.packageManager.getPackagesForUid(uid)?.toList() }.getOrNull().orEmpty()
    val shared = packages.ifEmpty { listOf(pkg) }
    return InstalledApp(
        packageName = pkg,
        label = labelFor(context, pkg),
        uid = uid,
        enabled = packages.isEmpty() || pkg in packages,
        system = false,
        sharedUidPackages = shared,
    )
}

private fun dispatchConsent(
    submission: ConsentOutcome.Submitted,
    controller: ManagerController,
    done: (com.srm.manager.data.CommandResult?, Throwable?) -> Unit,
) {
    when (submission.action) {
        ConsentAction.GRANT -> controller.grant(submission.uid, submission.packageName, done)
        ConsentAction.DENY -> controller.deny(submission.uid, submission.packageName, done)
        ConsentAction.REVOKE -> controller.revoke(submission.uid, done)
        ConsentAction.UNDENY -> controller.undeny(submission.packageName, done)
        ConsentAction.APPROVE_ONCE -> controller.approve(submission.requestId ?: -1, submission.durationSpec ?: "once", done)
        ConsentAction.APPROVE_TIMED -> controller.approve(submission.requestId ?: -1, submission.durationSpec ?: "600", done)
        ConsentAction.APPROVE_ALWAYS -> controller.approve(submission.requestId ?: -1, submission.durationSpec ?: "", done)
        ConsentAction.REJECT -> controller.reject(submission.requestId ?: -1, done)
    }
}

private fun formatSessionRemaining(seconds: Long): String {
    val total = seconds.coerceAtLeast(0)
    val hours = total / 3600
    val minutes = (total % 3600) / 60
    val secs = total % 60
    return when {
        hours > 0 -> "${hours}h ${minutes}m"
        minutes > 0 -> "${minutes}m ${secs}s"
        else -> "${secs}s"
    }
}

@Composable
private fun sessionExpiryReasonText(reason: String): String = when (reason) {
    "approved" -> stringResource(R.string.mgr_superuser_session_expiry_approved)
    "policy" -> stringResource(R.string.mgr_superuser_session_expiry_policy)
    "unlimited" -> stringResource(R.string.mgr_superuser_session_expiry_unlimited)
    else -> stringResource(R.string.mgr_superuser_session_expiry_idle)
}

@Composable
private fun SuperuserScreen(state: UiState, controller: ManagerController) {
    val snapshot = state.snapshot
    val context = LocalContext.current
    val resources = LocalResources.current

    ServiceBanner(snapshot) { controller.refresh() }
    Text(
        stringResource(R.string.mgr_superuser_user0_notice),
        fontSize = 12.sp,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    val suStatus = appFacingSuStatus(snapshot.serviceDown, snapshot.jailbreak)
    Text(
        appFacingSuText(suStatus),
        fontSize = 12.sp,
        color = if (suStatus.mounted == false) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
    )

    var picking by rememberSaveable { mutableStateOf(false) }
    var detailRule by remember { mutableStateOf<PolicyRule?>(null) }
    var reviewConsent by remember { mutableStateOf<PendingConsent?>(null) }
    var profileEditorKey by remember { mutableStateOf<String?>(null) }
    var extendSession by remember { mutableStateOf<SessionInfo?>(null) }
    var extendMinutes by remember { mutableIntStateOf(15) }
    val navigate = LocalNavigate.current
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = { picking = true }) { Text(stringResource(R.string.mgr_superuser_choose_app)) }
        if (LocalPhantomPage.current != null) {
            TextButton(onClick = { navigate(PhantomPage.Audit) }) {
                Text(stringResource(R.string.mgr_superuser_su_log))
            }
        }
    }
    if (picking) AppPicker(state, controller) { picking = false }

    SectionCard(stringResource(R.string.mgr_profile_section)) {
        if (snapshot.serviceDown) {
            Text(
                stringResource(R.string.mgr_superuser_no_live),
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            val defaultProfile = snapshot.profileFor("default")
            Text(rootProfileSummary(defaultProfile), fontWeight = FontWeight.Medium, fontSize = 14.sp)
            Text(
                stringResource(R.string.mgr_profile_help),
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(6.dp))
            OutlinedButton(
                onClick = { profileEditorKey = "default" },
                enabled = !state.busy,
            ) { Text(stringResource(R.string.mgr_profile_edit_default)) }
        }
    }
    Spacer(Modifier.height(12.dp))

    SectionCard(stringResource(R.string.mgr_superuser_pending)) {
        if (snapshot.serviceDown) {
            Text(stringResource(R.string.mgr_superuser_no_live), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else if (snapshot.requests.isEmpty()) {
            Text(
                stringResource(R.string.mgr_superuser_no_waiting),
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            snapshot.requests.forEach { request ->
                Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                    Text(labelFor(context, request.pkg), fontWeight = FontWeight.Medium, fontSize = 14.sp)
                    Text(
                        stringResource(R.string.mgr_package_uid_line, request.pkg, request.uid),
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        stringResource(
                            R.string.mgr_superuser_request_line,
                            wantText(request.want),
                            request.left,
                            request.id,
                        ),
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(6.dp))
                    Row {
                        Button(onClick = {
                            reviewConsent = consentReview(
                                installedAppFor(context, request.uid, request.pkg),
                                ConsentAction.APPROVE_ONCE, state, request.id, "once",
                            )
                        }, enabled = !state.busy) { Text(stringResource(R.string.mgr_superuser_one_use)) }
                        Spacer(Modifier.width(8.dp))
                        Button(onClick = {
                            reviewConsent = consentReview(
                                installedAppFor(context, request.uid, request.pkg),
                                ConsentAction.APPROVE_TIMED, state, request.id, "600",
                            )
                        }, enabled = !state.busy) { Text(stringResource(R.string.mgr_superuser_10_min)) }
                    }
                    Spacer(Modifier.height(6.dp))
                    Row {
                        OutlinedButton(onClick = {
                            reviewConsent = consentReview(
                                installedAppFor(context, request.uid, request.pkg),
                                ConsentAction.APPROVE_ALWAYS, state, request.id, "",
                            )
                        }, enabled = !state.busy) { Text(stringResource(R.string.mgr_superuser_always)) }
                        Spacer(Modifier.width(8.dp))
                        OutlinedButton(onClick = {
                            reviewConsent = consentReview(
                                installedAppFor(context, request.uid, request.pkg),
                                ConsentAction.REJECT, state, request.id,
                            )
                        }, enabled = !state.busy) { Text(stringResource(R.string.mgr_superuser_deny)) }
                    }
                }
                HorizontalDivider(Modifier.padding(vertical = 6.dp))
            }
        }
    }
    Spacer(Modifier.height(12.dp))

    // Filter only saved rules. Pending requests must always stay visible.
    val active = currentGrants(snapshot)
    val labels by produceState(emptyMap<String, String>(), snapshot.policy, context) {
        value = withContext(Dispatchers.IO) {
            snapshot.policy.map { it.pkg }.distinct().associateWith { labelFor(context, it) }
        }
    }
    var search by rememberSaveable { mutableStateOf("") }
    if (!snapshot.serviceDown && (snapshot.policy.isNotEmpty() || search.isNotEmpty())) {
        OutlinedTextField(
            value = search,
            onValueChange = { search = it },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.mgr_superuser_search_rules)) },
            trailingIcon = if (search.isEmpty()) null else {
                { TextButton(onClick = { search = "" }) { Text(stringResource(R.string.mgr_action_clear)) } }
            },
        )
    }
    val denied = snapshot.vetoes.matchingRules(search, labels)
    val granted = active.matchingRules(search, labels)
    SectionCard(stringResource(R.string.mgr_superuser_denied_apps)) {
        if (snapshot.serviceDown) {
            Text(stringResource(R.string.mgr_superuser_no_live), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else if (denied.isEmpty()) {
            Text(
                stringResource(
                    if (search.isBlank()) R.string.mgr_superuser_no_denied
                    else R.string.mgr_superuser_no_matching_denied,
                ),
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            denied.forEach { rule ->
                Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                    Text(labels[rule.pkg] ?: rule.pkg, fontWeight = FontWeight.Medium, fontSize = 14.sp)
                    Text(
                        stringResource(R.string.mgr_package_uid_line, rule.pkg, rule.uid),
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        stringResource(R.string.mgr_superuser_deny_rule_note),
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.error,
                    )
                    Spacer(Modifier.height(6.dp))
                    Row {
                        if (rule.uid == snapshot.actorUid) {
                            Button(onClick = {
                                reviewConsent = consentReview(installedAppFor(context, rule.uid, rule.pkg), ConsentAction.UNDENY, state)
                            }, enabled = !state.busy) { Text(stringResource(R.string.mgr_superuser_lift_veto)) }
                            Spacer(Modifier.width(8.dp))
                        }
                        OutlinedButton(onClick = {
                            reviewConsent = consentReview(installedAppFor(context, rule.uid, rule.pkg), ConsentAction.REVOKE, state)
                        }, enabled = !state.busy) { Text(stringResource(R.string.mgr_superuser_revoke)) }
                    }
                }
                HorizontalDivider(Modifier.padding(vertical = 6.dp))
            }
        }
    }
    Spacer(Modifier.height(12.dp))

    if (snapshot.serviceDown || granted.isEmpty()) SectionCard(stringResource(R.string.mgr_superuser_authorized_apps)) {
        if (snapshot.serviceDown) {
            Text(
                stringResource(R.string.mgr_superuser_auth_list_unavailable),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            Text(
                stringResource(
                    if (search.isBlank()) R.string.mgr_superuser_no_authorized
                    else R.string.mgr_superuser_no_matching_authorized,
                ),
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    } else {
        Text(
            stringResource(R.string.mgr_superuser_authorized_apps_count, granted.size),
            style = MaterialTheme.typography.titleMedium,
        )
        granted.forEach { rule ->
            key(rule.uid, rule.pkg) {
                AuthorizedApp(
                    rule, labels[rule.pkg] ?: rule.pkg, state, controller,
                    onDetails = { detailRule = it },
                    onReview = { action ->
                        reviewConsent = consentReview(installedAppFor(context, rule.uid, rule.pkg), action, state)
                    },
                    onProfile = { profileEditorKey = it },
                )
            }
        }
    }
    Spacer(Modifier.height(12.dp))

    val activeIds = active.mapTo(mutableSetOf()) { it.uid to it.pkg }
    val inactive = snapshot.authorized.filterNot { (it.uid to it.pkg) in activeIds }
        .matchingRules(search, labels)
    if (!snapshot.serviceDown && inactive.isNotEmpty()) SectionCard(stringResource(R.string.mgr_superuser_expired_grants)) {
        inactive.forEach { rule ->
            val label = labels[rule.pkg] ?: rule.pkg
            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                PackageIcon(rule.pkg)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(label, fontWeight = FontWeight.Medium, fontSize = 14.sp)
                    Text(
                        stringResource(R.string.mgr_package_uid_line, rule.pkg, rule.uid),
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        stringResource(
                            R.string.mgr_superuser_inactive_rule_line,
                            label,
                            rule.uid,
                            policyDurationText(rule),
                        ),
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        stringResource(R.string.mgr_superuser_inactive_status),
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.error,
                    )
                    TextButton(onClick = {
                        reviewConsent = consentReview(installedAppFor(context, rule.uid, rule.pkg), ConsentAction.REVOKE, state)
                    }, enabled = !state.busy) {
                        Text(stringResource(R.string.mgr_superuser_revoke_uid, rule.uid))
                    }
                }
            }
        }
    }
    detailRule?.let { rule ->
        val status = authorizationStatus(rule, snapshot.audit)
        val lastDecision = remember(rule.uid, rule.pkg) {
            DecisionJournal(context).records().lastOrNull { it.uid == rule.uid && it.packageName == rule.pkg }
        }
        val uidPackages = runCatching {
            context.packageManager.getPackagesForUid(rule.uid)?.toList()
        }.getOrNull().orEmpty()
        val sharedNotice = sharedUidScopeNotice(rule.uid, uidPackages, rule.pkg)
        val hidden = rule.pkg in snapshot.zygisk.umountPackages
        AlertDialog(
            onDismissRequest = { detailRule = null },
            title = { Text(labels[rule.pkg] ?: rule.pkg) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(stringResource(R.string.mgr_policy_package_line, rule.pkg))
                    Text(stringResource(R.string.mgr_policy_uid_line, rule.uid))
                    Text(
                        stringResource(
                            R.string.mgr_policy_line,
                            authorizationPolicyLabel(status, policyDurationText(rule)),
                        ),
                    )
                    Text(
                        stringResource(
                            R.string.mgr_policy_expiry_line,
                            when {
                                rule.once -> stringResource(R.string.mgr_policy_expiry_after_once)
                                rule.expiresAt > 0 -> untilText(rule.expiresAt)
                                else -> stringResource(R.string.mgr_policy_no_expiry)
                            },
                        ),
                    )
                    Text(authorizationAccessLabel(status), fontWeight = FontWeight.SemiBold)
                    Text(authorizationAccessDetail(status),
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    lastDecision?.let { record ->
                        val actor = if (record.actorUid != null) {
                            stringResource(R.string.mgr_policy_actor_uid, record.actorUid)
                        } else {
                            stringResource(R.string.mgr_common_unknown)
                        }
                        val session = record.sessionId?.takeIf { it >= 0 }?.let {
                            stringResource(R.string.mgr_policy_session_id, it)
                        } ?: stringResource(R.string.mgr_common_unknown)
                        val detail = if (record.detail.isNotBlank()) " · ${record.detail}" else ""
                        Text(
                            stringResource(
                                R.string.mgr_policy_last_confirmation,
                                record.action.name,
                                record.outcome.name,
                                actor,
                                session,
                                record.operationId,
                                detail,
                            ),
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    sharedNotice?.let {
                        Text(sharedUidScopeText(it), fontSize = 12.sp, color = MaterialTheme.colorScheme.error)
                    }
                    Text(
                        stringResource(
                            if (hidden) R.string.mgr_policy_overlay_hidden
                            else R.string.mgr_policy_overlay_visible,
                        ),
                    )
                    Text(
                        stringResource(R.string.mgr_policy_summary),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.mgr_policy_umount_modules), Modifier.weight(1f))
                        Switch(
                            checked = hidden,
                            enabled = !state.busy && !snapshot.serviceDown,
                            onCheckedChange = { controller.setZygiskUmount(rule.pkg, it) },
                        )
                    }
                }
            },
            confirmButton = {
                Row {
                    OutlinedButton(onClick = {
                        detailRule = null
                        reviewConsent = consentReview(installedAppFor(context, rule.uid, rule.pkg), ConsentAction.DENY, state)
                    }, enabled = !state.busy) { Text(stringResource(R.string.mgr_policy_deny)) }
                    Spacer(Modifier.width(8.dp))
                    OutlinedButton(onClick = {
                        detailRule = null
                        reviewConsent = consentReview(installedAppFor(context, rule.uid, rule.pkg), ConsentAction.REVOKE, state)
                    }, enabled = !state.busy) { Text(stringResource(R.string.mgr_policy_revoke)) }
                }
            },
            dismissButton = {
                TextButton(onClick = { detailRule = null }) { Text(stringResource(R.string.mgr_common_close)) }
            },
        )
    }
    SectionCard(stringResource(R.string.mgr_superuser_refused_apps)) {
        if (snapshot.serviceDown) {
            Text(stringResource(R.string.mgr_superuser_no_live), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else if (snapshot.refused.isEmpty()) {
            Text(stringResource(R.string.mgr_superuser_no_refused), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            snapshot.refused.forEach { request ->
                Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                    Text(labelFor(context, request.pkg), fontWeight = FontWeight.Medium, fontSize = 14.sp)
                    Text(
                        stringResource(R.string.mgr_package_uid_line, request.pkg, request.uid),
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(6.dp))
                    Row {
                        Button(onClick = {
                            reviewConsent = consentReview(installedAppFor(context, request.uid, request.pkg), ConsentAction.GRANT, state)
                        }, enabled = !state.busy) { Text(stringResource(R.string.mgr_superuser_grant)) }
                        Spacer(Modifier.width(8.dp))
                        OutlinedButton(onClick = {
                            reviewConsent = consentReview(installedAppFor(context, request.uid, request.pkg), ConsentAction.DENY, state)
                        }, enabled = !state.busy) { Text(stringResource(R.string.mgr_superuser_deny)) }
                    }
                }
                HorizontalDivider(Modifier.padding(vertical = 6.dp))
            }
        }
    }
    Spacer(Modifier.height(12.dp))

    SectionCard(stringResource(R.string.mgr_superuser_sessions)) {
        InfoRow(stringResource(R.string.mgr_superuser_manager_session), when {
            snapshot.serviceDown -> stringResource(R.string.mgr_overview_unavailable)
            state.sessionId == null -> stringResource(R.string.mgr_superuser_session_not_open)
            else -> stringResource(R.string.mgr_superuser_session_current, state.sessionId!!, state.sessionPkg)
        })
        if (state.sessionId == null) {
            Button(onClick = { controller.openSession() }, enabled = !state.busy && !snapshot.serviceDown) {
                Text(stringResource(R.string.mgr_superuser_open_session))
            }
        }
        Spacer(Modifier.height(6.dp))
        if (snapshot.serviceDown || snapshot.sessions.isEmpty()) {
            val detail = stringResource(
                when {
                    snapshot.serviceDown -> R.string.mgr_superuser_session_list_unavailable
                    snapshot.moduleError != null && state.sessionId == null -> R.string.mgr_superuser_session_list_unreadable
                    else -> R.string.mgr_superuser_no_open_sessions
                },
            )
            Text(detail, style = MaterialTheme.typography.bodyMedium)
        } else {
            snapshot.sessions.forEach { session: SessionInfo ->
                Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            stringResource(R.string.mgr_superuser_session_line, session.id, session.pkg),
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                        )
                        Text(
                            stringResource(R.string.mgr_superuser_session_uid_line, session.uid),
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (session.expiryReason == "unlimited") {
                            Text(
                                stringResource(R.string.mgr_superuser_session_expiry_unlimited),
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        } else {
                            session.remainingSeconds?.let { remaining ->
                                Text(
                                    stringResource(
                                        R.string.mgr_superuser_session_expiry_line,
                                        formatSessionRemaining(remaining),
                                        sessionExpiryReasonText(session.expiryReason),
                                    ),
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                        }
                    }
                    OutlinedButton(
                        onClick = {
                            extendMinutes = 15
                            extendSession = session
                        },
                        enabled = !state.busy,
                    ) {
                        Text(stringResource(R.string.mgr_superuser_extend))
                    }
                    Spacer(Modifier.width(8.dp))
                    OutlinedButton(onClick = { controller.closeSession(session.id) }, enabled = !state.busy) {
                        Text(stringResource(R.string.mgr_common_close))
                    }
                }
            }
        }
    }
    extendSession?.let { target ->
        AlertDialog(
            onDismissRequest = { extendSession = null },
            title = { Text(stringResource(R.string.mgr_superuser_extend_title, target.id)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(stringResource(R.string.mgr_superuser_extend_message, target.pkg))
                    listOf(5, 15, 30, 60).forEach { mins ->
                        Row(
                            Modifier.fillMaxWidth()
                                .toggleable(
                                    value = extendMinutes == mins,
                                    role = Role.RadioButton,
                                    onValueChange = { extendMinutes = mins },
                                )
                                .padding(vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(
                                selected = extendMinutes == mins,
                                onClick = { extendMinutes = mins },
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(stringResource(R.string.mgr_superuser_extend_minutes, mins))
                        }
                    }
                    Text(
                        stringResource(R.string.mgr_superuser_extend_note),
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val seconds = extendMinutes.toLong() * 60L
                        extendSession = null
                        controller.extendSession(target.id, seconds)
                    },
                    enabled = !state.busy,
                ) { Text(stringResource(R.string.mgr_superuser_extend_confirm, extendMinutes)) }
            },
            dismissButton = {
                TextButton(onClick = { extendSession = null }) {
                    Text(stringResource(R.string.mgr_action_cancel))
                }
            },
        )
    }
    profileEditorKey?.let { editorKey ->
        val customProfile = snapshot.profiles.firstOrNull { it.key == editorKey }
        val fallback = snapshot.profileFor("default")
        val initial = customProfile ?: fallback.copy(key = editorKey, custom = false)
        RootProfileDialog(
            profileKey = editorKey,
            initial = initial,
            hasCustom = customProfile != null,
            isDefault = editorKey == "default",
            state = state,
            controller = controller,
            onDismiss = { profileEditorKey = null },
        )
    }
    reviewConsent?.let { pending ->
        DecisionReviewDialog(
            pending = pending,
            state = state,
            onDismiss = { reviewConsent = null },
            onSubmitted = { reviewConsent = null },
            onConfirmed = { submission, done -> dispatchConsent(submission, controller, done) },
        )
    }
}

@Composable
private fun AuthorizedApp(
    rule: PolicyRule,
    label: String,
    state: UiState,
    controller: ManagerController,
    onDetails: (PolicyRule) -> Unit = {},
    onReview: (ConsentAction) -> Unit = {},
    onProfile: (String) -> Unit = {},
) {
    val context = LocalContext.current
    val resources = LocalResources.current

    val status = authorizationStatus(rule, state.snapshot.audit)
    val uidPackages = remember(rule.uid, rule.pkg) {
        runCatching { context.packageManager.getPackagesForUid(rule.uid)?.toList() }.getOrNull().orEmpty()
    }
    val sharedNotice = sharedUidCardNotice(rule.uid, uidPackages)
    SectionCard(null) {
        Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            PackageIcon(rule.pkg)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(label, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text(
                    stringResource(R.string.mgr_package_uid_line, rule.pkg, rule.uid),
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    authorizationPolicyLabel(status, policyDurationText(rule)),
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.primary,
                )
                Text(
                    authorizationAccessLabel(status),
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                sharedNotice?.let {
                    Text(sharedUidCardText(it), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        val profile = state.snapshot.profileFor(rule.pkg)
        Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.mgr_profile_app_line, rootProfileSummary(profile)),
                modifier = Modifier.weight(1f),
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            TextButton(
                onClick = { onProfile(rule.pkg) },
                enabled = !state.busy && !state.snapshot.serviceDown,
            ) { Text(stringResource(R.string.mgr_profile_edit_override)) }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { onDetails(rule) }) { Text(stringResource(R.string.mgr_superuser_details)) }
            Spacer(Modifier.width(8.dp))
            OutlinedButton(onClick = { onReview(ConsentAction.REVOKE) }, enabled = !state.busy) {
                Text(stringResource(R.string.mgr_superuser_revoke))
            }
        }
        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    stringResource(R.string.mgr_policy_umount_modules),
                    fontWeight = FontWeight.Medium,
                    fontSize = 14.sp,
                )
                Text(
                    stringResource(R.string.mgr_superuser_umount_note),
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(
                checked = rule.pkg in state.snapshot.zygisk.umountPackages,
                enabled = !state.busy && !state.snapshot.serviceDown,
                onCheckedChange = { controller.setZygiskUmount(rule.pkg, it) },
            )
        }
    }
}

@Composable
private fun rootProfileNamespaceLabel(namespace: RootProfileNamespace): String = stringResource(
    when (namespace) {
        RootProfileNamespace.INHERITED -> R.string.mgr_profile_ns_inherit
        RootProfileNamespace.GLOBAL -> R.string.mgr_profile_ns_global
        RootProfileNamespace.INDIVIDUAL -> R.string.mgr_profile_ns_individual
    },
)

@Composable
private fun rootProfileSummary(profile: RootProfile): String = stringResource(
    if (profile.custom) R.string.mgr_profile_summary else R.string.mgr_profile_summary_builtin,
    profile.uid,
    profile.gid,
    rootProfileNamespaceLabel(profile.namespace),
)

private fun parseRootProfileInput(
    uidText: String,
    gidText: String,
    groupsText: String,
    capsText: String,
    contextText: String,
    namespace: RootProfileNamespace,
    noNewPrivs: Boolean,
): Pair<RootProfile?, Int?> {
    val uid = uidText.trim().toIntOrNull()
    if (uid == null || uid !in 0..99999) return null to R.string.mgr_profile_invalid_uid
    val gid = gidText.trim().toIntOrNull()
    if (gid == null || gid !in 0..99999) return null to R.string.mgr_profile_invalid_gid
    val groups = if (groupsText.isBlank()) {
        emptyList()
    } else {
        val tokens = groupsText.split(',').map { it.trim() }.filter { it.isNotEmpty() }
        if (tokens.isEmpty() || tokens.size > 32) return null to R.string.mgr_profile_invalid_groups
        val parsed = mutableListOf<Int>()
        for (token in tokens) {
            val id = token.toIntOrNull()
            if (id == null || id !in 0..99999) return null to R.string.mgr_profile_invalid_groups
            parsed += id
        }
        parsed
    }
    val capsRaw = capsText.trim().removePrefix("0x").removePrefix("0X")
    if (capsRaw.isEmpty() || capsRaw.any { it !in "0123456789abcdefABCDEF" }) {
        return null to R.string.mgr_profile_invalid_caps
    }
    val caps = capsRaw.toLongOrNull(16) ?: return null to R.string.mgr_profile_invalid_caps
    if (caps !in 0L..RootProfile.FULL_CAPS) return null to R.string.mgr_profile_invalid_caps
    val context = contextText.trim()
    if (context.isEmpty() || context.any { it.isWhitespace() }) {
        return null to R.string.mgr_profile_invalid_context
    }
    return RootProfile(
        key = "default",
        custom = true,
        uid = uid,
        gid = gid,
        groups = groups,
        caps = caps,
        context = context,
        namespace = namespace,
        noNewPrivs = noNewPrivs,
    ) to null
}

@Composable
private fun RootProfileDialog(
    profileKey: String,
    initial: RootProfile,
    hasCustom: Boolean,
    isDefault: Boolean,
    state: UiState,
    controller: ManagerController,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    var uidText by remember { mutableStateOf(initial.uid.toString()) }
    var gidText by remember { mutableStateOf(initial.gid.toString()) }
    var groupsText by remember { mutableStateOf(initial.groups.joinToString(", ")) }
    var capsText by remember { mutableStateOf(initial.caps.toString(16)) }
    var contextText by remember { mutableStateOf(initial.context) }
    var namespace by remember { mutableStateOf(initial.namespace) }
    var noNewPrivs by remember { mutableStateOf(initial.noNewPrivs) }
    var errorRes by remember { mutableStateOf<Int?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                if (isDefault) stringResource(R.string.mgr_profile_dialog_default_title)
                else stringResource(R.string.mgr_profile_dialog_title, labelFor(context, profileKey)),
            )
        },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    stringResource(R.string.mgr_profile_help),
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = uidText,
                    onValueChange = { uidText = it },
                    singleLine = true,
                    label = { Text(stringResource(R.string.mgr_profile_uid)) },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !state.busy,
                )
                OutlinedTextField(
                    value = gidText,
                    onValueChange = { gidText = it },
                    singleLine = true,
                    label = { Text(stringResource(R.string.mgr_profile_gid)) },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !state.busy,
                )
                OutlinedTextField(
                    value = groupsText,
                    onValueChange = { groupsText = it },
                    singleLine = true,
                    label = { Text(stringResource(R.string.mgr_profile_groups)) },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !state.busy,
                )
                OutlinedTextField(
                    value = capsText,
                    onValueChange = { capsText = it },
                    singleLine = true,
                    label = { Text(stringResource(R.string.mgr_profile_caps)) },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !state.busy,
                )
                OutlinedTextField(
                    value = contextText,
                    onValueChange = { contextText = it },
                    singleLine = true,
                    label = { Text(stringResource(R.string.mgr_profile_context)) },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !state.busy,
                )
                Text(
                    stringResource(R.string.mgr_profile_namespace),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                )
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    RootProfileNamespace.entries.forEach { option ->
                        FilterChip(
                            selected = namespace == option,
                            onClick = { namespace = option },
                            label = { Text(rootProfileNamespaceLabel(option)) },
                            enabled = !state.busy,
                        )
                    }
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.mgr_profile_no_new_privs), Modifier.weight(1f))
                    Switch(
                        checked = noNewPrivs,
                        onCheckedChange = { noNewPrivs = it },
                        enabled = !state.busy,
                    )
                }
                errorRes?.let {
                    Text(
                        stringResource(it),
                        color = MaterialTheme.colorScheme.error,
                        fontSize = 12.sp,
                    )
                }
            }
        },
        confirmButton = {
            Row {
                if (hasCustom) {
                    OutlinedButton(
                        onClick = {
                            controller.resetProfile(profileKey) { result, failure ->
                                if (failure == null && result?.exit == 0) onDismiss()
                            }
                        },
                        enabled = !state.busy,
                    ) { Text(stringResource(R.string.mgr_profile_reset)) }
                    Spacer(Modifier.width(8.dp))
                }
                Button(
                    onClick = {
                        val parsed = parseRootProfileInput(
                            uidText, gidText, groupsText, capsText, contextText,
                            namespace, noNewPrivs,
                        )
                        if (parsed.first == null) {
                            errorRes = parsed.second
                        } else {
                            errorRes = null
                            controller.setProfile(
                                profileKey,
                                parsed.first!!.copy(key = profileKey, custom = true),
                            ) { result, failure ->
                                if (failure == null && result?.exit == 0) onDismiss()
                            }
                        }
                    },
                    enabled = !state.busy,
                ) { Text(stringResource(R.string.mgr_profile_save)) }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.mgr_common_close)) }
        },
    )
}

// ------------------------------------------------------------------ Modules

private data class LocalPendingPackage(val uri: Uri, val review: PackageReview)

private data class ModuleUpdateTarget(
    val module: ModuleInfo,
    val detail: ModuleDetail?,
    val update: ModuleUpdateInfo,
)

private data class UpdatePendingPackage(
    val target: ModuleUpdateTarget,
    val file: File,
    val review: PackageReview,
) {
    var transferred: Boolean = false
}

/** Rechecks both the list snapshot and fresh module metadata before a handoff. */
private fun verifiedUpdateDetail(
    current: ModuleInfo?,
    fresh: ModuleDetail?,
    target: ModuleUpdateTarget,
): ModuleDetail? {
    if (current == null || !current.enabled || current.removePending) return null
    if (current.version != target.module.version) return null
    val expected = target.detail ?: return null
    if (expected.versionCode <= 0) return null
    if (fresh == null || fresh.id != target.module.id) return null
    if (!fresh.enabled || fresh.removePending) return null
    if (fresh.version != target.module.version) return null
    return fresh.takeIf { it.versionCode == expected.versionCode }
}

private fun decodeModuleIcon(raw: String?): ImageBitmap? {
    if (raw.isNullOrBlank() || raw.length > 800_000) return null
    return runCatching {
        val bytes = Base64.decode(raw, Base64.DEFAULT)
        if (bytes.isEmpty() || bytes.size > 512 * 1024) return@runCatching null
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
    }.getOrNull()
}
private data class LocalSelection(val uri: Uri, val ordinal: Int)

@Composable
internal fun ModulesScreen(
    state: UiState,
    controller: ManagerController,
    updateClient: ModuleUpdateClient? = null,
) {
    val snapshot = state.snapshot
    val context = LocalContext.current
    val resources = LocalResources.current

    ServiceBanner(snapshot) { controller.refresh() }
    val metamodules = snapshot.modules.filter { it.enabled && it.metamodule }
    val pendingRemovals = snapshot.modules.filter { it.removePending }
    if (!snapshot.serviceDown && metamodules.size > 1) {
        SectionCard(stringResource(R.string.mgr_modules_metamodule_conflict)) {
            Text(
                stringResource(
                    R.string.mgr_modules_metamodule_conflict_text,
                    metamodules.joinToString { it.id },
                ),
                color = MaterialTheme.colorScheme.error,
            )
        }
    }
    if (!snapshot.serviceDown && pendingRemovals.isNotEmpty()) {
        SectionCard(stringResource(R.string.mgr_modules_pending_changes)) {
            Text(
                stringResource(
                    R.string.mgr_modules_pending_removal_text,
                    pendingRemovals.joinToString { it.id },
                ),
            )
        }
    }
    val sessionId = state.sessionId
    val canEdit = !snapshot.serviceDown && sessionId != null && snapshot.moduleError == null && !state.busy
    var pendingRemoval by remember { mutableStateOf<String?>(null) }
    var shortcutModule by remember { mutableStateOf<ModuleInfo?>(null) }
    var localQueue by remember { mutableStateOf<List<LocalSelection>>(emptyList()) }
    var localNextOrdinal by remember { mutableStateOf(1) }
    var localPreparing by remember { mutableStateOf(false) }
    var localReview by remember { mutableStateOf<LocalPendingPackage?>(null) }
    var localNotice by remember { mutableStateOf<String?>(null) }
    val activeUpdateClient = updateClient ?: remember { ModuleUpdateClient() }
    val updateScope = rememberCoroutineScope()
    val riskProtection by controller.riskProtection.collectAsState()
    var updateTarget by remember { mutableStateOf<ModuleUpdateTarget?>(null) }
    var updateReview by remember { mutableStateOf<UpdatePendingPackage?>(null) }
    var updateBusy by remember { mutableStateOf(false) }
    var updateJob by remember { mutableStateOf<Job?>(null) }
    var updateProgress by remember { mutableStateOf<DownloadProgress?>(null) }
    var updateNotice by remember { mutableStateOf<String?>(null) }
    var updateError by remember { mutableStateOf<String?>(null) }
    var updateCheckRetry by remember { mutableIntStateOf(0) }
    var updateHandoff by remember { mutableStateOf(SingleUpdateHandoff()) }

    DisposableEffect(Unit) {
        onDispose {
            updateReview?.let { pending ->
                if (!pending.transferred) pending.file.delete()
            }
        }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) {
            var ordinal = localNextOrdinal
            localQueue = localQueue + uris.map { LocalSelection(it, ordinal++) }
            localNextOrdinal = ordinal
            localNotice = null
        }
    }

    // Keep dynamic WebUI shortcuts in step with the module inventory. When the
    // inventory is unavailable this is a no-op, not a reason to retire entries.
    LaunchedEffect(
        snapshot.modules,
        snapshot.actorUid,
        snapshot.service,
        snapshot.moduleError,
        sessionId,
    ) {
        refreshDynamicShortcuts(
            context = context.applicationContext,
            modules = snapshot.modules,
            actorUid = snapshot.actorUid.takeIf { it >= 0 },
            inventoryAvailable = !snapshot.serviceDown && sessionId != null && snapshot.moduleError == null,
            loadIcon = { id -> controller.moduleIconBase64(id, webui = true) },
        )
    }

    // Local selections use the same review screen as catalog packages, one item at a time.
    LaunchedEffect(state.busy, localReview, localQueue) {
        if (!state.busy && localReview == null && localQueue.isNotEmpty()) {
            val selection = localQueue.first()
            val fallbackName = resources.getString(R.string.mgr_package_selected_default, selection.ordinal)
            val openFailed = resources.getString(R.string.mgr_package_open_failed)
            val readFailed = resources.getString(R.string.mgr_package_read_failed)
            localPreparing = true
            try {
                val outcome = withContext(Dispatchers.IO) {
                    try {
                        val displayName = LocalPackageName.resolve(context.contentResolver, selection.uri)
                            ?: fallbackName
                        Result.success(
                            context.contentResolver.openInputStream(selection.uri)?.use { input ->
                                prepareLocalPackageReview(
                                    input,
                                    context.cacheDir,
                                    displayName,
                                    snapshot.modules,
                                )
                            } ?: error(openFailed),
                        )
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (failure: Exception) {
                        Result.failure(failure)
                    }
                }
                localQueue = localQueue.drop(1)
                outcome.onSuccess { review ->
                    localReview = LocalPendingPackage(selection.uri, review)
                    localNotice = null
                }.onFailure { failure ->
                    val detail = (failure as? LocalPackageException)?.let {
                        resources.getString(localPackageErrorRes(it.error))
                    } ?: readFailed
                    localNotice = resources.getString(R.string.mgr_package_review_failed, detail)
                }
            } finally {
                localPreparing = false
            }
        }
    }

    val status = when {
        snapshot.serviceDown -> stringResource(R.string.mgr_modules_connect)
        snapshot.moduleError != null -> snapshot.moduleError
        sessionId == null -> stringResource(R.string.mgr_modules_open_session)
        snapshot.modules.isEmpty() -> stringResource(R.string.mgr_modules_none)
        else -> null
    }
    if (status != null) {
        SectionCard(null) { Text(status) }
    } else if (sessionId != null) {
        ModuleBrowser(snapshot.modules, sessionId, controller::moduleDetail) { row ->
            val module = row.module
            val detail = row.detail
            val title = row.title
            val updateJson = detail?.updateJson.orEmpty()
            val updateCheck by produceState<ModuleUpdateCheckResult?>(
                null,
                updateJson,
                detail?.versionCode,
                module.enabled && !module.removePending,
                updateCheckRetry,
            ) {
                value = if (!module.enabled || module.removePending) null else try {
                    withContext(Dispatchers.IO) {
                        activeUpdateClient.checkResult(
                            updateJson,
                            detail?.versionCode?.takeIf { it > 0 },
                        )
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    ModuleUpdateCheckResult.TransportFailure(
                        failure.message?.takeIf { it.isNotBlank() } ?: "transport failure",
                    )
                }
            }
            val availableUpdate = (updateCheck as? ModuleUpdateCheckResult.Available)?.info
            val actionIcon by produceState<ImageBitmap?>(null, detail?.actionIcon, module.id, sessionId) {
                value = if (detail?.actionIcon.isNullOrBlank()) null
                else decodeModuleIcon(controller.moduleIconBase64(module.id, webui = false))
            }
            val webuiIcon by produceState<ImageBitmap?>(null, detail?.webuiIcon, module.id, sessionId) {
                value = if (detail?.webuiIcon.isNullOrBlank()) null
                else decodeModuleIcon(controller.moduleIconBase64(module.id, webui = true))
            }
            val actionsEnabled = canEdit && module.enabled && !module.removePending
            val enableDescription = stringResource(R.string.mgr_modules_enable_switch_desc, module.id)
            val runActionDescription = stringResource(R.string.mgr_modules_run_action_desc, module.id)
            val openWebUiDescription = stringResource(R.string.mgr_modules_open_webui_desc, module.id)
            SectionCard(null) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                        if (title != module.id) {
                            Text(module.id, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
                        }
                        if (module.metamodule) {
                            Text(
                                stringResource(R.string.mgr_modules_metamodule_badge),
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                        Text(
                            when {
                                module.removePending -> stringResource(R.string.mgr_modules_removal_pending)
                                module.enabled -> stringResource(R.string.mgr_modules_enabled)
                                module.state == "disabled" -> stringResource(R.string.mgr_modules_disabled)
                                else -> module.state
                            },
                            color = if (module.enabled) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.labelMedium,
                        )
                        val author = detail?.author?.takeIf { it.isNotBlank() }
                        Text(
                            if (author != null) {
                                stringResource(R.string.mgr_modules_version_author, row.version, author)
                            } else {
                                stringResource(R.string.mgr_modules_version, row.version)
                            },
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        detail?.description?.takeIf { it.isNotBlank() }?.let { description ->
                            Text(
                                description,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontSize = 12.sp,
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Text(
                            detail?.sizeBytes?.let {
                                stringResource(R.string.mgr_modules_storage, formatByteSize(it))
                            } ?: if (detail != null) {
                                stringResource(R.string.mgr_modules_storage_not_reported)
                            } else {
                                ""
                            },
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        detail?.updatedAt?.takeIf { it.isNotBlank() }?.let { updated ->
                            Text(
                                stringResource(R.string.mgr_modules_updated, updated),
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        availableUpdate?.let { update ->
                            Text(
                                stringResource(R.string.mgr_modules_update_available, update.version),
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                        when (val check = updateCheck) {
                            is ModuleUpdateCheckResult.Available -> Unit
                            ModuleUpdateCheckResult.UpToDate -> Text(
                                stringResource(R.string.mgr_update_check_up_to_date),
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            ModuleUpdateCheckResult.MetadataUnavailable -> Text(
                                stringResource(R.string.mgr_update_check_unavailable),
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            ModuleUpdateCheckResult.Malformed -> Text(
                                stringResource(R.string.mgr_update_check_malformed),
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.error,
                            )
                            is ModuleUpdateCheckResult.TransportFailure -> Text(
                                stringResource(R.string.mgr_update_check_transport, check.detail),
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.error,
                            )
                            null -> Unit
                        }
                        if (updateCheck is ModuleUpdateCheckResult.Malformed ||
                            updateCheck is ModuleUpdateCheckResult.TransportFailure
                        ) {
                            TextButton(onClick = { updateCheckRetry++ }) {
                                Text(stringResource(R.string.mgr_update_check_retry))
                            }
                        }
                        if (module.metamodule) {
                            Text(stringResource(R.string.mgr_modules_metamodule_script), color = MaterialTheme.colorScheme.primary)
                        }
                        if (module.isZygisk) {
                            Text(stringResource(R.string.mgr_modules_zygisk_late), color = MaterialTheme.colorScheme.primary)
                        }
                        if (module.isZygiskLegacyProvider) {
                            Text(stringResource(R.string.mgr_modules_zygisk_legacy), color = MaterialTheme.colorScheme.error)
                        }
                    }
                    Switch(
                        checked = module.enabled,
                        enabled = canEdit && !module.removePending,
                        onCheckedChange = { controller.setModuleEnabled(module.id, it) },
                        modifier = Modifier.semantics {
                            contentDescription = enableDescription
                        },
                    )
                }
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (module.hasAction) {
                        IconButton(
                            onClick = { controller.runModuleAction(module.id) },
                            enabled = actionsEnabled,
                        ) {
                            if (actionIcon != null) {
                                Image(
                                    bitmap = actionIcon!!,
                                    contentDescription = runActionDescription,
                                    modifier = Modifier.size(24.dp),
                                )
                            } else {
                                Icon(
                                    Icons.Outlined.Terminal,
                                    contentDescription = runActionDescription,
                                )
                            }
                        }
                    }
                    if (module.hasWebroot) {
                        TextButton(
                            onClick = { controller.openModuleWebUI(module.id) },
                            enabled = actionsEnabled,
                        ) {
                            if (webuiIcon != null) {
                                Image(
                                    bitmap = webuiIcon!!,
                                    contentDescription = openWebUiDescription,
                                    modifier = Modifier.size(18.dp),
                                )
                            } else {
                                Icon(
                                    Icons.AutoMirrored.Outlined.Wysiwyg,
                                    contentDescription = openWebUiDescription,
                                )
                            }
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.mgr_modules_webui))
                        }
                    }
                    if (module.hasWebroot || module.hasAction) {
                        OutlinedButton(
                            onClick = { shortcutModule = module },
                            enabled = actionsEnabled,
                        ) { Text(stringResource(R.string.mgr_modules_shortcut)) }
                    }
                    availableUpdate?.let { update ->
                        Button(
                            onClick = {
                                if (!updateBusy) {
                                    updateNotice = null
                                    updateError = null
                                    updateTarget = ModuleUpdateTarget(module, detail, update)
                                }
                            },
                            enabled = actionsEnabled && !updateBusy,
                        ) { Text(stringResource(R.string.mgr_modules_update_action)) }
                    }
                    if (module.removePending) {
                        OutlinedButton(
                            onClick = { controller.restoreModule(module.id) },
                            enabled = canEdit,
                        ) { Text(stringResource(R.string.mgr_modules_restore)) }
                    } else {
                        OutlinedButton(
                            onClick = { pendingRemoval = module.id },
                            enabled = canEdit,
                        ) { Text(stringResource(R.string.mgr_modules_remove)) }
                    }
                }
            }
        }
    }
    SectionCard(stringResource(R.string.mgr_modules_manage)) {
        Spacer(Modifier.height(8.dp))
        Button(
            onClick = { picker.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream")) },
            enabled = canEdit,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(stringResource(R.string.mgr_modules_install_packages))
        }
        Text(
            stringResource(R.string.mgr_modules_install_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (localPreparing) {
            Text(
                stringResource(R.string.mgr_modules_validating),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        localNotice?.let { notice ->
            Text(
                notice,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        updateNotice?.let { notice ->
            Text(
                notice,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
        Spacer(Modifier.height(8.dp))
        OutlinedButton(
            onClick = { if (sessionId == null) controller.openSession() else controller.closeSession(sessionId) },
            enabled = !state.busy && !snapshot.serviceDown,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                if (sessionId == null) stringResource(R.string.mgr_superuser_open_session)
                else stringResource(R.string.mgr_modules_close_session, sessionId),
            )
        }
    }
    Spacer(Modifier.height(12.dp))

    val kernelClipLabel = stringResource(R.string.mgr_modules_clip_label)
    SectionCard(stringResource(R.string.mgr_modules_kernel_title)) {
        val inventory = snapshot.kernel
        InfoRow(stringResource(R.string.mgr_modules_kernel_release), inventory.release ?: stringResource(R.string.mgr_overview_unavailable))
        val modules = inventory.modules
        InfoRow(
            stringResource(R.string.mgr_modules_loaded_modules),
            when {
                modules == null -> stringResource(R.string.mgr_modules_inventory_unavailable)
                modules.isEmpty() -> stringResource(R.string.mgr_modules_none_proc)
                else -> pluralStringResource(R.plurals.mgr_modules_reported_proc, modules.size, modules.size)
            },
        )
        if (!modules.isNullOrEmpty()) {
            Text(modules.joinToString("\n"), style = MaterialTheme.typography.bodySmall)
        }
        Spacer(Modifier.height(8.dp))
        Text(
            stringResource(R.string.mgr_modules_kernel_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (modules != null) {
            val unavailable = stringResource(R.string.mgr_overview_unavailable)
            TextButton(onClick = {
                val clipboard = context.getSystemService(ClipboardManager::class.java)
                val text = listOf(
                    resources.getString(R.string.mgr_modules_kernel_release_line, inventory.release ?: unavailable),
                    resources.getString(R.string.mgr_modules_kernel_loaded_line, modules.size),
                ).plus(modules).joinToString("\n")
                clipboard?.setPrimaryClip(ClipData.newPlainText(kernelClipLabel, text))
            }) { Text(stringResource(R.string.mgr_modules_copy_inventory)) }
        }
    }
    pendingRemoval?.let { id ->
        AlertDialog(
            onDismissRequest = { pendingRemoval = null },
            title = { Text(stringResource(R.string.mgr_modules_remove_title, id)) },
            text = { Text(stringResource(R.string.mgr_modules_remove_text)) },
            confirmButton = {
                TextButton(
                    enabled = canEdit,
                    onClick = {
                        pendingRemoval = null
                        controller.removeModule(id)
                    },
                ) { Text(stringResource(R.string.mgr_modules_remove)) }
            },
            dismissButton = {
                TextButton(onClick = { pendingRemoval = null }) {
                    Text(stringResource(R.string.mgr_common_cancel))
                }
            },
        )
    }
    shortcutModule?.let { module ->
        CreateShortcutDialog(
            module = module,
            actorUid = snapshot.actorUid.takeIf { it >= 0 },
            onDismiss = { shortcutModule = null },
            loadIcon = { kind -> controller.moduleIconBase64(module.id, webui = kind == ShortcutKind.WEBUI) },
        )
    }
    updateTarget?.let { target ->
        ModuleUpdateDialog(
            target = target,
            client = activeUpdateClient,
            busy = updateBusy,
            errorText = updateError,
            progress = updateProgress,
            onDismiss = {
                if (!updateBusy) {
                    updateTarget = null
                    updateError = null
                    updateProgress = null
                }
            },
            onCancelDownload = { updateJob?.cancel() },
            onConfirm = {
                if (!updateBusy && updateJob?.isActive != true) {
                    updateBusy = true
                    updateNotice = null
                    updateError = null
                    updateProgress = null
                    updateJob = updateScope.launch {
                        var downloaded: File? = null
                        fun discardDownloaded() {
                            downloaded?.delete()
                            downloaded = null
                        }
                        try {
                            val cacheDir = File(context.cacheDir, "module-updates")
                            val file = activeUpdateClient.download(target.update, cacheDir) { progress ->
                                updateProgress = progress
                            }
                            downloaded = file
                            val state = controller.state.value
                            val snapshot = state.snapshot
                            val fresh = if (snapshot.serviceDown || snapshot.moduleError != null ||
                                state.sessionId == null
                            ) {
                                null
                            } else {
                                withContext(Dispatchers.IO) { controller.moduleDetail(target.module.id) }
                            }
                            val current = controller.state.value.snapshot.modules
                                .firstOrNull { it.id == target.module.id }
                            val verified = verifiedUpdateDetail(current, fresh, target)
                            if (verified == null) {
                                discardDownloaded()
                                updateNotice = resources.getString(R.string.mgr_modules_update_stale)
                                updateTarget = null
                                return@launch
                            }
                            val review = withContext(Dispatchers.IO) {
                                reviewModulePackage(
                                    file = file,
                                    provenance = PackageProvenance(
                                        kind = PackageProvenanceKind.REMOTE_UPDATE,
                                        label = target.detail?.name?.takeIf { it.isNotBlank() }
                                            ?: target.module.id,
                                        sourceUrl = target.update.zipUrl,
                                        expectedModuleId = target.module.id,
                                        advertisedVersion = target.update.version,
                                        advertisedVersionCode = target.update.versionCode,
                                    ),
                                    installed = listOf(current!!),
                                    installedVersionCode = verified.versionCode,
                                )
                            }
                            if (updateReview != null) {
                                discardDownloaded()
                            } else {
                                updateHandoff = SingleUpdateHandoff()
                                updateReview = UpdatePendingPackage(target, file, review)
                                downloaded = null
                            }
                            updateTarget = null
                        } catch (cancelled: CancellationException) {
                            discardDownloaded()
                            updateTarget = null
                            updateNotice = resources.getString(R.string.mgr_modules_update_cancelled)
                            throw cancelled
                        } catch (failure: Exception) {
                            discardDownloaded()
                            val detail = failure.message?.takeIf { it.isNotBlank() }
                                ?: resources.getString(R.string.mgr_modules_update_failed_unknown)
                            updateError = resources.getString(R.string.mgr_modules_update_failed, detail)
                        } finally {
                            updateBusy = false
                            updateJob = null
                            updateProgress = null
                        }
                    }
                }
            },
        )
    }
    state.shortcutRequest?.let { ShortcutReviewDialog(state, controller) }
    localReview?.let { pending ->
        PackageReviewDialog(
            review = pending.review,
            busy = state.busy,
            riskProtection = riskProtection,
            onCancel = {
                localReview = null
                localNotice = resources.getString(R.string.mgr_modules_cancelled)
            },
            onConfirm = {
                localReview = null
                controller.installModules(listOf({ context.contentResolver.openInputStream(pending.uri) }))
            },
        )
    }
    updateReview?.let { pending ->
        val file = pending.file
        val label = pending.target.detail?.name?.takeIf { it.isNotBlank() }
            ?: pending.target.module.id
        PackageReviewDialog(
            review = pending.review,
            busy = state.busy,
            riskProtection = riskProtection,
            onCancel = {
                pending.transferred = true
                updateReview = null
                file.delete()
            },
            onConfirm = {
                if (updateHandoff.consume()) {
                    updateScope.launch {
                        val fresh = try {
                            val state = controller.state.value
                            val snapshot = state.snapshot
                            if (snapshot.serviceDown || snapshot.moduleError != null ||
                                state.sessionId == null
                            ) {
                                null
                            } else {
                                withContext(Dispatchers.IO) {
                                    controller.moduleDetail(pending.target.module.id)
                                }
                            }
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            null
                        }
                        val current = controller.state.value.snapshot.modules
                            .firstOrNull { it.id == pending.target.module.id }
                        if (verifiedUpdateDetail(current, fresh, pending.target) == null) {
                            pending.transferred = true
                            updateReview = null
                            file.delete()
                            updateNotice = resources.getString(R.string.mgr_modules_update_stale)
                        } else {
                            pending.transferred = true
                            updateReview = null
                            controller.installRepositoryModule(
                                openStream = { file.inputStream() },
                                cleanup = { file.delete() },
                                label = label,
                                onFinished = { _, message -> controller.inform(message) },
                            )
                        }
                    }
                }
            },
        )
    }
}

@Composable
private fun ModuleUpdateDialog(
    target: ModuleUpdateTarget,
    client: ModuleUpdateClient,
    busy: Boolean,
    errorText: String?,
    progress: DownloadProgress?,
    onDismiss: () -> Unit,
    onCancelDownload: () -> Unit,
    onConfirm: () -> Unit,
) {
    val info = target.update
    val notes by produceState<Result<String>?>(initialValue = null, key1 = info) {
        value = withContext(Dispatchers.IO) {
            runCatching { client.changelog(info) }
        }
    }
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(stringResource(R.string.mgr_modules_update_title, target.module.id)) },
        text = {
            Column(
                Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    stringResource(
                        R.string.mgr_modules_update_version,
                        target.detail?.version?.takeIf { it.isNotBlank() } ?: target.module.version,
                        info.version,
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                )
                info.sourceHost?.let { host ->
                    Text(
                        stringResource(R.string.mgr_modules_update_source_host, host),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(
                    stringResource(R.string.mgr_modules_update_notes_title),
                    style = MaterialTheme.typography.labelLarge,
                )
                val current = notes
                when {
                    current == null -> Text(
                        stringResource(R.string.mgr_modules_update_notes_loading),
                        style = MaterialTheme.typography.bodySmall,
                    )
                    current.isFailure -> Text(
                        stringResource(R.string.mgr_modules_update_notes_failed),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                    current.getOrNull().isNullOrBlank() -> Text(
                        stringResource(R.string.mgr_modules_update_notes_none),
                        style = MaterialTheme.typography.bodySmall,
                    )
                    else -> Text(
                        current.getOrNull()!!,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                errorText?.let { message ->
                    Text(
                        message,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                if (busy) {
                    Text(
                        stringResource(R.string.mgr_modules_update_downloading),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    val currentProgress = progress
                    val fraction = currentProgress?.fraction
                    if (fraction != null) {
                        LinearProgressIndicator(
                            progress = { fraction },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    } else {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                    currentProgress?.let { p ->
                        Text(
                            if (p.total > 0L) {
                                stringResource(
                                    R.string.mgr_modules_update_progress,
                                    formatByteSize(p.written),
                                    formatByteSize(p.total),
                                )
                            } else {
                                stringResource(
                                    R.string.mgr_modules_update_progress_unknown,
                                    formatByteSize(p.written),
                                )
                            },
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(enabled = !busy, onClick = onConfirm) {
                Text(stringResource(R.string.mgr_modules_update_action))
            }
        },
        dismissButton = {
            if (busy) {
                TextButton(onClick = onCancelDownload) {
                    Text(stringResource(R.string.mgr_modules_update_cancel_download))
                }
            } else {
                TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.mgr_common_cancel))
                }
            }
        },
    )
}

/**
 * Full-screen module WebUI, matching KernelSU-Next's WebUIActivity instead of
 * a popup dialog. The WebView fills the screen below the top bar; Back and the
 * top-bar controls close it and return to the Modules page.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModuleWebUiScreen(state: UiState, controller: ManagerController) {
    val id = state.webUiModule ?: return
    val snapshot = state.snapshot
    val view = LocalView.current
    val activity = view.context.findActivity()
    val full = state.webUiFullScreen
    val appearance = remember(view.context) { AppearancePreferences(view.context) }
    val resources = LocalResources.current
    val sessionRequiredMessage = stringResource(R.string.mgr_msg_session_required)
    val downloadUntrustedText = stringResource(R.string.mgr_webui_download_untrusted)
    val downloadInterruptedText = stringResource(R.string.mgr_webui_download_interrupted)
    val downloadOpenFailedText = stringResource(R.string.mgr_webui_download_open_failed)
    val downloadCancelledText = stringResource(R.string.mgr_webui_download_cancelled)
    val downloadUnknownText = stringResource(R.string.mgr_webui_download_unknown_error)
    val scope = rememberCoroutineScope()
    var webView by remember { mutableStateOf<WebView?>(null) }
    var webBridge by remember { mutableStateOf<ModuleWebUiBridge?>(null) }
    var downloadDraft by remember(id) { mutableStateOf<WebUiDownloadRequest?>(null) }
    var pendingDownload by remember(id) { mutableStateOf<Pair<WebUiDownloadRequest, String>?>(null) }
    var activeDownload by remember(id) { mutableStateOf<WebUiDownloadProgress?>(null) }
    var activeDownloadName by remember(id) { mutableStateOf("") }
    var downloadNotice by remember(id) { mutableStateOf<Pair<String, Boolean>?>(null) }
    var downloadJob by remember(id) { mutableStateOf<Job?>(null) }
    DisposableEffect(id) {
        onDispose {
            downloadJob?.cancel()
            downloadJob = null
            webBridge?.destroy()
            webBridge = null
        }
    }
    fun startDownload(request: WebUiDownloadRequest, filename: String, destination: Uri) {
        if (downloadJob?.isActive == true) return
        val appContext = view.context.applicationContext ?: view.context
        downloadNotice = null
        activeDownloadName = filename
        activeDownload = WebUiDownloadProgress(WebUiDownloadPhase.FETCHING, 0L, -1L)
        var job: Job? = null
        job = scope.launch {
            try {
                transferWebUiDownload(
                    tempDirectory = File(appContext.cacheDir, "webui-download"),
                    fetch = { controller.fetchModuleWebrootAsset(id, request.path) },
                    openDestination = { appContext.contentResolver.openOutputStream(destination, "wt") },
                    onProgress = { progress ->
                        withContext(Dispatchers.Main.immediate) { activeDownload = progress }
                    },
                )
                downloadNotice = resources.getString(R.string.mgr_webui_download_done, filename) to false
            } catch (cancelled: CancellationException) {
                withContext(NonCancellable + Dispatchers.IO) {
                    deletePartialWebUiDownload(appContext, destination)
                }
                downloadNotice = downloadCancelledText to false
                throw cancelled
            } catch (failure: Exception) {
                withContext(NonCancellable + Dispatchers.IO) {
                    deletePartialWebUiDownload(appContext, destination)
                }
                val detail = failure.message?.takeIf { it.isNotBlank() } ?: downloadUnknownText
                downloadNotice = resources.getString(R.string.mgr_webui_download_failed, detail) to true
            } finally {
                activeDownload = null
                if (downloadJob === job) downloadJob = null
            }
        }
        downloadJob = job
    }
    val downloadDestination = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument(WEBUI_DOWNLOAD_MIME),
    ) { uri ->
        val pending = pendingDownload
        pendingDownload = null
        when {
            uri == null -> {
                downloadNotice = (if (pending != null) downloadCancelledText else downloadInterruptedText) to false
            }
            pending == null -> {
                downloadNotice = downloadInterruptedText to true
            }
            else -> startDownload(pending.first, pending.second, uri)
        }
    }
    var pendingFiles by remember { mutableStateOf<ValueCallback<Array<Uri>>?>(null) }
    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        pendingFiles?.onReceiveValue(uris.toTypedArray())
        pendingFiles = null
    }
    val webHistory = remember(id) { WebUiHistory(PhantomWebroot.BASE_URL) }
    var historyBack by remember(id) { mutableStateOf(false) }
    fun navigateBack() {
        val previous = webHistory.back()
        if (previous != null) webView?.loadUrl(previous) else controller.closeModuleWebUI()
        historyBack = webHistory.canGoBack
    }
    BackHandler { navigateBack() }
    DisposableEffect(activity) {
        onDispose { activity?.window?.let { setSystemBarsHidden(it, false) } }
    }
    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = if (full) WindowInsets(0, 0, 0, 0) else ScaffoldDefaults.contentWindowInsets,
        topBar = {
            if (!full) {
                TopAppBar(
                    title = {
                        Text(
                            stringResource(R.string.mgr_webui_title, id),
                            fontWeight = FontWeight.SemiBold,
                        )
                    },
                    navigationIcon = {
                        IconButton(onClick = { navigateBack() }) {
                            Icon(
                                Icons.AutoMirrored.Outlined.ArrowBack,
                                contentDescription = stringResource(
                                    if (historyBack) R.string.mgr_host_back else R.string.mgr_webui_close_desc,
                                ),
                            )
                        }
                    },
                    actions = {
                        TextButton(onClick = { controller.closeModuleWebUI() }) {
                            Text(stringResource(R.string.mgr_common_close))
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.background,
                    ),
                )
            }
        },
    ) { padding ->
        Box(
            Modifier.fillMaxSize()
                .then(if (full) Modifier else Modifier.padding(padding))
                .then(if (full && state.webUiInsets) Modifier.safeDrawingPadding() else Modifier),
        ) {
            val error = state.webUiError
            if (error != null) {
                Text(uiMessageText(error), Modifier.padding(16.dp))
            } else {
                AndroidView(
                    factory = { ctx ->
                        if (appearance.webUiDebugLogging) {
                            WebView.setWebContentsDebuggingEnabled(true)
                        }
                        WebView(ctx).apply {
                            webView = this
                            /* AndroidView gives a new View WRAP_CONTENT layout params when
                             * the factory sets none. A WebView with WRAP_CONTENT sizes its
                             * CSS viewport height from its own content, so every vh unit
                             * resolves to 0 px: Naive UI's height: 100vh root layout
                             * collapsed to 0 and the whole module WebUI stayed blank.
                             * An exact parent-filling size makes vh match the visible area. */
                            layoutParams = ViewGroup.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.MATCH_PARENT,
                            )
                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            settings.allowFileAccess = false
                            settings.allowContentAccess = false
                            settings.allowFileAccessFromFileURLs = false
                            settings.allowUniversalAccessFromFileURLs = false
                            settings.mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW
                            val bridge = ModuleWebUiBridge(
                                context = ctx,
                                webView = this,
                                controller = controller,
                                moduleId = id,
                                fallback = snapshot.modules.find { it.id == id },
                                actorUid = snapshot.actorUid.takeIf { it >= 0 },
                                onFullScreen = { enabled ->
                                    activity?.window?.let { setSystemBarsHidden(it, enabled) }
                                },
                                onInsets = { enabled -> controller.setModuleWebUiInsets(enabled) },
                                debugLogging = appearance.webUiDebugLogging,
                                sessionRequiredMessage = sessionRequiredMessage,
                            )
                            webBridge = bridge
                            addJavascriptInterface(bridge, "ksu")
                            setDownloadListener { url, _, contentDisposition, _, _ ->
                                when (val source = WebUiDownloadPolicy.sourceFrom(url, contentDisposition)) {
                                    is WebUiDownloadSource.Available -> {
                                        downloadDraft = source.request
                                        downloadNotice = null
                                    }
                                    WebUiDownloadSource.Untrusted -> {
                                        downloadNotice = downloadUntrustedText to true
                                    }
                                }
                            }
                            webViewClient = object : WebViewClient() {
                                override fun doUpdateVisitedHistory(
                                    view: WebView?,
                                    url: String?,
                                    isReload: Boolean,
                                ) {
                                    if (url == null || isReload) return
                                    webHistory.visit(url)
                                    historyBack = webHistory.canGoBack
                                }

                                override fun shouldOverrideUrlLoading(
                                    view: WebView?,
                                    request: WebResourceRequest?,
                                ): Boolean {
                                    val url = request?.url?.toString() ?: return true
                                    return when (PhantomWebroot.navigationAction(url)) {
                                        NavigationAction.ALLOW -> false
                                        NavigationAction.OPEN_EXTERNAL -> {
                                            if (appearance.webUiDebugLogging) {
                                                Log.i("PhantomWebUI", "external navigation $id -> $url")
                                            }
                                            try {
                                                ctx.startActivity(
                                                    Intent(Intent.ACTION_VIEW, Uri.parse(url))
                                                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                                )
                                            } catch (e: Exception) {
                                                if (appearance.webUiDebugLogging) {
                                                    Log.w("PhantomWebUI", "cannot open external URL: ${e.message}")
                                                }
                                            }
                                            true
                                        }
                                        NavigationAction.BLOCK -> {
                                            if (appearance.webUiDebugLogging) {
                                                Log.w("PhantomWebUI", "blocked navigation $id -> $url")
                                            }
                                            true
                                        }
                                    }
                                }

                                override fun shouldInterceptRequest(
                                    view: WebView?,
                                    request: WebResourceRequest?,
                                ): WebResourceResponse? {
                                    val url = request?.url?.toString()
                                    val path = url?.let { PhantomWebroot.requestPath(it) }
                                    if (path == null) {
                                        if (appearance.webUiDebugLogging) {
                                            Log.w("PhantomWebUI", "blocked request $id -> ${url ?: "null"}")
                                        }
                                        val blocked = PhantomWebroot.blockedResponse()
                                        return WebResourceResponse(
                                            blocked.mimeType,
                                            blocked.encoding,
                                            blocked.statusCode,
                                            blocked.reason,
                                            mapOf("Cache-Control" to "no-store"),
                                            ByteArrayInputStream(blocked.bytes),
                                        )
                                    }
                                    val asset = runBlocking {
                                        controller.fetchModuleWebrootAsset(id, path)
                                    }
                                    val response = PhantomWebroot.response(path, asset)
                                    if (appearance.webUiDebugLogging) {
                                        if (response.statusCode == 200) {
                                            Log.i(
                                                "PhantomWebUI",
                                                "asset $id/$path -> 200 ${response.bytes.size}B ${response.mimeType}",
                                            )
                                        } else {
                                            Log.w(
                                                "PhantomWebUI",
                                                "asset $id/$path -> ${response.statusCode} " +
                                                    String(response.bytes, Charsets.UTF_8),
                                            )
                                        }
                                    }
                                    return WebResourceResponse(
                                        response.mimeType,
                                        response.encoding,
                                        response.statusCode,
                                        response.reason,
                                        mapOf("Cache-Control" to "no-store"),
                                        ByteArrayInputStream(response.bytes),
                                    )
                                }
                            }
                            webChromeClient = object : WebChromeClient() {
                                override fun onShowFileChooser(
                                    view: WebView?,
                                    filePathCallback: ValueCallback<Array<Uri>>?,
                                    fileChooserParams: WebChromeClient.FileChooserParams?,
                                ): Boolean {
                                    pendingFiles?.onReceiveValue(null)
                                    pendingFiles = filePathCallback
                                    return try {
                                        filePicker.launch(arrayOf("*/*"))
                                        true
                                    } catch (_: RuntimeException) {
                                        pendingFiles = null
                                        false
                                    }
                                }

                                override fun onConsoleMessage(message: ConsoleMessage): Boolean {
                                    if (appearance.webUiDebugLogging) {
                                        Log.i(
                                            "PhantomWebUI",
                                            "console $id: ${message.message()} " +
                                                "(${message.sourceId()}:${message.lineNumber()})",
                                        )
                                    }
                                    return true
                                }
                            }
                            loadUrl(PhantomWebroot.BASE_URL)
                        }
                    },
                    modifier = Modifier.fillMaxSize(),
                )
            }
            downloadNotice?.let { (message, isError) ->
                Surface(
                    modifier = Modifier.align(Alignment.TopCenter).padding(12.dp),
                    color = if (isError) MaterialTheme.colorScheme.errorContainer
                    else MaterialTheme.colorScheme.secondaryContainer,
                    shape = RoundedCornerShape(12.dp),
                    tonalElevation = 3.dp,
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            message,
                            modifier = Modifier.weight(1f).semantics { if (isError) error(message) },
                            style = MaterialTheme.typography.bodySmall,
                            color = if (isError) MaterialTheme.colorScheme.onErrorContainer
                            else MaterialTheme.colorScheme.onSecondaryContainer,
                        )
                        TextButton(onClick = { downloadNotice = null }) {
                            Text(stringResource(R.string.mgr_action_dismiss))
                        }
                    }
                }
            }
        }
    }
    downloadDraft?.let { request ->
        WebUiDownloadConfirmDialog(
            request = request,
            onCancel = { downloadDraft = null },
            onConfirm = { filename ->
                downloadDraft = null
                pendingDownload = request to filename
                try {
                    downloadDestination.launch(filename)
                } catch (_: RuntimeException) {
                    pendingDownload = null
                    downloadNotice = downloadOpenFailedText to true
                }
            },
        )
    }
    activeDownload?.let { progress ->
        WebUiDownloadProgressDialog(
            progress = progress,
            filename = activeDownloadName,
            onCancel = { downloadJob?.cancel() },
        )
    }
}

private tailrec fun android.content.Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

private var savedSystemBarColors: Triple<Int, Int, Boolean>? = null

private fun setSystemBarsHidden(window: Window, hidden: Boolean) {
    val controller = WindowCompat.getInsetsController(window, window.decorView)
    val attrs = window.attributes
    attrs.layoutInDisplayCutoutMode = if (hidden) {
        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
    } else {
        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_DEFAULT
    }
    attrs.height = WindowManager.LayoutParams.MATCH_PARENT
    attrs.y = 0
    attrs.fitInsetsTypes = 0
    attrs.fitInsetsSides = 0
    window.attributes = attrs
    if (hidden) {
        if (savedSystemBarColors == null) {
            savedSystemBarColors = Triple(
                window.statusBarColor,
                window.navigationBarColor,
                window.isNavigationBarContrastEnforced,
            )
        }
        window.statusBarColor = android.graphics.Color.TRANSPARENT
        window.navigationBarColor = android.graphics.Color.TRANSPARENT
        window.isNavigationBarContrastEnforced = false
        window.addFlags(
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_FULLSCREEN,
        )
        controller.hide(WindowInsetsCompat.Type.systemBars())
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
    } else {
        window.clearFlags(
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_FULLSCREEN,
        )
        savedSystemBarColors?.let {
            window.statusBarColor = it.first
            window.navigationBarColor = it.second
            window.isNavigationBarContrastEnforced = it.third
        }
        savedSystemBarColors = null
        controller.show(WindowInsetsCompat.Type.systemBars())
    }
    WindowCompat.setDecorFitsSystemWindows(window, !hidden)
    window.decorView.requestLayout()
    window.decorView.requestApplyInsets()
}

/**
 * Full-screen module action output, matching KernelSU-Next's action screen
 * instead of a one-line message card. Back and Close return to Modules.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModuleActionScreen(state: UiState, controller: ManagerController) {
    val id = state.actionModule ?: return
    BackHandler { controller.closeModuleAction() }
    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        stringResource(R.string.mgr_action_title, id),
                        fontWeight = FontWeight.SemiBold,
                    )
                },
                navigationIcon = {
                    IconButton(onClick = { controller.closeModuleAction() }) {
                        Icon(
                            Icons.AutoMirrored.Outlined.ArrowBack,
                            contentDescription = stringResource(R.string.mgr_action_close_desc),
                        )
                    }
                },
                actions = {
                    TextButton(onClick = { controller.closeModuleAction() }) {
                        Text(stringResource(R.string.mgr_common_close))
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                ),
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
        ) {
            if (state.actionRunning) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.mgr_action_running), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Spacer(Modifier.height(12.dp))
            }
            state.actionExit?.let { exit ->
                Text(
                    stringResource(R.string.mgr_action_exit, exit),
                    fontWeight = FontWeight.SemiBold,
                    color = if (exit == 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                )
                Spacer(Modifier.height(8.dp))
            }
            state.actionError?.let { error ->
                Text(uiMessageText(error), color = MaterialTheme.colorScheme.error)
                Spacer(Modifier.height(8.dp))
            }
            Text(
                state.actionOutput ?: if (state.actionRunning) "" else stringResource(R.string.mgr_action_no_output),
                fontFamily = FontFamily.Monospace,
                fontSize = 12.sp,
            )
        }
    }
}

// -------------------------------------------------------------- Diagnostics

@Composable
internal fun DiagnosticsPreviewControls(hasEntries: Boolean, onPreview: (Boolean) -> Unit) {
    // The selection belongs to this preview only. Never persist it in preferences or saved state.
    var includeAudit by remember(hasEntries) { mutableStateOf(false) }
    if (hasEntries) {
        Row(
            modifier = Modifier.fillMaxWidth().toggleable(
                value = includeAudit,
                role = Role.Switch,
                onValueChange = { includeAudit = it },
            ).padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                stringResource(R.string.mgr_diag_include_audit, DiagnosticsArchive.MAX_LOGS),
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.bodyMedium,
            )
            Switch(checked = includeAudit, onCheckedChange = null)
        }
    }
    Button(onClick = {
        val requested = hasEntries && includeAudit
        includeAudit = false
        onPreview(requested)
    }) { Text(stringResource(R.string.mgr_diag_preview_archive)) }
}

@Composable
internal fun DiagnosticsScreen(state: UiState, controller: ManagerController) {
    val snapshot = state.snapshot
    val context = LocalContext.current

    val appearance = remember(context) { AppearancePreferences(context) }
    var webUiDebug by remember { mutableStateOf(appearance.webUiDebugLogging) }
    ServiceBanner(snapshot) { controller.refresh() }

    SectionCard(stringResource(R.string.mgr_diag_live_facts)) {
        if (snapshot.serviceDown) {
            Text(stringResource(R.string.mgr_diag_unavailable), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            InfoRow(
                stringResource(R.string.mgr_selinux_title),
                snapshot.selinux,
                if (snapshot.selinuxState.effectivePermissive) MaterialTheme.colorScheme.error
                else MaterialTheme.colorScheme.onSurface,
            )
            InfoRow(stringResource(R.string.mgr_diag_srmd_uid), snapshot.diag?.euid?.toString() ?: stringResource(R.string.mgr_common_unknown))
            InfoRow(
                stringResource(R.string.mgr_diag_client_uid),
                snapshot.actorUid.takeIf { it >= 0 }?.toString() ?: stringResource(R.string.mgr_overview_unavailable),
            )
            InfoRow(
                stringResource(R.string.mgr_diag_ghostlock_session),
                if (snapshot.sessionLive) {
                    val pid = if (snapshot.sessionPid.isNotBlank()) {
                        " · " + stringResource(R.string.mgr_diag_service_pid, snapshot.sessionPid)
                    } else {
                        ""
                    }
                    stringResource(R.string.mgr_diag_active) + pid
                } else {
                    stringResource(R.string.mgr_diag_inactive)
                },
                if (snapshot.sessionLive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            InfoRow(stringResource(R.string.mgr_diag_sessions), snapshot.diag?.sessions?.toString() ?: snapshot.sessions.size.toString())
            val probe = snapshot.probe
            InfoRow(
                stringResource(R.string.mgr_diag_mount_probe),
                when {
                    probe == null -> stringResource(R.string.mgr_diag_no_result)
                    probe.refused -> stringResource(R.string.mgr_diag_refused, probe.why)
                    else -> stringResource(R.string.mgr_diag_mounted_skipped, probe.mounted, probe.skipped)
                },
                if (probe?.refused == true) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
            )
            InfoRow(stringResource(R.string.mgr_diag_db), snapshot.diag?.db ?: "-")
            val sessionTtl = snapshot.diag?.ttl
            InfoRow(
                stringResource(R.string.mgr_diag_session_ttl),
                when {
                    sessionTtl == null -> "-"
                    sessionTtl <= 0 -> stringResource(R.string.mgr_superuser_session_expiry_unlimited)
                    else -> stringResource(R.string.mgr_about_seconds, sessionTtl)
                },
            )
        }
    }
    Spacer(Modifier.height(12.dp))

    DeviceControls(state, controller)
    Spacer(Modifier.height(12.dp))

    SectionCard(stringResource(R.string.mgr_diag_developer)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.mgr_diag_webui_debug), fontWeight = FontWeight.Medium)
                Text(
                    stringResource(R.string.mgr_diag_webui_debug_summary),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(
                checked = webUiDebug,
                onCheckedChange = {
                    webUiDebug = it
                    appearance.webUiDebugLogging = it
                },
            )
        }
    }
    Spacer(Modifier.height(12.dp))

    SectionCard(stringResource(R.string.mgr_diag_zygisk_injection)) {
        val zygisk = snapshot.zygisk
        val zs = zygisk.status
        if (snapshot.serviceDown) {
            Text(
                stringResource(R.string.mgr_diag_zygisk_unavailable),
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            ProviderStatus(snapshot, detailed = true)
            InfoRow(
                stringResource(R.string.mgr_diag_selinux_effective),
                snapshot.selinuxState.display,
                if (zygisk.selinuxEffectivePermissive) MaterialTheme.colorScheme.error
                else MaterialTheme.colorScheme.onSurface,
            )
            if (!zygisk.rootExecAvailable) {
                InfoRow(
                    stringResource(R.string.mgr_diag_root_executor),
                    stringResource(R.string.mgr_diag_root_executor_unavailable),
                    MaterialTheme.colorScheme.error,
                )
            }
            if (zygisk.detail.isNotBlank()) {
                InfoRow(stringResource(R.string.mgr_diag_detail), zygisk.detail, MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (zygisk.legacyProviders.isNotEmpty()) {
                InfoRow(
                    stringResource(R.string.mgr_diag_legacy_providers),
                    zygisk.legacyProviders.joinToString(", ") + " · " + stringResource(R.string.mgr_diag_legacy_skipped),
                    MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (zs.available) {
                InfoRow(
                    stringResource(R.string.mgr_diag_monitor),
                    stringResource(
                        R.string.mgr_diag_monitor_line,
                        zs.monitorStatus.ifEmpty { "-" },
                        zs.monitorSocket.ifEmpty { "-" },
                    ),
                )
                val zygotePid = if (zs.zygote64Pid.isNotEmpty()) {
                    " · " + stringResource(R.string.mgr_diag_zygote_pid, zs.zygote64Pid)
                } else {
                    ""
                }
                InfoRow(
                    stringResource(R.string.mgr_diag_zygote64),
                    zs.zygote64Status.ifEmpty { "-" } + zygotePid,
                )
                if (zs.zygote32Pid.isNotEmpty()) {
                    InfoRow(
                        stringResource(R.string.mgr_diag_zygote32),
                        stringResource(R.string.mgr_diag_pid, zs.zygote32Pid),
                    )
                }
                InfoRow(stringResource(R.string.mgr_diag_daemon64), zs.daemon64Status.ifEmpty { "-" })
                if (zs.initTracerPid.isNotEmpty()) InfoRow(stringResource(R.string.mgr_diag_init_tracer), zs.initTracerPid)
                if (zs.initAgent.isNotEmpty()) InfoRow(stringResource(R.string.mgr_diag_init_agent), zs.initAgent)
                if (zs.rootImplementation.isNotEmpty()) InfoRow(stringResource(R.string.mgr_diag_root_implementation), zs.rootImplementation)
                if (zs.version.isNotEmpty()) InfoRow(stringResource(R.string.mgr_diag_provider_version), zs.version)
                val names = zs.moduleNames
                val count = zs.modulesCount.toIntOrNull()?.takeIf { it >= 0 }
                if (count != null || names.isNotEmpty()) {
                    InfoRow(
                        stringResource(R.string.mgr_diag_modules_provider),
                        listOfNotNull(count?.toString(), names.takeIf { it.isNotEmpty() }?.joinToString())
                            .joinToString(" · "),
                    )
                }
            }
            if (zygisk.umountPackages.isNotEmpty()) {
                InfoRow(
                    stringResource(R.string.mgr_diag_umount_for),
                    zygisk.umountPackages.joinToString(", "),
                    MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(
                    enabled = !state.busy && zygisk.canInject && zygisk.rootExecAvailable,
                    onClick = { controller.startZygiskInjection() },
                    modifier = Modifier.weight(1f),
                ) {
                    Text(
                        stringResource(
                            if (zygisk.injected) R.string.mgr_diag_rerun_zygisk
                            else R.string.mgr_diag_start_zygisk,
                        ),
                    )
                }
                OutlinedButton(
                    enabled = !state.busy && zygisk.canStop && zygisk.rootExecAvailable,
                    onClick = { controller.stopZygiskInjection() },
                ) {
                    Text(stringResource(R.string.mgr_diag_stop_zygisk))
                }
            }
            Spacer(Modifier.height(6.dp))
            Text(
                stringResource(R.string.mgr_diag_zygisk_help),
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
    Spacer(Modifier.height(12.dp))

    SectionCard(stringResource(R.string.mgr_diag_bpf_title)) {
        val bpf = snapshot.bpfDiag
        if (snapshot.serviceDown) {
            Text(
                stringResource(R.string.mgr_diag_bpf_unavailable),
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            InfoRow(
                stringResource(R.string.mgr_diag_state),
                when {
                    bpf.running -> stringResource(R.string.mgr_diag_running_pid, bpf.pid)
                    bpf.failed -> stringResource(
                        R.string.mgr_diag_error_detail,
                        if (bpf.error.isBlank()) stringResource(R.string.mgr_common_unknown) else bpf.error,
                    )
                    else -> stringResource(R.string.mgr_diag_stopped)
                },
                when {
                    bpf.running -> MaterialTheme.colorScheme.primary
                    bpf.failed -> MaterialTheme.colorScheme.error
                    else -> MaterialTheme.colorScheme.onSurface
                },
            )
            InfoRow(
                stringResource(R.string.mgr_diag_helper),
                if (bpf.helperPresent) stringResource(R.string.mgr_diag_installed)
                else stringResource(R.string.mgr_diag_not_installed),
            )
            InfoRow(
                stringResource(R.string.mgr_diag_samples),
                stringResource(R.string.mgr_diag_samples_line, bpf.samples, bpf.matches),
            )
            if (bpf.lastComm.isNotEmpty()) {
                InfoRow(
                    stringResource(R.string.mgr_diag_last_sample),
                    stringResource(
                        R.string.mgr_diag_last_sample_line,
                        bpf.lastSyscall,
                        bpf.lastPid,
                        bpf.lastTid,
                        bpf.lastComm,
                    ),
                )
            }
            Text(
                stringResource(R.string.mgr_diag_bpf_help),
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    enabled = !state.busy && !bpf.running && bpf.helperPresent,
                    onClick = { controller.startBpfDiag() },
                ) { Text(stringResource(R.string.mgr_diag_start)) }
                OutlinedButton(
                    enabled = !state.busy && bpf.running,
                    onClick = { controller.stopBpfDiag() },
                ) { Text(stringResource(R.string.mgr_diag_stop)) }
            }
        }
    }
    Spacer(Modifier.height(12.dp))

    FeatureAvailabilitySection()
    Spacer(Modifier.height(12.dp))

    DiagnosticsArchiveSection(
        snapshot = snapshot,
        moduleInventoryAvailable = snapshot.moduleError == null && state.sessionId != null,
    )
    Spacer(Modifier.height(12.dp))

    AuditLog(snapshot)
}

@Composable
private fun UpdateLaunchEffect() {
    val context = LocalContext.current
    val resources = LocalResources.current

    val prefs = remember(context) { com.srm.manager.data.UpdatePreferences(context) }
    LaunchedEffect(prefs) {
        val now = System.currentTimeMillis()
        if (!com.srm.manager.data.shouldRunLaunchUpdateCheck(prefs.checkOnLaunch, prefs.lastAttempt, now)) {
            return@LaunchedEffect
        }
        prefs.recordAttempt(now)
        try {
            val result = UpdateChecker.check(
                BuildConfig.VERSION_NAME,
                BuildConfig.VERSION_CODE.toLong(),
                prefs.includePrereleases,
            )
            if (result.state == com.srm.manager.data.UpdateState.UPDATE_AVAILABLE ||
                result.state == com.srm.manager.data.UpdateState.CURRENT
            ) {
                prefs.recordSuccess(System.currentTimeMillis())
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // The opt-in launch check is silent; manual check reports details.
        }
    }
}

@Composable
private fun AboutScreen(state: UiState) {
    val scope = rememberCoroutineScope()
    val uriHandler = LocalUriHandler.current
    val context = LocalContext.current
    val resources = LocalResources.current

    val updatePrefs = remember(context) { com.srm.manager.data.UpdatePreferences(context) }
    val updateDir = remember(context) { File(context.cacheDir, "updates") }
    var checking by remember { mutableStateOf(false) }
    var checkJob by remember { mutableStateOf<Job?>(null) }
    var updateResult by remember { mutableStateOf<UpdateResult?>(null) }
    var lastSuccess by remember { mutableStateOf(updatePrefs.lastSuccess) }
    var checkOnLaunch by remember { mutableStateOf(updatePrefs.checkOnLaunch) }
    var includePrereleases by remember { mutableStateOf(updatePrefs.includePrereleases) }
    var downloading by remember { mutableStateOf(false) }
    var downloadJob by remember { mutableStateOf<Job?>(null) }
    var downloadedBytes by remember { mutableStateOf(0L) }
    var totalBytes by remember { mutableStateOf(0L) }
    var verifiedApk by remember { mutableStateOf<File?>(null) }
    var installConfirm by remember { mutableStateOf<File?>(null) }
    var updateNotice by remember { mutableStateOf<String?>(null) }
    var updateNoticeError by remember { mutableStateOf(false) }
    fun reportUpdate(message: String, error: Boolean = false) {
        updateNotice = message
        updateNoticeError = error
    }
    fun clearUpdateCache() {
        runCatching { updateDir.listFiles()?.forEach { it.delete() } }
    }
    val checkedLabel = if (lastSuccess > 0L) {
        java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT)
            .format(java.util.Date(lastSuccess))
    } else stringResource(R.string.mgr_about_never)
    SectionCard(stringResource(R.string.mgr_about_root_service)) {
        InfoRow(stringResource(R.string.mgr_about_connection), serviceHeadline(state.snapshot.service))
        val ttl = state.snapshot.diag?.takeUnless { state.snapshot.serviceDown }?.ttl
        InfoRow(
            stringResource(R.string.mgr_about_session_timeout),
            when {
                ttl == null -> stringResource(R.string.mgr_overview_unavailable)
                ttl <= 0 -> stringResource(R.string.mgr_superuser_session_expiry_unlimited)
                else -> stringResource(R.string.mgr_about_seconds, ttl)
            },
        )
    }
    Spacer(Modifier.height(12.dp))

    SectionCard(stringResource(R.string.mgr_about_about_app)) {
        InfoRow(stringResource(R.string.mgr_about_app_version), "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
        InfoRow(stringResource(R.string.mgr_about_manager_uid), android.os.Process.myUid().toString())
        InfoRow(stringResource(R.string.mgr_about_abi_list), android.os.Build.SUPPORTED_ABIS.joinToString())
        InfoRow(stringResource(R.string.mgr_about_backend), stringResource(R.string.mgr_about_backend_value))
        Spacer(Modifier.height(8.dp))
        Text(
            stringResource(R.string.mgr_about_app_note),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    Spacer(Modifier.height(12.dp))
    SectionCard(stringResource(R.string.mgr_about_updates)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.mgr_about_check_on_launch))
                Text(
                    stringResource(R.string.mgr_about_check_on_launch_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(checked = checkOnLaunch, onCheckedChange = {
                checkOnLaunch = it
                updatePrefs.checkOnLaunch = it
            })
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.mgr_about_prereleases))
                Text(
                    stringResource(R.string.mgr_about_prereleases_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(checked = includePrereleases, onCheckedChange = {
                includePrereleases = it
                updatePrefs.includePrereleases = it
            })
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                enabled = !checking,
                onClick = {
                    checking = true
                    updateResult = null
                    updateNotice = null
                    verifiedApk = null
                    downloadedBytes = 0L
                    totalBytes = 0L
                    clearUpdateCache()
                    checkJob = scope.launch {
                        try {
                            val result = UpdateChecker.check(
                                BuildConfig.VERSION_NAME,
                                BuildConfig.VERSION_CODE.toLong(),
                                includePrereleases,
                            )
                            updateResult = result
                            if (result.state == com.srm.manager.data.UpdateState.UPDATE_AVAILABLE ||
                                result.state == com.srm.manager.data.UpdateState.CURRENT
                            ) {
                                lastSuccess = System.currentTimeMillis()
                                updatePrefs.recordSuccess(lastSuccess)
                            }
                        } catch (cancelled: kotlinx.coroutines.CancellationException) {
                            updateResult = UpdateResult(
                                UpdateState.CANCELLED,
                                BuildConfig.VERSION_NAME,
                                message = "",
                            )
                        } finally {
                            checking = false
                            checkJob = null
                        }
                    }
                },
            ) {
                Text(
                    stringResource(
                        if (checking) R.string.mgr_about_checking else R.string.mgr_about_check_updates,
                    ),
                )
            }
            if (checking) {
                TextButton(onClick = { checkJob?.cancel(); checkJob = null }) {
                    Text(stringResource(R.string.mgr_action_cancel))
                }
            }
        }
        Text(
            stringResource(R.string.mgr_about_last_check, checkedLabel),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        updateResult?.let { result ->
            val isError = result.state !in setOf(UpdateState.UPDATE_AVAILABLE, UpdateState.CURRENT)
            Text(
                updateStateMessage(result.state),
                color = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
            )
            result.latest?.let { release ->
                Text(
                    stringResource(
                        if (release.prerelease) R.string.mgr_about_channel_prerelease
                        else R.string.mgr_about_channel_stable,
                    ),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (result.state == UpdateState.UPDATE_AVAILABLE) {
                    val asset = selectUpdateAsset(release, "arm64-v8a")
                    if (asset == null) {
                        Text(
                            stringResource(R.string.mgr_about_apk_missing),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    } else {
                        Text(
                            stringResource(R.string.mgr_about_package, updateAssetLabel(asset)),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (downloading) {
                            val fraction = if (totalBytes > 0L) (downloadedBytes.toFloat() / totalBytes).coerceIn(0f, 1f) else 0f
                            LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
                            Text(
                                stringResource(
                                    R.string.mgr_about_downloading,
                                    formatByteSize(downloadedBytes),
                                    formatByteSize(totalBytes),
                                ),
                                style = MaterialTheme.typography.bodySmall,
                            )
                            TextButton(onClick = { downloadJob?.cancel(); downloadJob = null }) {
                                Text(stringResource(R.string.mgr_about_cancel_download))
                            }
                        } else if (verifiedApk == null) {
                            Button(onClick = {
                                updateNotice = null
                                downloading = true
                                downloadedBytes = 0L
                                totalBytes = asset.size
                                downloadJob = scope.launch {
                                    try {
                                        val file = UpdateDownloader().download(asset, updateDir) { done, total ->
                                            downloadedBytes = done
                                            totalBytes = total
                                        }
                                        val verifyError = withContext(Dispatchers.IO) {
                                            ManagerUpdateInstaller.verifyUpgrade(
                                                context, file, BuildConfig.VERSION_CODE.toLong(),
                                            )
                                        }
                                        if (verifyError != null) {
                                            withContext(Dispatchers.IO) { file.delete() }
                                            reportUpdate(upgradeErrorText(context, verifyError), true)
                                        } else {
                                            verifiedApk = file
                                            reportUpdate(resources.getString(R.string.mgr_about_update_verified))
                                        }
                                    } catch (cancelled: CancellationException) {
                                        updateNotice = resources.getString(R.string.mgr_about_download_cancelled)
                                        throw cancelled
                                    } catch (failure: Exception) {
                                        reportUpdate(
                                            resources.getString(
                                                R.string.mgr_about_download_failed,
                                                failure.message ?: resources.getString(R.string.mgr_about_unknown_error),
                                            ),
                                            true,
                                        )
                                    } finally {
                                        downloading = false
                                        downloadJob = null
                                    }
                                }
                            }) { Text(stringResource(R.string.mgr_about_download_update)) }
                            Text(
                                stringResource(R.string.mgr_about_download_note),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        } else {
                            Button(onClick = { installConfirm = verifiedApk }) {
                                Text(stringResource(R.string.mgr_about_install_update))
                            }
                            TextButton(onClick = {
                                clearUpdateCache()
                                verifiedApk = null
                                downloadedBytes = 0L
                                updateNotice = resources.getString(R.string.mgr_about_update_file_removed)
                            }) { Text(stringResource(R.string.mgr_about_delete_downloaded)) }
                        }
                    }
                }
            }
            result.latest?.releaseUrl?.let { url ->
                TextButton(onClick = { uriHandler.openUri(url) }) {
                    Text(stringResource(R.string.mgr_about_open_release))
                }
            }
            if (!result.latest?.notes.isNullOrBlank()) {
                Text(result.latest?.notes.orEmpty(), style = MaterialTheme.typography.bodySmall)
            }
        }
        updateNotice?.let { notice ->
            Text(notice, color = if (updateNoticeError) MaterialTheme.colorScheme.error
                else MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall)
        }
        Text(
            stringResource(R.string.mgr_about_test_builds_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    installConfirm?.let { file ->
        val release = updateResult?.latest
        AlertDialog(
            onDismissRequest = { installConfirm = null },
            title = { Text(stringResource(R.string.mgr_about_installer_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        stringResource(
                            R.string.mgr_about_install_version,
                            release?.version ?: stringResource(R.string.mgr_common_unknown),
                        ),
                    )
                    Text(stringResource(R.string.mgr_about_install_verified))
                    Text(
                        stringResource(R.string.mgr_about_install_note),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (!ManagerUpdateInstaller.canRequestInstalls(context)) {
                        reportUpdate(
                            resources.getString(R.string.mgr_about_allow_unknown),
                            true,
                        )
                        runCatching {
                            context.startActivity(ManagerUpdateInstaller.unknownSourcesSettingsIntent(context))
                        }.onFailure {
                            reportUpdate(
                                resources.getString(
                                    R.string.mgr_about_open_settings_failed,
                                    it.message ?: resources.getString(R.string.mgr_about_unknown_error),
                                ),
                                true,
                            )
                        }
                    } else {
                        runCatching { context.startActivity(ManagerUpdateInstaller.installerIntent(context, file)) }
                            .onSuccess {
                                installConfirm = null
                                reportUpdate(resources.getString(R.string.mgr_about_installer_opened))
                            }
                            .onFailure {
                                reportUpdate(
                                    resources.getString(
                                        R.string.mgr_about_installer_failed,
                                        it.message ?: resources.getString(R.string.mgr_about_unknown_error),
                                    ),
                                    true,
                                )
                            }
                    }
                }) { Text(stringResource(R.string.mgr_about_open_installer)) }
            },
            dismissButton = {
                TextButton(onClick = { installConfirm = null }) {
                    Text(stringResource(R.string.mgr_common_cancel))
                }
            },
        )
    }
}

@Composable
private fun AppPicker(state: UiState, controller: ManagerController, close: () -> Unit) {
    val context = LocalContext.current
    val resources = LocalResources.current

    val lifecycleOwner = LocalLifecycleOwner.current
    val source = remember(context) { AndroidAppPackageSource(context) }
    var revision by remember { mutableStateOf(0) }
    var query by rememberSaveable { mutableStateOf("") }
    var showSystem by rememberSaveable { mutableStateOf(false) }
    var chosen by remember { mutableStateOf<PendingConsent?>(null) }
    var actionError by remember { mutableStateOf<String?>(null) }
    var discovery by remember { mutableStateOf<AppDiscovery?>(null) }
    val filter = AppPickerFilter(query, showSystem)
    LaunchedEffect(context, revision) {
        discovery = null
        val result = withContext(Dispatchers.IO) {
            discoverInstalledApps(source, android.os.Process.myUid())
        }
        discovery = result
    }
    DisposableEffect(lifecycleOwner, controller) {
        var firstResume = true
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                if (firstResume) firstResume = false
                else {
                    revision++
                    controller.refresh()
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    DisposableEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(received: Context?, intent: Intent?) {
                when (intent?.action) {
                    Intent.ACTION_PACKAGE_ADDED, Intent.ACTION_PACKAGE_REMOVED,
                    Intent.ACTION_PACKAGE_CHANGED, Intent.ACTION_PACKAGE_REPLACED -> {
                        actionError = null
                        revision++
                    }
                }
            }
        }
        val packageFilter = IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addAction(Intent.ACTION_PACKAGE_CHANGED)
            addAction(Intent.ACTION_PACKAGE_REPLACED)
            addDataScheme("package")
        }
        val registered = runCatching {
            ContextCompat.registerReceiver(context, receiver, packageFilter, ContextCompat.RECEIVER_NOT_EXPORTED)
        }.isSuccess
        onDispose { if (registered) runCatching { context.unregisterReceiver(receiver) } }
    }
    val pending = chosen
    val snapshot = state.snapshot
    if (pending != null) {
        DecisionReviewDialog(
            pending = pending,
            state = state,
            onDismiss = { chosen = null },
            onSubmitted = {
                chosen = null
                close()
            },
            onConfirmed = { submission, done ->
                actionError = null
                controller.grant(submission.uid, submission.packageName, done)
            },
        )
        return
    }
    androidx.compose.ui.window.Dialog(onDismissRequest = close,
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        stringResource(R.string.mgr_picker_title),
                        Modifier.weight(1f),
                        style = MaterialTheme.typography.titleLarge,
                        maxLines = 2,
                    )
                    IconButton(onClick = { actionError = null; revision++; controller.refresh() }) {
                        Icon(
                            Icons.Outlined.Refresh,
                            contentDescription = stringResource(R.string.mgr_picker_refresh_desc),
                        )
                    }
                    IconButton(onClick = close) {
                        Icon(
                            Icons.Outlined.Close,
                            contentDescription = stringResource(R.string.mgr_picker_close_desc),
                        )
                    }
                }
                OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text(stringResource(R.string.mgr_picker_search)) },
                    trailingIcon = if (query.isEmpty()) null else {
                        { TextButton(onClick = { query = "" }) { Text(stringResource(R.string.mgr_action_clear)) } }
                    })
                FilterChip(selected = showSystem, onClick = { showSystem = !showSystem },
                    label = { Text(stringResource(R.string.mgr_picker_show_system)) })
                Text(
                    stringResource(R.string.mgr_picker_user0_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (filter.active) {
                    val filterDescription = listOfNotNull(
                        filter.query.trim().takeIf { it.isNotEmpty() }?.let {
                            stringResource(R.string.mgr_apps_filter_search, it)
                        },
                        stringResource(R.string.mgr_apps_filter_system).takeIf { filter.showSystem },
                    ).joinToString(" · ")
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            stringResource(R.string.mgr_picker_active_filters, filterDescription),
                            Modifier.weight(1f),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        TextButton(onClick = { query = ""; showSystem = false }) {
                            Text(stringResource(R.string.mgr_picker_reset_filters))
                        }
                    }
                }
                actionError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                if (snapshot.serviceDown || !snapshot.sessionLive) {
                    Text(stringResource(R.string.mgr_picker_live_session_required))
                }
                when (val result = discovery) {
                    null -> Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(10.dp))
                        Text(
                            stringResource(R.string.mgr_picker_reading),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    is AppDiscovery.Failed -> {
                        Text(stringResource(R.string.mgr_apps_load_error), color = MaterialTheme.colorScheme.error)
                        Button(onClick = { actionError = null; revision++ }) {
                            Text(stringResource(R.string.mgr_picker_retry))
                        }
                    }
                    is AppDiscovery.Ready -> {
                        val matches = remember(result.apps, query, showSystem) {
                            filterInstalledApps(result.apps, query, showSystem)
                        }
                        val hiddenSystem = if (showSystem) 0 else result.apps.count { it.system }
                        val eligibleText = pluralStringResource(
                            R.plurals.mgr_apps_eligible_count,
                            result.apps.size,
                            result.apps.size,
                        )
                        val shownText = pluralStringResource(
                            R.plurals.mgr_apps_shown_count,
                            matches.size,
                            matches.size,
                        )
                        val hiddenText = if (hiddenSystem > 0) {
                            pluralStringResource(R.plurals.mgr_apps_system_hidden, hiddenSystem, hiddenSystem)
                        } else {
                            ""
                        }
                        val disabledText = if (result.excludedDisabled > 0) {
                            pluralStringResource(
                                R.plurals.mgr_apps_disabled_excluded,
                                result.excludedDisabled,
                                result.excludedDisabled,
                            )
                        } else {
                            ""
                        }
                        val summary = listOf(eligibleText, shownText, hiddenText, disabledText)
                            .filter { it.isNotEmpty() }
                            .joinToString(" · ")
                        Text(
                            summary,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (result.apps.isEmpty()) {
                            Text(
                                stringResource(R.string.mgr_picker_no_eligible),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        } else if (matches.isEmpty()) {
                            Text(
                                stringResource(R.string.mgr_picker_no_matches),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Button(onClick = { query = ""; showSystem = false }) {
                                Text(stringResource(R.string.mgr_picker_reset_filters))
                            }
                        } else {
                            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                items(matches, key = { it.identity }) { item ->
                                    val existing = snapshot.policy.any { it.uid == item.uid }
                                    val siblings = item.sharedUidPackages.filter { it != item.packageName }
                                    Surface(onClick = {
                                        chosen = PendingConsent(
                                            item,
                                            sessionId = state.sessionId ?: -1L,
                                            actorUid = snapshot.actorUid.takeIf { it >= 0 },
                                        )
                                    },
                                        enabled = !existing && !state.busy && !snapshot.serviceDown && snapshot.sessionLive,
                                        shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surface) {
                                        Row(Modifier.fillMaxWidth().padding(18.dp), verticalAlignment = Alignment.CenterVertically) {
                                            PackageIcon(item.packageName)
                                            Spacer(Modifier.width(14.dp))
                                            Column(Modifier.weight(1f)) {
                                                Text(item.displayName, style = MaterialTheme.typography.titleMedium,
                                                    fontWeight = FontWeight.Bold)
                                                Text(item.packageName, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                                val uidLine = stringResource(R.string.mgr_picker_uid, item.uid)
                                                val sharesLine = if (siblings.isNotEmpty()) {
                                                    stringResource(
                                                        R.string.mgr_picker_shares_uid,
                                                        siblings.joinToString(", "),
                                                    )
                                                } else {
                                                    null
                                                }
                                                val manageLine = if (existing) {
                                                    stringResource(R.string.mgr_picker_manage_superuser)
                                                } else {
                                                    null
                                                }
                                                val details = listOfNotNull(uidLine, sharesLine, manageLine)
                                                    .joinToString(" · ")
                                                Text(
                                                    details,
                                                    style = MaterialTheme.typography.labelMedium,
                                                    color = MaterialTheme.colorScheme.primary,
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PackageIcon(pkg: String) {
    val pm = LocalContext.current.packageManager
    val pixels = with(LocalDensity.current) { 42.dp.roundToPx() }
    val icon by produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, pkg, pixels) {
        value = null
        value = withContext(Dispatchers.IO) {
            try {
                pm.getApplicationIcon(pkg).toBitmap(pixels, pixels).asImageBitmap()
            } catch (_: android.content.pm.PackageManager.NameNotFoundException) {
                null
            } catch (_: SecurityException) {
                null
            }
        }
    }
    val bitmap = icon
    if (bitmap == null) {
        Box(Modifier.size(42.dp), contentAlignment = Alignment.Center) {
            Icon(
                Icons.Outlined.Android,
                contentDescription = null,
                modifier = Modifier.size(28.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    } else Image(bitmap, contentDescription = null, modifier = Modifier.size(42.dp))
}
