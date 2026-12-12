package com.srm.manager.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.material3.Button
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.srm.manager.ManagerController
import com.srm.manager.UiState
import com.ghostlock.app.BuildConfig
import com.ghostlock.app.ui.LocalPhantomPage
import com.ghostlock.app.ui.PhantomPage
import com.ghostlock.app.ui.PhantomGroup
import com.ghostlock.app.ui.PhantomSuTheme
import com.srm.manager.data.ManagerSnapshot
import com.srm.manager.data.PolicyRule
import com.srm.manager.data.ServiceState
import com.srm.manager.data.ServiceText
import com.srm.manager.data.SessionInfo
import com.srm.manager.data.SrmFormat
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
    if (hostPage != null) {
        LaunchedEffect(hostPage) { controller.refresh() }
        ManagerFeedback(state, controller)
        when (hostPage) {
            PhantomPage.Home -> ManagerOverview(state, controller)
            PhantomPage.Apps -> SuperuserScreen(state, controller)
            PhantomPage.Modules -> ModulesScreen(state, controller)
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
private fun ManagerOverview(state: UiState, controller: ManagerController) {
    val snapshot = state.snapshot
    SectionCard("Root service") {
        Text(
            when {
                snapshot.serviceDown -> ServiceText.headline(snapshot.service)
                snapshot.sessionLive -> "Root client session reported live"
                else -> "Service reachable; no live root session reported"
            },
            style = MaterialTheme.typography.titleMedium,
        )
        if (snapshot.serviceDown) {
            Text(ServiceText.detail(snapshot.service, snapshot.serviceDetail),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            InfoRow("Pending requests", snapshot.requests.size.toString())
            InfoRow("Authorized apps", snapshot.authorized.size.toString())
        }
        TextButton(onClick = { controller.refresh() }, enabled = !state.busy) { Text("Refresh status") }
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

    SectionCard("Authorized apps") {
        if (snapshot.serviceDown) {
            Text("Authorized app list unavailable.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else if (snapshot.authorized.isEmpty()) {
            Text("No authorized apps.", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            snapshot.authorized.forEach { rule: PolicyRule ->
                Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(labelFor(context, rule.pkg), fontWeight = FontWeight.Medium, fontSize = 14.sp)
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

    SectionCard("Session packages") {
        val status = when {
            snapshot.serviceDown -> "The package registry requires a connection to SRM."
            snapshot.moduleError != null -> snapshot.moduleError
            sessionId == null -> "Open a manager session to view and manage packages."
            snapshot.modules.isEmpty() -> "No packages installed."
            else -> null
        }
        status?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
        if (status == null) {
            snapshot.modules.forEach { module ->
                Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                    Text(module.id, fontWeight = FontWeight.Medium, fontSize = 14.sp)
                    Text("${module.state} · version ${module.version}", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(6.dp))
                    Row {
                        if (module.enabled) {
                            OutlinedButton(onClick = { controller.setModuleEnabled(module.id, false) }, enabled = canEdit) { Text("Disable") }
                        } else {
                            Button(onClick = { controller.setModuleEnabled(module.id, true) }, enabled = canEdit) { Text("Enable") }
                        }
                        Spacer(Modifier.width(8.dp))
                        OutlinedButton(onClick = { pendingRemoval = module.id }, enabled = canEdit) { Text("Remove") }
                    }
                }
                HorizontalDivider(Modifier.padding(vertical = 6.dp))
            }
        }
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
            text = { Text("This removes the package from the SRM registry.") },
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

// -------------------------------------------------------------- Diagnostics

@Composable
private fun DiagnosticsScreen(state: UiState, controller: ManagerController) {
    val snapshot = state.snapshot
    val context = LocalContext.current
    ServiceBanner(snapshot) { controller.refresh() }

    SectionCard("Live device facts") {
        if (snapshot.serviceDown) {
            Text("Root service status unavailable — diagnostics cannot be read.", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            InfoRow("SELinux", snapshot.selinux, if (snapshot.selinux == "Enforcing") MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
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
            LazyColumn(modifier = Modifier.fillMaxWidth().height(260.dp)) {
                items(snapshot.audit.takeLast(80).reversed()) { entry ->
                    Text(
                        "${entry.timestamp} ${entry.op} ${entry.decision} ${entry.detail}",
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
