package com.srm.manager.ui

import android.content.Context
import android.content.res.Resources
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ghostlock.app.R
import com.ghostlock.app.ui.PhantomGroup
import com.srm.manager.data.PermissionTemplate
import com.srm.manager.data.PermissionTemplateCodec
import com.srm.manager.data.TemplateStore
import com.srm.manager.data.compareTemplateState
import java.io.ByteArrayOutputStream

private class TemplateLocalizedIoException(message: String) : Exception(message)

internal fun templateValidationTextOrNull(context: Context, message: String): String? {
    val text = message.trim()
    val exact = when (text) {
        "Template id must be 1-64 safe characters." -> R.string.mgr_tpl_err_id
        "Template name must be 1-80 characters." -> R.string.mgr_tpl_err_name
        "Template version is out of range." -> R.string.mgr_tpl_err_version
        "Template timed duration is out of range." -> R.string.mgr_tpl_err_timed
        "Template must define at least one rule." -> R.string.mgr_tpl_err_rule_required
        "A template cannot allow and deny at the same time." -> R.string.mgr_tpl_err_conflict
        "Template source is not supported." -> R.string.mgr_tpl_err_source
        "Template source URL is too long." -> R.string.mgr_tpl_err_source_url_long
        "Template source URL must be public HTTPS." -> R.string.mgr_tpl_err_source_url_https
        "Remote template needs a source URL." -> R.string.mgr_tpl_err_remote_url
        "Template refresh timestamp is too long." -> R.string.mgr_tpl_err_timestamp
        "Invalid template JSON." -> R.string.mgr_tpl_err_json
        "Invalid template file." -> R.string.mgr_tpl_err_file
        "Unsupported template schema." -> R.string.mgr_tpl_err_schema
        "Too many templates." -> R.string.mgr_tpl_err_too_many
        "Invalid template entry." -> R.string.mgr_tpl_err_entry
        "Unknown template field." -> R.string.mgr_tpl_err_unknown_field
        "Duplicate template id." -> R.string.mgr_tpl_err_duplicate_id
        "Template file exceeds 256 KiB." -> R.string.mgr_tpl_file_too_large
        "Could not open the selected template file." -> R.string.mgr_tpl_open_failed
        "Could not open the selected file for writing." -> R.string.mgr_tpl_open_write_failed
        else -> null
    }
    if (exact != null) return context.getString(exact)
    Regex("^Invalid (.+) value\\.$").matchEntire(text)?.let {
        return context.getString(R.string.mgr_tpl_err_field_value, it.groupValues[1])
    }
    return null
}

private fun templateValidationText(context: Context, message: String): String =
    templateValidationTextOrNull(context, message)
        ?: context.getString(R.string.mgr_tpl_err_unknown, message)

private fun templateChangeText(context: Context, line: String): String {
    val rule = Regex("^(One use|Permanent grant|Deny|Hide module overlay): (allow|off) -> (allow|off)$")
        .matchEntire(line)
    if (rule != null) {
        val label = when (rule.groupValues[1]) {
            "One use" -> context.getString(R.string.mgr_tpl_change_one_use)
            "Permanent grant" -> context.getString(R.string.mgr_tpl_change_permanent)
            "Deny" -> context.getString(R.string.mgr_tpl_change_deny)
            else -> context.getString(R.string.mgr_tpl_change_overlay)
        }
        val old = if (rule.groupValues[2] == "allow") context.getString(R.string.mgr_tpl_change_allow)
            else context.getString(R.string.mgr_tpl_change_off)
        val new = if (rule.groupValues[3] == "allow") context.getString(R.string.mgr_tpl_change_allow)
            else context.getString(R.string.mgr_tpl_change_off)
        return context.getString(R.string.mgr_tpl_change_rule, label, old, new)
    }
    Regex("^Timed grant: (\\d+)s -> (\\d+)s$").matchEntire(line)?.let {
        return context.getString(R.string.mgr_tpl_change_timed, it.groupValues[1].toInt(), it.groupValues[2].toInt())
    }
    return line
}

private fun templateComparisonText(context: Context, summary: String): String = when (summary) {
    "No template" -> context.getString(R.string.mgr_tpl_compare_no_template)
    "No intended template" -> context.getString(R.string.mgr_tpl_compare_no_intended)
    "No effective template" -> context.getString(R.string.mgr_tpl_compare_no_effective)
    "no rules" -> context.getString(R.string.mgr_tpl_compare_no_rules)
    else -> summary
}

