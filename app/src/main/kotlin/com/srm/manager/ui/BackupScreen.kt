package com.srm.manager.ui

import android.content.Context
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ghostlock.app.R
import com.ghostlock.app.ui.PhantomGroup
import com.srm.manager.data.BackupCodec
import com.srm.manager.data.BackupDocument
import com.srm.manager.data.BackupRestore
import com.srm.manager.data.SettingsBackup
import java.io.ByteArrayOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

private class LocalizedIoException(message: String) : Exception(message)

private fun backupErrorText(context: Context, message: String): String {
    val text = message.trim()
    val exact = when (text) {
        "Unsupported backup schema." -> R.string.mgr_bak_err_schema
        "Backup belongs to another application." -> R.string.mgr_bak_err_app
        "Invalid backup timestamp." -> R.string.mgr_bak_err_timestamp
        "Backup contains an unsupported setting." -> R.string.mgr_bak_err_setting
        "Backup settings are too large." -> R.string.mgr_bak_err_settings_large
        "Backup contains an unsupported appearance key." -> R.string.mgr_bak_err_appearance_key
        "Backup appearance data is too large." -> R.string.mgr_bak_err_appearance_large
        "Backup must not contain credentials." -> R.string.mgr_bak_err_credentials
        "Backup contains an invalid repository source." -> R.string.mgr_bak_err_source
        "Backup has duplicate repository sources." -> R.string.mgr_bak_err_source_duplicate
        "Backup repository configuration is too large." -> R.string.mgr_bak_err_source_config_large
        "Backup contains too many repository sources." -> R.string.mgr_bak_err_source_too_many
        "Backup contains an invalid repository configuration." -> R.string.mgr_bak_err_source_config
        "Backup contains too many templates." -> R.string.mgr_bak_err_templates_too_many
        "Backup has duplicate template ids." -> R.string.mgr_bak_err_template_duplicates
        "Backup contains too many authorization records." -> R.string.mgr_bak_err_auth_too_many
        "Backup contains an invalid authorization record." -> R.string.mgr_bak_err_auth_invalid
        "Backup contains too many module records." -> R.string.mgr_bak_err_modules_too_many
        "Backup contains an invalid module record." -> R.string.mgr_bak_err_module_invalid
        "Backup has duplicate module ids." -> R.string.mgr_bak_err_module_duplicates
        "Backup file exceeds 512 KiB." -> R.string.mgr_bak_file_too_large
        "Invalid backup JSON." -> R.string.mgr_bak_err_json
        "Backup integrity field is missing." -> R.string.mgr_bak_err_integrity_missing
        "Backup integrity check failed." -> R.string.mgr_bak_err_integrity_failed
        "Invalid backup sources." -> R.string.mgr_bak_err_sources
        "Invalid backup templates." -> R.string.mgr_bak_err_templates
        "Invalid backup authorizations." -> R.string.mgr_bak_err_authorizations
        "Invalid backup modules." -> R.string.mgr_bak_err_modules
        "Invalid backup map." -> R.string.mgr_bak_err_map
        "Invalid backup value." -> R.string.mgr_bak_err_value
        "Select at least one section to restore." -> R.string.mgr_bak_err_select_section
        "Could not create the recovery journal. No changes were applied." -> R.string.mgr_bak_err_journal
        SettingsBackup.STALE_PREVIEW -> R.string.mgr_bak_stale_preview
        BackupRestore.UNREADABLE -> R.string.mgr_bak_recovery_unreadable
        BackupRestore.RECOVERED -> R.string.mgr_bak_recovered
        BackupRestore.PENDING -> R.string.mgr_bak_recovery_pending
        BackupRestore.ROLLED_BACK -> R.string.mgr_bak_restore_rolled_back
        "Could not open the selected backup file." -> R.string.mgr_bak_open_failed
        "Could not open the selected file for writing." -> R.string.mgr_bak_open_write_failed
        else -> null
    }
    if (exact != null) return context.getString(exact)
    templateValidationTextOrNull(context, text)?.let { return it }
    return context.getString(R.string.mgr_bak_err_unknown, text)
}

