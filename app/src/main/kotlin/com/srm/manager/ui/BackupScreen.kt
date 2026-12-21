package com.srm.manager.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ghostlock.app.ui.PhantomGroup
import com.srm.manager.data.BackupCodec
import com.srm.manager.data.BackupDocument
import com.srm.manager.data.SettingsBackup
import java.io.ByteArrayOutputStream
import java.text.DateFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun BackupSettingsScreen() {
    val context = LocalContext.current
    var revision by remember { mutableIntStateOf(0) }
    var notice by remember { mutableStateOf<String?>(null) }
    var failure by remember { mutableStateOf(false) }
    var pendingExport by remember { mutableStateOf<String?>(null) }
    var pendingImport by remember { mutableStateOf<BackupDocument?>(null) }
    var previewDiff by remember { mutableStateOf<List<String>>(emptyList()) }
    var selectedSections by remember { mutableStateOf(emptySet<BackupDocument.Section>()) }
    val current = remember(revision) { SettingsBackup.current(context) }

    fun report(message: String, isError: Boolean = false) {
        notice = message
        failure = isError
    }
    LaunchedEffect(context) {
        val recovery = withContext(Dispatchers.IO) { SettingsBackup.recover(context) }
        if (recovery != null) {
            report(recovery)
            revision++
        }
    }

    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        val text = pendingExport
        pendingExport = null
        if (uri == null) {
            report("Export cancelled. No file was written.")
        } else if (text != null) {
            runCatching {
                writeText(context, uri, text, "wt")
            }.onSuccess {
                report("Settings backup exported.")
            }.onFailure { error ->
                report("Export failed: ${error.message ?: "could not write the file."}", isError = true)
            }
        }
    }
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) {
            report("Import cancelled. No settings were changed.")
        } else {
            runCatching {
                val raw = readBackupText(context, uri)
                val document = BackupCodec.decode(raw)
                document to document.previewDiff(current)
            }.onSuccess { (document, diff) ->
                pendingImport = document
                previewDiff = diff
                selectedSections = SettingsBackup.SECTIONS.filter { section ->
                    when (section) {
                        BackupDocument.Section.SETTINGS -> document.settings.isNotEmpty()
                        BackupDocument.Section.APPEARANCE -> document.appearance.isNotEmpty()
                        BackupDocument.Section.SOURCES -> document.sources.isNotEmpty() || document.sourceConfig.isNotBlank()
                        BackupDocument.Section.TEMPLATES -> document.templates.isNotEmpty()
                        else -> false
                    }
                }.toSet().ifEmpty { SettingsBackup.SECTIONS.toSet() }
                failure = false
                notice = null
            }.onFailure { error ->
                report("Import failed: ${error.message ?: "invalid backup file."}", isError = true)
            }
        }
    }

    notice?.let { message ->
        PhantomGroup(null) {
            Text(
                message,
                color = if (failure) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
            )
        }
    }

    PhantomGroup("Settings backup") {
        Text(
            "Back up non-sensitive Manager settings, appearance, repository sources, and permission templates. " +
                "Credentials, tokens, live sessions, authorization records, and installed module inventory are never exported or restored.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            "File format: schema ${BackupDocument.SCHEMA} with SHA-256 integrity check.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                modifier = Modifier.weight(1f),
                onClick = {
                    runCatching { BackupCodec.encode(SettingsBackup.current(context)) }
                        .onSuccess { encoded ->
                            pendingExport = encoded
                            val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
                            exporter.launch("phantomsu-settings-$stamp.json")
                        }
                        .onFailure { error ->
                            report("Export failed: ${error.message ?: "could not prepare backup."}", isError = true)
                        }
                },
            ) { Text("Export settings") }
            OutlinedButton(
                modifier = Modifier.weight(1f),
                onClick = { importer.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) },
            ) { Text("Import settings") }
        }
    }

    PhantomGroup("Current backup contents") {
        Text("Manager settings: ${current.settings.size} keys", style = MaterialTheme.typography.bodyMedium)
        Text("Appearance: ${current.appearance.size} keys", style = MaterialTheme.typography.bodyMedium)
        Text("Repositories: ${current.sources.size} configured", style = MaterialTheme.typography.bodyMedium)
        Text("Permission templates: ${current.templates.size}", style = MaterialTheme.typography.bodyMedium)
        Text(
            "Excluded: credentials, tokens, sessions, authorization grants, and module inventory.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }

    pendingImport?.let { incoming ->
        val created = incoming.createdAt.takeIf { it.isNotBlank() } ?: "Unknown"
        AlertDialog(
            onDismissRequest = {
                pendingImport = null
                report("Restore cancelled. No settings were changed.")
            },
            title = { Text("Restore settings backup?") },
            text = {
                Column(
                    Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text("Created: $created", style = MaterialTheme.typography.bodySmall)
                    Text("Schema ${incoming.schema} · integrity verified", style = MaterialTheme.typography.bodySmall)
                    if (previewDiff.isEmpty()) {
                        Text("No differences from current settings were found.")
                    } else {
                        Text("Differences from current settings:", fontWeight = FontWeight.SemiBold)
                        previewDiff.forEach { line -> Text("• $line", style = MaterialTheme.typography.bodySmall) }
                    }
                    Text("Select sections to restore:", fontWeight = FontWeight.SemiBold)
                    SettingsBackup.SECTIONS.forEach { section ->
                        val label = when (section) {
                            BackupDocument.Section.SETTINGS -> "Manager settings (${incoming.settings.size})"
                            BackupDocument.Section.APPEARANCE -> "Appearance (${incoming.appearance.size})"
                            BackupDocument.Section.SOURCES -> "Repository sources (${incoming.sources.size})"
                            BackupDocument.Section.TEMPLATES -> "Permission templates (${incoming.templates.size})"
                            else -> return@forEach
                        }
                        val checked = section in selectedSections
                        Row(
                            Modifier.fillMaxWidth().toggleable(
                                value = checked,
                                role = Role.Checkbox,
                                onValueChange = { enabled ->
                                    selectedSections = if (enabled) selectedSections + section
                                    else selectedSections - section
                                },
                            ),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(checked = checked, onCheckedChange = null)
                            Text(label, Modifier.padding(start = 8.dp))
                        }
                    }
                    Text(
                        "Authorization records, live sessions, and installed modules are not restored. " +
                            "If a write fails, changes are rolled back to the current settings.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            confirmButton = {
                Button(
                    enabled = selectedSections.isNotEmpty(),
                    onClick = {
                        val error = SettingsBackup.apply(context, incoming, selectedSections)
                        pendingImport = null
                        if (error == null) {
                            val recreate = BackupDocument.Section.APPEARANCE in selectedSections
                            Toast.makeText(context, "Settings restored.", Toast.LENGTH_SHORT).show()
                            if (recreate) {
                                context.findActivity()?.recreate()
                            } else {
                                revision++
                                report("Settings restored from backup.")
                            }
                        } else {
                            report(error, isError = true)
                        }
                    },
                ) { Text("Restore selected") }
            },
            dismissButton = {
                TextButton(onClick = {
                    pendingImport = null
                    report("Restore cancelled. No settings were changed.")
                }) { Text("Cancel") }
            },
        )
    }
}

private fun readBackupText(context: Context, uri: Uri): String {
    val stream = context.contentResolver.openInputStream(uri)
        ?: throw IllegalArgumentException("Could not open the selected backup file.")
    return stream.use { input ->
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            require(out.size() + count <= BackupDocument.MAX_BYTES) { "Backup file exceeds 512 KiB." }
            out.write(buffer, 0, count)
        }
        out.toString("UTF-8")
    }
}

private fun writeText(context: Context, uri: Uri, text: String, mode: String) {
    val stream = context.contentResolver.openOutputStream(uri, mode)
        ?: throw IllegalArgumentException("Could not open the selected file for writing.")
    stream.use { output ->
        output.write(text.toByteArray(Charsets.UTF_8))
        output.flush()
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
