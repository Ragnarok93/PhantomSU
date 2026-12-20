package com.srm.manager.ui

import com.srm.manager.data.AuditEntry
import com.srm.manager.data.ManagerSnapshot
import com.srm.manager.data.ModuleDetail
import com.srm.manager.data.ModuleInfo
import com.srm.manager.data.PolicyRule
import com.srm.manager.data.ZygiskPhase

internal enum class ModuleOrder(val label: String) {
    ORIGINAL("Default"),
    NAME("Name A–Z"),
    REVERSE("Name Z–A"),
    ENABLED("Enabled first"),
    ACTION("Actions first"),
    WEB_UI("WebUI first"),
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
    }
}

internal fun List<PolicyRule>.matchingRules(query: String, labels: Map<String, String>): List<PolicyRule> {
    val needle = query.trim()
    if (needle.isEmpty()) return this
    return filter { rule ->
        rule.uid.toString().contains(needle) || rule.pkg.contains(needle, ignoreCase = true) ||
            labels[rule.pkg]?.contains(needle, ignoreCase = true) == true
    }
}

internal fun AuditEntry.auditLine(): String =
    "$timestamp uid=$uid pid=$pid op=$op decision=$decision $detail".trimEnd()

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
