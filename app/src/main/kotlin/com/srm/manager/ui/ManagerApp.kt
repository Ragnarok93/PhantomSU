package com.srm.manager.ui

import android.app.Activity
import android.content.ContextWrapper
import android.view.View
import android.view.Window
import android.view.WindowManager
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.ghostlock.app.ui.LocalNavigate
import androidx.activity.compose.BackHandler
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.FilterChip
import androidx.compose.runtime.produceState
import android.content.pm.ApplicationInfo
import android.util.Log
import android.webkit.ConsoleMessage
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Switch
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.core.graphics.drawable.toBitmap
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Wysiwyg
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material3.Button
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScaffoldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.srm.manager.data.NavigationAction
import com.srm.manager.data.PhantomWebroot
import kotlinx.coroutines.runBlocking
import java.io.ByteArrayInputStream
import com.srm.manager.ManagerController
import com.srm.manager.UiState
import com.ghostlock.app.BuildConfig
import com.ghostlock.app.ui.LocalPhantomPage
import com.ghostlock.app.ui.PhantomPage
import com.ghostlock.app.ui.PhantomGroup
import com.ghostlock.app.ui.PhantomSuTheme
import com.srm.manager.data.ManagerSnapshot
import com.srm.manager.data.ModuleDetail
import com.srm.manager.data.PolicyRule
import com.srm.manager.data.ServiceState
import com.srm.manager.data.ServiceText
import com.srm.manager.data.SessionInfo
import com.srm.manager.data.SrmFormat
import com.srm.manager.data.ZygiskPhase
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// When hosted, inherit the one PhantomSU Material 3 theme.
@Composable
fun ManagerTheme(content: @Composable () -> Unit) {
    if (LocalPhantomPage.current != null) content() else PhantomSuTheme(content)
}

