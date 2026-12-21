package com.srm.manager.ui

import com.srm.manager.data.AuditEntry
import com.srm.manager.data.ManagerSnapshot
import com.srm.manager.data.ModuleDetail
import com.srm.manager.data.ModuleInfo
import com.srm.manager.data.PolicyRule
import com.srm.manager.data.ServiceState
import com.srm.manager.data.ZygiskPhase
import com.srm.manager.data.auditLine

internal enum class ModuleOrder(val label: String) {
    ORIGINAL("Default"),
    NAME("Name A–Z"),
    REVERSE("Name Z–A"),
    ENABLED("Enabled first"),
    ACTION("Actions first"),
    WEB_UI("WebUI first"),
    SIZE_ASC("Smallest first"),
    SIZE_DESC("Largest first"),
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
): List<ModuleRow> {
    val needle = query.trim()
    val rows = modules.map { ModuleRow(it, details[it.id]) }.filter { row ->
        needle.isEmpty() || listOf(
            row.module.id, row.title, row.version, row.detail?.author, row.detail?.description,
        ).any { it?.contains(needle, ignoreCase = true) == true }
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

internal enum class SoftRestartState(val label: String) {
    SHIZUKU_UNAVAILABLE("Unavailable: Shizuku is unavailable"),
    PERMISSION_REQUIRED("Unavailable: Shizuku permission is missing"),
    SERVICE_UNAVAILABLE("Unavailable: root service is unavailable"),
    INSTALLATION_INCOMPLETE("Unavailable: installation or provider metadata is incomplete"),
    SESSION_ENDED("Unavailable: root session ended"),
    UNSUPPORTED_PROFILE("Unavailable: unsupported profile or provider"),
    NOT_IMPLEMENTED("Unavailable: this provider does not expose KernelSU-Next soft restart"),
}

/**
 * Reports KernelSU-Next soft-restart readiness independently of Android userspace
 * or physical reboot. It never maps a missing capability to a full reboot.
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
    else -> SoftRestartState.NOT_IMPLEMENTED
}

/** Present only the current snapshot. A configured provider alone cannot confirm activity. */
internal fun ManagerSnapshot.providerSummary(): String {
    if (serviceDown) return "Unavailable"
    val report = zygisk.status
    return when (zygisk.phase) {
        ZygiskPhase.ACTIVE -> when {
            !report.available || !report.injected -> "Unconfirmed"
            (report.monitorAlive && report.daemonAlive) ||
                (report.monitorStatus.equals("tracing", true) && report.daemon64Status.equals("running", true)) ->
                "Injected · monitor and daemon running"
            else -> "Injected"
        }
        ZygiskPhase.READY -> "Provider ready · injection unconfirmed"
        ZygiskPhase.UNSUPPORTED -> if (moduleError != null || moduleSessionId == null) {
            "Provider inventory unavailable"
        } else {
            "No compatible provider found"
        }
        ZygiskPhase.NEEDS_PERMISSIVE -> if (!selinuxState.available) {
            "SELinux status unavailable"
        } else {
            zygisk.headline
        }
        else -> zygisk.headline
    }
}