@Composable
private fun supportedFieldsSummary(): String {
    val fields = listOf(
        stringResource(R.string.mgr_tpl_field_allow_once),
        stringResource(R.string.mgr_tpl_field_timed),
        stringResource(R.string.mgr_tpl_field_permanent),
        stringResource(R.string.mgr_tpl_field_deny),
        stringResource(R.string.mgr_tpl_field_umount),
    ).joinToString(", ")
    return stringResource(R.string.mgr_tpl_supported_fields, fields)
}

private fun templateSummary(template: PermissionTemplate, resources: Resources): String = buildList {
    if (template.allowOnce) add(resources.getString(R.string.mgr_tpl_allow_once))
    if (template.allowTimedSeconds > 0) {
        add(resources.getString(R.string.mgr_tpl_summary_allow_timed, template.allowTimedSeconds))
    }
    if (template.allowPermanent) add(resources.getString(R.string.mgr_tpl_allow_permanent))
    if (template.deny) add(resources.getString(R.string.mgr_tpl_summary_deny))
    if (template.umountModules) add(resources.getString(R.string.mgr_tpl_summary_hide_overlay))
}.joinToString(" · ").ifBlank { resources.getString(R.string.mgr_tpl_summary_no_rules) }

/**
 * Local permission-template library. Templates are validated and stored only in
 * app preferences; they are never applied to device grants automatically.
 */
