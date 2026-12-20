package com.srm.manager.ui

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.net.Uri
import android.os.Build
import android.util.Log
import android.view.View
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Wysiwyg
import androidx.compose.material.icons.outlined.AdminPanelSettings
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.MonitorHeart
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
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
import com.srm.manager.data.UpdateChecker
import com.srm.manager.data.UpdateResult
import com.srm.manager.data.supportsCatalog
import com.ghostlock.app.ui.PhantomPage
import com.ghostlock.app.ui.PhantomSuTheme
import com.srm.manager.ManagerController
import com.srm.manager.UiState
import com.srm.manager.data.ManagerSnapshot
import com.srm.manager.data.NavigationAction
import com.srm.manager.data.PhantomWebroot
import com.srm.manager.data.PolicyRule
import com.srm.manager.data.ServiceText
import com.srm.manager.data.SessionInfo
import com.srm.manager.data.SrmFormat
import com.srm.manager.data.ZygiskPhase
import java.io.ByteArrayInputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext

// When hosted, inherit the one PhantomSU Material 3 theme.
@Composable
fun ManagerTheme(content: @Composable () -> Unit) {
    if (LocalPhantomPage.current != null) content() else PhantomSuTheme(content)
}

private enum class Page(val title: String, val icon: ImageVector) {
    Superuser("Superuser", Icons.Outlined.AdminPanelSettings),
    Modules("Modules", Icons.Outlined.Layers),
    Diagnostics("Diagnostics", Icons.Outlined.MonitorHeart),
    About("About", Icons.Outlined.Info),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ManagerApp(controller: ManagerController, embedded: Boolean = false) {
    val state by controller.state.collectAsState()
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
                            text = { Text(item.title, fontSize = 13.sp, maxLines = 1) },
                        )
                    }
                }
            }
        } else {
            {
                TopAppBar(
                    title = { Text("PhantomSU", fontWeight = FontWeight.SemiBold) },
                    actions = {
                        TextButton(onClick = { controller.refresh() }, enabled = !state.busy) { Text("Refresh") }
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
                            label = { Text(item.title, fontSize = 11.sp) },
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
        MessageCard(message) { controller.consumeMessage() }
        Spacer(Modifier.height(12.dp))
    }
    if (state.busy) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
            Spacer(Modifier.width(8.dp))
            Text("Working…", color = MaterialTheme.colorScheme.onSurfaceVariant)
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
                snapshot.serviceDown -> ServiceText.headline(snapshot.service)
                live -> "Root session active"
                else -> "No active root session"
            }, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            val managerSessions = snapshot.sessions.count {
                it.pkg == state.sessionPkg && it.uid == snapshot.actorUid
            }
            val pending = snapshot.requests.size
            val requests = pluralStringResource(R.plurals.pending_requests, pending, pending)
            Text(
                when {
                    snapshot.serviceDown -> ServiceText.detail(snapshot.service, snapshot.serviceDetail)
                    live && managerSessions > 0 -> "$requests · Manager sessions: $managerSessions"
                    else -> requests
                },
            )
        }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        val grants = currentGrants(snapshot)
        listOf(PhantomPage.Apps to grants.size,
            PhantomPage.Modules to snapshot.modules.size.takeIf {
                state.sessionId != null && snapshot.moduleError == null
            }).forEach { (page, count) ->
            Surface(onClick = { go(page) }, modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(14.dp), color = colors.secondaryContainer) {
                Column(Modifier.padding(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(if (page == PhantomPage.Apps) "Superusers" else page.title)
                    Text(if (snapshot.serviceDown || count == null) "—" else count.toString(),
                        style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
    SectionCard("Device") {
        InfoRow("Model", Build.MODEL.ifBlank { "Unknown device" })
        InfoRow("Android", "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
        InfoRow("Kernel", snapshot.kernel.release ?: "Unavailable")
        ProviderStatus(snapshot)
        TextButton(onClick = { controller.refresh() }, enabled = !state.busy) { Text("Refresh status") }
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
    SectionCard("SELinux") {
        InfoRow("Mode", if (snapshot.serviceDown) "Unavailable" else snapshot.selinux)
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(
                onClick = { controller.setSelinux("permissive") },
                enabled = !state.busy && !snapshot.serviceDown,
            ) { Text("Permissive") }
            TextButton(
                onClick = { controller.setSelinux("enforcing") },
                enabled = !state.busy && !snapshot.serviceDown,
            ) { Text("Enforcing") }
        }
    }
    Spacer(Modifier.height(12.dp))
    /* Jailbreak mode follows what srmd measured: zygote readability, the
     * overlay mount in zygote's mount namespace, and the adbd uid/context. */
    SectionCard("Jailbreak mode") {
        InfoRow("Mode", when {
            snapshot.serviceDown || !jb.available -> "Unavailable"
            jb.active -> "Active · modified policy loaded"
            else -> "Inactive · stock policy"
        }, tone = if (!snapshot.serviceDown && jb.available && !jb.active) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
        InfoRow("Saved policy", when {
            snapshot.serviceDown || !jb.available -> "Unavailable"
            jb.policySaved && jb.firmwareMatches -> "Saved · matches firmware ${jb.buildHash.take(12)}"
            jb.policySaved -> "Saved for another firmware · Activate rebuilds from stock"
            else -> "Not saved · Activate builds from stock"
        })
        InfoRow("Zygote namespace", when {
            snapshot.serviceDown || !jb.available -> "Unavailable"
            jb.zygoteAccessible -> "Readable · pids ${jb.zygotePids.ifEmpty { jb.zygotePid }} · ${jb.zygoteCtx}"
            else -> "Denied · maps=${jb.zygoteMaps} · ns=${jb.zygoteNs}"
        })
        InfoRow("Module system overlay", when {
            snapshot.serviceDown || !jb.available -> "Unavailable"
            jb.overlay -> "Mounted · ${jb.overlayModules} module tree${if (jb.overlayModules == 1) "" else "s"}"
            else -> "Not mounted · ${jb.overlayModules} ready"
        })
        InfoRow("ADB root", when {
            snapshot.serviceDown || !jb.available -> "Unavailable"
            jb.adbRoot -> "On · adbd uid=${jb.adbdUid.ifEmpty { "0" }} · ${jb.adbdCtx.ifEmpty { "-" }}"
            else -> "Off · adbd uid=${jb.adbdUid.ifEmpty { "?" }} · ${jb.adbdCtx.ifEmpty { "-" }}"
        })
        InfoRow("/data/adb", when {
            snapshot.serviceDown || !jb.available -> "Unavailable"
            jb.dataAdb -> "Readable"
            else -> "Denied"
        })
        Button(
            onClick = { controller.jailbreak("activate", null, "Activate jailbreak mode") },
            enabled = !state.busy && !snapshot.serviceDown && jb.available,
            modifier = Modifier.fillMaxWidth(),
        ) { Text("Activate jailbreak mode") }
        if (!snapshot.serviceDown && jb.active && !jb.policySaved) {
            TextButton(
                onClick = { controller.jailbreak("save", null, "Save policy") },
                enabled = !state.busy && !snapshot.serviceDown,
            ) { Text("Save policy for reboot") }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(
                onClick = { controller.jailbreak("overlay", "on", "Mount modules") },
                enabled = !state.busy && !snapshot.serviceDown,
            ) { Text("Mount modules") }
            TextButton(
                onClick = { controller.jailbreak("overlay", "off", "Remove overlay") },
                enabled = !state.busy && !snapshot.serviceDown,
            ) { Text("Remove overlay") }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(
                onClick = { controller.jailbreak("adb-root", "on", "ADB root on") },
                enabled = !state.busy && !snapshot.serviceDown,
            ) { Text("ADB root on") }
            TextButton(
                onClick = { controller.jailbreak("adb-root", "off", "ADB root off") },
                enabled = !state.busy && !snapshot.serviceDown,
            ) { Text("ADB root off") }
        }
        Text(
            "Activate builds the modified policy from the live stock policy with firmware hash checks " +
                "and libsepol validation when no matching saved policy exists, then loads it and mounts modules. " +
                "It stays active until reboot. Overlay affects app processes started after the mount. " +
                "ADB root restarts adbd.",
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun ProviderStatus(snapshot: ManagerSnapshot, detailed: Boolean = false) {
    val zygisk = snapshot.zygisk
    val colors = MaterialTheme.colorScheme
    val tone = when {
        snapshot.serviceDown -> colors.onSurfaceVariant
        zygisk.phase == ZygiskPhase.ACTIVE && zygisk.status.available && zygisk.injected -> colors.primary
        zygisk.phase == ZygiskPhase.CONFLICT || zygisk.phase == ZygiskPhase.DEGRADED -> colors.error
        else -> colors.onSurface
    }
        InfoRow(if (detailed) "State" else "Zygisk", snapshot.providerSummary(), tone)
    if (snapshot.serviceDown) return
    if (zygisk.providerId.isNotBlank() && !zygisk.conflict) {
        InfoRow("Provider", listOf(zygisk.providerId, zygisk.providerVersion)
            .filter { it.isNotBlank() }.joinToString(" · "))
    }
    if (detailed && zygisk.providerName.isNotBlank()) {
        InfoRow("Provider name", listOf(zygisk.providerName, zygisk.adapter.takeIf { it.isNotBlank() }?.let { "adapter $it" }.orEmpty())
            .filter { it.isNotBlank() }.joinToString(" · "))
    }
    if (detailed && zygisk.phase in setOf(ZygiskPhase.DISABLED, ZygiskPhase.LEGACY_ONLY)) {
        zygisk.detail.takeIf { it.isNotBlank() }?.let { InfoRow("Detail", it) }
    }
}

@Composable
private fun MessageCard(message: String, onDismiss: () -> Unit) {
    Card(shape = RoundedCornerShape(16.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(message, modifier = Modifier.weight(1f), fontSize = 13.sp)
            TextButton(onClick = onDismiss) { Text("Dismiss") }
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
    val appearance = remember(context) { AppearancePreferences(context) }
    if (!snapshot.serviceDown || !appearance.bannersEnabled) return
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
    ) {
        Column(Modifier.padding(16.dp)) {
            Text(
                ServiceText.headline(snapshot.service),
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.error,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                ServiceText.detail(snapshot.service, snapshot.serviceDetail),
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(10.dp))
            Button(onClick = onRetry) { Text("Retry") }
        }
    }
    Spacer(Modifier.height(12.dp))
}

private fun untilText(epochSeconds: Long): String =
    SimpleDateFormat("MMM d, HH:mm", Locale.getDefault()).format(Date(epochSeconds * 1000L))

/** `allow until <epoch>` / `allow once` / `allow` in words, so a duration is visible. */
private fun PolicyRule.durationText(): String = when {
    !allow -> "deny rule"
    once -> "one use"
    expiresAt > 0 -> "until ${untilText(expiresAt)}"
    else -> "always"
}

private fun labelFor(context: Context, pkg: String): String = try {
    val pm = context.packageManager
    pm.getApplicationInfo(pkg, 0).loadLabel(pm).toString()
} catch (t: Throwable) {
    pkg
}

// ---------------------------------------------------------------- Superuser

@Composable
private fun SuperuserScreen(state: UiState, controller: ManagerController) {
    val snapshot = state.snapshot
    val context = LocalContext.current
    ServiceBanner(snapshot) { controller.refresh() }
    Text(
        "Android user 0 only. Work profiles and other Android users are not supported by this backend.",
        fontSize = 12.sp,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )

    var picking by rememberSaveable { mutableStateOf(false) }
    var detailRule by remember { mutableStateOf<PolicyRule?>(null) }
    val navigate = LocalNavigate.current
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = { picking = true }) { Text("Choose app") }
        if (LocalPhantomPage.current != null) {
            TextButton(onClick = { navigate(PhantomPage.Audit) }) { Text("SU log") }
        }
    }
    if (picking) AppPicker(state, controller) { picking = false }

    SectionCard("Pending requests") {
        if (snapshot.serviceDown) {
            Text("No live service — nothing to show.", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else if (snapshot.requests.isEmpty()) {
            Text(
                "No request is waiting. An app that asks for root waits here, and the answers are one use, 10 minutes, always or deny.",
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            snapshot.requests.forEach { request ->
                Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                    Text(labelFor(context, request.pkg), fontWeight = FontWeight.Medium, fontSize = 14.sp)
                    Text("${request.pkg} · uid ${request.uid}", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(
                        "asks for ${SrmFormat.wantLabel(request.want)} · ${request.left} left · request ${request.id}",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(6.dp))
                    Row {
                        Button(onClick = { controller.approve(request.id, "once") }, enabled = !state.busy) {
                            Text("One use")
                        }
                        Spacer(Modifier.width(8.dp))
                        Button(onClick = { controller.approve(request.id, "600") }, enabled = !state.busy) {
                            Text("10 min")
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    Row {
                        OutlinedButton(onClick = { controller.approve(request.id, "") }, enabled = !state.busy) {
                            Text("Always")
                        }
                        Spacer(Modifier.width(8.dp))
                        OutlinedButton(onClick = { controller.reject(request.id) }, enabled = !state.busy) {
                            Text("Deny")
                        }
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
            label = { Text("Search rules by app, package or UID") },
            trailingIcon = if (search.isEmpty()) null else {
                { TextButton(onClick = { search = "" }) { Text("Clear") } }
            },
        )
    }
    val denied = snapshot.vetoes.matchingRules(search, labels)
    val granted = active.matchingRules(search, labels)
    SectionCard("Denied apps") {
        if (snapshot.serviceDown) {
            Text("No live service — nothing to show.", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else if (denied.isEmpty()) {
            Text(
                if (search.isBlank()) "No denied apps." else "No matching denied apps.",
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            denied.forEach { rule ->
                Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                    Text(labels[rule.pkg] ?: rule.pkg, fontWeight = FontWeight.Medium, fontSize = 14.sp)
                    Text("${rule.pkg} · uid ${rule.uid}", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(
                        "deny rule — overrides any grant for this app",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.error,
                    )
                    Spacer(Modifier.height(6.dp))
                    Row {
                        if (rule.uid == snapshot.actorUid) {
                            Button(onClick = { controller.undeny(rule.pkg) }, enabled = !state.busy) {
                                Text("Lift veto")
                            }
                            Spacer(Modifier.width(8.dp))
                        }
                        OutlinedButton(onClick = { controller.revoke(rule.uid) }, enabled = !state.busy) {
                            Text("Revoke")
                        }
                    }
                }
                HorizontalDivider(Modifier.padding(vertical = 6.dp))
            }
        }
    }
    Spacer(Modifier.height(12.dp))

    if (snapshot.serviceDown || granted.isEmpty()) SectionCard("Authorized apps") {
        if (snapshot.serviceDown) {
            Text("Authorized app list unavailable.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            Text(if (search.isBlank()) "No authorized apps." else "No matching authorized apps.", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    } else {
        Text("Authorized apps (${granted.size})", style = MaterialTheme.typography.titleMedium)
        granted.forEach { rule ->
            key(rule.uid, rule.pkg) {
                AuthorizedApp(rule, labels[rule.pkg] ?: rule.pkg, state, controller) { detailRule = it }
            }
        }
    }
    Spacer(Modifier.height(12.dp))

    val activeIds = active.mapTo(mutableSetOf()) { it.uid to it.pkg }
    val inactive = snapshot.authorized.filterNot { (it.uid to it.pkg) in activeIds }
        .matchingRules(search, labels)
    if (!snapshot.serviceDown && inactive.isNotEmpty()) SectionCard("Expired or blocked grants") {
        inactive.forEach { rule ->
            Text("${rule.pkg} · UID ${rule.uid} · ${rule.durationText()}")
            TextButton(onClick = { controller.revoke(rule.uid) }, enabled = !state.busy) {
                Text("Revoke rules for UID ${rule.uid}")
            }
        }
    }
    detailRule?.let { rule ->
        val lastSeen = snapshot.audit.lastOrNull {
            it.detail.contains(rule.pkg) || it.detail.contains("uid=${rule.uid}")
        }?.timestamp ?: "No loaded audit event"
        val hidden = rule.pkg in snapshot.zygisk.umountPackages
        AlertDialog(
            onDismissRequest = { detailRule = null },
            title = { Text(labels[rule.pkg] ?: rule.pkg) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Package: ${rule.pkg}")
                    Text("UID: ${rule.uid}")
                    Text("Grant: ${rule.durationText()}")
                    Text("Expiry: " + when {
                        rule.once -> "after one use"
                        rule.expiresAt > 0 -> untilText(rule.expiresAt)
                        else -> "no expiry (revoke manually)"
                    })
                    Text("Module overlay: ${if (hidden) "hidden from this app" else "visible"}")
                    Text("Last access in loaded audit view: $lastSeen")
                    Text("Permission summary: standard root grant only; app-specific integration is not implied.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("Umount modules", Modifier.weight(1f))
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
                    OutlinedButton(onClick = { controller.deny(rule.uid, rule.pkg); detailRule = null },
                        enabled = !state.busy) { Text("Deny") }
                    Spacer(Modifier.width(8.dp))
                    OutlinedButton(onClick = { controller.revoke(rule.uid); detailRule = null },
                        enabled = !state.busy) { Text("Revoke") }
                }
            },
            dismissButton = { TextButton(onClick = { detailRule = null }) { Text("Close") } },
        )
    }
    SectionCard("Refused apps (from the audit log)") {
        if (snapshot.serviceDown) {
            Text("No live service — nothing to show.", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else if (snapshot.refused.isEmpty()) {
            Text("No refused app without a rule.", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            snapshot.refused.forEach { request ->
                Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                    Text(labelFor(context, request.pkg), fontWeight = FontWeight.Medium, fontSize = 14.sp)
                    Text("${request.pkg} · uid ${request.uid}", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(6.dp))
                    Row {
                        Button(onClick = { controller.grant(request.uid, request.pkg) }, enabled = !state.busy) {
                            Text("Grant")
                        }
                        Spacer(Modifier.width(8.dp))
                        OutlinedButton(onClick = { controller.deny(request.uid, request.pkg) }, enabled = !state.busy) {
                            Text("Deny")
                        }
                    }
                }
                HorizontalDivider(Modifier.padding(vertical = 6.dp))
            }
        }
    }
    Spacer(Modifier.height(12.dp))

    SectionCard("Sessions") {
        InfoRow("Manager session", when {
            snapshot.serviceDown -> "Unavailable"
            state.sessionId == null -> "Not open"
            else -> "#${state.sessionId} (${state.sessionPkg})"
        })
        if (state.sessionId == null) {
            Button(onClick = { controller.openSession() }, enabled = !state.busy && !snapshot.serviceDown) {
                Text("Open manager session")
            }
        }
        Spacer(Modifier.height(6.dp))
        if (snapshot.serviceDown || snapshot.sessions.isEmpty()) {
            val detail = when {
                snapshot.serviceDown -> "Session list unavailable."
                snapshot.moduleError != null && state.sessionId == null -> "Could not read the session list."
                else -> "No open sessions."
            }
            Text(detail, style = MaterialTheme.typography.bodyMedium)
        } else {
            snapshot.sessions.forEach { session: SessionInfo ->
                Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("session #${session.id} · ${session.pkg}", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                        Text("uid ${session.uid} · open", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    OutlinedButton(onClick = { controller.closeSession(session.id) }, enabled = !state.busy) {
                        Text("Close")
                    }
                }
            }
        }
    }
}

@Composable
private fun AuthorizedApp(
    rule: PolicyRule,
    label: String,
    state: UiState,
    controller: ManagerController,
    onDetails: (PolicyRule) -> Unit = {},
) {
    SectionCard(null) {
        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            PackageIcon(rule.pkg)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(label, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text(
                    "${rule.pkg} · uid ${rule.uid} · ${rule.durationText()}",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            TextButton(onClick = { onDetails(rule) }) { Text("Details") }
            OutlinedButton(onClick = { controller.revoke(rule.uid) }, enabled = !state.busy) { Text("Revoke") }
        }
        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Umount modules", fontWeight = FontWeight.Medium, fontSize = 14.sp)
                Text(
                    "Hide the module overlay from this app (provider deny-list)",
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

// ------------------------------------------------------------------ Modules

@Composable
private fun ModulesScreen(state: UiState, controller: ManagerController) {
    val snapshot = state.snapshot
    val context = LocalContext.current
    ServiceBanner(snapshot) { controller.refresh() }
    val metamodules = snapshot.modules.filter { it.enabled && it.metamodule }
    val pendingRemovals = snapshot.modules.filter { it.removePending }
    if (!snapshot.serviceDown && metamodules.size > 1) {
        SectionCard("Metamodule conflict") {
            Text("Multiple metamodules are enabled: ${metamodules.joinToString { it.id }}. Keep one enabled before booting with modules.",
                color = MaterialTheme.colorScheme.error)
        }
    }
    if (!snapshot.serviceDown && pendingRemovals.isNotEmpty()) {
        SectionCard("Pending changes") {
            Text("Removal pending for next service start: ${pendingRemovals.joinToString { it.id }}. Open a module to restore it.")
        }
    }
    val sessionId = state.sessionId
    val canEdit = !snapshot.serviceDown && sessionId != null && snapshot.moduleError == null && !state.busy
    var pendingRemoval by remember { mutableStateOf<String?>(null) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) {
            controller.installModules(uris.map { uri ->
                { context.contentResolver.openInputStream(uri) }
            })
        }
    }

    val status = when {
        snapshot.serviceDown -> "Connect to the service to view modules."
        snapshot.moduleError != null -> snapshot.moduleError
        sessionId == null -> "Open a manager session to view and manage packages."
        snapshot.modules.isEmpty() -> "No packages installed."
        else -> null
    }
    if (status != null) {
        SectionCard(null) { Text(status) }
    } else if (sessionId != null) {
        ModuleBrowser(snapshot.modules, sessionId, controller::moduleDetail) { row ->
            val module = row.module
            val detail = row.detail
            val title = row.title
            val actionsEnabled = canEdit && module.enabled && !module.removePending
            SectionCard(null) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                        if (title != module.id) {
                            Text(module.id, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
                        }
                        if (module.metamodule) {
                            Text("Metamodule · provides the module mount", fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.primary)
                        }
                        Text(
                            when {
                                module.removePending -> "Removal pending"
                                module.enabled -> "Enabled"
                                module.state == "disabled" -> "Disabled"
                                else -> module.state
                            },
                            color = if (module.enabled) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.labelMedium,
                        )
                        val author = detail?.author?.takeIf { it.isNotBlank() }
                        Text(
                            "Version ${row.version}" +
                                (author?.let { " · $it" } ?: ""),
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
                        if (module.metamodule) {
                            Text("Metamodule · metamount.sh", color = MaterialTheme.colorScheme.primary)
                        }
                        if (module.isZygisk) {
                            Text("Zygisk provider · late-load", color = MaterialTheme.colorScheme.primary)
                        }
                        if (module.isZygiskLegacyProvider) {
                            Text("Legacy Zygisk provider", color = MaterialTheme.colorScheme.error)
                        }
                    }
                    Switch(
                        checked = module.enabled,
                        enabled = canEdit && !module.removePending,
                        onCheckedChange = { controller.setModuleEnabled(module.id, it) },
                        modifier = Modifier.semantics { contentDescription = "Enable ${module.id}" },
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
                            Icon(
                                Icons.Outlined.Terminal,
                                contentDescription = "Run action ${module.id}",
                            )
                        }
                    }
                    if (module.hasWebroot) {
                        TextButton(
                            onClick = { controller.openModuleWebUI(module.id) },
                            enabled = actionsEnabled,
                        ) {
                            Icon(
                                Icons.AutoMirrored.Outlined.Wysiwyg,
                                contentDescription = "Open WebUI ${module.id}",
                            )
                            Spacer(Modifier.width(6.dp))
                            Text("WebUI")
                        }
                    }
                    if (module.removePending) {
                        OutlinedButton(
                            onClick = { controller.restoreModule(module.id) },
                            enabled = canEdit,
                        ) { Text("Restore") }
                    } else {
                        OutlinedButton(
                            onClick = { pendingRemoval = module.id },
                            enabled = canEdit,
                        ) { Text("Remove") }
                    }
                }
            }
        }
    }
    SectionCard("Manage modules") {
        Spacer(Modifier.height(8.dp))
        Button(
            onClick = { picker.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream")) },
            enabled = canEdit,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text("Install session package(s) (.zip)")
        }
        Text(
            "Up to 128 MiB per package. Multiple selected packages install sequentially; each package is validated first.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(8.dp))
        OutlinedButton(
            onClick = { if (sessionId == null) controller.openSession() else controller.closeSession(sessionId) },
            enabled = !state.busy && !snapshot.serviceDown,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(if (sessionId == null) "Open manager session" else "Close session #$sessionId")
        }
    }
    Spacer(Modifier.height(12.dp))

    SectionCard("Kernel modules") {
        val inventory = snapshot.kernel
        InfoRow("Kernel release", inventory.release ?: "Unavailable")
        val modules = inventory.modules
        InfoRow("Loaded modules", when {
            modules == null -> "Inventory unavailable"
            modules.isEmpty() -> "None reported by /proc/modules"
            else -> "${modules.size} reported by /proc/modules"
        })
        if (!modules.isNullOrEmpty()) {
            Text(modules.joinToString("\n"), style = MaterialTheme.typography.bodySmall)
        }
        Spacer(Modifier.height(8.dp))
        Text(
            "Read-only inventory. For a signed-module test on a supported kernel, compare this list before and after loading.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (modules != null) {
            TextButton(onClick = {
                val clipboard = context.getSystemService(ClipboardManager::class.java)
                val text = listOf("Kernel: ${inventory.release ?: "unavailable"}", "Loaded modules: ${modules.size}")
                    .plus(modules).joinToString("\n")
                clipboard?.setPrimaryClip(ClipData.newPlainText("Kernel module inventory", text))
            }) { Text("Copy inventory") }
        }
    }
    pendingRemoval?.let { id ->
        AlertDialog(
            onDismissRequest = { pendingRemoval = null },
            title = { Text("Remove $id?") },
            text = { Text("This marks the package for removal at the next root service start. You can restore it until then.") },
            confirmButton = {
                TextButton(
                    enabled = canEdit,
                    onClick = {
                        pendingRemoval = null
                        controller.removeModule(id)
                    },
                ) { Text("Remove") }
            },
            dismissButton = { TextButton(onClick = { pendingRemoval = null }) { Text("Cancel") } },
        )
    }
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
    var webView by remember { mutableStateOf<WebView?>(null) }
    var pendingFiles by remember { mutableStateOf<ValueCallback<Array<Uri>>?>(null) }
    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        pendingFiles?.onReceiveValue(uris.toTypedArray())
        pendingFiles = null
    }
    val webHistory = remember { mutableListOf(PhantomWebroot.BASE_URL) }
    BackHandler {
        val current = webView
        if (current != null && webHistory.size > 1) {
            webHistory.removeAt(webHistory.lastIndex)
            current.loadUrl(webHistory.last())
        } else {
            controller.closeModuleWebUI()
        }
    }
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
                    title = { Text("WebUI · $id", fontWeight = FontWeight.SemiBold) },
                    navigationIcon = {
                        IconButton(onClick = { controller.closeModuleWebUI() }) {
                            Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Close WebUI")
                        }
                    },
                    actions = {
                        TextButton(onClick = { controller.closeModuleWebUI() }) { Text("Close") }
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
                Text(error, Modifier.padding(16.dp))
            } else {
                AndroidView(
                    factory = { ctx ->
                        WebView(ctx).apply {
                            webView = this
                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            settings.allowFileAccess = false
                            settings.allowContentAccess = false
                            settings.allowFileAccessFromFileURLs = false
                            settings.allowUniversalAccessFromFileURLs = false
                            settings.mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW
                            addJavascriptInterface(
                                ModuleWebUiBridge(
                                    context = ctx,
                                    webView = this,
                                    controller = controller,
                                    moduleId = id,
                                    fallback = snapshot.modules.find { it.id == id },
                                    onFullScreen = { enabled ->
                                        activity?.window?.let { setSystemBarsHidden(it, enabled) }
                                    },
                                    onInsets = { enabled -> controller.setModuleWebUiInsets(enabled) },
                                    debugLogging = appearance.webUiDebugLogging,
                                ),
                                "ksu",
                            )
                            setDownloadListener { _, _, _, _, _ ->
                                Toast.makeText(ctx, "Downloads from module WebUI are not supported; no file was saved.", Toast.LENGTH_LONG).show()
                            }
                            webViewClient = object : WebViewClient() {
                                override fun doUpdateVisitedHistory(
                                    view: WebView?,
                                    url: String?,
                                    isReload: Boolean,
                                ) {
                                    if (url == null || isReload) return
                                    val existing = webHistory.indexOfLast { it == url }
                                    if (existing >= 0) {
                                        while (webHistory.size > existing + 1) {
                                            webHistory.removeAt(webHistory.lastIndex)
                                        }
                                    } else {
                                        webHistory.add(url)
                                    }
                                }

                                override fun shouldOverrideUrlLoading(
                                    view: WebView?,
                                    request: WebResourceRequest?,
                                ): Boolean {
                                    val url = request?.url?.toString() ?: return true
                                    return when (PhantomWebroot.navigationAction(url)) {
                                        NavigationAction.ALLOW -> false
                                        NavigationAction.OPEN_EXTERNAL -> {
                                            Log.i("PhantomWebUI", "external navigation $id -> $url")
                                            try {
                                                ctx.startActivity(
                                                    Intent(Intent.ACTION_VIEW, Uri.parse(url))
                                                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                                )
                                            } catch (e: Exception) {
                                                Log.w("PhantomWebUI", "cannot open external URL: ${e.message}")
                                            }
                                            true
                                        }
                                        NavigationAction.BLOCK -> {
                                            Log.w("PhantomWebUI", "blocked navigation $id -> $url")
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
                                        Log.w("PhantomWebUI", "blocked request $id -> ${url ?: "null"}")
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
        }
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
                title = { Text("Action · $id", fontWeight = FontWeight.SemiBold) },
                navigationIcon = {
                    IconButton(onClick = { controller.closeModuleAction() }) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Close action")
                    }
                },
                actions = {
                    TextButton(onClick = { controller.closeModuleAction() }) { Text("Close") }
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
                    Text("Running action.sh…", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Spacer(Modifier.height(12.dp))
            }
            state.actionExit?.let { exit ->
                Text(
                    "Exit code $exit",
                    fontWeight = FontWeight.SemiBold,
                    color = if (exit == 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                )
                Spacer(Modifier.height(8.dp))
            }
            state.actionError?.let { error ->
                Text(error, color = MaterialTheme.colorScheme.error)
                Spacer(Modifier.height(8.dp))
            }
            Text(
                state.actionOutput ?: if (state.actionRunning) "" else "No output.",
                fontFamily = FontFamily.Monospace,
                fontSize = 12.sp,
            )
        }
    }
}

// -------------------------------------------------------------- Diagnostics

@Composable
private fun DiagnosticsScreen(state: UiState, controller: ManagerController) {
    val snapshot = state.snapshot
    val context = LocalContext.current
    val appearance = remember(context) { AppearancePreferences(context) }
    var webUiDebug by remember { mutableStateOf(appearance.webUiDebugLogging) }
    var archive by remember { mutableStateOf<String?>(null) }
    ServiceBanner(snapshot) { controller.refresh() }

    SectionCard("Live device facts") {
        if (snapshot.serviceDown) {
            Text("Root service status unavailable — diagnostics cannot be read.", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            InfoRow(
                "SELinux",
                snapshot.selinux,
                if (snapshot.selinuxState.effectivePermissive) MaterialTheme.colorScheme.error
                else MaterialTheme.colorScheme.onSurface,
            )
            InfoRow("srmd uid", snapshot.diag?.euid?.toString() ?: "unknown")
            InfoRow("Client UID", snapshot.actorUid.takeIf { it >= 0 }?.toString() ?: "Unavailable")
            InfoRow(
                "GhostLock session",
                if (snapshot.sessionLive) "Active" + snapshot.sessionPid.takeIf { it.isNotBlank() }
                    ?.let { " · service PID $it" }.orEmpty() else "Inactive",
                if (snapshot.sessionLive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            InfoRow("sessions", snapshot.diag?.sessions?.toString() ?: snapshot.sessions.size.toString())
            val probe = snapshot.probe
            InfoRow("mount probe", when {
                probe == null -> "no result"
                probe.refused -> "refused: ${probe.why}"
                else -> "mounted=${probe.mounted} skipped=${probe.skipped}"
            }, if (probe?.refused == true) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
            InfoRow("db", snapshot.diag?.db ?: "-")
            InfoRow("session ttl", snapshot.diag?.ttl?.toString() ?: "-")
        }
    }
    Spacer(Modifier.height(12.dp))

    DeviceControls(state, controller)
    Spacer(Modifier.height(12.dp))

    SectionCard("Developer diagnostics") {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("WebUI debug logging", fontWeight = FontWeight.Medium)
                Text("Off by default. Enables console, asset and command logs for module WebUI.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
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

    SectionCard("Zygisk injection") {
        val zygisk = snapshot.zygisk
        val zs = zygisk.status
        if (snapshot.serviceDown) {
            Text(
                "Root service status unavailable — Zygisk injection state cannot be read.",
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            ProviderStatus(snapshot, detailed = true)
            InfoRow(
                "SELinux effective permission",
                snapshot.selinuxState.display,
                if (zygisk.selinuxEffectivePermissive) MaterialTheme.colorScheme.error
                else MaterialTheme.colorScheme.onSurface,
            )
            if (!zygisk.rootExecAvailable) {
                InfoRow(
                    "Root executor",
                    "Unavailable — srmd needs the root executor to start or stop Zygisk",
                    MaterialTheme.colorScheme.error,
                )
            }
            if (zygisk.detail.isNotBlank()) {
                InfoRow("Detail", zygisk.detail, MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (zygisk.legacyProviders.isNotEmpty()) {
                InfoRow(
                    "Legacy providers",
                    zygisk.legacyProviders.joinToString(", ") + " · no late-load.sh (skipped)",
                    MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (zs.available) {
                InfoRow("Monitor", "${zs.monitorStatus.ifEmpty { "-" }} · socket ${zs.monitorSocket.ifEmpty { "-" }}")
                InfoRow("Zygote 64", zs.zygote64Status.ifEmpty { "-" } + zs.zygote64Pid.takeIf { it.isNotEmpty() }?.let { " · pid $it" }.orEmpty())
                if (zs.zygote32Pid.isNotEmpty()) InfoRow("Zygote 32", "pid ${zs.zygote32Pid}")
                InfoRow("Daemon 64", zs.daemon64Status.ifEmpty { "-" })
                if (zs.initTracerPid.isNotEmpty()) InfoRow("Init tracer pid", zs.initTracerPid)
                if (zs.initAgent.isNotEmpty()) InfoRow("Init agent", zs.initAgent)
                if (zs.rootImplementation.isNotEmpty()) InfoRow("Root implementation", zs.rootImplementation)
                if (zs.version.isNotEmpty()) InfoRow("Provider version", zs.version)
                val names = zs.moduleNames
                val count = zs.modulesCount.toIntOrNull()?.takeIf { it >= 0 }
                if (count != null || names.isNotEmpty()) {
                    InfoRow(
                        "Modules reported by provider",
                        listOfNotNull(count?.toString(), names.takeIf { it.isNotEmpty() }?.joinToString())
                            .joinToString(" · "),
                    )
                }
            }
            if (zygisk.umountPackages.isNotEmpty()) {
                InfoRow(
                    "Umount modules for",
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
                    Text(if (zygisk.injected) "Re-run Zygisk" else "Start Zygisk")
                }
                OutlinedButton(
                    enabled = !state.busy && zygisk.canStop && zygisk.rootExecAvailable,
                    onClick = { controller.stopZygiskInjection() },
                ) {
                    Text("Stop Zygisk")
                }
            }
            Spacer(Modifier.height(6.dp))
            Text(
                "Start runs one srmd transaction (srm zygisk start): validate firmware and the root session, " +
                    "select one compatible provider adapter, merge and validate its sepolicy.rule, apply the " +
                    "effective-permissive policy, mount the module overlay, start the provider and wait for bounded " +
                    "confirmation. Failure rolls back the provider and overlay. The supervisor tracks monitor, daemon, " +
                    "Zygote PID and SELinux state. Set Umount modules on an app to hide the overlay from that app.",
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
    Spacer(Modifier.height(12.dp))

    SectionCard("BPF trace diagnostic") {
        val bpf = snapshot.bpfDiag
        if (snapshot.serviceDown) {
            Text(
                "Root service status unavailable — the BPF diagnostic cannot be read.",
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            InfoRow(
                "State",
                when {
                    bpf.running -> "running · pid ${bpf.pid}"
                    bpf.failed -> "error · ${bpf.error.ifBlank { "unknown" }}"
                    else -> "stopped"
                },
                when {
                    bpf.running -> MaterialTheme.colorScheme.primary
                    bpf.failed -> MaterialTheme.colorScheme.error
                    else -> MaterialTheme.colorScheme.onSurface
                },
            )
            InfoRow("Helper", if (bpf.helperPresent) "installed" else "not installed")
            InfoRow("Samples", "${bpf.samples} total · ${bpf.matches} own getuid")
            if (bpf.lastComm.isNotEmpty()) {
                InfoRow(
                    "Last sample",
                    "syscall ${bpf.lastSyscall} · pid ${bpf.lastPid} · tid ${bpf.lastTid} · ${bpf.lastComm}",
                )
            }
            Text(
                "Read-only tracepoint raw_syscalls:sys_enter on CPU 0. The helper reads the current task name with " +
                    "probe_read and sends it through a perf ring buffer. Stop removes the helper and closes its kernel objects.",
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    enabled = !state.busy && !bpf.running && bpf.helperPresent,
                    onClick = { controller.startBpfDiag() },
                ) { Text("Start") }
                OutlinedButton(
                    enabled = !state.busy && bpf.running,
                    onClick = { controller.stopBpfDiag() },
                ) { Text("Stop") }
            }
        }
    }
    Spacer(Modifier.height(12.dp))

    SectionCard("Diagnostics archive") {
        Text(
            "Redacted preview with build identity, device facts, service state, capabilities, inventory counts and errors. It works while the service is offline.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Button(onClick = {
            archive = DiagnosticsArchive.build(
                appVersion = BuildConfig.VERSION_NAME,
                appVersionCode = BuildConfig.VERSION_CODE,
                deviceModel = Build.MODEL,
                androidRelease = Build.VERSION.RELEASE,
                sdkInt = Build.VERSION.SDK_INT,
                snapshot = snapshot,
                catalogSupported = supportsCatalog(Build.MODEL, snapshot.kernel.release.orEmpty()),
            )
        }) { Text("Preview redacted archive") }
    }
    archive?.let { text ->
        AlertDialog(
            onDismissRequest = { archive = null },
            title = { Text("Diagnostics preview") },
            text = {
                SelectionContainer {
                    Text(text, Modifier.verticalScroll(rememberScrollState()), fontFamily = FontFamily.Monospace, fontSize = 11.sp)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val send = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_SUBJECT, "PhantomSU diagnostics")
                        putExtra(Intent.EXTRA_TEXT, text)
                    }
                    runCatching { context.startActivity(Intent.createChooser(send, "Share diagnostics")) }
                }) { Text("Share") }
            },
            dismissButton = { TextButton(onClick = { archive = null }) { Text("Close") } },
        )
    }
    Spacer(Modifier.height(12.dp))

    AuditLog(snapshot)
}

@Composable
private fun AboutScreen(state: UiState) {
    val scope = rememberCoroutineScope()
    val uriHandler = LocalUriHandler.current
    var checking by remember { mutableStateOf(false) }
    var checkJob by remember { mutableStateOf<Job?>(null) }
    var updateResult by remember { mutableStateOf<UpdateResult?>(null) }
    SectionCard("Root service") {
        InfoRow("Connection", ServiceText.headline(state.snapshot.service))
        val ttl = state.snapshot.diag?.takeUnless { state.snapshot.serviceDown }?.ttl
        InfoRow("Session timeout", ttl?.let { "$it seconds" } ?: "Unavailable")
    }
    Spacer(Modifier.height(12.dp))

    SectionCard("About PhantomSU") {
        InfoRow("App version", "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
        InfoRow("Manager UID", android.os.Process.myUid().toString())
        InfoRow("ABI list", android.os.Build.SUPPORTED_ABIS.joinToString())
        InfoRow("Backend", "SRM userspace service")
        Spacer(Modifier.height(8.dp))
        Text(
            "Enabled packages are visible inside managed SRM sessions. Sessions end at reboot. " +
                "The audited stock SM-G986U1 firmware requires trusted signatures for kernel modules.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    Spacer(Modifier.height(12.dp))
    SectionCard("Manager updates") {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                enabled = !checking,
                onClick = {
                    checking = true
                    updateResult = null
                    checkJob = scope.launch {
                        try {
                            updateResult = UpdateChecker.check(BuildConfig.VERSION_NAME)
                        } finally {
                            checking = false
                        }
                    }
                },
            ) { Text(if (checking) "Checking…" else "Check for updates") }
            if (checking) TextButton(onClick = { checkJob?.cancel(); checkJob = null }) { Text("Cancel") }
        }
        updateResult?.let { result ->
            Text(result.message, color = if (result.state == com.srm.manager.data.UpdateState.OFFLINE ||
                result.state == com.srm.manager.data.UpdateState.MISSING_METADATA)
                MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
            result.latest?.releaseUrl?.let { url ->
                TextButton(onClick = { uriHandler.openUri(url) }) { Text("Open release page") }
            }
            if (!result.latest?.notes.isNullOrBlank()) {
                Text(result.latest?.notes.orEmpty(), style = MaterialTheme.typography.bodySmall)
            }
        }
        Text(
            "Temporary test builds are not upgrade-compatible unless the signing certificate matches. " +
                "The Android installer verifies package identity, version and signer compatibility.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private data class AppChoice(val name: String, val pkg: String, val uid: Int, val system: Boolean)

@Suppress("DEPRECATION")
private fun installedChoices(context: Context): List<AppChoice> {
    val pm = context.packageManager
    if (android.os.Process.myUid() !in 10000..19999) return emptyList()
    return pm.getInstalledApplications(0).filter {
        it.uid in 10000..19999 && it.uid != android.os.Process.myUid() &&
            pm.getPackagesForUid(it.uid)?.singleOrNull() == it.packageName
    }.map {
        AppChoice(it.loadLabel(pm).toString(), it.packageName, it.uid,
            it.flags and ApplicationInfo.FLAG_SYSTEM != 0)
    }.sortedBy { it.name.lowercase() }
}

@Composable
private fun AppPicker(state: UiState, controller: ManagerController, close: () -> Unit) {
    val context = LocalContext.current
    var revision by remember { mutableStateOf(0) }
    var query by rememberSaveable { mutableStateOf("") }
    var system by rememberSaveable { mutableStateOf(false) }
    var chosen by remember { mutableStateOf<AppChoice?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val apps by produceState<List<AppChoice>?>(null, context, revision) {
        value = null
        try {
            value = withContext(Dispatchers.IO) { installedChoices(context) }
        } catch (e: java.util.concurrent.CancellationException) {
            throw e
        } catch (e: RuntimeException) {
            error = "Could not read installed apps. Try refreshing."
            value = emptyList()
        }
    }
    val app = chosen
    val snapshot = state.snapshot
    if (app != null) {
        AlertDialog(onDismissRequest = { chosen = null },
            title = { Text("Allow permanent access?") },
            text = { Text("${app.name}\n${app.pkg}\nUID ${app.uid}\n\nThis allows root requests through PhantomSU until revoked. Standard su support is confirmed only for the single test app, not for every app; verify this app separately.") },
            dismissButton = { TextButton(onClick = { chosen = null }) { Text("Cancel") } },
            confirmButton = {
                Button(enabled = !state.busy && !snapshot.serviceDown && snapshot.sessionLive &&
                    snapshot.policy.none { it.uid == app.uid }, onClick = {
                    val current = runCatching {
                        context.packageManager.getPackagesForUid(app.uid)?.singleOrNull()
                    }.getOrNull()
                    if (current == app.pkg) {
                        controller.grant(app.uid, app.pkg)
                        close()
                    } else {
                        chosen = null
                        error = "App identity changed. Select the app again."
                        revision++
                    }
                }) { Text("Allow") }
            })
        return
    }
    androidx.compose.ui.window.Dialog(onDismissRequest = close,
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("Superuser", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                    TextButton(onClick = { error = null; revision++; controller.refresh() }) { Text("Refresh") }
                    TextButton(onClick = close) { Text("Close") }
                }
                OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text("Search apps, packages or UIDs") })
                FilterChip(selected = system, onClick = { system = !system }, label = { Text("Show system apps") })
                Text("Only Android user 0 apps are listed; work profiles are not supported by this backend.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                if (snapshot.serviceDown || !snapshot.sessionLive) Text("A live root session is required to change access.")
                val matches = remember(apps, query, system) {
                    apps?.filter { (system || !it.system) &&
                        "${it.name} ${it.pkg} ${it.uid}".contains(query.trim(), true) }
                }
                if (matches == null) CircularProgressIndicator()
                else if (matches.isEmpty()) Text("No eligible apps found")
                else LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(matches, key = { it.pkg }) { item ->
                        val existing = snapshot.policy.any { it.uid == item.uid }
                        Surface(onClick = { chosen = item },
                            enabled = !existing && !state.busy && !snapshot.serviceDown && snapshot.sessionLive,
                            shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surface) {
                            Row(Modifier.fillMaxWidth().padding(18.dp), verticalAlignment = Alignment.CenterVertically) {
                                PackageIcon(item.pkg)
                                Spacer(Modifier.width(14.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(item.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                                    Text(item.pkg, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Text("UID ${item.uid}" + if (existing) " · Manage on Superuser page" else "",
                                        style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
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
    if (bitmap == null) Spacer(Modifier.size(42.dp))
    else Image(bitmap, contentDescription = null, modifier = Modifier.size(42.dp))
}
