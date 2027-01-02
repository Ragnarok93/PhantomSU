package com.srm.manager.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.ghostlock.app.R
import com.srm.manager.AccessOperation
import com.srm.manager.JailbreakOperation
import com.srm.manager.ManagerOperation
import com.srm.manager.PackageInstallFailure
import com.srm.manager.PackageInstallResult
import com.srm.manager.RecoveryResult
import com.srm.manager.RepositoryInstallResult
import com.srm.manager.UiMessage
import com.srm.manager.data.InstallRiskOutcome
import com.srm.manager.data.LocalPackageError
import com.srm.manager.data.ServiceState
import com.srm.manager.data.RecoveryDiagnostic
import com.srm.manager.data.classifyInstallRiskOutcome
import com.srm.manager.data.extractRiskReason

@Composable
private fun operationLabel(operation: ManagerOperation): String = when (operation) {
    is ManagerOperation.Access -> stringResource(
        when (operation.action) {
            AccessOperation.GRANT -> R.string.mgr_op_grant
            AccessOperation.DENY -> R.string.mgr_op_deny
            AccessOperation.REVOKE -> R.string.mgr_op_revoke
            AccessOperation.APPROVE -> R.string.mgr_op_approve
            AccessOperation.REJECT -> R.string.mgr_op_reject
            AccessOperation.UNDENY -> R.string.mgr_op_undeny
        },
    )
    ManagerOperation.CloseSession -> stringResource(R.string.mgr_op_close_session)
    is ManagerOperation.Selinux -> stringResource(R.string.mgr_op_selinux, operation.mode)
    is ManagerOperation.Bpf -> stringResource(
        if (operation.start) R.string.mgr_op_bpf_start else R.string.mgr_op_bpf_stop,
    )
    is ManagerOperation.Jailbreak -> stringResource(
        when (operation.operation) {
            JailbreakOperation.ACTIVATE -> R.string.mgr_op_jb_activate
            JailbreakOperation.SAVE_POLICY -> R.string.mgr_op_jb_save
            JailbreakOperation.MOUNT_MODULES -> R.string.mgr_op_jb_mount
            JailbreakOperation.REMOVE_OVERLAY -> R.string.mgr_op_jb_remove_overlay
            JailbreakOperation.ADB_ROOT_ON -> R.string.mgr_op_jb_adb_on
            JailbreakOperation.ADB_ROOT_OFF -> R.string.mgr_op_jb_adb_off
        },
    )
    is ManagerOperation.Zygisk -> stringResource(
        if (operation.start) R.string.mgr_op_zygisk_start else R.string.mgr_op_zygisk_stop,
    )
    ManagerOperation.SoftRestart -> stringResource(R.string.mgr_op_soft_restart)
    is ManagerOperation.Profile -> stringResource(
        if (operation.reset) R.string.mgr_op_profile_reset else R.string.mgr_op_profile_set,
        operation.key,
    )
    is ManagerOperation.Umount -> stringResource(R.string.mgr_op_umount, operation.pkg)
    is ManagerOperation.Mount -> stringResource(R.string.mgr_op_mount, operation.pkg)
    is ManagerOperation.Enable -> stringResource(R.string.mgr_op_enable, operation.moduleId)
    is ManagerOperation.Disable -> stringResource(R.string.mgr_op_disable, operation.moduleId)
    is ManagerOperation.Remove -> stringResource(R.string.mgr_op_remove, operation.moduleId)
    is ManagerOperation.Restore -> stringResource(R.string.mgr_op_restore, operation.moduleId)
    is ManagerOperation.ModuleAction -> stringResource(R.string.mgr_op_action, operation.moduleId)
}

@Composable
private fun serviceStateFailureText(state: ServiceState): String = stringResource(
    when (state) {
        ServiceState.READY -> R.string.mgr_service_ready_headline
        ServiceState.DOWN -> R.string.mgr_service_down_headline
        ServiceState.GATEWAY_UNAVAILABLE -> R.string.mgr_service_gateway_headline
        ServiceState.SHIZUKU_UNAVAILABLE -> R.string.mgr_service_shizuku_headline
        ServiceState.PERMISSION_REQUIRED -> R.string.mgr_service_permission_headline
        ServiceState.VERIFICATION_FAILED -> R.string.mgr_service_verification_headline
        ServiceState.DENIED -> R.string.mgr_service_denied_headline
    },
)

@Composable
private fun installFailureText(failure: PackageInstallFailure?): String = when (failure) {
    PackageInstallFailure.BusyRetry -> stringResource(R.string.mgr_msg_busy_retry)
    PackageInstallFailure.SessionRequired -> stringResource(R.string.mgr_msg_session_required)
    PackageInstallFailure.OpenFailed -> stringResource(R.string.mgr_msg_open_failed)
    PackageInstallFailure.ReopenFailed -> stringResource(R.string.mgr_msg_reopen_failed)
    is PackageInstallFailure.Validation -> zipValidationProblemText(failure.problem)
    is PackageInstallFailure.Local -> localPackageErrorText(failure.error)
    is PackageInstallFailure.Backend -> {
        val outcome = classifyInstallRiskOutcome(1, failure.detail, "")
        val reason = extractRiskReason(failure.detail) ?: failure.detail
        when (outcome) {
            InstallRiskOutcome.BLOCKED -> stringResource(R.string.mgr_msg_risk_blocked, reason)
            InstallRiskOutcome.EXPIRED -> stringResource(R.string.mgr_msg_risk_expired, reason)
            InstallRiskOutcome.FAILED -> if (failure.detail.contains("Risk scan failed")) {
                stringResource(R.string.mgr_msg_risk_failed, reason)
            } else {
                failure.detail
            }
            else -> failure.detail
        }
    }
    is PackageInstallFailure.Safety -> safetyDiagnosticText(failure.diagnostic)
    PackageInstallFailure.Cancelled -> stringResource(R.string.mgr_msg_cancelled)
    PackageInstallFailure.Unknown, null -> stringResource(R.string.mgr_msg_operation_failed)
}

