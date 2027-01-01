package com.srm.manager.ui

import com.srm.manager.data.AuditEntry
import com.srm.manager.data.ManagerSnapshot
import com.srm.manager.data.ModuleDetail
import com.srm.manager.data.ModuleInfo
import com.srm.manager.data.PolicyRule
import com.srm.manager.data.ServiceState
import com.srm.manager.data.ZygiskPhase
import com.srm.manager.data.auditLine

internal enum class ModuleOrder {
    ORIGINAL,
    NAME,
    REVERSE,
    ENABLED,
    ACTION,
    WEB_UI,
    SIZE_ASC,
    SIZE_DESC,
}

internal enum class ModuleStatusFilter {
    ALL,
    ENABLED,
    DISABLED,
    REMOVAL_PENDING,
}

internal fun ModuleInfo.matchesStatusFilter(filter: ModuleStatusFilter): Boolean = when (filter) {
    ModuleStatusFilter.ALL -> true
    ModuleStatusFilter.ENABLED -> enabled && !removePending
    ModuleStatusFilter.DISABLED -> !enabled && !removePending
    ModuleStatusFilter.REMOVAL_PENDING -> removePending
}

internal data class ModuleRow(val module: ModuleInfo, val detail: ModuleDetail?) {
    val title = detail?.name?.takeIf { it.isNotBlank() } ?: module.id
    val version = detail?.version?.takeIf { it.isNotBlank() } ?: module.version
}

internal fun moduleRows(
    modules: List<ModuleInfo>,
    details: Map<String, ModuleDetail>,
    query: String,
    order: ModuleOrder,
    status: ModuleStatusFilter = ModuleStatusFilter.ALL,
): List<ModuleRow> {
    val needle = query.trim()
    val rows = modules.map { ModuleRow(it, details[it.id]) }.filter { row ->
        row.module.matchesStatusFilter(status) &&
            (needle.isEmpty() || listOf(
                row.module.id, row.title, row.version, row.detail?.author, row.detail?.description,
            ).any { it?.contains(needle, ignoreCase = true) == true })
    }
    val byName = compareBy<ModuleRow, String>(String.CASE_INSENSITIVE_ORDER) { it.title }
        .thenBy { it.module.id }
    return when (order) {
        ModuleOrder.ORIGINAL -> rows
        ModuleOrder.NAME -> rows.sortedWith(byName)
        ModuleOrder.REVERSE -> rows.sortedWith(byName.reversed())
        ModuleOrder.ENABLED -> rows.sortedWith(compareByDescending<ModuleRow> { it.module.enabled }.then(byName))
        ModuleOrder.ACTION -> rows.sortedWith(compareByDescending<ModuleRow> { it.module.hasAction }.then(byName))
        ModuleOrder.WEB_UI -> rows.sortedWith(compareByDescending<ModuleRow> { it.module.hasWebroot }.then(byName))
        ModuleOrder.SIZE_ASC -> rows.sortedWith(
            compareBy<ModuleRow> { it.detail?.sizeBytes == null }
                .thenBy { it.detail?.sizeBytes ?: Long.MAX_VALUE }
                .then(byName),
        )
        ModuleOrder.SIZE_DESC -> rows.sortedWith(
            compareBy<ModuleRow> { it.detail?.sizeBytes == null }
                .thenByDescending { it.detail?.sizeBytes ?: 0L }
                .then(byName),
        )
    }
}

/** Measured storage summary; unknown sizes stay unknown and are never counted as zero. */
internal data class ModuleInventorySummary(
    val totalModules: Int,
    val measuredModules: Int,
    val unknownModules: Int,
    val measuredBytes: Long?,
)

internal fun moduleInventorySummary(modules: List<ModuleInfo>, details: Map<String, ModuleDetail>): ModuleInventorySummary {
    val sizes = modules.map { details[it.id]?.sizeBytes?.takeIf { size -> size >= 0L } }
    val known = sizes.filterNotNull()
    return ModuleInventorySummary(
        totalModules = modules.size,
        measuredModules = known.size,
        unknownModules = sizes.size - known.size,
        measuredBytes = if (known.isEmpty()) null else known.sum(),
    )
}

