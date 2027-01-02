package com.srm.manager.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.ghostlock.app.R
import com.srm.manager.data.LocalPackageError
import com.srm.manager.data.ModulePropProblem
import com.srm.manager.data.PackageBlockingReason
import com.srm.manager.data.PackageProvenanceKind
import com.srm.manager.data.PackageRisk
import com.srm.manager.data.PackageUnknownEvidence
import com.srm.manager.data.PackageWarning
import com.srm.manager.data.RiskProtectionState
import com.srm.manager.data.VersionChange
import com.srm.manager.data.ZipValidationProblem

@Composable
internal fun zipValidationProblemText(problem: ZipValidationProblem): String = when (problem) {
    ZipValidationProblem.TempFileFailed -> stringResource(R.string.mgr_zip_temp_failed)
    ZipValidationProblem.Empty -> stringResource(R.string.mgr_zip_empty)
    ZipValidationProblem.InvalidZip -> stringResource(R.string.mgr_zip_invalid)
    ZipValidationProblem.TooLarge -> stringResource(R.string.mgr_zip_too_large)
    ZipValidationProblem.TooManyEntries -> stringResource(R.string.mgr_zip_too_many_entries)
    ZipValidationProblem.UnnamedEntry -> stringResource(R.string.mgr_zip_unnamed)
    ZipValidationProblem.EmptyEntryName -> stringResource(R.string.mgr_zip_empty_name)
    ZipValidationProblem.InvalidEntryName -> stringResource(R.string.mgr_zip_invalid_name)
    ZipValidationProblem.BackslashPath -> stringResource(R.string.mgr_zip_backslash)
    ZipValidationProblem.AbsolutePath -> stringResource(R.string.mgr_zip_absolute)
    ZipValidationProblem.PathTraversal -> stringResource(R.string.mgr_zip_traversal)
    is ZipValidationProblem.DuplicateEntry -> stringResource(R.string.mgr_zip_duplicate, problem.name)
    is ZipValidationProblem.SymbolicLink -> stringResource(R.string.mgr_zip_symlink, problem.name)
    is ZipValidationProblem.DeviceNode -> stringResource(R.string.mgr_zip_device_node, problem.name)
    is ZipValidationProblem.EntryTooLarge -> stringResource(R.string.mgr_zip_entry_large, problem.name)
    is ZipValidationProblem.EntryExpansion -> stringResource(R.string.mgr_zip_entry_ratio, problem.name)
    ZipValidationProblem.ExpandedTooLarge -> stringResource(R.string.mgr_zip_expanded_large)
    is ZipValidationProblem.EntrySizeMismatch -> stringResource(R.string.mgr_zip_size_mismatch, problem.name)
}

@Composable
internal fun modulePropProblemText(problem: ModulePropProblem): String = when (problem) {
    ModulePropProblem.MissingProp -> stringResource(R.string.mgr_prop_missing)
    ModulePropProblem.PropIsDirectory -> stringResource(R.string.mgr_prop_directory)
    ModulePropProblem.PropTooLarge -> stringResource(R.string.mgr_prop_too_large)
    ModulePropProblem.NoModuleId -> stringResource(R.string.mgr_prop_no_id)
    is ModulePropProblem.InvalidModuleId -> stringResource(R.string.mgr_prop_invalid_id, problem.id)
    ModulePropProblem.InvalidVersionCode -> stringResource(R.string.mgr_prop_invalid_code)
    is ModulePropProblem.CatalogIdMismatch ->
        stringResource(R.string.mgr_prop_id_mismatch, problem.moduleId, problem.expectedModuleId)
}

@Composable
internal fun packageBlockingReasonText(reason: PackageBlockingReason): String = when (reason) {
    PackageBlockingReason.DigestMismatch -> stringResource(R.string.mgr_review_block_digest_mismatch)
    PackageBlockingReason.DigestUnavailable -> stringResource(R.string.mgr_review_block_digest_unavailable)
    PackageBlockingReason.ArchiveUnreadable -> stringResource(R.string.mgr_review_block_archive_unreadable)
    is PackageBlockingReason.Archive -> zipValidationProblemText(reason.problem)
    is PackageBlockingReason.ModuleProp -> modulePropProblemText(reason.problem)
    is PackageBlockingReason.VersionCodeConflict ->
        stringResource(R.string.mgr_review_block_code_conflict, reason.archive, reason.advertised)
}

