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
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.ghostlock.app.R
import com.srm.manager.data.PackageReview
import com.srm.manager.data.RiskProtectionState
import com.srm.manager.data.formatByteSize

/** Shared review screen for local, catalog and update packages. Nothing installs without confirmation. */
@Composable
internal fun PackageReviewDialog(
    review: PackageReview,
    busy: Boolean = false,
    riskProtection: RiskProtectionState = RiskProtectionState.UNKNOWN,
    onCancel: () -> Unit,
    onConfirm: () -> Unit,
) {
    val unnamed = stringResource(R.string.mgr_review_unnamed)
    val unknown = stringResource(R.string.mgr_common_unknown)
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
        review.moduleVersionCode?.let { code -> append(" ($code)") }
    }
    val installedVersion = review.installedVersion?.let { name ->
        val code = review.installedVersionCode?.toString() ?: unknown
        stringResource(R.string.mgr_review_installed_version, "$name (versionCode $code)")
    }
    val advertisedParts = listOfNotNull(
        review.provenance.advertisedVersion?.takeIf { it.isNotBlank() },
        review.provenance.advertisedVersionCode?.let { "versionCode $it" },
    )
    val advertisedVersion = advertisedParts.takeIf { it.isNotEmpty() }?.let { parts ->
        stringResource(R.string.mgr_review_advertised_version, parts.joinToString(" · "))
    }
    val source = buildString {
        append(
            stringResource(
                R.string.mgr_review_source,
                review.provenance.label,
                provenanceKindText(review.provenance.kind),
            ),
        )
        review.provenance.sourceHost?.let { host ->
            append('\n')
            append(stringResource(R.string.mgr_review_source_host, host))
        }
    }
    val scannerStatus = riskProtectionText(riskProtection)
    val scannerProtection = stringResource(R.string.mgr_review_risk_protection, scannerStatus)
    val statusLine = stringResource(
        if (review.confirmEnabled) R.string.mgr_review_status_ready
        else R.string.mgr_review_status_blocked,
    )
    AlertDialog(
        onDismissRequest = { if (!busy) onCancel() },
        title = {
            Text(
                stringResource(
                    if (review.confirmEnabled) R.string.mgr_review_title else R.string.mgr_review_title_blocked,
                ),
                modifier = Modifier.semantics { heading() },
            )
        },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(identity, style = MaterialTheme.typography.bodyMedium)
                Text(version, style = MaterialTheme.typography.bodySmall)
                installedVersion?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                advertisedVersion?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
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
                Text(
                    scannerProtection,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (riskProtection == RiskProtectionState.ENABLED) {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    } else {
                        MaterialTheme.colorScheme.error
                    },
                    modifier = Modifier.semantics {
                        if (riskProtection != RiskProtectionState.ENABLED) error(scannerProtection)
                    },
                )
                Text(
                    stringResource(
                        when (riskProtection) {
                            RiskProtectionState.ENABLED -> R.string.mgr_risk_protection_enabled
                            RiskProtectionState.DISABLED -> R.string.mgr_risk_protection_disabled
                            RiskProtectionState.UNKNOWN -> R.string.mgr_risk_protection_unknown
                        },
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (review.blockingReasons.isNotEmpty()) {
                    Text(
                        stringResource(R.string.mgr_review_installation_blocked),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.error,
                    )
                    review.blockingReasons.forEach { reason ->
                        val bullet = stringResource(R.string.mgr_review_bullet, packageBlockingReasonText(reason))
                        Text(
                            bullet,
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.semantics { error(bullet) },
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
                if (busy) {
                    Text(
                        stringResource(R.string.mgr_review_installing_risk_note),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(
                    statusLine,
                    style = MaterialTheme.typography.labelLarge,
                    color = if (review.confirmEnabled) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.error,
                    modifier = Modifier.semantics { if (!review.confirmEnabled) error(statusLine) },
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