internal fun List<PolicyRule>.matchingRules(query: String, labels: Map<String, String>): List<PolicyRule> {
    val needle = query.trim()
    if (needle.isEmpty()) return this
    return filter { rule ->
        rule.uid.toString().contains(needle) || rule.pkg.contains(needle, ignoreCase = true) ||
            labels[rule.pkg]?.contains(needle, ignoreCase = true) == true
    }
}

internal fun visibleEvents(
    audit: List<AuditEntry>,
    query: String,
    operation: String?,
    newestFirst: Boolean,
): List<AuditEntry> {
    val needle = query.trim()
    val ordered = if (newestFirst) audit.asReversed() else audit
    return ordered.filter {
        (operation == null || operation == it.op) &&
            (needle.isEmpty() || it.auditLine().contains(needle, ignoreCase = true))
    }
}

internal enum class SoftRestartState {
    SHIZUKU_UNAVAILABLE,
    PERMISSION_REQUIRED,
    SERVICE_UNAVAILABLE,
    INSTALLATION_INCOMPLETE,
    SESSION_ENDED,
    UNSUPPORTED_PROFILE,
    READY,
    RUNNING,
    COMPLETE,
    FAILED,
    NOT_IMPLEMENTED,
}

/**
 * Reports module-service reload readiness independently of Android userspace
 * restart or physical reboot. A missing capability never maps to a full reboot.
 */
internal fun ManagerSnapshot.softRestartState(): SoftRestartState = when {
    service == ServiceState.SHIZUKU_UNAVAILABLE -> SoftRestartState.SHIZUKU_UNAVAILABLE
    service == ServiceState.PERMISSION_REQUIRED || service == ServiceState.DENIED ->
        SoftRestartState.PERMISSION_REQUIRED
    service == ServiceState.GATEWAY_UNAVAILABLE || service == ServiceState.DOWN ->
        SoftRestartState.SERVICE_UNAVAILABLE
    service == ServiceState.VERIFICATION_FAILED -> SoftRestartState.INSTALLATION_INCOMPLETE
    !sessionLive -> SoftRestartState.SESSION_ENDED
    moduleError != null || moduleSessionId == null -> SoftRestartState.INSTALLATION_INCOMPLETE
    zygisk.phase == ZygiskPhase.UNSUPPORTED || zygisk.phase == ZygiskPhase.DISABLED ->
        SoftRestartState.UNSUPPORTED_PROFILE
    !softRestart.available -> SoftRestartState.NOT_IMPLEMENTED
    softRestart.running -> SoftRestartState.RUNNING
    softRestart.failed -> SoftRestartState.FAILED
    softRestart.complete && softRestart.ok -> SoftRestartState.COMPLETE
    softRestart.complete -> SoftRestartState.FAILED
    else -> SoftRestartState.READY
}

internal sealed interface ProviderSummary {
    data object Unavailable : ProviderSummary
    data object Unconfirmed : ProviderSummary
    data object InjectedRunning : ProviderSummary
    data object Injected : ProviderSummary
    data object Ready : ProviderSummary
    data object InventoryUnavailable : ProviderSummary
    data object NoProvider : ProviderSummary
    data object SelinuxUnavailable : ProviderSummary
    data class Headline(val text: String) : ProviderSummary
}

/** Present only the current snapshot. A configured provider alone cannot confirm activity. */
internal fun ManagerSnapshot.providerSummary(): ProviderSummary {
    if (serviceDown) return ProviderSummary.Unavailable
    val report = zygisk.status
    return when (zygisk.phase) {
        ZygiskPhase.ACTIVE -> when {
            !report.available || !report.injected -> ProviderSummary.Unconfirmed
            (report.monitorAlive && report.daemonAlive) ||
                (report.monitorStatus.equals("tracing", true) && report.daemon64Status.equals("running", true)) ->
                ProviderSummary.InjectedRunning
            else -> ProviderSummary.Injected
        }
        ZygiskPhase.READY -> ProviderSummary.Ready
        ZygiskPhase.UNSUPPORTED -> if (moduleError != null || moduleSessionId == null) {
            ProviderSummary.InventoryUnavailable
        } else {
            ProviderSummary.NoProvider
        }
        ZygiskPhase.NEEDS_PERMISSIVE -> if (!selinuxState.available) {
            ProviderSummary.SelinuxUnavailable
        } else {
            ProviderSummary.Headline(zygisk.headline)
        }
        else -> ProviderSummary.Headline(zygisk.headline)
    }
}
