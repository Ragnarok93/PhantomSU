package com.srm.manager.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.os.PersistableBundle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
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
import com.srm.manager.data.AUDIT_TAIL_LIMIT
import com.srm.manager.data.AuditEntry
import com.srm.manager.data.ManagerSettingsStore
import com.srm.manager.data.auditCategory
import com.srm.manager.data.auditWindowMayBeTruncated
import com.srm.manager.data.label
import com.srm.manager.data.ManagerSnapshot
import com.srm.manager.data.auditJson
import com.srm.manager.data.auditLine
import com.srm.manager.data.auditText
import com.srm.manager.data.filterAuditEvents
import com.srm.manager.data.parseAuditDate
import java.text.DateFormat
import java.util.Date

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
    val retentionDays = remember(context) { ManagerSettingsStore(context).settings.auditRetentionDays }
    var query by rememberSaveable { mutableStateOf("") }
    var application by rememberSaveable { mutableStateOf("") }
    var timeWindow by rememberSaveable { mutableStateOf(0L) }
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    var newestFirst by rememberSaveable { mutableStateOf(true) }
    var fromDate by rememberSaveable { mutableStateOf("") }
    var toDate by rememberSaveable { mutableStateOf("") }
    var structured by rememberSaveable { mutableStateOf(false) }
    var page by rememberSaveable { mutableIntStateOf(0) }
    var inspecting by remember(records) { mutableStateOf<AuditEntry?>(null) }
    var pendingExport by remember { mutableStateOf<String?>(null) }
    var exportNotice by remember { mutableStateOf<String?>(null) }
    val nowSeconds = remember(records) { System.currentTimeMillis() / 1000L }

    fun handleExport(uri: Uri?) {
        val text = pendingExport
        pendingExport = null
        if (uri == null) {
            exportNotice = "Audit export cancelled."
        } else if (text != null) {
            exportNotice = runCatching {
                context.contentResolver.openOutputStream(uri, "wt")?.use { output ->
                    output.write(text.toByteArray(Charsets.UTF_8))
                    output.flush()
                } ?: error("Could not open the selected file.")
            }.fold(
                onSuccess = { "Audit log saved." },
                onFailure = { error -> "Could not save audit log: ${error.message ?: "write failed."}" },
            )
        }
    }
    val textExporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri -> handleExport(uri) }
    val jsonExporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri -> handleExport(uri) }

    val operations = remember(records) { records.map { it.op }.distinct().sorted() }
    val operation = selected?.takeIf { it in operations }
    val fromSeconds = parseAuditDate(fromDate, endOfDay = false)
    val toSeconds = parseAuditDate(toDate, endOfDay = true)
    val fromInvalid = fromDate.isNotBlank() && fromSeconds == null
    val toInvalid = toDate.isNotBlank() && toSeconds == null
    val rangeInvalid = fromSeconds != null && toSeconds != null && fromSeconds > toSeconds
    val events = remember(records, query, application, timeWindow, operation, newestFirst, fromDate, toDate, nowSeconds, retentionDays) {
        if (fromInvalid || toInvalid || rangeInvalid) {
            emptyList()
        } else {
            filterAuditEvents(
                records, query, application, operation,
                fromEpochSeconds = fromSeconds,
                toEpochSeconds = toSeconds,
                newestFirst = newestFirst,
            ).filter { entry ->
                val ageWindow = when (timeWindow) {
                    -1L -> retentionDays.toLong() * 86_400L
                    else -> timeWindow
                }
                ageWindow == 0L || entry.timestamp.toLongOrNull()?.let { nowSeconds - it <= ageWindow } ?: true
            }
        }
    }
    val pageSize = 50
    val pageCount = ((events.size + pageSize - 1) / pageSize).coerceAtLeast(1)
    val safePage = page.coerceIn(0, pageCount - 1)
    val pageItems = events.drop(safePage * pageSize).take(pageSize)
    LaunchedEffect(query, application, timeWindow, operation, newestFirst, fromDate, toDate) { page = 0 }

    val possiblyTruncated = auditWindowMayBeTruncated(records.size)
    Text(
        if (possiblyTruncated) {
            "Coverage: loaded the latest ${records.size} lines (srmd tail limit $AUDIT_TAIL_LIMIT). " +
                "Older history may exist and is not loaded. History gaps, dropped events and service restarts " +
                "are not marked by this source; completeness is unknown."
        } else {
            "Coverage: loaded ${records.size} lines from the srmd tail window (limit $AUDIT_TAIL_LIMIT). " +
                "Older history may still exist if the source rotated or restarted; completeness is unknown."
        },
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Text(
        "System bookkeeping and explicit policy-change events are labeled separately below. " +
            "A policy-change event does not include a Manager confirmation record or operation ID.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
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
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            value = fromDate,
            onValueChange = { fromDate = it.take(10) },
            modifier = Modifier.weight(1f),
            singleLine = true,
            isError = fromInvalid,
            label = { Text("From (YYYY-MM-DD)") },
        )
        OutlinedTextField(
            value = toDate,
            onValueChange = { toDate = it.take(10) },
            modifier = Modifier.weight(1f),
            singleLine = true,
            isError = toInvalid || rangeInvalid,
            label = { Text("To (YYYY-MM-DD)") },
        )
    }
    if (fromInvalid || toInvalid) {
        Text("Use the date format YYYY-MM-DD, or leave the field empty.", color = MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.bodySmall)
    } else if (rangeInvalid) {
        Text("The From date is later than the To date.", color = MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.bodySmall)
    }
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(selected = operation == null, onClick = { selected = null }, label = { Text("All") })
        operations.forEach { op ->
            FilterChip(selected = operation == op, onClick = { selected = op }, label = { Text(op) })
        }
    }
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(
            0L to "Any time",
            3600L to "Last hour",
            86400L to "Last 24 hours",
            604800L to "Last 7 days",
            2592000L to "Last 30 days",
            7776000L to "Last 90 days",
            -1L to "Retention (${retentionDays}d)",
        ).forEach { (seconds, label) ->
            FilterChip(selected = timeWindow == seconds, onClick = { timeWindow = seconds }, label = { Text(label) })
        }
    }
    Text(
        "Showing ${events.size} matching events from the loaded window, ${pageSize} per page. " +
            "Filters, copy and export change only this view; the Manager cannot page older device history " +
            "and cannot clear device audit records. The retention window filters this view only.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    exportNotice?.let { notice ->
        Text(notice, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        TextButton(onClick = { newestFirst = !newestFirst }, modifier = Modifier.weight(1f)) {
            Text(if (newestFirst) "Newest first" else "Oldest first")
        }
        TextButton(
            enabled = events.isNotEmpty(),
            modifier = Modifier.weight(1f),
            onClick = {
                val text = auditText(events)
                val clip = ClipData.newPlainText("PhantomSU audit", text)
                // The literal key also works on Android 12, before the public constant.
                clip.description.extras = PersistableBundle().apply {
                    putBoolean("android.content.extra.IS_SENSITIVE", true)
                }
                context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(clip)
            },
        ) { Text("Copy results (${events.size})") }
    }
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(selected = !structured, onClick = { structured = false }, label = { Text("Text export") })
        FilterChip(selected = structured, onClick = { structured = true }, label = { Text("JSON export") })
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        TextButton(
            enabled = events.isNotEmpty(),
            onClick = {
                val text = auditText(events)
                pendingExport = text
                textExporter.launch("phantomsu-audit.log")
            },
        ) { Text("Save text") }
        TextButton(
            enabled = events.isNotEmpty(),
            onClick = {
                pendingExport = auditJson(events)
                jsonExporter.launch("phantomsu-audit.json")
            },
        ) { Text("Save JSON") }
        TextButton(
            enabled = events.isNotEmpty(),
            onClick = {
                val text = if (structured) auditJson(events) else auditText(events)
                val mime = if (structured) "application/json" else "text/plain"
                val send = Intent(Intent.ACTION_SEND).apply {
                    type = mime
                    putExtra(Intent.EXTRA_SUBJECT, "PhantomSU audit log")
                    putExtra(Intent.EXTRA_TEXT, text)
                }
                runCatching { context.startActivity(Intent.createChooser(send, "Share audit log")) }
            },
        ) { Text("Share") }
    }
    if (pageCount > 1) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            TextButton(enabled = safePage > 0, onClick = { page = safePage - 1 }) { Text("Previous") }
            Text("Page ${safePage + 1} of $pageCount", Modifier.weight(1f),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            TextButton(enabled = safePage < pageCount - 1, onClick = { page = safePage + 1 }) { Text("Next") }
        }
    }
    if (events.isEmpty()) {
        Text("No matching events")
    } else key(query, application, timeWindow, operation, newestFirst, fromDate, toDate, safePage) {
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 360.dp)) {
            items(pageItems) { entry ->
                HorizontalDivider()
                Column(
                    Modifier.fillMaxWidth().clickable(onClickLabel = "View event details") {
                        inspecting = entry
                    }.padding(vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text("${entry.op} · ${entry.decision}", fontWeight = FontWeight.SemiBold)
                    Text(
                        "${entry.auditCategory().label()} · ${formatAuditTime(entry.timestamp)} · UID ${entry.uid} · PID ${entry.pid}",
                        style = MaterialTheme.typography.bodySmall,
                    )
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
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(entry.auditCategory().label(), fontWeight = FontWeight.SemiBold)
                    Text(
                        if (entry.auditCategory() == com.srm.manager.data.AuditCategory.EXPLICIT_POLICY_CHANGE) {
                            "Confirmation correlation: unknown. The device audit log has no Manager operation ID or human-confirmation field."
                        } else {
                            "This event is separate from explicit user decisions."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    SelectionContainer {
                        Text(entry.auditLine(), Modifier.verticalScroll(rememberScrollState()))
                    }
                }
            },
            confirmButton = { TextButton(onClick = { inspecting = null }) { Text("Close") } },
        )
    }
}

internal fun formatAuditTime(timestamp: String): String {
    val seconds = timestamp.toLongOrNull() ?: return timestamp
    return DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.MEDIUM)
        .format(Date(seconds * 1000L))
}
