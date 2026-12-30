package com.srm.manager.ui

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ghostlock.app.R
import com.srm.manager.data.WebUiDownloadPhase
import com.srm.manager.data.WebUiDownloadPolicy
import com.srm.manager.data.WebUiDownloadProgress
import com.srm.manager.data.WebUiDownloadRequest
import com.srm.manager.data.WebUiFilenameError
import com.srm.manager.data.formatByteSize

@Composable
internal fun webUiFilenameErrorText(raw: String): String? = when (WebUiDownloadPolicy.validateFilename(raw)) {
    null -> null
    WebUiFilenameError.EMPTY -> stringResource(R.string.mgr_webui_download_err_empty)
    WebUiFilenameError.TOO_LONG -> stringResource(R.string.mgr_webui_download_err_long)
    WebUiFilenameError.INVALID_CHARACTER -> stringResource(R.string.mgr_webui_download_err_chars)
    WebUiFilenameError.RESERVED_NAME -> stringResource(R.string.mgr_webui_download_err_reserved)
}

/**
 * Explicit confirmation before a module WebUI file is fetched. The selected
 * name is validated again before the Android document picker receives it.
 */
@Composable
internal fun WebUiDownloadConfirmDialog(
    request: WebUiDownloadRequest,
    onCancel: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var filename by remember(request) { mutableStateOf(request.suggestedFilename) }
    val validation = webUiFilenameErrorText(filename)
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(stringResource(R.string.mgr_webui_download_title)) },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    stringResource(R.string.mgr_webui_download_source, request.path),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = filename,
                    onValueChange = { filename = it.take(200) },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    isError = validation != null,
                    label = { Text(stringResource(R.string.mgr_webui_download_filename)) },
                )
                validation?.let { message ->
                    Text(
                        message,
                        modifier = Modifier.semantics { error(message) },
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                Text(
                    stringResource(R.string.mgr_webui_download_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            Button(
                enabled = validation == null,
                onClick = {
                    WebUiDownloadPolicy.normalizeFilename(filename)?.let(onConfirm)
                },
            ) { Text(stringResource(R.string.mgr_webui_download_choose)) }
        },
        dismissButton = {
            TextButton(onClick = onCancel) {
                Text(stringResource(R.string.mgr_common_cancel))
            }
        },
    )
}

@Composable
internal fun webUiDownloadProgressText(progress: WebUiDownloadProgress?): String = when {
    progress == null || progress.phase == WebUiDownloadPhase.FETCHING ->
        stringResource(R.string.mgr_webui_download_fetching)
    progress.total >= 0L ->
        stringResource(
            R.string.mgr_webui_download_saving,
            formatByteSize(progress.written),
            formatByteSize(progress.total),
        )
    else -> stringResource(R.string.mgr_webui_download_saving_unknown, formatByteSize(progress.written))
}

@Composable
internal fun WebUiDownloadProgressDialog(
    progress: WebUiDownloadProgress?,
    filename: String,
    onCancel: () -> Unit,
) {
    val fraction = progress?.fraction
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(stringResource(R.string.mgr_webui_download_progress_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(filename, fontWeight = FontWeight.Medium)
                if (fraction != null) {
                    LinearProgressIndicator(
                        progress = { fraction },
                        modifier = Modifier.fillMaxWidth(),
                    )
                } else {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
                Text(
                    webUiDownloadProgressText(progress),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onCancel) {
                Text(stringResource(R.string.mgr_webui_download_cancel))
            }
        },
    )
}

/** Removes a partially written document after cancellation or failure. */
internal fun deletePartialWebUiDownload(context: Context, uri: Uri) {
    runCatching {
        val removed = if (DocumentsContract.isDocumentUri(context, uri)) {
            DocumentsContract.deleteDocument(context.contentResolver, uri)
        } else {
            context.contentResolver.delete(uri, null, null) > 0
        }
        if (!removed) context.contentResolver.delete(uri, null, null)
    }
}
