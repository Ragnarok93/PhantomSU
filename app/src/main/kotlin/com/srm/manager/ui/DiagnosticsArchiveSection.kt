package com.srm.manager.ui

import android.content.Intent
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ghostlock.app.BuildConfig
import com.ghostlock.app.R
import com.ghostlock.app.data.AppearancePreferences
import com.ghostlock.app.data.ManagerLockPreferences
import com.ghostlock.app.ui.PhantomGroup
import com.srm.manager.data.DiagnosticsArchive
import com.srm.manager.data.ManagerSnapshot
import com.srm.manager.data.auditLine
import com.srm.manager.data.supportsCatalog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Diagnostics archive preview, save and share.
 *
 * The preview text and the pending save copy stay in memory only. Never store
 * the raw archive in saved state or preferences: after recreation the pending
 * copy is gone, so the save result asks for a fresh review instead of writing.
 * Storage work runs on [ioDispatcher], not on the UI thread.
 */
@Composable
internal fun DiagnosticsArchiveSection(
    snapshot: ManagerSnapshot,
    moduleInventoryAvailable: Boolean,
    ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    val appearance = remember(context) { AppearancePreferences(context) }
    val lockPreferences = remember(context) { ManagerLockPreferences(context) }
    var archive by remember { mutableStateOf<String?>(null) }
    var pendingArchive by remember { mutableStateOf<String?>(null) }
    var exportNotice by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    val archiveSaver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        val text = pendingArchive
        pendingArchive = null
        when {
            uri == null -> exportNotice = resources.getString(R.string.mgr_diag_save_cancelled)
            text == null -> exportNotice = resources.getString(R.string.mgr_diag_save_interrupted)
            else -> {
                val openFailed = resources.getString(R.string.mgr_package_open_failed)
                val writeFailed = resources.getString(R.string.mgr_diag_write_failed)
                val saved = resources.getString(R.string.mgr_diag_saved)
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
                                R.string.mgr_diag_save_failed,
                                error.message ?: writeFailed,
                            )
                        },
                    )
                }
            }
        }
    }
    PhantomGroup(stringResource(R.string.mgr_diag_archive_title)) {
        Text(
            stringResource(R.string.mgr_diag_archive_desc),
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
        DiagnosticsPreviewControls(hasEntries = snapshot.audit.isNotEmpty()) { includeAudit ->
            archive = DiagnosticsArchive.build(
                appVersion = BuildConfig.VERSION_NAME,
                appVersionCode = BuildConfig.VERSION_CODE,
                deviceModel = Build.MODEL,
                androidRelease = Build.VERSION.RELEASE,
                sdkInt = Build.VERSION.SDK_INT,
                snapshot = snapshot,
                catalogSupported = supportsCatalog(Build.MODEL, snapshot.kernel.release.orEmpty()),
                logs = if (includeAudit) snapshot.audit.takeLast(DiagnosticsArchive.MAX_LOGS).map { it.auditLine() } else emptyList(),
                managerConfig = mapOf(
                    "theme_mode" to appearance.themeMode,
                    "navigation_style" to appearance.navigationStyle,
                    "dynamic_colors" to appearance.dynamicColors.toString(),
                    "amoled" to appearance.blackBackground.toString(),
                    "language" to appearance.language,
                    "webui_debug_logging" to appearance.webUiDebugLogging.toString(),
                    "manager_lock_enabled" to lockPreferences.enabled.toString(),
                    "relock_seconds" to lockPreferences.relockSeconds.toString(),
                ),
                dependencies = mapOf(
                    "service" to snapshot.service.name,
                    "catalog_supported" to supportsCatalog(Build.MODEL, snapshot.kernel.release.orEmpty()).toString(),
                    "module_inventory" to if (moduleInventoryAvailable) "available" else "unavailable",
                ),
            )
        }
    }
    archive?.let { text ->
        AlertDialog(
            onDismissRequest = { archive = null },
            title = { Text(stringResource(R.string.mgr_diag_preview_title)) },
            text = {
                SelectionContainer {
                    Text(text, Modifier.verticalScroll(rememberScrollState()), fontFamily = FontFamily.Monospace, fontSize = 11.sp)
                }
            },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = {
                        pendingArchive = text
                        archiveSaver.launch("phantomsu-diagnostics.txt")
                    }) { Text(stringResource(R.string.mgr_action_save)) }
                    TextButton(onClick = {
                        val subject = resources.getString(R.string.mgr_diag_share_subject)
                        val send = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_SUBJECT, subject)
                            putExtra(Intent.EXTRA_TEXT, text)
                        }
                        runCatching {
                            context.startActivity(
                                Intent.createChooser(send, resources.getString(R.string.mgr_diag_share_chooser)),
                            )
                        }
                    }) { Text(stringResource(R.string.mgr_action_share)) }
                }
            },
            dismissButton = {
                TextButton(onClick = { archive = null }) { Text(stringResource(R.string.mgr_common_close)) }
            },
        )
    }
}
