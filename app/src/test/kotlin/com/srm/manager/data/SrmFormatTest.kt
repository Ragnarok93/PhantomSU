package com.srm.manager.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SrmFormatTest {

    @Test
    fun replyOkAndErr() {
        assertEquals(true to "pong uid=2000 sessions=0", SrmFormat.parseReply("OK pong uid=2000 sessions=0\n"))
        assertEquals(false to "denied uid=2000 pkg=shell", SrmFormat.parseReply("ERR denied uid=2000 pkg=shell\n"))
        assertEquals(false to "", SrmFormat.parseReply(""))
    }

    @Test
    fun sessionsParseIdUidPackage() {
        val sessions = SrmFormat.parseSessions("OK count=2 1:2000:com.example.app 7:0:com.srm.manager ")
        assertEquals(2, sessions.size)
        assertEquals(SessionInfo(1, 2000, "com.example.app"), sessions[0])
        assertEquals(SessionInfo(7, 0, "com.srm.manager"), sessions[1])
        assertTrue(SrmFormat.parseSessions("OK count=0 ").isEmpty())
        assertTrue(SrmFormat.parseSessions("ERR no session").isEmpty())
    }

    @Test
    fun modulesParseStateAndVersion() {
        val modules = SrmFormat.parseModules("OK count=2 m3probe:enabled:1.0 m3trim:disabled:2.1.3-beta ")
        assertEquals(2, modules.size)
        assertEquals(ModuleInfo("m3probe", "enabled", "1.0"), modules[0])
        assertTrue(modules[0].enabled)
        assertFalse(modules[1].enabled)
        assertEquals("2.1.3-beta", modules[1].version)
    }

    @Test
    fun probeRefusalIsNotMounted() {
        val probe = SrmFormat.parseProbe("OK mounted=-1 skipped=0 ok=0 why=unshare: Operation not permitted")!!
        assertFalse(probe.ok)
        assertTrue(probe.refused)
        assertEquals(-1, probe.mounted)
        assertEquals("unshare: Operation not permitted", probe.why)
        assertNull(SrmFormat.parseProbe("garbage"))
    }

    @Test
    fun diagFields() {
        val diag = SrmFormat.parseDiag("OK db=/data/local/tmp/srm/db euid=2000 sessions=3 ttl=300 token=present")!!
        assertEquals("/data/local/tmp/srm/db", diag.db)
        assertEquals(2000, diag.euid)
        assertEquals(3, diag.sessions)
        assertEquals(300, diag.ttl)
        assertTrue(diag.tokenPresent)
    }

    @Test
    fun policySkipsCommentsAndJunk() {
        val text = """
            # srm policy: generated, one rule per line
            uid 2000 pkg com.example.app allow
            uid 10123 pkg com.evil.app deny
            nonsense line
        """.trimIndent()
        val rules = SrmFormat.parsePolicy(text)
        assertEquals(2, rules.size)
        assertEquals(PolicyRule(2000, "com.example.app", true), rules[0])
        assertEquals(PolicyRule(10123, "com.evil.app", false), rules[1])
    }

    @Test
    fun auditParsesDecisionAndDetail() {
        val line = "2026-11-27T15:58:53Z uid=2000 pid=0 op=module-install decision=allow /data/local/tmp/m3mod"
        val entry = SrmFormat.parseAudit(line).single()
        assertEquals("2026-11-27T15:58:53Z", entry.timestamp)
        assertEquals(2000, entry.uid)
        assertEquals("module-install", entry.op)
        assertEquals("allow", entry.decision)
        assertEquals("/data/local/tmp/m3mod", entry.detail)
        assertTrue(SrmFormat.parseAudit("hello").isEmpty())
    }

    @Test
    fun pendingRequestsIgnoreGrantedAppsAndKeepNewest() {
        val audit = SrmFormat.parseAudit(
            """
            2026-11-27T10:00:00Z uid=10123 pid=0 op=auth decision=deny com.evil.app
            2026-11-27T10:05:00Z uid=10123 pid=0 op=auth decision=deny com.evil.app
            2026-11-27T10:06:00Z uid=2000 pid=0 op=auth decision=deny com.example.app
            2026-11-27T10:07:00Z uid=2000 pid=0 op=auth decision=allow com.example.app
            """.trimIndent(),
        )
        val policy = listOf(PolicyRule(2000, "com.example.app", true))
        val pending = SrmFormat.pendingRequests(audit, policy)
        assertEquals(1, pending.size)
        assertEquals(AccessRequest(10123, "com.evil.app", "2026-11-27T10:05:00Z"), pending[0])
    }

    @Test
    fun explicitDenyAlsoClearsThePendingRow() {
        val audit = SrmFormat.parseAudit(
            """
            2026-11-27T10:00:00Z uid=10123 pid=0 op=auth decision=deny com.evil.app
            2026-11-27T10:01:00Z uid=10124 pid=0 op=auth decision=deny com.other.app
            """.trimIndent(),
        )
        val policy = listOf(PolicyRule(10123, "com.evil.app", false))
        val pending = SrmFormat.pendingRequests(audit, policy)
        assertEquals(1, pending.size)
        assertEquals(10124, pending[0].uid)
    }

    @Test
    fun selinuxAndProcModules() {
        assertEquals("Enforcing", SrmFormat.selinuxMode("1"))
        assertEquals("Enforcing", SrmFormat.selinuxMode("Enforcing\n"))
        assertEquals("Permissive", SrmFormat.selinuxMode("0"))
        assertEquals("unavailable", SrmFormat.selinuxMode(""))
        assertEquals(0, SrmFormat.procModulesBytes("0\n"))
        assertEquals(15, SrmFormat.procModulesBytes(" 15 "))
        assertEquals(-1, SrmFormat.procModulesBytes("nope"))
    }

    @Test
    fun pingUidIsTheClientIdentity() {
        assertEquals(2000, SrmFormat.pingUid("pong uid=2000 sessions=0\n"))
        assertEquals(0, SrmFormat.pingUid("pong uid=0 sessions=1"))
        assertEquals(-1, SrmFormat.pingUid(""))
    }

    @Test
    fun sessionProbeRejectsIncompleteOrNonRootClaims() {
        val invalid = listOf(
            "live=1",
            "live=1 pid=21631 client_uid=2000 srm_uid=2000",
            "live=1 pid=0 client_uid=0 srm_uid=2000",
            "live=1 pid=-2 client_uid=0 srm_uid=2000",
            "live=1 pid=abc client_uid=0 srm_uid=2000",
            "live=1 pid=9999999999999999 client_uid=0 srm_uid=2000",
            "",
        )
        invalid.forEach { assertFalse(it, SrmFormat.parseSessionProbe(it).live) }
    }

    @Test
    fun sessionReportDistinguishesFailedInvalidInactiveAndLive() {
        val live = "live=1 pid=123 client_uid=0 srm_uid=2000"
        val cases = listOf(
            CommandResult(1, live, "failed") to SessionReportState.UNAVAILABLE,
            CommandResult(0, live, "") to SessionReportState.REPORTED_LIVE,
            CommandResult(0, "live=0 srm_uid=2000", "") to SessionReportState.INACTIVE,
            CommandResult(0, "", "") to SessionReportState.INVALID,
            CommandResult(0, "live=1", "") to SessionReportState.INVALID,
            CommandResult(0, "$live live=0", "") to SessionReportState.INVALID,
            CommandResult(0, "live=2", "") to SessionReportState.INVALID,
            CommandResult(0, "live=1 pid=123 client_uid=2000", "") to SessionReportState.INVALID,
            CommandResult(127, "", "not found") to SessionReportState.UNAVAILABLE,
        )
        cases.forEach { (input, expected) ->
            assertEquals(input.toString(), expected, SrmFormat.sessionReportState(input))
        }
    }

    @Test
    fun sessionProbeLiveAndAbsent() {
        val live = SrmFormat.parseSessionProbe("live=1 pid=21631 client_uid=0 srm_uid=2000 reason=defex\n")
        assertTrue(live.live)
        assertEquals("21631", live.pid)
        assertEquals(0, live.clientUid)
        assertEquals(2000, live.srmUid)
        assertEquals("defex", live.reason)

        val gone = SrmFormat.parseSessionProbe("live=0 srm_uid=2000 reason=no-session")
        assertFalse(gone.live)
        assertEquals("", gone.pid)
        assertEquals(-1, gone.clientUid)
        assertEquals(2000, gone.srmUid)
    }
}