@Composable
internal fun TemplateSettingsScreen() {
    val context = LocalContext.current
    val resources = LocalResources.current
    val store = remember(context) { TemplateStore(context) }
    var templates by remember { mutableStateOf(store.load()) }
    var notice by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<PermissionTemplate?>(null) }
    var creating by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf<PermissionTemplate?>(null) }
    var previewing by remember { mutableStateOf<PermissionTemplate?>(null) }
    var pendingExport by remember { mutableStateOf<String?>(null) }
    var query by rememberSaveable { mutableStateOf("") }
    var sortMode by rememberSaveable { mutableIntStateOf(0) }
    val visibleTemplates = remember(templates, query, sortMode, resources) {
        val needle = query.trim()
        val matching = templates.filter { template ->
            needle.isEmpty() || template.name.contains(needle, ignoreCase = true) ||
                template.id.contains(needle, ignoreCase = true) ||
                templateSummary(template, resources).contains(needle, ignoreCase = true)
        }
        when (sortMode) {
            1 -> matching.sortedByDescending { it.version }
            2 -> matching.sortedByDescending { it.name.lowercase() }
            else -> matching.sortedBy { it.name.lowercase() }
        }
    }

    fun report(message: String, isError: Boolean = false) {
        notice = message
        error = isError
    }

    fun saveAll(next: List<PermissionTemplate>): Boolean {
        PermissionTemplateCodec.encode(next)
        if (!store.save(next)) return false
        templates = next
        return true
    }

    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        val text = pendingExport
        pendingExport = null
        if (uri == null) {
            report(resources.getString(R.string.mgr_tpl_export_cancelled))
        } else if (text != null) {
            runCatching { writeTemplateText(context, uri, text) }
                .onSuccess { report(resources.getString(R.string.mgr_tpl_exported)) }
                .onFailure {
                    report(
                        resources.getString(
                            R.string.mgr_tpl_export_failed,
                                it.message?.let { message ->
                                    if (it is TemplateLocalizedIoException) message
                                    else templateValidationText(context, message)
                                }
                                ?: resources.getString(R.string.mgr_tpl_write_failed),
                        ),
                        true,
                    )
                }
        }
    }
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) {
            report(resources.getString(R.string.mgr_tpl_import_cancelled))
        } else {
            runCatching {
                val raw = readTemplateText(context, uri)
                PermissionTemplateCodec.decode(raw)
            }.onSuccess { imported ->
                val existing = templates.map { it.id.lowercase() }.toSet()
                val fresh = imported.filter { it.id.lowercase() !in existing }
                val skipped = imported.size - fresh.size
                if (fresh.isEmpty()) {
                    report(resources.getString(R.string.mgr_tpl_no_imported))
                } else if (runCatching { saveAll(templates + fresh) }.getOrDefault(false)) {
                    val importedText = resources.getQuantityString(
                        R.plurals.mgr_tpl_imported,
                        fresh.size,
                        fresh.size,
                    )
                    val skippedText = if (skipped > 0) {
                        "; " + resources.getQuantityString(
                            R.plurals.mgr_tpl_skipped_duplicates,
                            skipped,
                            skipped,
                        )
                    } else {
                        ""
                    }
                    report(importedText + skippedText)
                } else {
                    report(resources.getString(R.string.mgr_tpl_save_import_failed), true)
                }
            }.onFailure {
                report(
                    resources.getString(
                        R.string.mgr_tpl_import_failed,
                        it.message?.let { message ->
                                if (it is TemplateLocalizedIoException) message
                                else templateValidationText(context, message)
                            }
                            ?: resources.getString(R.string.mgr_tpl_invalid_file),
                    ),
                    true,
                )
            }
        }
    }

    notice?.let { message ->
        PhantomGroup(null) {
            Text(message, color = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
        }
    }

    PhantomGroup(stringResource(R.string.mgr_tpl_title)) {
        Text(
            stringResource(R.string.mgr_tpl_intro),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            supportedFieldsSummary(),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                modifier = Modifier.weight(1f),
                onClick = { creating = true },
                enabled = templates.size < PermissionTemplateCodec.MAX_TEMPLATES,
            ) { Text(stringResource(R.string.mgr_tpl_new)) }
            OutlinedButton(
                modifier = Modifier.weight(1f),
                onClick = { importer.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) },
            ) { Text(stringResource(R.string.mgr_tpl_import)) }
            OutlinedButton(
                onClick = {
                    runCatching { PermissionTemplateCodec.encode(templates) }
                        .onSuccess { encoded ->
                            pendingExport = encoded
                            exporter.launch("phantomsu-templates.json")
                        }
                        .onFailure {
                            report(
                                resources.getString(
                                    R.string.mgr_tpl_export_failed,
                                    it.message?.let { message ->
                                            if (it is TemplateLocalizedIoException) message
                                            else templateValidationText(context, message)
                                        }
                                        ?: resources.getString(R.string.mgr_tpl_export_invalid),
                                ),
                                true,
                            )
                        }
                },
                enabled = templates.isNotEmpty(),
            ) { Text(stringResource(R.string.mgr_tpl_export)) }
        }
    }

    if (templates.isEmpty()) {
        PhantomGroup(null) {
            Text(stringResource(R.string.mgr_tpl_empty), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    } else {
        OutlinedTextField(
            value = query,
            onValueChange = { query = it.take(80) },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            label = { Text(stringResource(R.string.mgr_tpl_search_label)) },
            trailingIcon = if (query.isEmpty()) null else {
                {
                    TextButton(onClick = { query = "" }) {
                        Text(stringResource(R.string.mgr_tpl_clear))
                    }
                }
            },
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val sortLabels = listOf(
                stringResource(R.string.mgr_tpl_sort_name_asc),
                stringResource(R.string.mgr_tpl_sort_version),
                stringResource(R.string.mgr_tpl_sort_name_desc),
            )
            sortLabels.forEachIndexed { index, label ->
                FilterChip(
                    selected = sortMode == index,
                    onClick = { sortMode = index },
                    label = { Text(label) },
                )
            }
        }
        Text(
            if (visibleTemplates.size == templates.size) {
                pluralStringResource(R.plurals.mgr_tpl_count, templates.size, templates.size)
            } else {
                pluralStringResource(
                    R.plurals.mgr_tpl_count_filtered,
                    templates.size,
                    visibleTemplates.size,
                    templates.size,
                )
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (visibleTemplates.isEmpty()) {
            PhantomGroup(null) {
                Text(stringResource(R.string.mgr_tpl_no_matching),
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }

    visibleTemplates.forEach { template ->
        PhantomGroup(null) {
            Text(template.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(
                stringResource(R.string.mgr_tpl_id_revision, template.id, template.version),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            val refreshed = template.lastRefreshedAt.ifBlank { stringResource(R.string.mgr_tpl_not_recorded) }
            Text(
                if (template.sourceUrl.isNotBlank()) {
                    stringResource(R.string.mgr_tpl_source_with_url, template.source, template.sourceUrl, refreshed)
                } else {
                    stringResource(R.string.mgr_tpl_source_no_url, template.source, refreshed)
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(templateSummary(template, resources), style = MaterialTheme.typography.bodyMedium)
            Row {
                TextButton(onClick = { previewing = template }) {
                    Text(stringResource(R.string.mgr_tpl_preview))
                }
                TextButton(onClick = { editing = template }) {
                    Text(stringResource(R.string.mgr_tpl_edit))
                }
                TextButton(onClick = {
                    val copy = PermissionTemplateCodec.duplicate(template, templates.map { it.id }.toSet())
                    if (runCatching { saveAll(templates + copy) }.getOrDefault(false)) {
                        report(resources.getString(R.string.mgr_tpl_duplicated, template.name))
                    } else {
                        report(resources.getString(R.string.mgr_tpl_duplicate_failed), true)
                    }
                }) { Text(stringResource(R.string.mgr_tpl_duplicate)) }
                TextButton(onClick = { removing = template }) {
                    Text(stringResource(R.string.mgr_tpl_delete))
                }
            }
        }
    }

    if (creating || editing != null) {
        val original = editing
        TemplateEditorDialog(
            original = original,
            existing = templates,
            onDismiss = {
                creating = false
                editing = null
            },
            onSave = { updated ->
                val next = if (original == null) templates + updated
                else templates.map { if (it.id == original.id) updated else it }
                if (runCatching { saveAll(next) }.getOrDefault(false)) {
                    report(
                        resources.getString(
                            if (original == null) R.string.mgr_tpl_created else R.string.mgr_tpl_updated,
                        ),
                    )
                    creating = false
                    editing = null
                } else {
                    report(resources.getString(R.string.mgr_tpl_save_failed), true)
                }
            },
        )
    }

    previewing?.let { template ->
        AlertDialog(
            onDismissRequest = { previewing = null },
            title = { Text(template.name) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(stringResource(R.string.mgr_tpl_preview_id, template.id))
                    Text(stringResource(R.string.mgr_tpl_preview_revision, template.version))
                    Text(
                        stringResource(
                            R.string.mgr_tpl_source_no_url,
                            template.source,
                            template.lastRefreshedAt.ifBlank { stringResource(R.string.mgr_tpl_not_recorded) },
                        ),
                    )
                    Text(stringResource(R.string.mgr_tpl_preview_rules, templateSummary(template, resources)))
                    Text(supportedFieldsSummary(), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    // Templates are local drafts and no effective device profile is claimed.
                    val comparison = compareTemplateState(template, null)
                    Text(
                        stringResource(
                            R.string.mgr_tpl_preview_intended,
                            templateComparisonText(context, comparison.intendedSummary),
                        ),
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Text(
                        stringResource(
                            R.string.mgr_tpl_preview_effective,
                            templateComparisonText(context, comparison.effectiveSummary),
                        ),
                        style = MaterialTheme.typography.bodySmall,
                    )
                    val validation = PermissionTemplateCodec.validate(template)
                    Text(
                        if (validation == null) stringResource(R.string.mgr_tpl_preview_validation_valid)
                        else stringResource(
                            R.string.mgr_tpl_preview_validation,
                            templateValidationText(context, validation),
                        ),
                        color = if (validation == null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                    )
                    Text(stringResource(R.string.mgr_tpl_preview_local_only),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            },
            confirmButton = {
                TextButton(onClick = { previewing = null }) {
                    Text(stringResource(R.string.mgr_common_close))
                }
            },
        )
    }

    removing?.let { target ->
        AlertDialog(
            onDismissRequest = { removing = null },
            title = { Text(stringResource(R.string.mgr_tpl_delete_title)) },
            text = { Text(stringResource(R.string.mgr_tpl_delete_body, target.name)) },
            confirmButton = {
                TextButton(onClick = {
                    val next = templates - target
                    if (runCatching { saveAll(next) }.getOrDefault(false)) {
                        report(resources.getString(R.string.mgr_tpl_deleted))
                    } else {
                        report(resources.getString(R.string.mgr_tpl_delete_failed), true)
                    }
                    removing = null
                }) { Text(stringResource(R.string.mgr_tpl_delete)) }
            },
            dismissButton = {
                TextButton(onClick = { removing = null }) {
                    Text(stringResource(R.string.mgr_common_cancel))
                }
            },
        )
    }
}

@Composable
private fun TemplateEditorDialog(
    original: PermissionTemplate?,
    existing: List<PermissionTemplate>,
    onDismiss: () -> Unit,
    onSave: (PermissionTemplate) -> Unit,
) {
    val context = LocalContext.current
    val resources = LocalResources.current

    var name by remember(original) { mutableStateOf(original?.name ?: "") }
    var id by remember(original) { mutableStateOf(original?.id ?: "") }
    var allowOnce by remember(original) { mutableStateOf(original?.allowOnce ?: false) }
    var allowPermanent by remember(original) { mutableStateOf(original?.allowPermanent ?: false) }
    var deny by remember(original) { mutableStateOf(original?.deny ?: false) }
    var umount by remember(original) { mutableStateOf(original?.umountModules ?: false) }
    var timed by remember(original) { mutableStateOf((original?.allowTimedSeconds ?: 0).toString()) }
    val timedSeconds = timed.trim().toIntOrNull() ?: -1
    val draft = PermissionTemplate(
        id = id.trim(),
        name = name.trim(),
        version = original?.version ?: 1,
        allowOnce = allowOnce,
        allowTimedSeconds = timedSeconds.coerceAtLeast(0),
        allowPermanent = allowPermanent,
        deny = deny,
        umountModules = umount,
        source = original?.source ?: "local",
        sourceUrl = original?.sourceUrl.orEmpty(),
        lastRefreshedAt = original?.lastRefreshedAt.orEmpty(),
    )
    val duplicate = existing.any { it.id.equals(draft.id, ignoreCase = true) && it.id != original?.id }
    val validation = when {
        timed.isNotBlank() && timedSeconds < 0 -> stringResource(R.string.mgr_tpl_timed_invalid)
        duplicate -> stringResource(R.string.mgr_tpl_duplicate_id)
        else -> PermissionTemplateCodec.validate(draft)?.let { templateValidationText(context, it) }
    }
    val changes = original?.let { PermissionTemplateCodec.differences(it, draft) }.orEmpty()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                stringResource(
                    if (original == null) R.string.mgr_tpl_new else R.string.mgr_tpl_editor_edit_title,
                ),
            )
        },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(value = name, onValueChange = { name = it.take(80) },
                    label = { Text(stringResource(R.string.mgr_tpl_name_label)) }, singleLine = true,
                    modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = id, onValueChange = { id = it.take(64) },
                    label = { Text(stringResource(R.string.mgr_tpl_id_label)) }, singleLine = true,
                    modifier = Modifier.fillMaxWidth())
                RuleToggle(stringResource(R.string.mgr_tpl_allow_once), allowOnce) { allowOnce = it }
                RuleToggle(stringResource(R.string.mgr_tpl_allow_permanent), allowPermanent) { allowPermanent = it }
                RuleToggle(stringResource(R.string.mgr_tpl_deny_requests), deny) { deny = it }
                RuleToggle(stringResource(R.string.mgr_tpl_hide_overlay), umount) { umount = it }
                OutlinedTextField(value = timed, onValueChange = { timed = it.filter(Char::isDigit).take(8) },
                    label = { Text(stringResource(R.string.mgr_tpl_timed_label)) }, singleLine = true,
                    modifier = Modifier.fillMaxWidth())
                if (original != null) {
                    Text(
                        if (changes.isEmpty()) stringResource(R.string.mgr_tpl_changes_none)
                        else stringResource(
                            R.string.mgr_tpl_changes,
                            changes.joinToString("; ") { templateChangeText(context, it) },
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (validation != null) {
                    Text(validation, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            Button(
                enabled = validation == null,
                onClick = { onSave(draft.copy(version = (original?.version ?: 0) + 1)) },
            ) { Text(stringResource(R.string.mgr_tpl_save)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.mgr_common_cancel)) }
        },
    )
}

@Composable
private fun RuleToggle(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().toggleable(value = checked, role = Role.Checkbox, onValueChange = onChange),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = checked, onCheckedChange = null)
        Text(label, Modifier.padding(start = 8.dp))
    }
}

private fun readTemplateText(context: android.content.Context, uri: Uri): String {
    val input = context.contentResolver.openInputStream(uri)
        ?: throw TemplateLocalizedIoException(context.getString(R.string.mgr_tpl_open_failed))
    return input.use { stream ->
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val count = stream.read(buffer)
            if (count < 0) break
            if (out.size() + count > PermissionTemplateCodec.MAX_BYTES) {
                throw TemplateLocalizedIoException(context.getString(R.string.mgr_tpl_file_too_large))
            }
            out.write(buffer, 0, count)
        }
        out.toString("UTF-8")
    }
}

private fun writeTemplateText(context: android.content.Context, uri: Uri, text: String) {
    val output = context.contentResolver.openOutputStream(uri, "wt")
        ?: throw TemplateLocalizedIoException(context.getString(R.string.mgr_tpl_open_write_failed))
    output.use { stream ->
        stream.write(text.toByteArray(Charsets.UTF_8))
        stream.flush()
    }
}