private fun backupDiffText(context: Context, line: String): String {
    Regex("^Settings differ \\((\\d+) -> (\\d+) keys\\)$").matchEntire(line)?.let {
        val from = it.groupValues[1].toInt()
        val to = it.groupValues[2].toInt()
        return context.resources.getQuantityString(R.plurals.mgr_bak_diff_settings, to, from, to)
    }
    Regex("^Appearance differs \\((\\d+) -> (\\d+) keys\\)$").matchEntire(line)?.let {
        val from = it.groupValues[1].toInt()
        val to = it.groupValues[2].toInt()
        return context.resources.getQuantityString(R.plurals.mgr_bak_diff_appearance, to, from, to)
    }
    Regex("^Repository sources differ \\((\\d+) -> (\\d+)\\)$").matchEntire(line)?.let {
        return context.getString(R.string.mgr_bak_diff_sources, it.groupValues[1].toInt(), it.groupValues[2].toInt())
    }
    Regex("^Permission templates differ \\((\\d+) -> (\\d+)\\)$").matchEntire(line)?.let {
        return context.getString(R.string.mgr_bak_diff_templates, it.groupValues[1].toInt(), it.groupValues[2].toInt())
    }
    Regex("^Authorization records differ \\((\\d+) -> (\\d+)\\)$").matchEntire(line)?.let {
        return context.getString(R.string.mgr_bak_diff_authorizations, it.groupValues[1].toInt(), it.groupValues[2].toInt())
    }
    Regex("^Module inventory differs \\((\\d+) -> (\\d+)\\)$").matchEntire(line)?.let {
        return context.getString(R.string.mgr_bak_diff_modules, it.groupValues[1].toInt(), it.groupValues[2].toInt())
    }
    return line
}

private suspend fun <T> withIo(dispatcher: CoroutineDispatcher, block: () -> T): Result<T> =
    try {
        Result.success(withContext(dispatcher) { block() })
    } catch (cancellation: CancellationException) {
        throw cancellation
    } catch (error: Exception) {
        Result.failure(error)
    }

private fun importDefaults(document: BackupDocument): Set<BackupDocument.Section> =
    SettingsBackup.SECTIONS.filter { section ->
        when (section) {
            BackupDocument.Section.SETTINGS -> document.settings.isNotEmpty()
            BackupDocument.Section.APPEARANCE -> document.appearance.isNotEmpty()
            BackupDocument.Section.SOURCES -> document.sources.isNotEmpty() || document.sourceConfig.isNotBlank()
            BackupDocument.Section.TEMPLATES -> document.templates.isNotEmpty()
            else -> false
        }
    }.toSet()