@Composable
internal fun packageWarningText(warning: PackageWarning): String = when (warning) {
    PackageWarning.UnsafeReplacement -> stringResource(R.string.mgr_review_warn_unsafe_replacement)
    is PackageWarning.Downgrade -> stringResource(
        R.string.mgr_review_warn_downgrade,
        warning.installedVersion,
        warning.archiveVersion ?: stringResource(R.string.mgr_common_unknown),
    )
}

@Composable
internal fun packageRiskText(risk: PackageRisk, provenanceLabel: String): String = when (risk) {
    PackageRisk.STRUCTURAL_ONLY -> stringResource(R.string.mgr_review_risk_structural)
    PackageRisk.ROOT_SCRIPTS -> stringResource(R.string.mgr_review_risk_scripts)
    PackageRisk.NO_PUBLISHER_SIGNATURE -> stringResource(R.string.mgr_review_risk_no_signature)
    PackageRisk.LOCAL_PROVENANCE -> stringResource(R.string.mgr_review_risk_local)
    PackageRisk.CATALOG_PROVENANCE -> stringResource(R.string.mgr_review_risk_catalog, provenanceLabel)
    PackageRisk.REMOTE_UPDATE_PROVENANCE -> stringResource(R.string.mgr_review_risk_remote, provenanceLabel)
}

@Composable
internal fun packageUnknownEvidenceText(evidence: PackageUnknownEvidence, archiveVersionCode: Int?): String = when (evidence) {
    PackageUnknownEvidence.EXPECTED_DIGEST_NOT_PROVIDED -> stringResource(R.string.mgr_unknown_expected_digest)
    PackageUnknownEvidence.PUBLISHER_IDENTITY_UNAVAILABLE -> stringResource(R.string.mgr_unknown_publisher)
    PackageUnknownEvidence.DEVICE_COMPATIBILITY_UNVERIFIED -> stringResource(R.string.mgr_unknown_device)
    PackageUnknownEvidence.INSTALLED_VERSION_CODE_UNAVAILABLE -> stringResource(R.string.mgr_unknown_version_code)
    PackageUnknownEvidence.ARCHIVE_VERSION_CODE_AVAILABLE ->
        if (archiveVersionCode != null) {
            stringResource(R.string.mgr_unknown_version_code_archive, archiveVersionCode)
        } else {
            stringResource(R.string.mgr_unknown_archive_code)
        }
    PackageUnknownEvidence.ARCHIVE_VERSION_CODE_UNAVAILABLE -> stringResource(R.string.mgr_unknown_archive_code)
}

@Composable
internal fun riskProtectionText(state: RiskProtectionState): String = stringResource(
    when (state) {
        RiskProtectionState.ENABLED -> R.string.mgr_risk_protection_enabled
        RiskProtectionState.DISABLED -> R.string.mgr_risk_protection_disabled
        RiskProtectionState.UNKNOWN -> R.string.mgr_risk_protection_unknown
    },
)

@Composable
internal fun versionChangeText(change: VersionChange): String = stringResource(
    when (change) {
        VersionChange.NEW_INSTALL -> R.string.mgr_version_new
        VersionChange.UPGRADE -> R.string.mgr_version_upgrade
        VersionChange.DOWNGRADE -> R.string.mgr_version_downgrade
        VersionChange.SAME_VERSION -> R.string.mgr_version_same
        VersionChange.UNKNOWN -> R.string.mgr_version_unknown
    },
)

@Composable
internal fun provenanceKindText(kind: PackageProvenanceKind): String = stringResource(
    when (kind) {
        PackageProvenanceKind.LOCAL_FILE -> R.string.mgr_provenance_local
        PackageProvenanceKind.CATALOG -> R.string.mgr_provenance_catalog
        PackageProvenanceKind.REMOTE_UPDATE -> R.string.mgr_provenance_remote_update
    },
)

@Composable
internal fun localPackageErrorText(error: LocalPackageError): String = stringResource(
    when (error) {
        LocalPackageError.CACHE_NOT_DIRECTORY -> R.string.mgr_local_error_cache_not_dir
        LocalPackageError.REVIEW_STORAGE_UNAVAILABLE -> R.string.mgr_local_error_storage
        LocalPackageError.ARCHIVE_TOO_LARGE -> R.string.mgr_local_error_too_large
        LocalPackageError.ARCHIVE_EMPTY -> R.string.mgr_local_error_empty
    },
)

