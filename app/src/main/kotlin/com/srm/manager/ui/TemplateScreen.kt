package com.srm.manager.ui

import android.net.Uri
import android.widget.Toast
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ghostlock.app.ui.PhantomGroup
import com.srm.manager.data.PermissionTemplate
import com.srm.manager.data.PermissionTemplateCodec
import com.srm.manager.data.TemplateStore
import com.srm.manager.data.compareTemplateState
import com.srm.manager.data.supportedTemplateFieldSummary
import java.io.ByteArrayOutputStream

/**
 * Local permission-template library. Templates are validated and stored only in
 * app preferences; they are never applied to device grants automatically.
 */
@Composable
internal fun TemplateSettingsScreen() {
    val context = LocalContext.current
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
    var sortMode by rememberSaveable { mutableStateOf(0) }
    val visibleTemplates = remember(templates, query, sortMode) {
        val needle = query.trim()
        val matching = templates.filter { template ->
            needle.isEmpty() || template.name.contains(needle, ignoreCase = true) ||
                template.id.contains(needle, ignoreCase = true) ||
                templateSummary(template).contains(needle, ignoreCase = true)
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
        val encoded = PermissionTemplateCodec.encode(next)
        if (!store.save(next)) return false
        templates = next
        return true
    }

    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        val text = pendingExport
        pendingExport = null
        if (uri == null) {
            report("Template export cancelled.")
        } else if (text != null) {
            runCatching { writeTemplateText(context, uri, text) }
                .onSuccess { report("Templates exported.") }
                .onFailure { report("Export failed: ${it.message ?: "write failed."}", true) }
        }
    }
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) {
            report("Template import cancelled.")
        } else {
            runCatching {
                val raw = readTemplateText(context, uri)
                PermissionTemplateCodec.decode(raw)
            }.onSuccess { imported ->
                val existing = templates.map { it.id.lowercase() }.toSet()
                val fresh = imported.filter { it.id.lowercase() !in existing }
                val skipped = imported.size - fresh.size
                if (fresh.isEmpty()) {
                    report("No templates imported: all ids already exist.")
                } else if (runCatching { saveAll(templates + fresh) }.getOrDefault(false)) {
                    report("Imported ${fresh.size} template(s)" + if (skipped > 0) "; skipped $skipped duplicate id(s)." else ".")
                } else {
                    report("Could not save imported templates.", true)
                }
            }.onFailure { report("Import failed: ${it.message ?: "invalid template file."}", true) }
        }
    }

    notice?.let { message ->
        PhantomGroup(null) {
            Text(message, color = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
        }
    }

    PhantomGroup("Permission templates") {
        Text(
            "Create reusable local permission rules for review before granting access. Templates are not applied to apps or device grants automatically. " +
                "Default device configuration, local templates and custom configuration remain separate.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            supportedTemplateFieldSummary(),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                modifier = Modifier.weight(1f),
                onClick = { creating = true },
                enabled = templates.size < PermissionTemplateCodec.MAX_TEMPLATES,
            ) { Text("New template") }
            OutlinedButton(
                modifier = Modifier.weight(1f),
                onClick = { importer.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) },
            ) { Text("Import") }
            OutlinedButton(
                onClick = {
                    runCatching { PermissionTemplateCodec.encode(templates) }
                        .onSuccess { encoded ->
                            pendingExport = encoded
                            exporter.launch("phantomsu-templates.json")
                        }
                        .onFailure { report("Export failed: ${it.message ?: "invalid templates."}", true) }
                },
                enabled = templates.isNotEmpty(),
            ) { Text("Export") }
        }
    }

    if (templates.isEmpty()) {
        PhantomGroup(null) {
            Text("No permission templates saved.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    } else {
        OutlinedTextField(
            value = query,
            onValueChange = { query = it.take(80) },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            label = { Text("Search templates by name, id or rule") },
            trailingIcon = if (query.isEmpty()) null else {
                { TextButton(onClick = { query = "" }) { Text("Clear") } }
            },
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(0 to "Name A–Z", 1 to "Version", 2 to "Name Z–A").forEach { (index, label) ->
                FilterChip(
                    selected = sortMode == index,
                    onClick = { sortMode = index },
                    label = { Text(label) },
                )
            }
        }
        Text(
            if (visibleTemplates.size == templates.size) "${templates.size} template(s)"
            else "${visibleTemplates.size} of ${templates.size} templates",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (visibleTemplates.isEmpty()) {
            PhantomGroup(null) {
                Text("No matching templates.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }

    visibleTemplates.forEach { template ->
        PhantomGroup(null) {
            Text(template.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text("id: ${template.id} · revision v${template.version}", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(
                "Source: ${template.source}" +
                    (if (template.sourceUrl.isNotBlank()) " · ${template.sourceUrl}" else "") +
                    " · last refresh: ${template.lastRefreshedAt.ifBlank { "not recorded" }}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(templateSummary(template), style = MaterialTheme.typography.bodyMedium)
            Row {
                TextButton(onClick = { previewing = template }) { Text("Preview") }
                TextButton(onClick = { editing = template }) { Text("Edit") }
                TextButton(onClick = {
                    val copy = PermissionTemplateCodec.duplicate(template, templates.map { it.id }.toSet())
                    if (runCatching { saveAll(templates + copy) }.getOrDefault(false)) {
                        report("Duplicated ${template.name}.")
                    } else {
                        report("Could not save the duplicate.", true)
                    }
                }) { Text("Duplicate") }
                TextButton(onClick = { removing = template }) { Text("Delete") }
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
                    report(if (original == null) "Template created." else "Template updated.")
                    creating = false
                    editing = null
                } else {
                    report("Could not save the template.", true)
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
                    Text("Id: ${template.id}")
                    Text("Revision: v${template.version}")
                    Text("Source: ${template.source} · last refresh: ${template.lastRefreshedAt.ifBlank { "not recorded" }}")
                    Text("Rules: ${templateSummary(template)}")
                    Text(supportedTemplateFieldSummary(), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    val comparison = compareTemplateState(template, template)
                    Text("Intended: ${comparison.intendedSummary}", style = MaterialTheme.typography.bodySmall)
                    Text("Effective: ${comparison.effectiveSummary} (applied-profile equivalence is not demonstrated)",
                        style = MaterialTheme.typography.bodySmall)
                    val validation = PermissionTemplateCodec.validate(template)
                    Text(if (validation == null) "Validation: valid" else "Validation: $validation",
                        color = if (validation == null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
                    Text("Templates are local only. Applying a template to an app is a separate reviewed action and is not automatic.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            },
            confirmButton = { TextButton(onClick = { previewing = null }) { Text("Close") } },
        )
    }

    removing?.let { target ->
        AlertDialog(
            onDismissRequest = { removing = null },
            title = { Text("Delete template?") },
            text = { Text("Delete ${target.name}? Device grants and apps are not affected.") },
            confirmButton = {
                TextButton(onClick = {
                    val next = templates - target
                    if (runCatching { saveAll(next) }.getOrDefault(false)) {
                        report("Template deleted.")
                    } else {
                        report("Could not delete the template.", true)
                    }
                    removing = null
                }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { removing = null }) { Text("Cancel") } },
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
        timed.isNotBlank() && timedSeconds < 0 -> "Timed grant must be a whole number of seconds."
        duplicate -> "Another template already uses this id."
        else -> PermissionTemplateCodec.validate(draft)
    }
    val changes = original?.let { PermissionTemplateCodec.differences(it, draft) }.orEmpty()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (original == null) "New template" else "Edit template") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(value = name, onValueChange = { name = it.take(80) },
                    label = { Text("Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = id, onValueChange = { id = it.take(64) },
                    label = { Text("Id") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                RuleToggle("Allow once", allowOnce) { allowOnce = it }
                RuleToggle("Allow permanently", allowPermanent) { allowPermanent = it }
                RuleToggle("Deny requests", deny) { deny = it }
                RuleToggle("Hide module overlay (umount modules)", umount) { umount = it }
                OutlinedTextField(value = timed, onValueChange = { timed = it.filter(Char::isDigit).take(8) },
                    label = { Text("Timed grant duration (seconds)") }, singleLine = true,
                    modifier = Modifier.fillMaxWidth())
                if (original != null) {
                    Text(
                        if (changes.isEmpty()) "Changes: none" else "Changes: ${changes.joinToString("; ")}",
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
            ) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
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

private fun templateSummary(template: PermissionTemplate): String = buildList {
    if (template.allowOnce) add("Allow once")
    if (template.allowTimedSeconds > 0) add("Allow for ${template.allowTimedSeconds}s")
    if (template.allowPermanent) add("Allow permanently")
    if (template.deny) add("Deny")
    if (template.umountModules) add("Hide module overlay")
}.joinToString(" · ").ifBlank { "No rules" }

private fun readTemplateText(context: android.content.Context, uri: Uri): String {
    val input = context.contentResolver.openInputStream(uri)
        ?: throw IllegalArgumentException("Could not open the selected template file.")
    return input.use { stream ->
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val count = stream.read(buffer)
            if (count < 0) break
            require(out.size() + count <= PermissionTemplateCodec.MAX_BYTES) { "Template file exceeds 256 KiB." }
            out.write(buffer, 0, count)
        }
        out.toString("UTF-8")
    }
}

private fun writeTemplateText(context: android.content.Context, uri: Uri, text: String) {
    val output = context.contentResolver.openOutputStream(uri, "wt")
        ?: throw IllegalArgumentException("Could not open the selected file for writing.")
    output.use { stream ->
        stream.write(text.toByteArray(Charsets.UTF_8))
        stream.flush()
    }
}
