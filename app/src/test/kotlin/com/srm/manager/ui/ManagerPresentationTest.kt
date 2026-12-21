package com.srm.manager.ui

import com.srm.manager.data.AuditEntry
import com.srm.manager.data.ManagerSnapshot
import com.srm.manager.data.ModuleDetail
import com.srm.manager.data.ModuleInfo
import com.srm.manager.data.PolicyRule
import com.srm.manager.data.ServiceState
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
        assertEquals("SELinux status unavailable", unknown.providerSummary())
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
        assertEquals("Unavailable", active.copy(service = ServiceState.DOWN).providerSummary())
        assertEquals("Unconfirmed", report(ZygiskStatus()).providerSummary())
        assertEquals("Unconfirmed", report(ZygiskStatus(available = true, daemon64Status = "running")).providerSummary())
    }

    @Test fun partialActivityDoesNotClaimBothComponentsRunning() {
        val status = ZygiskStatus(available = true, zygote64Status = "injected", monitorStatus = "tracing")
        assertEquals("Injected", report(status).providerSummary())
        assertEquals("Injected", report(status.copy(monitorStatus = "", daemon64Status = "running")).providerSummary())
        assertEquals("Injected · monitor and daemon running", report(status.copy(daemon64Status = "running")).providerSummary())
    }

    @Test fun distinguishesMissingInventoryFromEmptyInventory() {
        val live = ManagerSnapshot(service = ServiceState.READY)
        assertEquals("Provider inventory unavailable", live.providerSummary())
        assertEquals("No compatible provider found", live.copy(moduleSessionId = 1).providerSummary())
        assertEquals("Provider inventory unavailable", live.copy(moduleSessionId = 1, moduleError = "offline").providerSummary())
        val ready = live.copy(zygisk = ZygiskState(phase = ZygiskPhase.READY))
        assertEquals("Provider ready · injection unconfirmed", ready.providerSummary())
    }
}