@Composable
internal fun consentActionLabel(action: ConsentAction): String = stringResource(
    when (action) {
        ConsentAction.GRANT -> R.string.mgr_consent_action_grant
        ConsentAction.DENY -> R.string.mgr_consent_action_deny
        ConsentAction.REVOKE -> R.string.mgr_consent_action_revoke
        ConsentAction.UNDENY -> R.string.mgr_consent_action_undeny
        ConsentAction.APPROVE_ONCE -> R.string.mgr_consent_action_once
        ConsentAction.APPROVE_TIMED -> R.string.mgr_consent_action_timed
        ConsentAction.APPROVE_ALWAYS -> R.string.mgr_consent_action_always
        ConsentAction.REJECT -> R.string.mgr_consent_action_reject
    },
)

@Composable
internal fun consentRejectText(reason: ConsentRejectReason, uid: Int? = null): String = when (reason) {
    ConsentRejectReason.NO_DECISION -> stringResource(R.string.mgr_consent_reject_no_decision)
    ConsentRejectReason.ALREADY_IN_PROGRESS -> stringResource(R.string.mgr_consent_reject_in_progress)
    ConsentRejectReason.EXPIRED -> stringResource(R.string.mgr_consent_reject_expired)
    ConsentRejectReason.SERVICE_UNAVAILABLE -> stringResource(R.string.mgr_consent_reject_service)
    ConsentRejectReason.SESSION_REQUIRED -> stringResource(R.string.mgr_consent_reject_session)
    ConsentRejectReason.USER_UNSUPPORTED -> stringResource(R.string.mgr_consent_reject_user)
    ConsentRejectReason.SESSION_CHANGED -> stringResource(R.string.mgr_consent_reject_session_changed)
    ConsentRejectReason.ACTOR_CHANGED -> stringResource(R.string.mgr_consent_reject_actor_changed)
    ConsentRejectReason.UID_UNSUPPORTED -> stringResource(R.string.mgr_consent_reject_uid)
    ConsentRejectReason.IDENTITY_UNAVAILABLE -> stringResource(R.string.mgr_consent_reject_identity)
    ConsentRejectReason.SCOPE_CHANGED -> stringResource(R.string.mgr_consent_reject_scope)
    ConsentRejectReason.RULE_EXISTS -> stringResource(R.string.mgr_consent_reject_rule_exists, uid ?: -1)
    ConsentRejectReason.RULE_MISSING -> stringResource(R.string.mgr_consent_reject_rule_missing, uid ?: -1)
    ConsentRejectReason.REQUEST_GONE -> stringResource(R.string.mgr_consent_reject_request_gone)
}

@Composable
internal fun sharedUidScopeText(scope: SharedUidScope): String = stringResource(
    R.string.mgr_shared_uid_scope,
    scope.uid,
    scope.packages.joinToString(", "),
    scope.selectedPackage,
)

@Composable
internal fun sharedUidCardText(card: SharedUidCard): String = stringResource(
    R.string.mgr_shared_uid_card,
    card.uid,
    card.packages.joinToString(", "),
)

@Composable
internal fun appFacingSuText(status: AppFacingSuStatus): String = stringResource(
    when (status.state) {
        AppFacingSuState.UNAVAILABLE -> R.string.mgr_su_unavailable
        AppFacingSuState.MOUNTED -> R.string.mgr_su_mounted
        AppFacingSuState.NOT_MOUNTED -> R.string.mgr_su_not_mounted
    },
)

@Composable
internal fun authorizationPolicyLabel(status: AuthorizationStatus, durationText: String): String = stringResource(
    R.string.mgr_auth_policy_line,
    stringResource(
        when (status.policyDecision) {
            PolicyDecision.ALLOWED -> R.string.mgr_auth_policy_allowed
            PolicyDecision.DENIED -> R.string.mgr_auth_policy_denied
        },
    ),
    durationText,
)

@Composable
internal fun authorizationAccessLabel(status: AuthorizationStatus): String = stringResource(
    when (status.accessEvidence) {
        AccessEvidence.Unverified -> R.string.mgr_auth_access_unverified
        is AccessEvidence.RecordedDenial -> R.string.mgr_auth_access_denied_request
    },
)

