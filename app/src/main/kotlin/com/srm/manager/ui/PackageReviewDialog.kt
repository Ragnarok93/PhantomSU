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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.ghostlock.app.R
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
    val unnamed = stringResource(R.string.mgr_review_unnamed)
    val identity = buildString {
        append(review.moduleName ?: unnamed)
        review.moduleId?.let { id ->
            append('\n')
            append(stringResource(R.string.mgr_review_module_inline, id))
        }
    }
    val version = buildString {
        append(
            stringResource(
                R.string.mgr_review_version,
                review.moduleVersion ?: stringResource(R.string.mgr_review_version_not_provided),
            ),
        )
        if (review.moduleVersionCode > 0) append(" (${review.moduleVersionCode})")
    }
    val source = buildString {
        append(
            stringResource(
                R.string.mgr_review_source,
                review.provenance.label,
                provenanceKindText(review.provenance.kind),
            ),
        )
        review.provenance.sourceUrl?.let { append("\n$it") }
    }
    AlertDialog(
        onDismissRequest = { if (!busy) onCancel() },
        title = {
            Text(
                stringResource(
                    if (review.confirmEnabled) R.string.mgr_review_title else R.string.mgr_review_title_blocked,
                ),
            )
        },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(identity, style = MaterialTheme.typography.bodyMedium)
                Text(version, style = MaterialTheme.typography.bodySmall)
                Text(source, style = MaterialTheme.typography.bodySmall)
                Text(
                    stringResource(
                        R.string.mgr_review_archive,
                        review.archiveName,
                        formatByteSize(review.archiveBytes),
                    ),
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    stringResource(R.string.mgr_review_change, versionChangeText(review.versionChange)),
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    stringResource(
                        R.string.mgr_review_sha,
                        review.computedSha256.ifBlank { stringResource(R.string.mgr_review_unavailable) },
                    ),
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    if (review.digestAvailable) {
                        stringResource(R.string.mgr_review_expected_digest, review.digestExpected.orEmpty())
                    } else {
                        stringResource(R.string.mgr_review_expected_digest_missing)
                    },
                    style = MaterialTheme.typography.bodySmall,
                )
                if (review.blockingReasons.isNotEmpty()) {
                    Text(
                        stringResource(R.string.mgr_review_installation_blocked),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.error,
                    )
                    review.blockingReasons.forEach { reason ->
                        Text(
                            stringResource(R.string.mgr_review_bullet, packageBlockingReasonText(reason)),
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
                if (review.warnings.isNotEmpty()) {
                    Text(stringResource(R.string.mgr_review_warnings), style = MaterialTheme.typography.labelLarge)
                    review.warnings.forEach { warning ->
                        Text(
                            stringResource(R.string.mgr_review_bullet, packageWarningText(warning)),
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
                Text(stringResource(R.string.mgr_review_risk_reasons), style = MaterialTheme.typography.labelLarge)
                review.riskReasons.forEach { risk ->
                    Text(
                        stringResource(
                            R.string.mgr_review_bullet,
                            packageRiskText(risk, review.provenance.label),
                        ),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                Text(stringResource(R.string.mgr_review_unknown_evidence), style = MaterialTheme.typography.labelLarge)
                review.unknownEvidence.forEach { evidence ->
                    Text(
                        stringResource(
                            R.string.mgr_review_bullet,
                            packageUnknownEvidenceText(evidence, review.moduleVersionCode),
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(
                    stringResource(
                        if (review.confirmEnabled) R.string.mgr_review_status_ready
                        else R.string.mgr_review_status_blocked,
                    ),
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
                Text(
                    stringResource(
                        if (busy) R.string.mgr_review_installing else R.string.mgr_review_install,
                    ),
                )
            }
        },
        dismissButton = {
            TextButton(enabled = !busy, onClick = onCancel) {
                Text(stringResource(R.string.mgr_common_cancel))
            }
        },
    )
}
