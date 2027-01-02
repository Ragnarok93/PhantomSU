package com.srm.manager

import com.srm.manager.data.LocalPackageError
import com.srm.manager.data.RecoveryDiagnostic
import com.srm.manager.data.ServiceState
import com.srm.manager.data.ZipValidationProblem

enum class AccessOperation { GRANT, DENY, REVOKE, APPROVE, REJECT, UNDENY }

enum class JailbreakOperation {
    ACTIVATE,
    SAVE_POLICY,
    MOUNT_MODULES,
    REMOVE_OVERLAY,
    ADB_ROOT_ON,
    ADB_ROOT_OFF,
}

/** Stable operation names mapped to localized resources by the UI. */
sealed interface ManagerOperation {
    data class Access(val action: AccessOperation) : ManagerOperation
    data object CloseSession : ManagerOperation
    data class Selinux(val mode: String) : ManagerOperation
    data class Bpf(val start: Boolean) : ManagerOperation
    data class Jailbreak(val operation: JailbreakOperation) : ManagerOperation
    data class Zygisk(val start: Boolean) : ManagerOperation
    data object SoftRestart : ManagerOperation
    data class Profile(val key: String, val reset: Boolean) : ManagerOperation
    data class Umount(val pkg: String) : ManagerOperation
    data class Mount(val pkg: String) : ManagerOperation
    data class Enable(val moduleId: String) : ManagerOperation
    data class Disable(val moduleId: String) : ManagerOperation
    data class Remove(val moduleId: String) : ManagerOperation
    data class Restore(val moduleId: String) : ManagerOperation
    data class ModuleAction(val moduleId: String) : ManagerOperation
}

sealed interface PackageInstallFailure {
    data object BusyRetry : PackageInstallFailure
    data object SessionRequired : PackageInstallFailure
    data object OpenFailed : PackageInstallFailure
    data object ReopenFailed : PackageInstallFailure
    data class Validation(val problem: ZipValidationProblem) : PackageInstallFailure
    data class Local(val error: LocalPackageError) : PackageInstallFailure
    data class Backend(val detail: String) : PackageInstallFailure
    data class Safety(val diagnostic: RecoveryDiagnostic, val detail: String? = null) : PackageInstallFailure
    data object Cancelled : PackageInstallFailure
    data object Unknown : PackageInstallFailure
}

data class PackageInstallResult(
    val index: Int,
    val installed: Boolean,
    val failure: PackageInstallFailure? = null,
)

data class RepositoryInstallResult(
    val ok: Boolean,
    val label: String,
    val failure: PackageInstallFailure? = null,
)

enum class RecoveryResult { RECOVERED, CORRUPT_JOURNAL, PENDING, FAILED }

sealed interface UiMessage {
    data class SessionOpened(val id: Long, val pkg: String) : UiMessage
    data class OperationResult(
        val operation: ManagerOperation?,
        val failed: Boolean,
        val detail: String? = null,
        val exitCode: Int? = null,
    ) : UiMessage
    data class ServiceStateFailure(val state: ServiceState) : UiMessage
    data class OperationFailure(
        val detail: String? = null,
        val localError: LocalPackageError? = null,
    ) : UiMessage
    data class InstallSummary(val failed: Int, val results: List<PackageInstallResult>) : UiMessage
    data class RepositoryInstall(val result: RepositoryInstallResult) : UiMessage
    data object Busy : UiMessage
    data object Cancelling : UiMessage
    data object Cancelled : UiMessage
    data object SessionRequired : UiMessage
    data class Recovery(val result: RecoveryResult) : UiMessage
    data class Safety(val diagnostic: RecoveryDiagnostic, val detail: String? = null) : UiMessage
    data class Plain(val text: String) : UiMessage
}