@Composable
internal fun authorizationAccessDetail(status: AuthorizationStatus): String = when (val evidence = status.accessEvidence) {
    AccessEvidence.Unverified -> stringResource(
        if (status.policyDecision == PolicyDecision.DENIED) {
            R.string.mgr_auth_detail_deny_rule
        } else {
            R.string.mgr_auth_detail_unverified
        },
    )
    is AccessEvidence.RecordedDenial -> stringResource(R.string.mgr_auth_detail_denied, evidence.timestamp)
}

@Composable
internal fun moduleOrderLabel(order: ModuleOrder): String = stringResource(
    when (order) {
        ModuleOrder.ORIGINAL -> R.string.mgr_module_order_default
        ModuleOrder.NAME -> R.string.mgr_module_order_name_asc
        ModuleOrder.REVERSE -> R.string.mgr_module_order_name_desc
        ModuleOrder.ENABLED -> R.string.mgr_module_order_enabled
        ModuleOrder.ACTION -> R.string.mgr_module_order_action
        ModuleOrder.WEB_UI -> R.string.mgr_module_order_webui
        ModuleOrder.SIZE_ASC -> R.string.mgr_module_order_size_asc
        ModuleOrder.SIZE_DESC -> R.string.mgr_module_order_size_desc
    },
)

@Composable
internal fun softRestartLabel(state: SoftRestartState): String = stringResource(
    when (state) {
        SoftRestartState.SHIZUKU_UNAVAILABLE -> R.string.mgr_soft_shizuku_unavailable
        SoftRestartState.PERMISSION_REQUIRED -> R.string.mgr_soft_permission_required
        SoftRestartState.SERVICE_UNAVAILABLE -> R.string.mgr_soft_service_unavailable
        SoftRestartState.INSTALLATION_INCOMPLETE -> R.string.mgr_soft_installation_incomplete
        SoftRestartState.SESSION_ENDED -> R.string.mgr_soft_session_ended
        SoftRestartState.UNSUPPORTED_PROFILE -> R.string.mgr_soft_unsupported_profile
        SoftRestartState.READY -> R.string.mgr_soft_ready
        SoftRestartState.RUNNING -> R.string.mgr_soft_running
        SoftRestartState.COMPLETE -> R.string.mgr_soft_complete
        SoftRestartState.FAILED -> R.string.mgr_soft_failed
        SoftRestartState.NOT_IMPLEMENTED -> R.string.mgr_soft_not_implemented
    },
)

@Composable
internal fun softRestartStatusText(snapshot: com.srm.manager.data.ManagerSnapshot): String = when (
    snapshot.softRestartState()
) {
    SoftRestartState.RUNNING -> stringResource(
        R.string.mgr_soft_running_detail,
        snapshot.softRestart.step.ifBlank { "-" },
    )
    SoftRestartState.FAILED -> stringResource(
        R.string.mgr_soft_failed_detail,
        snapshot.softRestart.error.ifBlank { "-" },
    )
    SoftRestartState.COMPLETE -> stringResource(R.string.mgr_soft_complete)
    SoftRestartState.READY -> stringResource(R.string.mgr_soft_ready)
    else -> softRestartLabel(snapshot.softRestartState())
}

@Composable
internal fun providerSummaryText(summary: ProviderSummary): String = when (summary) {
    ProviderSummary.Unavailable -> stringResource(R.string.mgr_provider_unavailable)
    ProviderSummary.Unconfirmed -> stringResource(R.string.mgr_provider_unconfirmed)
    ProviderSummary.InjectedRunning -> stringResource(R.string.mgr_provider_injected_running)
    ProviderSummary.Injected -> stringResource(R.string.mgr_provider_injected)
    ProviderSummary.Ready -> stringResource(R.string.mgr_provider_ready)
    ProviderSummary.InventoryUnavailable -> stringResource(R.string.mgr_provider_inventory_unavailable)
    ProviderSummary.NoProvider -> stringResource(R.string.mgr_provider_no_compatible)
    ProviderSummary.SelinuxUnavailable -> stringResource(R.string.mgr_provider_selinux_unavailable)
    is ProviderSummary.Headline -> summary.text
}
