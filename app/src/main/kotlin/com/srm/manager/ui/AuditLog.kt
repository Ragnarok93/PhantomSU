package com.srm.manager.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.os.PersistableBundle
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ghostlock.app.ui.PhantomGroup
import com.srm.manager.data.AuditEntry
import com.srm.manager.data.ManagerSnapshot

@Composable
internal fun AuditLog(snapshot: ManagerSnapshot) {
    PhantomGroup("Audit log") {
        when {
            snapshot.serviceDown -> Text("Audit log unavailable while the service is disconnected.")
            snapshot.audit.isEmpty() -> Text("No audit records visible.")
            else -> AuditRecords(snapshot.audit)
        }
    }
}

@Composable
private fun AuditRecords(records: List<AuditEntry>) {
    val context = LocalContext.current
    var query by rememberSaveable { mutableStateOf("") }
    var application by rememberSaveable { mutableStateOf("") }
    var timeWindow by rememberSaveable { mutableStateOf(0L) }
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    var newestFirst by rememberSaveable { mutableStateOf(true) }
    var inspecting by remember(records) { mutableStateOf<AuditEntry?>(null) }
    val operations = remember(records) { records.map { it.op }.distinct().sorted() }
    val operation = selected?.takeIf { it in operations }
    val nowSeconds = remember(records) { System.currentTimeMillis() / 1000L }
    val events = remember(records, query, application, timeWindow, operation, newestFirst, nowSeconds) {
        visibleEvents(records, query, operation, newestFirst).filter { entry ->
            val appNeedle = application.trim()
            (appNeedle.isEmpty() || entry.detail.contains(appNeedle, ignoreCase = true)) &&
                (timeWindow == 0L || entry.timestamp.toLongOrNull()?.let { nowSeconds - it <= timeWindow } ?: true)
        }
    }
    OutlinedTextField(
        value = query,
        onValueChange = { query = it },
        modifier = Modifier.fillMaxWidth(),
        singleLine = true,
        label = { Text("Search UID, PID, action or result") },
        trailingIcon = if (query.isEmpty()) null else {
            { TextButton(onClick = { query = "" }) { Text("Clear") } }
        },
    )
    OutlinedTextField(
        value = application,
        onValueChange = { application = it },
        modifier = Modifier.fillMaxWidth(),
        singleLine = true,
        label = { Text("Filter by application or detail") },
    )
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(selected = operation == null, onClick = { selected = null }, label = { Text("All") })
        operations.forEach { op ->
            FilterChip(selected = operation == op, onClick = { selected = op }, label = { Text(op) })
        }
    }
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(0L to "Any time", 3600L to "Last hour", 86400L to "Last 24 hours").forEach { (seconds, label) ->
            FilterChip(selected = timeWindow == seconds, onClick = { timeWindow = seconds }, label = { Text(label) })
        }
    }
    Text(
        "Showing the latest 200 lines loaded from audit.log. Older events or dropped lines are not shown; export or native retention may be needed.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        TextButton(onClick = { newestFirst = !newestFirst }, modifier = Modifier.weight(1f)) {
            Text(if (newestFirst) "Newest first" else "Oldest first")
        }
        TextButton(
            enabled = events.isNotEmpty(),
            modifier = Modifier.weight(1f),
            onClick = {
                val text = events.joinToString("\n") { it.auditLine() }
                val clip = ClipData.newPlainText("PhantomSU audit", text)
                // The literal key also works on Android 12, before the public constant.
                clip.description.extras = PersistableBundle().apply {
                    putBoolean("android.content.extra.IS_SENSITIVE", true)
                }
                context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(clip)
            },
        ) { Text("Copy results (${events.size})") }
        TextButton(
            enabled = events.isNotEmpty(),
            onClick = {
                val text = events.joinToString("\n") { it.auditLine() }
                val send = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_SUBJECT, "PhantomSU audit log")
                    putExtra(Intent.EXTRA_TEXT, text)
                }
                runCatching { context.startActivity(Intent.createChooser(send, "Export audit log")) }
            },
        ) { Text("Export") }
    }
    if (events.isEmpty()) {
        Text("No matching events")
    } else key(query, application, timeWindow, operation, newestFirst) {
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 360.dp)) {
            items(events) { entry ->
                HorizontalDivider()
                Column(
                    Modifier.fillMaxWidth().clickable(onClickLabel = "View event details") {
                        inspecting = entry
                    }.padding(vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text("${entry.op} · ${entry.decision}", fontWeight = FontWeight.SemiBold)
                    Text("${entry.timestamp} · UID ${entry.uid} · PID ${entry.pid}",
                        style = MaterialTheme.typography.bodySmall)
                    if (entry.detail.isNotBlank()) {
                        Text(entry.detail, style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
    inspecting?.let { entry ->
        AlertDialog(
            onDismissRequest = { inspecting = null },
            title = { Text("Audit event") },
            text = {
                SelectionContainer {
                    Text(entry.auditLine(), Modifier.verticalScroll(rememberScrollState()))
                }
            },
            confirmButton = { TextButton(onClick = { inspecting = null }) { Text("Close") } },
        )
    }
}
