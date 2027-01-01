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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ghostlock.app.R
import com.ghostlock.app.ui.PhantomGroup
import com.srm.manager.data.AUDIT_TAIL_LIMIT
import com.srm.manager.data.AuditCategory
import com.srm.manager.data.AuditEntry
import com.srm.manager.data.ManagerSettingsStore
import com.srm.manager.data.ManagerSnapshot
import com.srm.manager.data.auditCategory
import com.srm.manager.data.auditJson
import com.srm.manager.data.auditLine
import com.srm.manager.data.auditText
import com.srm.manager.data.auditWindowMayBeTruncated
import com.srm.manager.data.filterAuditEvents
import com.srm.manager.data.parseAuditDate
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
private fun auditCategoryLabel(category: AuditCategory): String = stringResource(
    when (category) {
        AuditCategory.EXPLICIT_POLICY_CHANGE -> R.string.mgr_audit_category_explicit
        AuditCategory.SYSTEM_BOOKKEEPING -> R.string.mgr_audit_category_bookkeeping
        AuditCategory.APP_REQUEST -> R.string.mgr_audit_category_request
        AuditCategory.OTHER -> R.string.mgr_audit_category_other
    },
)

@Composable
internal fun AuditLog(snapshot: ManagerSnapshot, ioDispatcher: CoroutineDispatcher = Dispatchers.IO) {
    PhantomGroup(stringResource(R.string.mgr_audit_title)) {
        when {
            snapshot.serviceDown -> Text(stringResource(R.string.mgr_audit_unavailable))
            snapshot.audit.isEmpty() -> Text(stringResource(R.string.mgr_audit_empty))
            else -> AuditRecords(snapshot.audit, ioDispatcher)
        }
    }
}

