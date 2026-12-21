package com.srm.manager.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.srm.manager.data.PackageReview
import com.srm.manager.data.formatByteSize

/** Shared review screen for local and catalog packages. Nothing installs without confirmation. */
@Composable
internal fun PackageReviewDialog(
    review: PackageReview,
    busy: Boolean = false,
    onCancel: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = { if (!busy) onCancel() },
        title = { Text(if (review.confirmEnabled) "Review package" else "Package cannot be installed") },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    (review.moduleName ?: "Unnamed package") +
                        (review.moduleId?.let { "\nModule $it" } ?: ""),
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    "Version ${review.moduleVersion ?: "not provided"}" +
                        if (review.moduleVersionCode > 0) " (${review.moduleVersionCode})" else "",
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    "Source: ${review.provenance.label} (${review.provenance.kind.label})" +
                        (review.provenance.sourceUrl?.let { "\n$it" } ?: ""),
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    "Archive: ${review.archiveName} · ${formatByteSize(review.archiveBytes)}",
                    style = MaterialTheme.typography.bodySmall,
                )
                Text("Change: ${review.versionChange.label}", style = MaterialTheme.typography.bodySmall)
                Text(
                    "SHA-256: ${review.computedSha256.ifBlank { "unavailable" }}",
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    if (review.digestAvailable) {
                        "Expected digest from source: ${review.digestExpected}"
                    } else {
                        "Expected digest: not provided by the source (digest unavailable)."
                    },
                    style = MaterialTheme.typography.bodySmall,
                )
                if (review.blockingReasons.isNotEmpty()) {
                    Text("Installation blocked", style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.error)
                    review.blockingReasons.forEach { reason ->
                        Text("• $reason", color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall)
                    }
                }
                if (review.warnings.isNotEmpty()) {
                    Text("Warnings", style = MaterialTheme.typography.labelLarge)
                    review.warnings.forEach { warning ->
                        Text("• $warning", style = MaterialTheme.typography.bodySmall)
                    }
                }
                Text("Risk reasons", style = MaterialTheme.typography.labelLarge)
                review.riskReasons.forEach { reason ->
                    Text("• $reason", style = MaterialTheme.typography.bodySmall)
                }
                Text("Unknown evidence", style = MaterialTheme.typography.labelLarge)
                review.unknownEvidence.forEach { evidence ->
                    Text("• $evidence", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text(
                    review.statusLabel,
                    style = MaterialTheme.typography.labelLarge,
                    color = if (review.confirmEnabled) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.error,
                )
            }
        },
        confirmButton = {
            Button(
                enabled = review.confirmEnabled && !busy,
                onClick = onConfirm,
            ) {
                Text(if (busy) "Installing…" else "Install package")
            }
        },
        dismissButton = {
            TextButton(enabled = !busy, onClick = onCancel) { Text("Cancel") }
        },
    )
}