@Composable
internal fun BackupSettingsScreen(ioDispatcher: CoroutineDispatcher = Dispatchers.IO) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    val mutex = remember { Mutex() }

    var current by remember { mutableStateOf<BackupDocument?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    var failure by remember { mutableStateOf(false) }
    var running by remember { mutableIntStateOf(1) }
    var pendingImport by remember { mutableStateOf<BackupDocument?>(null) }
    var previewDiff by remember { mutableStateOf<List<String>>(emptyList()) }
    var selectedSections by remember { mutableStateOf(emptySet<BackupDocument.Section>()) }
    val busy = running > 0

    fun report(message: String, isError: Boolean = false) {
        notice = message
        failure = isError
    }

    fun submit(allowQueue: Boolean = false, task: suspend () -> Unit) {
        if (!allowQueue && running > 0) return
        running++
        scope.launch {
            try {
                mutex.withLock { task() }
            } finally {
                running--
            }
        }
    }

    LaunchedEffect(context) {
        try {
            mutex.withLock {
                withIo(ioDispatcher) {
                    SettingsBackup.recover(context) to SettingsBackup.current(context)
                }.onSuccess { (recovery, snapshot) ->
                    current = snapshot
                    if (recovery != null) {
                        report(backupErrorText(context, recovery), isError = recovery != BackupRestore.RECOVERED)
                    }
                }.onFailure { error ->
                    report(
                        backupErrorText(
                            context,
                            error.message ?: resources.getString(R.string.mgr_bak_invalid_file),
                        ),
                        isError = true,
                    )
                }
            }
        } finally {
            running--
        }
    }

    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri == null) {
            report(resources.getString(R.string.mgr_bak_export_cancelled))
        } else {
            // A document result may arrive while the recreated screen is recovering.
            submit(allowQueue = true) {
                withIo(ioDispatcher) {
                    val text = BackupCodec.encode(SettingsBackup.current(context))
                    writeText(context, uri, text, "wt")
                }.onSuccess {
                    report(resources.getString(R.string.mgr_bak_exported))
                }.onFailure { error ->
                    report(
                        resources.getString(
                            R.string.mgr_bak_export_failed,
                            error.message?.let {
                                if (error is LocalizedIoException) it else backupErrorText(context, it)
                            } ?: resources.getString(R.string.mgr_bak_export_prepare_failed),
                        ),
                        isError = true,
                    )
                }
            }
        }
    }

    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) {
            report(resources.getString(R.string.mgr_bak_import_cancelled))
        } else {
            submit(allowQueue = true) {
                withIo(ioDispatcher) {
                    val raw = readBackupText(context, uri)
                    val document = BackupCodec.decode(raw)
                    val snapshot = SettingsBackup.current(context)
                    Triple(document, document.previewDiff(snapshot), snapshot)
                }.onSuccess { (document, diff, snapshot) ->
                    current = snapshot
                    pendingImport = document
                    previewDiff = diff
                    selectedSections = importDefaults(document)
                    failure = false
                    notice = null
                }.onFailure { error ->
                    report(
                        resources.getString(
                            R.string.mgr_bak_import_failed,
                            error.message?.let {
                                if (error is LocalizedIoException) it else backupErrorText(context, it)
                            } ?: resources.getString(R.string.mgr_bak_invalid_file),
                        ),
                        isError = true,
                    )
                }
            }
        }
    }

    if (busy) {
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
    notice?.let { message ->
        PhantomGroup(null) {
            Text(
                message,
                modifier = Modifier.semantics { if (failure) error(message) },
                color = if (failure) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
            )
        }
    }

    PhantomGroup(stringResource(R.string.mgr_bak_title)) {
        Text(
            stringResource(R.string.mgr_bak_intro),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            stringResource(R.string.mgr_bak_format, BackupDocument.SCHEMA),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                modifier = Modifier.weight(1f),
                enabled = !busy,
                onClick = {
                    if (running == 0) {
                        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
                        exporter.launch("phantomsu-settings-$stamp.json")
                    }
                },
            ) { Text(stringResource(R.string.mgr_bak_export_settings)) }
            OutlinedButton(
                modifier = Modifier.weight(1f),
                enabled = !busy,
                onClick = {
                    if (running == 0) {
                        importer.launch(arrayOf("application/json", "text/plain", "application/octet-stream"))
                    }
                },
            ) { Text(stringResource(R.string.mgr_bak_import_settings)) }
        }
    }

    current?.let { snapshot ->
        PhantomGroup(stringResource(R.string.mgr_bak_contents_title)) {
            Text(
                pluralStringResource(R.plurals.mgr_bak_contents_settings, snapshot.settings.size, snapshot.settings.size),
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(
                pluralStringResource(R.plurals.mgr_bak_contents_appearance, snapshot.appearance.size, snapshot.appearance.size),
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(
                stringResource(R.string.mgr_bak_contents_repos, snapshot.sources.size),
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(
                pluralStringResource(R.plurals.mgr_bak_contents_templates, snapshot.templates.size, snapshot.templates.size),
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(
                stringResource(R.string.mgr_bak_contents_excluded),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }

    pendingImport?.let { incoming ->
        val reviewed = current
        AlertDialog(
            onDismissRequest = {
                if (running == 0) {
                    pendingImport = null
                    report(resources.getString(R.string.mgr_bak_restore_cancelled))
                }
            },
            title = { Text(stringResource(R.string.mgr_bak_restore_title)) },
            text = {
                Column(
                    Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        stringResource(
                            R.string.mgr_bak_created,
                            incoming.createdAt.takeIf { it.isNotBlank() }
                                ?: stringResource(R.string.mgr_common_unknown),
                        ),
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Text(
                        stringResource(R.string.mgr_bak_schema_verified, incoming.schema),
                        style = MaterialTheme.typography.bodySmall,
                    )
                    if (previewDiff.isEmpty()) {
                        Text(stringResource(R.string.mgr_bak_no_diff))
                    } else {
                        Text(stringResource(R.string.mgr_bak_differences_heading), fontWeight = FontWeight.SemiBold)
                        previewDiff.forEach { line ->
                            Text(
                                stringResource(R.string.mgr_review_bullet, backupDiffText(context, line)),
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                    val excluded = incoming.excludedRestoreSections()
                    if (excluded.isNotEmpty()) {
                        val names = excluded.map { section ->
                            stringResource(
                                if (section == BackupDocument.Section.AUTHORIZATIONS)
                                    R.string.mgr_bak_section_authorizations
                                else R.string.mgr_bak_section_modules,
                            )
                        }.joinToString(", ")
                        Text(
                            stringResource(R.string.mgr_bak_excluded_present, names),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Text(stringResource(R.string.mgr_bak_select_sections), fontWeight = FontWeight.SemiBold)
                    SettingsBackup.SECTIONS.forEach { section ->
                        val label = when (section) {
                            BackupDocument.Section.SETTINGS ->
                                stringResource(R.string.mgr_bak_section_settings, incoming.settings.size)
                            BackupDocument.Section.APPEARANCE ->
                                stringResource(R.string.mgr_bak_section_appearance, incoming.appearance.size)
                            BackupDocument.Section.SOURCES ->
                                stringResource(R.string.mgr_bak_section_sources, incoming.sources.size)
                            BackupDocument.Section.TEMPLATES ->
                                stringResource(R.string.mgr_bak_section_templates, incoming.templates.size)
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
                        stringResource(R.string.mgr_bak_restore_notice),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            confirmButton = {
                Button(
                    enabled = reviewed != null && selectedSections.isNotEmpty() && !busy,
                    onClick = {
                        if (running == 0 && reviewed != null && selectedSections.isNotEmpty()) {
                            val selected = selectedSections
                            pendingImport = null
                            submit {
                                withIo(ioDispatcher) {
                                    val result = SettingsBackup.apply(context, incoming, selected, reviewed)
                                    result to SettingsBackup.current(context)
                                }.onSuccess { (result, snapshot) ->
                                    current = snapshot
                                    if (result == null) {
                                        Toast.makeText(
                                            context,
                                            resources.getString(R.string.mgr_bak_restored_toast),
                                            Toast.LENGTH_SHORT,
                                        ).show()
                                        report(resources.getString(R.string.mgr_bak_restored))
                                    } else {
                                        report(backupErrorText(context, result), isError = true)
                                    }
                                }.onFailure { error ->
                                    report(
                                        backupErrorText(
                                            context,
                                            error.message ?: resources.getString(R.string.mgr_bak_write_failed),
                                        ),
                                        isError = true,
                                    )
                                }
                            }
                        }
                    },
                ) { Text(stringResource(R.string.mgr_bak_restore_selected)) }
            },
            dismissButton = {
                TextButton(onClick = {
                    if (running == 0) {
                        pendingImport = null
                        report(resources.getString(R.string.mgr_bak_restore_cancelled))
                    }
                }) { Text(stringResource(R.string.mgr_common_cancel)) }
            },
        )
    }
}

private fun readBackupText(context: Context, uri: Uri): String {
    val stream = context.contentResolver.openInputStream(uri)
        ?: throw LocalizedIoException(context.getString(R.string.mgr_bak_open_failed))
    return stream.use { input ->
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            if (out.size() + count > BackupDocument.MAX_BYTES) {
                throw LocalizedIoException(context.getString(R.string.mgr_bak_file_too_large))
            }
            out.write(buffer, 0, count)
        }
        out.toString("UTF-8")
    }
}

private fun writeText(context: Context, uri: Uri, text: String, mode: String) {
    val stream = context.contentResolver.openOutputStream(uri, mode)
        ?: throw LocalizedIoException(context.getString(R.string.mgr_bak_open_write_failed))
    stream.use { output ->
        output.write(text.toByteArray(Charsets.UTF_8))
        output.flush()
    }
}