@Composable
internal fun safetyDiagnosticText(diagnostic: RecoveryDiagnostic): String = stringResource(
    when (diagnostic) {
        RecoveryDiagnostic.OPERATION_FAILED -> R.string.mgr_safety_operation_failed
        RecoveryDiagnostic.RECOVERY_INCOMPLETE -> R.string.mgr_safety_recovery_incomplete
        RecoveryDiagnostic.RECOVERY_FAILED -> R.string.mgr_safety_recovery_failed
        RecoveryDiagnostic.PRESERVATION_UNKNOWN -> R.string.mgr_safety_preservation_unknown
        RecoveryDiagnostic.RECOVERY_VERIFIED -> R.string.mgr_safety_recovery_verified
    },
)

@Composable
private fun packageInstallResultText(result: PackageInstallResult): String = if (result.installed) {
    stringResource(R.string.mgr_msg_pkg_installed, result.index)
} else {
    stringResource(R.string.mgr_msg_pkg_failed, result.index, installFailureText(result.failure))
}

@Composable
private fun repositoryInstallText(result: RepositoryInstallResult): String = if (result.ok) {
    stringResource(R.string.mgr_msg_repo_installed, result.label)
} else {
    stringResource(R.string.mgr_msg_repo_failed, result.label, installFailureText(result.failure))
}

@Composable
internal fun uiMessageText(message: UiMessage): String = when (message) {
    is UiMessage.SessionOpened -> stringResource(R.string.mgr_msg_session_opened, message.id, message.pkg)
    is UiMessage.OperationResult -> {
        val label = message.operation?.let { operationLabel(it) }
        val detail = message.detail?.takeIf { it.isNotBlank() }
            ?: message.exitCode?.takeIf { message.failed }?.let {
                stringResource(R.string.mgr_msg_exit_code, it)
            }
        if (message.failed) {
            when {
                label != null && detail != null ->
                    stringResource(R.string.mgr_msg_op_failed_detail, label, detail)
                label != null -> stringResource(R.string.mgr_msg_op_failed, label)
                detail != null -> detail
                else -> stringResource(R.string.mgr_msg_operation_failed)
            }
        } else {
            when {
                label != null && detail != null ->
                    stringResource(R.string.mgr_msg_op_ok_detail, label, detail)
                label != null -> stringResource(R.string.mgr_msg_op_ok, label)
                detail != null -> detail
                else -> stringResource(R.string.mgr_msg_op_ok, "")
            }
        }
    }
    is UiMessage.ServiceStateFailure -> serviceStateFailureText(message.state)
    is UiMessage.OperationFailure -> message.detail?.takeIf { it.isNotBlank() }
        ?: message.localError?.let { localPackageErrorText(it) }
        ?: stringResource(R.string.mgr_msg_operation_failed)
    is UiMessage.InstallSummary -> {
        val parts = mutableListOf<String>()
        for (result in message.results) parts += packageInstallResultText(result)
        val summary = parts.joinToString(" · ")
        if (message.failed > 0) {
            stringResource(R.string.mgr_msg_summary_failed, message.failed, summary)
        } else {
            summary
        }
    }
    is UiMessage.RepositoryInstall -> repositoryInstallText(message.result)
    UiMessage.Busy -> stringResource(R.string.mgr_msg_busy)
    UiMessage.Cancelling -> stringResource(R.string.mgr_msg_cancelling)
    UiMessage.Cancelled -> stringResource(R.string.mgr_msg_cancelled)
    UiMessage.SessionRequired -> stringResource(R.string.mgr_msg_session_required)
    is UiMessage.Recovery -> stringResource(
        when (message.result) {
            RecoveryResult.RECOVERED -> R.string.mgr_msg_recovery_recovered
            RecoveryResult.CORRUPT_JOURNAL -> R.string.mgr_msg_recovery_corrupt
            RecoveryResult.PENDING -> R.string.mgr_bak_recovery_pending
            RecoveryResult.FAILED -> R.string.mgr_msg_recovery_failed
        },
    )
    is UiMessage.Safety -> safetyDiagnosticText(message.diagnostic)
    is UiMessage.Plain -> message.text
}

@Composable
internal fun uiMessageIsError(message: UiMessage): Boolean = when (message) {
    is UiMessage.OperationResult -> message.failed
    is UiMessage.ServiceStateFailure -> true
    is UiMessage.OperationFailure -> true
    is UiMessage.InstallSummary -> message.failed > 0
    is UiMessage.RepositoryInstall -> !message.result.ok
    is UiMessage.Recovery -> message.result != RecoveryResult.RECOVERED
    is UiMessage.Safety -> message.diagnostic != RecoveryDiagnostic.RECOVERY_VERIFIED
    is UiMessage.Plain, UiMessage.Busy, UiMessage.Cancelling, UiMessage.Cancelled, UiMessage.SessionRequired,
    is UiMessage.SessionOpened -> false
}