private enum class Page(val title: String, val glyph: String) {
    Superuser("Superuser", "👤"),
    Modules("Modules", "🧩"),
    Diagnostics("Diagnostics", "🩺"),
    About("About", "ℹ"),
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
                    title = { Text("SRM Manager", fontWeight = FontWeight.SemiBold) },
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
                            icon = { Text(item.glyph, fontSize = 18.sp) },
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
            CircularProgressIndicator(modifier = Modifier.width(18.dp), strokeWidth = 2.dp)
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
                live -> "Working"
                else -> "No active root session"
            }, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            val activeSessions = snapshot.sessions.count {
                it.pkg == state.sessionPkg && it.uid == snapshot.actorUid
            }
            Text(if (snapshot.serviceDown) ServiceText.detail(snapshot.service, snapshot.serviceDetail)
                else if (live) "PhantomSU · $activeSessions active session${if (activeSessions == 1) "" else "s"} · ${snapshot.requests.size} pending requests"
                else "PhantomSU · ${snapshot.requests.size} pending requests")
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
    val jb = snapshot.jailbreak
    SectionCard(null) {
        InfoRow("Manager version", "${BuildConfig.VERSION_NAME} · UID ${android.os.Process.myUid()}")
        InfoRow("Zygote access", when {
            snapshot.serviceDown || !jb.available -> "Unavailable"
            jb.zygoteAccessible -> "Available · pid ${jb.zygotePid} · ${jb.zygoteCtx}"
            else -> "Denied · maps=${jb.zygoteMaps} · ns=${jb.zygoteNs}"
        })
        val zygisk = snapshot.zygisk
        val zygiskTone = when (zygisk.phase) {
            ZygiskPhase.ACTIVE, ZygiskPhase.READY -> colors.primary
            ZygiskPhase.NEEDS_PERMISSIVE, ZygiskPhase.CONFLICT, ZygiskPhase.LEGACY_ONLY -> colors.error
            else -> colors.onSurface
        }
        InfoRow(
            "Zygisk injection",
            if (snapshot.serviceDown) "Unavailable" else zygisk.headline,
            zygiskTone,
        )
        if (zygisk.providerId.isNotEmpty()) {
            InfoRow(
                "Zygisk provider",
                zygisk.providerId + (if (zygisk.providerVersion.isNotBlank()) " · ${zygisk.providerVersion}" else ""),
            )
        }
        val zs = zygisk.status
        if (zs.available) {
            InfoRow("Zygisk monitor", "${zs.monitorStatus.ifEmpty { "-" }} · socket ${zs.monitorSocket.ifEmpty { "-" }}")
            InfoRow("Zygisk zygote64", zs.zygote64Status.ifEmpty { "-" })
            InfoRow("Zygisk daemon64", zs.daemon64Status.ifEmpty { "-" })
            if (zs.initAgent.isNotEmpty()) InfoRow("Zygisk init agent", zs.initAgent)
            if (zs.rootImplementation.isNotEmpty()) InfoRow("Zygisk root impl", zs.rootImplementation)
            if (zs.loadedModuleCount > 0 || zs.moduleNames.isNotEmpty()) {
                InfoRow(
                    "Zygisk modules",
                    buildString {
                        append(zs.loadedModuleCount)
                        if (zs.moduleNames.isNotEmpty()) append(" · ").append(zs.moduleNames.joinToString(", "))
                    },
                )
            }
        }
        if (zygisk.selinuxEffectivePermissive && zygisk.providerId.isNotEmpty()) {
            InfoRow("Zygisk SELinux", "effective permissive · zygote domain covered")
        }
        InfoRow("Android version", "${android.os.Build.VERSION.RELEASE} (${android.os.Build.VERSION.SDK_INT})")
        InfoRow("ABI list", android.os.Build.SUPPORTED_ABIS.joinToString())
        InfoRow("SELinux", if (snapshot.serviceDown) "Unavailable" else snapshot.selinux)
        TextButton(onClick = { controller.refresh() }, enabled = !state.busy) { Text("Refresh status") }
    }
    /* SELinux is device-wide, so the control sits here and is inert until the
     * root service is reachable. The value shown is what the device reports
     * after the attempt (srmd's `selinux` op answers with it), so a refused
     * write leaves the old mode on screen and the message names the failure. */
    SectionCard("SELinux") {
        InfoRow("Mode", snapshot.selinux)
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
        if (jb.active && !jb.policySaved) {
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
        Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
        Text(value, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = tone)
    }
}