@Composable
private fun AuditRecords(records: List<AuditEntry>, ioDispatcher: CoroutineDispatcher) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()

    val retentionDays = remember(context) { ManagerSettingsStore(context).settings.auditRetentionDays }
    var query by rememberSaveable { mutableStateOf("") }
    var application by rememberSaveable { mutableStateOf("") }
    var timeWindow by rememberSaveable { mutableLongStateOf(0L) }
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    var newestFirst by rememberSaveable { mutableStateOf(true) }
    var fromDate by rememberSaveable { mutableStateOf("") }
    var toDate by rememberSaveable { mutableStateOf("") }
    var structured by rememberSaveable { mutableStateOf(false) }
    var page by rememberSaveable { mutableIntStateOf(0) }
    var inspecting by remember(records) { mutableStateOf<AuditEntry?>(null) }
    var pendingExport by remember { mutableStateOf<String?>(null) }
    var exportNotice by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    val nowSeconds = remember(records) { System.currentTimeMillis() / 1000L }

    fun handleExport(uri: Uri?) {
        val text = pendingExport
        pendingExport = null
        when {
            uri == null -> exportNotice = resources.getString(R.string.mgr_audit_export_cancelled)
            text == null -> exportNotice = resources.getString(R.string.mgr_audit_save_interrupted)
            else -> {
                val openFailed = resources.getString(R.string.mgr_audit_open_failed)
                val writeFailed = resources.getString(R.string.mgr_audit_write_failed)
                val saved = resources.getString(R.string.mgr_audit_saved)
                saving = true
                scope.launch {
                    val outcome = try {
                        Result.success(
                            withContext(ioDispatcher) {
                                context.contentResolver.openOutputStream(uri, "wt")?.use { output ->
                                    output.write(text.toByteArray(Charsets.UTF_8))
                                    output.flush()
                                } ?: error(openFailed)
                            },
                        )
                    } catch (cancellation: CancellationException) {
                        throw cancellation
                    } catch (error: Exception) {
                        Result.failure(error)
                    }
                    saving = false
                    exportNotice = outcome.fold(
                        onSuccess = { saved },
                        onFailure = { error ->
                            resources.getString(
                                R.string.mgr_audit_save_failed,
                                error.message ?: writeFailed,
                            )
                        },
                    )
                }
            }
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

    val clipLabel = stringResource(R.string.mgr_audit_clip_label)
    val shareSubject = stringResource(R.string.mgr_audit_share_subject)
    val shareChooser = stringResource(R.string.mgr_audit_share_chooser)
    val viewDetailsLabel = stringResource(R.string.mgr_audit_view_details)
    val possiblyTruncated = auditWindowMayBeTruncated(records.size)
    Text(
        if (possiblyTruncated) {
            pluralStringResource(
                R.plurals.mgr_audit_coverage_truncated,
                records.size,
                records.size,
                AUDIT_TAIL_LIMIT,
            )
        } else {
            pluralStringResource(
                R.plurals.mgr_audit_coverage_full,
                records.size,
                records.size,
                AUDIT_TAIL_LIMIT,
            )
        },
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Text(
        stringResource(R.string.mgr_audit_separation_note),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    OutlinedTextField(
        value = query,
        onValueChange = { query = it },
        modifier = Modifier.fillMaxWidth(),
        singleLine = true,
        label = { Text(stringResource(R.string.mgr_audit_search_label)) },
        trailingIcon = if (query.isEmpty()) null else {
            {
                TextButton(onClick = { query = "" }) {
                    Text(stringResource(R.string.mgr_audit_clear))
                }
            }
        },
    )
    OutlinedTextField(
        value = application,
        onValueChange = { application = it },
        modifier = Modifier.fillMaxWidth(),
        singleLine = true,
        label = { Text(stringResource(R.string.mgr_audit_app_label)) },
    )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            value = fromDate,
            onValueChange = { fromDate = it.take(10) },
            modifier = Modifier.weight(1f),
            singleLine = true,
            isError = fromInvalid,
            label = { Text(stringResource(R.string.mgr_audit_from_label)) },
        )
        OutlinedTextField(
            value = toDate,
            onValueChange = { toDate = it.take(10) },
            modifier = Modifier.weight(1f),
            singleLine = true,
            isError = toInvalid || rangeInvalid,
            label = { Text(stringResource(R.string.mgr_audit_to_label)) },
        )
    }
    if (fromInvalid || toInvalid) {
        Text(stringResource(R.string.mgr_audit_date_format_error), color = MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.bodySmall)
    } else if (rangeInvalid) {
        Text(stringResource(R.string.mgr_audit_date_range_error), color = MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.bodySmall)
    }
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(selected = operation == null, onClick = { selected = null },
            label = { Text(stringResource(R.string.mgr_audit_all)) })
        operations.forEach { op ->
            FilterChip(selected = operation == op, onClick = { selected = op }, label = { Text(op) })
        }
    }
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        val timeOptions = listOf(
            0L to stringResource(R.string.mgr_audit_any_time),
            3600L to stringResource(R.string.mgr_audit_last_hour),
            86400L to stringResource(R.string.mgr_audit_last_24h),
            604800L to stringResource(R.string.mgr_audit_last_7d),
            2592000L to stringResource(R.string.mgr_audit_last_30d),
            7776000L to stringResource(R.string.mgr_audit_last_90d),
            -1L to stringResource(R.string.mgr_audit_retention, retentionDays),
        )
        timeOptions.forEach { (seconds, label) ->
            FilterChip(selected = timeWindow == seconds, onClick = { timeWindow = seconds }, label = { Text(label) })
        }
    }
    Text(
        pluralStringResource(R.plurals.mgr_audit_showing, events.size, events.size, pageSize),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    exportNotice?.let { notice ->
        Text(notice, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
    }
    if (saving) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
            Text(
                stringResource(R.string.mgr_action_working),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        TextButton(onClick = { newestFirst = !newestFirst }, modifier = Modifier.weight(1f)) {
            Text(
                stringResource(
                    if (newestFirst) R.string.mgr_audit_newest else R.string.mgr_audit_oldest,
                ),
            )
        }
        TextButton(
            enabled = events.isNotEmpty(),
            modifier = Modifier.weight(1f),
            onClick = {
                val text = auditText(events)
                val clip = ClipData.newPlainText(clipLabel, text)
                // The literal key also works on Android 12, before the public constant.
                clip.description.extras = PersistableBundle().apply {
                    putBoolean("android.content.extra.IS_SENSITIVE", true)
                }
                context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(clip)
            },
        ) { Text(stringResource(R.string.mgr_audit_copy, events.size)) }
    }
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(selected = !structured, onClick = { structured = false },
            label = { Text(stringResource(R.string.mgr_audit_text_export)) })
        FilterChip(selected = structured, onClick = { structured = true },
            label = { Text(stringResource(R.string.mgr_audit_json_export)) })
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        TextButton(
            enabled = events.isNotEmpty(),
            onClick = {
                val text = auditText(events)
                pendingExport = text
                textExporter.launch("phantomsu-audit.log")
            },
        ) { Text(stringResource(R.string.mgr_audit_save_text)) }
        TextButton(
            enabled = events.isNotEmpty(),
            onClick = {
                pendingExport = auditJson(events)
                jsonExporter.launch("phantomsu-audit.json")
            },
        ) { Text(stringResource(R.string.mgr_audit_save_json)) }
        TextButton(
            enabled = events.isNotEmpty(),
            onClick = {
                val text = if (structured) auditJson(events) else auditText(events)
                val mime = if (structured) "application/json" else "text/plain"
                val send = Intent(Intent.ACTION_SEND).apply {
                    type = mime
                    putExtra(Intent.EXTRA_SUBJECT, shareSubject)
                    putExtra(Intent.EXTRA_TEXT, text)
                }
                runCatching { context.startActivity(Intent.createChooser(send, shareChooser)) }
            },
        ) { Text(stringResource(R.string.mgr_audit_share)) }
    }
    if (pageCount > 1) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            TextButton(enabled = safePage > 0, onClick = { page = safePage - 1 }) {
                Text(stringResource(R.string.mgr_audit_previous))
            }
            Text(
                stringResource(R.string.mgr_audit_page, safePage + 1, pageCount),
                Modifier.weight(1f),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            TextButton(enabled = safePage < pageCount - 1, onClick = { page = safePage + 1 }) {
                Text(stringResource(R.string.mgr_audit_next))
            }
        }
    }
    if (events.isEmpty()) {
        Text(stringResource(R.string.mgr_audit_no_events))
    } else key(query, application, timeWindow, operation, newestFirst, fromDate, toDate, safePage) {
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 360.dp)) {
            items(pageItems) { entry ->
                HorizontalDivider()
                Column(
                    Modifier.fillMaxWidth().clickable(onClickLabel = viewDetailsLabel) {
                        inspecting = entry
                    }.padding(vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        stringResource(R.string.mgr_audit_op_decision, entry.op, entry.decision),
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        stringResource(
                            R.string.mgr_audit_event_meta,
                            auditCategoryLabel(entry.auditCategory()),
                            formatAuditTime(entry.timestamp),
                            entry.uid,
                            entry.pid,
                        ),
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
        val category = entry.auditCategory()
        AlertDialog(
            onDismissRequest = { inspecting = null },
            title = { Text(stringResource(R.string.mgr_audit_detail_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(auditCategoryLabel(category), fontWeight = FontWeight.SemiBold)
                    Text(
                        stringResource(
                            if (category == AuditCategory.EXPLICIT_POLICY_CHANGE) {
                                R.string.mgr_audit_detail_correlation
                            } else {
                                R.string.mgr_audit_detail_separate
                            },
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    SelectionContainer {
                        Text(entry.auditLine(), Modifier.verticalScroll(rememberScrollState()))
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { inspecting = null }) {
                    Text(stringResource(R.string.mgr_common_close))
                }
            },
        )
    }
}

internal fun formatAuditTime(timestamp: String): String {
    val seconds = timestamp.toLongOrNull() ?: return timestamp
    return DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.MEDIUM)
        .format(Date(seconds * 1000L))
}
