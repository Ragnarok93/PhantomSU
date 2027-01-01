package com.srm.manager.ui

import com.srm.manager.data.AuditEntry
import com.srm.manager.data.ManagerSnapshot
import com.srm.manager.data.ModuleDetail
import com.srm.manager.data.ModuleInfo
import com.srm.manager.data.PolicyRule
import com.srm.manager.data.ServiceState
import com.srm.manager.data.SoftRestartStatus
import com.srm.manager.data.SrmFormat
import com.srm.manager.data.ZygiskPhase
import com.srm.manager.data.ZygiskState
import com.srm.manager.data.ZygiskStatus
import com.srm.manager.data.auditLine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ManagerPresentationTest {
    private val modules = listOf(
        ModuleInfo("b", "disabled", "v1", hasAction = true),
        ModuleInfo("z", "enabled", "2", hasWebroot = true),
        ModuleInfo("a", "remove-pending", "3"),
    )
    private val details = mapOf(
        "z" to ModuleDetail("z", "enabled", "beta", 2, "Alpine", "Winter", "Mountain", "", false, false, true),
    )
    private fun ids(order: ModuleOrder, query: String = "") =
        moduleRows(modules, details, query, order).map { it.module.id }

    @Test fun searchUsesVisibleMetadataAndFallbacks() {
        for (term in listOf(" ALPINE ", "wint", "mount", "bet")) {
            assertEquals(listOf("z"), ids(ModuleOrder.NAME, term))
        }
        assertEquals(listOf("b"), ids(ModuleOrder.NAME, "v1"))
        assertTrue(ids(ModuleOrder.NAME, "not found").isEmpty())
    }

    @Test fun sortingPreservesIdentityAndDefaultOrder() {
        assertEquals(listOf("a", "z", "b"), ids(ModuleOrder.NAME))
        assertEquals(listOf("b", "z", "a"), ids(ModuleOrder.REVERSE))
        assertEquals("z", ids(ModuleOrder.ENABLED).first())
        assertEquals("b", ids(ModuleOrder.ACTION).first())
        assertEquals("z", ids(ModuleOrder.WEB_UI).first())
        assertEquals(listOf("b", "z", "a"), ids(ModuleOrder.ORIGINAL))
    }

    @Test fun sizeSortOrderKeepsUnknownSizesLastAndNeverZero() {
        val sized = mapOf(
            "a" to ModuleDetail("a", "remove-pending", "3", 3, "", "", "", "", false, false, false, sizeBytes = 4096),
            "b" to ModuleDetail("b", "disabled", "1", 1, "", "", "", "", false, true, false, sizeBytes = null),
            "z" to ModuleDetail("z", "enabled", "2", 2, "", "", "", "", false, false, true, sizeBytes = 1024),
        )
        assertEquals(listOf("z", "a", "b"), moduleRows(modules, sized, "", ModuleOrder.SIZE_ASC).map { it.module.id })
        assertEquals(listOf("a", "z", "b"), moduleRows(modules, sized, "", ModuleOrder.SIZE_DESC).map { it.module.id })
        val summary = moduleInventorySummary(modules, sized)
        assertEquals(3, summary.totalModules)
        assertEquals(2, summary.measuredModules)
        assertEquals(1, summary.unknownModules)
        assertEquals(5120L, summary.measuredBytes ?: -1L)
        val none = moduleInventorySummary(modules, emptyMap())
        assertEquals(3, none.unknownModules)
        assertTrue(none.measuredBytes == null)
        val partial = moduleInventorySummary(listOf(ModuleInfo("a", "enabled", "1")), mapOf("a" to sized.getValue("a")))
        assertEquals(4096L, partial.measuredBytes ?: -1L)
        val empty = moduleInventorySummary(emptyList(), emptyMap())
        assertEquals(0, empty.totalModules)
        assertTrue(empty.measuredBytes == null)
    }

    @Test fun lifecycleFilterSeparatesStatesAndCombinesWithSearch() {
        fun filtered(status: ModuleStatusFilter, query: String = "") =
            moduleRows(modules, details, query, ModuleOrder.ORIGINAL, status).map { it.module.id }
        assertEquals(listOf("b", "z", "a"), filtered(ModuleStatusFilter.ALL))
        assertEquals(listOf("z"), filtered(ModuleStatusFilter.ENABLED))
        assertEquals(listOf("b"), filtered(ModuleStatusFilter.DISABLED))
        assertEquals(listOf("a"), filtered(ModuleStatusFilter.REMOVAL_PENDING))
        assertEquals(listOf("z"), filtered(ModuleStatusFilter.ALL, "beta"))
        assertTrue(filtered(ModuleStatusFilter.DISABLED, "beta").isEmpty())
    }

    @Test fun ruleSearchKeepsTheOriginalPackageAndUid() {
        val grant = PolicyRule(10023, "org.one", true)
        val deny = PolicyRule(10025, "org.two", false)
        val rules = listOf(grant, deny)
        val labels = mapOf("org.one" to "Maps")
        assertEquals(listOf(grant), rules.matchingRules(" MAPS ", labels))
        assertEquals(listOf(deny), rules.matchingRules("TWO", labels))
        assertEquals(listOf(deny), rules.matchingRules("10025", emptyMap()))
        assertEquals(rules, rules.matchingRules(" ", emptyMap()))
    }

    @Test fun noSelinuxResultIsUnknown() {
        val unknown = ManagerSnapshot(
            service = ServiceState.READY,
            zygisk = ZygiskState(phase = ZygiskPhase.NEEDS_PERMISSIVE),
        )
        assertEquals(ProviderSummary.SelinuxUnavailable, unknown.providerSummary())
    }

    private val audit = listOf(
        AuditEntry("T1", 12, 44, "auth", "deny", "hidden"),
        AuditEntry("T2", 13, 44, "open", "ok", "unrelated"),
        AuditEntry("T3", 14, 45, "auth", "ok", "two words"),
    )

    @Test fun copyUsesOnlyVisibleRowsAndPreservesPid() {
        val visible = visibleEvents(audit, " OK ", "auth", true)
        val text = visible.joinToString("\n") { it.auditLine() }
        assertEquals("T3 uid=14 pid=45 op=auth decision=ok two words", text)
        assertEquals(visible, SrmFormat.parseAudit(text))
        assertTrue(visibleEvents(audit, "pid=45", "open", true).isEmpty())
    }

    @Test fun auditOrderUsesSourceSequence() {
        assertEquals(audit.reversed(), visibleEvents(audit, "", null, true))
        assertEquals(audit.take(2), visibleEvents(audit, "44", null, false))
    }

    private fun report(status: ZygiskStatus) = ManagerSnapshot(
        service = ServiceState.READY,
        zygisk = ZygiskState(phase = ZygiskPhase.ACTIVE, status = status),
    )

    @Test fun disconnectedAndUnverifiedReportsCannotShowSuccess() {
        val active = report(ZygiskStatus(available = true, zygote64Status = "injected"))
        assertEquals(ProviderSummary.Unavailable, active.copy(service = ServiceState.DOWN).providerSummary())
        assertEquals(ProviderSummary.Unconfirmed, report(ZygiskStatus()).providerSummary())
        assertEquals(
            ProviderSummary.Unconfirmed,
            report(ZygiskStatus(available = true, daemon64Status = "running")).providerSummary(),
        )
    }

    @Test fun partialActivityDoesNotClaimBothComponentsRunning() {
        val status = ZygiskStatus(available = true, zygote64Status = "injected", monitorStatus = "tracing")
        assertEquals(ProviderSummary.Injected, report(status).providerSummary())
        assertEquals(
            ProviderSummary.Injected,
            report(status.copy(monitorStatus = "", daemon64Status = "running")).providerSummary(),
        )
        assertEquals(
            ProviderSummary.InjectedRunning,
            report(status.copy(daemon64Status = "running")).providerSummary(),
        )
    }

    @Test fun softRestartReportsDependencyStatesWithoutSubstitutingReboot() {
        val base = ManagerSnapshot(service = ServiceState.READY, sessionLive = true, moduleSessionId = 7)
        assertEquals(SoftRestartState.SHIZUKU_UNAVAILABLE,
            base.copy(service = ServiceState.SHIZUKU_UNAVAILABLE).softRestartState())
        assertEquals(SoftRestartState.PERMISSION_REQUIRED,
            base.copy(service = ServiceState.PERMISSION_REQUIRED).softRestartState())
        assertEquals(SoftRestartState.SERVICE_UNAVAILABLE,
            base.copy(service = ServiceState.DOWN).softRestartState())
        assertEquals(SoftRestartState.INSTALLATION_INCOMPLETE,
            base.copy(moduleError = "metadata missing").softRestartState())
        assertEquals(SoftRestartState.INSTALLATION_INCOMPLETE,
            base.copy(moduleSessionId = null).softRestartState())
        assertEquals(SoftRestartState.SESSION_ENDED,
            base.copy(sessionLive = false).softRestartState())
        assertEquals(SoftRestartState.UNSUPPORTED_PROFILE,
            base.copy(zygisk = ZygiskState(phase = ZygiskPhase.UNSUPPORTED)).softRestartState())
        val ready = base.copy(zygisk = ZygiskState(phase = ZygiskPhase.READY))
        assertEquals(SoftRestartState.NOT_IMPLEMENTED, ready.softRestartState())
        val status = SoftRestartStatus(available = true, state = "idle")
        assertEquals(SoftRestartState.READY, ready.copy(softRestart = status).softRestartState())
        assertEquals(SoftRestartState.RUNNING,
            ready.copy(softRestart = status.copy(state = "running", step = "cleanup")).softRestartState())
        assertEquals(SoftRestartState.COMPLETE,
            ready.copy(softRestart = status.copy(state = "complete", ok = true)).softRestartState())
        assertEquals(SoftRestartState.FAILED,
            ready.copy(softRestart = status.copy(state = "complete", ok = false, error = "verify-protected")).softRestartState())
        assertEquals(SoftRestartState.FAILED,
            ready.copy(softRestart = status.copy(state = "failed", error = "verify-protected")).softRestartState())
    }

    @Test fun distinguishesMissingInventoryFromEmptyInventory() {
        val live = ManagerSnapshot(service = ServiceState.READY)
        assertEquals(ProviderSummary.InventoryUnavailable, live.providerSummary())
        assertEquals(ProviderSummary.NoProvider, live.copy(moduleSessionId = 1).providerSummary())
        assertEquals(ProviderSummary.InventoryUnavailable, live.copy(moduleSessionId = 1, moduleError = "offline").providerSummary())
        val ready = live.copy(zygisk = ZygiskState(phase = ZygiskPhase.READY))
        assertEquals(ProviderSummary.Ready, ready.providerSummary())
    }
}