@Composable
private fun ServiceBanner(snapshot: ManagerSnapshot, onRetry: () -> Unit) {
    if (!snapshot.serviceDown) return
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

    var picking by rememberSaveable { mutableStateOf(false) }
    val navigate = LocalNavigate.current
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = { picking = true }) { Text("Choose app") }
        TextButton(onClick = { navigate(PhantomPage.Audit) }) { Text("SU log") }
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

    SectionCard("Denied apps (veto)") {
        if (snapshot.serviceDown) {
            Text("No live service — nothing to show.", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else if (snapshot.vetoes.isEmpty()) {
            Text(
                "No deny rules. A deny rule overrides every grant for that app, timed or one use.",
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            snapshot.vetoes.forEach { rule: PolicyRule ->
                Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                    Text(labelFor(context, rule.pkg), fontWeight = FontWeight.Medium, fontSize = 14.sp)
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

    val active = currentGrants(snapshot)
    if (snapshot.serviceDown || active.isEmpty()) SectionCard("Authorized apps") {
        if (snapshot.serviceDown) {
            Text("Authorized app list unavailable.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            Text("No authorized apps.", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    } else {
        active.forEach { rule ->
            SectionCard(null) {
                Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    PackageIcon(rule.pkg)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(labelFor(context, rule.pkg), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Text(
                            "${rule.pkg} · uid ${rule.uid} · ${rule.durationText()}",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    OutlinedButton(onClick = { controller.revoke(rule.uid) }, enabled = !state.busy) { Text("Revoke") }
                }
            }
        }
    }
    Spacer(Modifier.height(12.dp))

    val inactive = snapshot.authorized.filter { rule ->
        active.none { it.uid == rule.uid && it.pkg == rule.pkg }
    }
    if (!snapshot.serviceDown && inactive.isNotEmpty()) SectionCard("Expired or blocked grants") {
        inactive.forEach { rule ->
            Text("${rule.pkg} · UID ${rule.uid} · ${rule.durationText()}")
            TextButton(onClick = { controller.revoke(rule.uid) }, enabled = !state.busy) {
                Text("Revoke rules for UID ${rule.uid}")
            }
        }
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
        InfoRow("Manager session", state.sessionId?.let { "#$it (${state.sessionPkg})" } ?: "not open")
        if (state.sessionId == null) {
            Button(onClick = { controller.openSession() }, enabled = !state.busy && !snapshot.serviceDown) {
                Text("Open manager session")
            }
        }
        Spacer(Modifier.height(6.dp))
        if (snapshot.sessions.isEmpty()) {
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

// ------------------------------------------------------------------ Modules

@Composable
private fun ModulesScreen(state: UiState, controller: ManagerController) {
    val snapshot = state.snapshot
    val context = LocalContext.current
    ServiceBanner(snapshot) { controller.refresh() }
    val sessionId = state.sessionId
    val canEdit = sessionId != null && snapshot.moduleError == null && !state.busy
    var pendingRemoval by remember { mutableStateOf<String?>(null) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            controller.installModule { context.contentResolver.openInputStream(uri) }
        }
    }

    var query by rememberSaveable { mutableStateOf("") }
    OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), singleLine = true,
        label = { Text("Search modules") })
    val status = when {
        snapshot.serviceDown -> "Connect to the service to view modules."
        snapshot.moduleError != null -> snapshot.moduleError
        sessionId == null -> "Open a manager session to view and manage packages."
        snapshot.modules.isEmpty() -> "No packages installed."
        else -> null
    }
    if (status != null) {
        SectionCard(null) { Text(status) }
    } else {
        val matches = snapshot.modules.filter { it.id.contains(query.trim(), ignoreCase = true) }
        if (matches.isEmpty()) Text("No matching modules")
        matches.forEach { module ->
            val actionsEnabled = canEdit && module.enabled && !module.removePending
            val detail by produceState<ModuleDetail?>(null, module.id, sessionId) {
                value = controller.moduleDetail(module.id)
            }
            val title = detail?.name?.takeIf { it.isNotBlank() } ?: module.id
            SectionCard(null) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                        if (title != module.id) {
                            Text(module.id, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
                        }
                        val author = detail?.author?.takeIf { it.isNotBlank() }
                        Text(
                            "Version ${detail?.version?.takeIf { it.isNotBlank() } ?: module.version}" +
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
                            Text("Zygisk provider (legacy, not started in late-load mode (KernelSU-Next parity))", color = MaterialTheme.colorScheme.error)
                        }
                    }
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
                            Text("Open")
                        }
                    }
                    Switch(
                        checked = module.enabled,
                        enabled = canEdit && !module.removePending,
                        onCheckedChange = { controller.setModuleEnabled(module.id, it) },
                        modifier = Modifier.semantics { contentDescription = "Enable ${module.id}" },
                    )
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(module.state, Modifier.weight(1f), color = MaterialTheme.colorScheme.primary)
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
            Text("Install session package (.zip)")
        }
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
    var webView by remember { mutableStateOf<WebView?>(null) }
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
        Box(Modifier.fillMaxSize().then(if (full) Modifier else Modifier.padding(padding))) {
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
                                ),
                                "ksu",
                            )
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
                                override fun onConsoleMessage(message: ConsoleMessage): Boolean {
                                    Log.i(
                                        "PhantomWebUI",
                                        "console $id: ${message.message()} " +
                                            "(${message.sourceId()}:${message.lineNumber()})",
                                    )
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
    ServiceBanner(snapshot) { controller.refresh() }

    SectionCard("Live device facts") {
        if (snapshot.serviceDown) {
            Text("Root service status unavailable — diagnostics cannot be read.", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            InfoRow("SELinux", snapshot.selinux, if (snapshot.selinux == "Enforcing" || snapshot.selinux.startsWith("Permissive")) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
            InfoRow("srmd uid", snapshot.diag?.euid?.toString() ?: "unknown")
            InfoRow("srm client uid", snapshot.actorUid.toString())
            InfoRow(
                "GhostLock session",
                if (snapshot.sessionLive) "live · client uid 0 · service pid ${snapshot.sessionPid}" else "not armed on this boot",
                if (snapshot.sessionLive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                "srmd never becomes uid 0: DEFEX kills foreign ELF execs at uid 0, so the daemon stays at uid 2000 " +
                    "and delegates privileged work to the GhostLock root client. A live session therefore shows up as " +
                    "the uid-0 *client*, not as a uid-0 daemon; while it is live srmd writes policy for another app's " +
                    "uid itself, after confirming through that same delegation that it can reach uid 0.",
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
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
            InfoRow(
                "State",
                zygisk.headline,
                when (zygisk.phase) {
                    ZygiskPhase.ACTIVE, ZygiskPhase.READY -> MaterialTheme.colorScheme.primary
                    ZygiskPhase.NEEDS_PERMISSIVE, ZygiskPhase.CONFLICT,
                    ZygiskPhase.LEGACY_ONLY, ZygiskPhase.DISABLED -> MaterialTheme.colorScheme.error
                    ZygiskPhase.UNSUPPORTED -> MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
            InfoRow("Detail", zygisk.detail)
            InfoRow(
                "SELinux effective permission",
                if (zygisk.selinuxEffectivePermissive) {
                    "Permissive · zygote domain covered (enforce=${snapshot.selinuxState.value.ifEmpty { "?" }})"
                } else {
                    "Not permissive · ${snapshot.selinux}"
                },
                if (zygisk.selinuxEffectivePermissive) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.error,
            )
            InfoRow(
                "Provider",
                when {
                    zygisk.providerId.isNotEmpty() ->
                        zygisk.providerId +
                            (if (zygisk.providerVersion.isNotBlank()) " · ${zygisk.providerVersion}" else "") +
                            (if (zygisk.conflict) " · conflict" else "")
                    else -> "none selected"
                },
                if (zygisk.conflict) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
            )
            if (zygisk.legacyProviders.isNotEmpty()) {
                InfoRow(
                    "Legacy providers",
                    zygisk.legacyProviders.joinToString(", ") + " · no late-load.sh (skipped)",
                    MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (zs.available) {
                InfoRow("Monitor", "${zs.monitorStatus.ifEmpty { "-" }} · socket ${zs.monitorSocket.ifEmpty { "-" }}")
                InfoRow("Zygote 64", zs.zygote64Status.ifEmpty { "-" })
                InfoRow("Daemon 64", zs.daemon64Status.ifEmpty { "-" })
                if (zs.initTracerPid.isNotEmpty()) InfoRow("Init tracer pid", zs.initTracerPid)
                if (zs.initAgent.isNotEmpty()) InfoRow("Init agent", zs.initAgent)
                if (zs.rootImplementation.isNotEmpty()) InfoRow("Root implementation", zs.rootImplementation)
                if (zs.version.isNotEmpty()) InfoRow("Provider version", zs.version)
                if (zs.loadedModuleCount > 0 || zs.moduleNames.isNotEmpty()) {
                    InfoRow(
                        "Modules mounted for zygote",
                        buildString {
                            append(zs.loadedModuleCount)
                            if (zs.moduleNames.isNotEmpty()) append(" · ").append(zs.moduleNames.joinToString(", "))
                        },
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            Button(
                enabled = !state.busy && zygisk.canInject,
                onClick = { controller.startZygiskInjection() },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(if (zygisk.injected) "Re-run Zygisk injection" else "Start Zygisk injection")
            }
            Spacer(Modifier.height(6.dp))
            Text(
                "Start runs the KernelSU-Next late-load path through srmd: load the effective-permissive policy " +
                    "(enforce=1, zygote and system_server domains permissive) with the provider sepolicy.rule, " +
                    "mount the module overlay, and run the provider's late-load.sh so its daemon injects zygote. " +
                    "Success is shown only after srm su reads zygote_64_status=injected from the provider.",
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

    AuditLog(snapshot)
}

@Composable
private fun AuditLog(snapshot: ManagerSnapshot) {
    val context = LocalContext.current
    SectionCard("Audit log") {
        Row {
            OutlinedButton(enabled = !snapshot.serviceDown, onClick = {
                val text = snapshot.audit.joinToString("\n") {
                    "${it.timestamp} uid=${it.uid} op=${it.op} ${it.decision} ${it.detail}"
                }
                val clip = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clip.setPrimaryClip(ClipData.newPlainText("srm audit", text))
            }) { Text("Copy audit log") }
        }
        Spacer(Modifier.height(8.dp))
        if (snapshot.serviceDown) {
            Text("Audit log unavailable while the service is disconnected.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else if (snapshot.audit.isEmpty()) {
            Text("No audit records visible.", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            var filter by rememberSaveable { mutableStateOf("") }
            OutlinedTextField(filter, { filter = it }, Modifier.fillMaxWidth(), singleLine = true,
                label = { Text("Search UID, PID, action or result") })
            val operations = remember(snapshot.audit) { snapshot.audit.map { it.op }.distinct().sorted() }
            var selected by rememberSaveable { mutableStateOf<String?>(null) }
            val operation = selected?.takeIf { it in operations }
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = operation == null, onClick = { selected = null }, label = { Text("All") })
                operations.forEach { op ->
                    FilterChip(selected = operation == op, onClick = { selected = op }, label = { Text(op) })
                }
            }
            val events = snapshot.audit.asReversed().filter {
                (operation == null || operation == it.op) &&
                    "${it.timestamp} ${it.uid} ${it.pid} ${it.op} ${it.decision} ${it.detail}".contains(filter.trim(), true)
            }
            if (events.isEmpty()) Text("No matching events")
            LazyColumn(modifier = Modifier.fillMaxWidth().height(320.dp)) {
                items(events) { entry ->
                    HorizontalDivider(Modifier.padding(vertical = 10.dp))
                    Text("${entry.op} · UID ${entry.uid} · PID ${entry.pid}", fontWeight = FontWeight.Bold)
                    Text(
                        "${entry.timestamp} · ${entry.decision} · ${entry.detail}",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun AboutScreen(state: UiState) {
    SectionCard("Root service") {
        InfoRow("Connection", "PhantomSU direct root gateway")
        InfoRow("Session timeout", state.snapshot.diag?.ttl?.let { "$it seconds (reported by SRM)" } ?: "Unavailable")
    }
    Spacer(Modifier.height(12.dp))

    SectionCard("About PhantomSU") {
        InfoRow("App version", BuildConfig.VERSION_NAME)
        InfoRow("Backend", "SRM userspace service")
        Spacer(Modifier.height(8.dp))
        Text(
            "Enabled packages are visible inside managed SRM sessions. Sessions end at reboot. " +
                "The audited stock SM-G986U1 firmware requires trusted signatures for kernel modules.",
            style = MaterialTheme.typography.bodyMedium,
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
            text = { Text("${app.name}\n${app.pkg}\nUID ${app.uid}\n\nThis allows root requests through PhantomSU until revoked. Apps that call standard su still require separate support.") },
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
