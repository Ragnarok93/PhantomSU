package com.srm.manager.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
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
    fun sessionsParseExpiryMetadataAndIgnoreLegacyOrBadTokens() {
        val sessions = SrmFormat.parseSessions(
            "OK count=3 1:2000:com.example.app 7:0:com.srm.manager 9:2000:com.example.default " +
                "meta:1:left=900:reason=approved meta:7:left=45:reason=idle " +
                "meta:9:left=0:reason=unlimited meta:bad:left=x:reason=oops "
        )
        assertEquals(
            listOf(
                SessionInfo(1, 2000, "com.example.app", 900L, "approved"),
                SessionInfo(7, 0, "com.srm.manager", 45L, "idle"),
                SessionInfo(9, 2000, "com.example.default", 0L, "unlimited"),
            ),
            sessions,
        )
        val policy = SrmFormat.parseSessions(
            "OK count=1 3:1000:com.example.policy meta:3:left=0:reason=policy "
        )
        assertEquals(listOf(SessionInfo(3, 1000, "com.example.policy", 0L, "policy")), policy)
        val legacy = SrmFormat.parseSessions("OK count=1 1:2000:com.example.app ")
        assertEquals(listOf(SessionInfo(1, 2000, "com.example.app")), legacy)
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
    fun modulesParseMetamoduleActionWebrootFlags() {
        val modules = SrmFormat.parseModules(
            "OK count=2 metaprobe:enabled:v1.0:metamodule:action:webroot webprobe:disabled:2.0 "
        )
        assertEquals(2, modules.size)
        assertEquals("metaprobe", modules[0].id)
        assertEquals("v1.0", modules[0].version)
        assertTrue(modules[0].metamodule)
        assertTrue(modules[0].hasAction)
        assertTrue(modules[0].hasWebroot)
        assertFalse(modules[1].metamodule)
        assertFalse(modules[1].hasAction)
        assertFalse(modules[1].hasWebroot)
        assertEquals("2.0", modules[1].version)
    }

    @Test
    fun modulesParseVersionWithSpacesAndKeepTrailingFlags() {
        val modules = SrmFormat.parseModules(
            "OK count=2 rezygisk:disabled:v1.0.0%20(515-333d423-debug):webroot " +
                "zygisksu:enabled:v2.7%20(439-1bb0d70-release):webroot "
        )
        assertEquals(2, modules.size)
        assertEquals("v1.0.0 (515-333d423-debug)", modules[0].version)
        assertTrue(modules[0].hasWebroot)
        assertFalse(modules[0].enabled)
        assertEquals("v2.7 (439-1bb0d70-release)", modules[1].version)
        assertTrue(modules[1].hasWebroot)
        assertTrue(modules[1].enabled)
    }

    @Test
    fun moduleInfoDecodesMetadataAndFlags() {
        val info = SrmFormat.parseModuleInfo(
            "OK id=zygisksu state=enabled version=v2.7%20%28439%29 versionCode=439 " +
                "name=NyaZygisk author=JingMatrix%2C%20NkBe " +
                "description=Zygote%20%22injection%22%20%3D%20ptrace " +
                "dir=%2Fdata%2Flocal%2Ftmp%2Fsrm%2Fdb%2Fmodules%2Fzygisksu " +
                "metamodule=0 action=1 web=1 size=321 updatedAt=2026-12-25T00%3A00%3A00Z " +
                "webuiIcon=%2Fdata%2Fadb%2Fmodules%2Fzygisksu%2Fweb.png " +
                "actionIcon=%2Fdata%2Fadb%2Fmodules%2Fzygisksu%2Faction.png " +
                "updateJson=https%3A%2F%2Fexample.org%2Fupdate.json"
        )
        assertNotNull(info)
        val detail = info!!
        assertEquals("zygisksu", detail.id)
        assertEquals("enabled", detail.state)
        assertEquals("v2.7 (439)", detail.version)
        assertEquals(439, detail.versionCode)
        assertEquals("NyaZygisk", detail.name)
        assertEquals("JingMatrix, NkBe", detail.author)
        assertEquals("Zygote \"injection\" = ptrace", detail.description)
        assertEquals("/data/local/tmp/srm/db/modules/zygisksu", detail.dir)
        assertTrue(detail.enabled)
        assertFalse(detail.metamodule)
        assertTrue(detail.hasAction)
        assertTrue(detail.hasWebroot)
        assertEquals(321L, detail.sizeBytes)
        assertEquals("2026-12-25T00:00:00Z", detail.updatedAt)
        assertEquals("/data/adb/modules/zygisksu/web.png", detail.webuiIcon)
        assertEquals("/data/adb/modules/zygisksu/action.png", detail.actionIcon)
        assertEquals("https://example.org/update.json", detail.updateJson)
        val raw = SrmFormat.parseModuleInfo(
            "id=zygisksu state=enabled version=v2.7%20%28439%29 versionCode=439 " +
                "name=NyaZygisk author=JingMatrix description=Zygote%20injection " +
                "dir=%2Fdata%2Fadb%2Fmodules%2Fzygisksu metamodule=0 action=0 web=1",
        )!!
        assertEquals("NyaZygisk", raw.name)
        assertEquals("v2.7 (439)", raw.version)
        assertTrue(raw.hasWebroot)
        assertNull(SrmFormat.parseModuleInfo("ERR module not installed"))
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
        val diag = SrmFormat.parseDiag("OK db=/data/local/tmp/srm/db euid=2000 sessions=3 ttl=0 token=present")!!
        assertEquals("/data/local/tmp/srm/db", diag.db)
        assertEquals(2000, diag.euid)
        assertEquals(3, diag.sessions)
        assertEquals(0, diag.ttl)
        assertTrue(diag.tokenPresent)
        val explicit = SrmFormat.parseDiag("OK db=/data/local/tmp/srm/db euid=2000 sessions=1 ttl=60 token=present")!!
        assertEquals(60, explicit.ttl)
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
    fun rootProfilesParseListAndSerializeToSpec() {
        val text = "count=2 truncated=0 default custom=0 uid=0 gid=0 groups=0 " +
            "caps=3fffffffff ctx=u:r:su:s0 ns=inherit flags=0|" +
            "com.example.app custom=1 uid=2000 gid=2000 groups=2000,3003 " +
            "caps=ff ctx=u:r:su:s0 ns=global flags=1"
        val profiles = SrmFormat.parseProfiles(text)
        assertEquals(2, profiles.size)
        val builtIn = profiles[0]
        assertEquals("default", builtIn.key)
        assertFalse(builtIn.custom)
        assertEquals(0, builtIn.uid)
        assertEquals(0, builtIn.gid)
        assertEquals(listOf(0), builtIn.groups)
        assertEquals(0x3fffffffffL, builtIn.caps)
        assertEquals("u:r:su:s0", builtIn.context)
        assertEquals(RootProfileNamespace.INHERITED, builtIn.namespace)
        assertFalse(builtIn.noNewPrivs)
        val app = profiles[1]
        assertEquals("com.example.app", app.key)
        assertTrue(app.custom)
        assertEquals(2000, app.uid)
        assertEquals(listOf(2000, 3003), app.groups)
        assertTrue(app.noNewPrivs)
        assertEquals(RootProfileNamespace.GLOBAL, app.namespace)
        assertEquals(
            "uid=2000;gid=2000;groups=2000,3003;caps=ff;ctx=u:r:su:s0;ns=global;flags=1",
            app.toSpec(),
        )
        assertEquals(
            "uid=1;gid=2;groups=-;caps=3fffffffff;ctx=u:r:shell:s0;ns=individual;flags=0",
            RootProfile(
                key = "com.empty.groups", custom = true, uid = 1, gid = 2,
                groups = emptyList(), context = "u:r:shell:s0",
                namespace = RootProfileNamespace.INDIVIDUAL,
            ).toSpec(),
        )
        val snapshot = ManagerSnapshot(profiles = profiles)
        assertEquals(app, snapshot.profileFor("com.example.app"))
        assertEquals(builtIn, snapshot.profileFor("default"))
        val fallback = snapshot.profileFor("com.other")
        assertEquals("com.other", fallback.key)
        assertFalse(fallback.custom)
        assertEquals(builtIn.uid, fallback.uid)
        assertTrue(SrmFormat.parseProfiles("garbage").isEmpty())
        assertTrue(SrmFormat.parseProfiles("count=0 truncated=0").isEmpty())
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
    fun policyParsesGrantDurations() {
        val text = """
            # srm policy: generated, one rule per line
            uid 2000 pkg com.a allow
            uid 2000 pkg com.b allow once
            uid 2000 pkg com.c allow until 1797047498
            uid 2000 pkg com.d deny
        """.trimIndent()
        val rules = SrmFormat.parsePolicy(text)
        assertEquals(4, rules.size)
        assertTrue(rules[0].permanent)
        assertTrue(rules[1].once)
        assertFalse(rules[1].permanent)
        assertEquals(1797047498L, rules[2].expiresAt)
        assertFalse(rules[2].permanent)
        assertFalse(rules[3].allow)
    }

    @Test
    fun pendingParsesIdUidPackageLeftAndWant() {
        val rows = SrmFormat.parsePending("OK count=2 1:2000:com.example.app:7s:once 4:10123:com.other.app:9s:600s ")
        assertEquals(2, rows.size)
        assertEquals(PendingRequest(1, 2000, "com.example.app", "7s", "once"), rows[0])
        assertEquals(PendingRequest(4, 10123, "com.other.app", "9s", "600s"), rows[1])
        assertTrue(SrmFormat.parsePending("OK count=0 ").isEmpty())
        assertTrue(SrmFormat.parsePending("ERR no request").isEmpty())
    }

    @Test
    fun wantLabelsAreReadable() {
        assertEquals("one use", SrmFormat.wantLabel("once"))
        assertEquals("always", SrmFormat.wantLabel("permanent"))
        assertEquals("always", SrmFormat.wantLabel(""))
        assertEquals("10 min", SrmFormat.wantLabel("600s"))
        assertEquals("2 h", SrmFormat.wantLabel("7200s"))
        assertEquals("45 s", SrmFormat.wantLabel("45s"))
        assertEquals("weird", SrmFormat.wantLabel("weird"))
    }

    @Test
    fun snapshotSplitsGrantsFromVetoes() {
        val snapshot = ManagerSnapshot(
            policy = listOf(PolicyRule(2000, "com.a", true), PolicyRule(2000, "com.a", false)),
        )
        assertEquals(1, snapshot.authorized.size)
        assertEquals(1, snapshot.vetoes.size)
        assertEquals("com.a", snapshot.vetoes.single().pkg)
        assertTrue(snapshot.requests.isEmpty())
    }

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
    fun jailbreakStatusParsesFields() {
        val state = SrmFormat.parseJailbreak(
            "zygote_pid=926 zygote_ctx=u:r:zygote:s0 zygote_pids=926,927 zygote_maps=ok " +
                "zygote_ns=ok overlay=on overlay_modules=1 adb_root=off adbd_pid=15687 " +
                "adbd_uid=2000 adbd_ctx=u:r:adbd:s0 ro_debuggable=0 ro_adb_secure=1 " +
                "service_adb_root=0 data_adb=ok jailbreak=active policy=modified " +
                "policy_saved=yes firmware_match=yes build_hash=da1456c9c414 " +
                "policy_sha=18cfb3773efbc saved_sha=18cfb3773efbc",
        )!!
        assertTrue(state.available)
        assertTrue(state.active)
        assertEquals("modified", state.policy)
        assertTrue(state.policySaved)
        assertTrue(state.firmwareMatches)
        assertEquals("da1456c9c414", state.buildHash)
        assertEquals("18cfb3773efbc", state.savedSha)
        assertTrue(state.zygoteAccessible)
        assertEquals("926", state.zygotePid)
        assertEquals("u:r:zygote:s0", state.zygoteCtx)
        assertEquals("926,927", state.zygotePids)
        assertTrue(state.overlay)
        assertEquals(1, state.overlayModules)
        assertFalse(state.adbRoot)
        assertEquals("2000", state.adbdUid)
        assertEquals("u:r:adbd:s0", state.adbdCtx)
        assertEquals("1", state.roAdbSecure)
        assertEquals("0", state.serviceAdbRoot)
        assertTrue(state.dataAdb)
    }

    @Test
    fun jailbreakStatusHandlesDeniedAndUnknownText() {
        val denied = SrmFormat.parseJailbreak(
            "zygote_pid=- zygote_ctx=- zygote_pids=- zygote_maps=denied zygote_ns=denied " +
                "overlay=off overlay_modules=0 adb_root=off adbd_pid=- adbd_uid=- adbd_ctx=- " +
                "ro_debuggable=0 ro_adb_secure=1 service_adb_root=0 data_adb=denied",
        )!!
        assertTrue(denied.available)
        assertFalse(denied.zygoteAccessible)
        assertEquals("", denied.zygotePid)
        assertEquals("", denied.adbdUid)
        assertFalse(denied.dataAdb)
        assertFalse(denied.active)
        assertFalse(denied.policySaved)
        assertFalse(denied.firmwareMatches)
        val inactive = SrmFormat.parseJailbreak(
            "zygote_pid=926 zygote_ctx=u:r:zygote:s0 zygote_pids=926,927 zygote_maps=ok " +
                "zygote_ns=ok overlay=off overlay_modules=1 adb_root=off adbd_pid=15687 " +
                "adbd_uid=2000 adbd_ctx=u:r:adbd:s0 ro_debuggable=0 ro_adb_secure=1 " +
                "service_adb_root=0 data_adb=ok jailbreak=inactive policy=stock " +
                "policy_saved=yes firmware_match=yes build_hash=da1456c9c414 " +
                "policy_sha=denied saved_sha=18cfb3773efbc",
        )!!
        assertFalse(inactive.active)
        assertEquals("stock", inactive.policy)
        assertTrue(inactive.policySaved)
        assertTrue(inactive.firmwareMatches)
        assertNull(SrmFormat.parseJailbreak("pong uid=2000 sessions=0"))
        assertNull(SrmFormat.parseJailbreak(""))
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

    @Test
    fun softRestartStatusParsesIdleAndJobStates() {
        val idle = SrmFormat.parseSoftRestartStatus(
            "state=idle scope=phantom android_userspace=untouched root_session=preserved",
        )!!
        assertTrue(idle.available)
        assertEquals("idle", idle.state)
        assertFalse(idle.running)
        val complete = SrmFormat.parseSoftRestartStatus(
            "job=1798131294-19758 state=complete step=done ok=1 error=none scope=phantom " +
                "android_userspace=untouched root_session=preserved detail=preflight=ok;cleanup",
        )!!
        assertTrue(complete.available)
        assertEquals("1798131294-19758", complete.job)
        assertEquals("complete", complete.state)
        assertEquals("done", complete.step)
        assertTrue(complete.ok)
        assertEquals("", complete.error)
        assertEquals("preflight=ok;cleanup", complete.detail)
        val failed = SrmFormat.parseSoftRestartStatus(
            "job=1 state=failed step=verify-protected ok=0 error=a protected process disappeared; restart stopped scope=phantom detail=",
        )!!
        assertTrue(failed.failed)
        assertEquals("verify-protected", failed.step)
        assertTrue(failed.error.contains("protected process"))
        assertNull(SrmFormat.parseSoftRestartStatus(""))
        assertNull(SrmFormat.parseSoftRestartStatus("pong uid=2000 sessions=0"))
    }

    @Test
    fun bpfDiagStatusParsesRunningAndStopped() {
        val running = SrmFormat.parseBpfDiag(
            "state=running pid=4242 samples=12 matches=12 last_syscall=174 " +
                "last_pid=4242 last_tid=4242 last_comm=bpf_diag error=- helper=present",
        )!!
        assertTrue(running.available)
        assertTrue(running.running)
        assertFalse(running.failed)
        assertEquals(4242, running.pid)
        assertEquals(12L, running.samples)
        assertEquals(12L, running.matches)
        assertEquals(174L, running.lastSyscall)
        assertEquals(4242, running.lastPid)
        assertEquals(4242, running.lastTid)
        assertEquals("bpf_diag", running.lastComm)
        assertEquals("", running.error)
        assertTrue(running.helperPresent)

        val stopped = SrmFormat.parseBpfDiag(
            "state=stopped pid=-1 samples=0 matches=0 last_syscall=0 last_pid=0 " +
                "last_tid=0 last_comm=- error=- helper=missing",
        )!!
        assertFalse(stopped.running)
        assertEquals(-1, stopped.pid)
        assertEquals("", stopped.lastComm)
        assertFalse(stopped.helperPresent)

        val failed = SrmFormat.parseBpfDiag(
            "state=error pid=77 samples=0 matches=0 last_syscall=0 last_pid=0 " +
                "last_tid=0 last_comm=- error=prog_load helper=present",
        )!!
        assertTrue(failed.failed)
        assertEquals("prog_load", failed.error)
        assertNull(SrmFormat.parseBpfDiag(""))
        assertNull(SrmFormat.parseBpfDiag("pong uid=2000 sessions=0"))
    }

    @Test
    fun modulesParseZygiskProviderAndLegacyFlags() {
        val modules = SrmFormat.parseModules(
            "OK count=3 zygisksu:enabled:v2.7%20(439):webroot:zygisk " +
                "rezygisk:enabled:v1.0:zygisk-legacy legacy2:disabled:v2:webroot:zygisk-legacy ",
        )
        assertEquals(3, modules.size)
        assertTrue(modules[0].isZygisk)
        assertFalse(modules[0].isZygiskLegacyProvider)
        assertEquals("v2.7 (439)", modules[0].version)
        assertFalse(modules[1].isZygisk)
        assertTrue(modules[1].isZygiskLegacyProvider)
        assertTrue(modules[2].isZygiskLegacyProvider)
        assertTrue(modules[2].hasWebroot)
    }

    @Test
    fun selinuxEffectivePermissionParsesStructuredReply() {
        val effective = SrmFormat.parseSelinux("mode=Enforcing value=1 effective=permissive probe_errno=22")!!
        assertTrue(effective.available)
        assertTrue(effective.effectivePermissive)
        assertEquals("Enforcing", effective.mode)
        assertEquals("1", effective.value)
        assertEquals("permissive", effective.effective)
        assertEquals(22, effective.probeErrno)
        assertEquals("Permissive (effective · AVC node allow)", effective.display)
        assertEquals("Permissive (effective · AVC node allow)", SrmFormat.selinuxEffectiveMode("mode=Enforcing value=1 effective=permissive probe_errno=22"))

        val enforcing = SrmFormat.parseSelinux("mode=Enforcing value=1 effective=enforcing probe_errno=13")!!
        assertFalse(enforcing.effectivePermissive)
        assertEquals("Enforcing", enforcing.display)

        val permissive = SrmFormat.parseSelinux("mode=Permissive value=0 effective=permissive probe_errno=0")!!
        assertTrue(permissive.effectivePermissive)
        assertEquals("Permissive", permissive.display)

        assertNull(SrmFormat.parseSelinux(""))
        assertNull(SrmFormat.parseSelinux("ERR selinux unavailable"))
    }

    @Test
    fun zygiskStatusParsesInjectionStateAndRuntimeModules() {
        val status = SrmFormat.parseZygiskStatus(
            """
            provider_bin=/data/adb/modules/zygisksu/bin/zygisk-ptrace64
            monitor_socket=alive
            init_tracer_pid=18881
            version=v2.7 (439-1bb0d70-release)
            description=[Monitor: OK, NyaZygisk 64-bit: OK] Zygote injection with ptrace.
            monitor_status=tracing
            zygote_64_status=injected
            daemon_64_status=running
            --- /data/system_de/nyazygisk/module.prop
            root_implementation=KernelSU
            modules_count=1
            modules_list=[{"companion":false,"name":"zygisk-assistant","target":"zygote","type":"zygisk"}]
            --- /data/system_de/nyazygisk/config.prop
            init_agent=0
            """.trimIndent(),
        )!!
        assertTrue(status.available)
        assertTrue(status.injected)
        assertTrue(status.running)
        assertEquals("/data/adb/modules/zygisksu/bin/zygisk-ptrace64", status.providerPath)
        assertEquals("alive", status.monitorSocket)
        assertEquals("tracing", status.monitorStatus)
        assertEquals("injected", status.zygote64Status)
        assertEquals("running", status.daemon64Status)
        assertEquals("18881", status.initTracerPid)
        assertEquals("v2.7 (439-1bb0d70-release)", status.version)
        assertEquals("[Monitor: OK, NyaZygisk 64-bit: OK] Zygote injection with ptrace.", status.description)
        assertEquals("KernelSU", status.rootImplementation)
        assertEquals("0", status.initAgent)
        assertEquals(1, status.loadedModuleCount)
        assertEquals(listOf("zygisk-assistant"), status.moduleNames)

        val oneLine = SrmFormat.parseZygiskStatus(
            "monitor_socket=alive monitor_status=tracing zygote_64_status=injected " +
                "daemon_64_status=running zygote_32_status=injected daemon_32_status=running " +
                "root_implementation=KernelSU modules_count=2",
        )!!
        assertEquals("injected", oneLine.zygote64Status)
        assertEquals("running", oneLine.daemon64Status)
        assertEquals("injected", oneLine.zygote32Status)
        assertEquals("running", oneLine.daemon32Status)
        assertEquals("KernelSU", oneLine.rootImplementation)
        assertEquals("2", oneLine.modulesCount)

        assertNull(SrmFormat.parseZygiskStatus("NyaZygisk: not running (missing /data/system_de/nyazygisk/module.prop)"))
        assertNull(SrmFormat.parseZygiskStatus(""))
    }

    @Test
    fun normalizedZygiskStateParsesAdapterFieldsAndUmountPolicy() {
        val state = SrmFormat.parseZygiskState(
            "phase=degraded state=DEGRADED provider=zygisksu adapter=nyazygisk " +
                "provider_name=NyaZygisk provider_version=v2.7%20(439) providers=1 compatible=1 " +
                "legacy=rezygisk unsupported=other conflict=0 disabled=0 selinux_effective=permissive " +
                "selinux_mode=Enforcing monitor_alive=1 daemon_alive=0 running=0 injected=0 " +
                "monitor_socket=alive monitor_status=tracing zygote64_status=injected " +
                "daemon64_status=stopped zygote32_status=not_injected daemon32_status=stopped " +
                "zygote32_injected=0 zygote64_pid=931 zygote32_pid=- init_tracer_pid=18881 " +
                "init_agent=0 root_implementation=KernelSU modules_count=1 " +
                "modules_list=%5B%7B%22name%22%3A%22zygisk-assistant%22%7D%5D " +
                "module_names=zygisk-assistant provider_bin=%2Fdata%2Fadb%2Fmodules%2Fzygisksu%2Fbin " +
                "root_exec=0 probe_ok=1 legacy_ids=rezygisk,oldzygisk unsupported_ids=other " +
                "umount=com.example.app,com.example.two detail=provider%20daemon%20not%20alive",
        )!!
        assertEquals(ZygiskPhase.DEGRADED, state.phase)
        assertEquals("zygisksu", state.providerId)
        assertEquals("NyaZygisk", state.providerName)
        assertEquals("nyazygisk", state.adapter)
        assertEquals("v2.7 (439)", state.providerVersion)
        assertEquals(listOf("rezygisk", "oldzygisk"), state.legacyProviders)
        assertEquals(listOf("com.example.app", "com.example.two"), state.umountPackages)
        assertTrue(state.selinuxEffectivePermissive)
        assertTrue(state.canInject)
        assertTrue(state.canStop)
        assertTrue(state.status.normalized)
        assertFalse(state.status.injected)
        assertFalse(state.status.running)
        assertEquals("931", state.status.zygote64Pid)
        assertEquals("not_injected", state.status.zygote32Status)
        assertEquals("stopped", state.status.daemon32Status)
        assertEquals(false, state.status.zygote32Injected)
        assertEquals("provider daemon not alive", state.detail)
        assertFalse(state.rootExecAvailable)
        assertTrue(state.status.moduleNames.contains("zygisk-assistant"))

        assertEquals(ZygiskPhase.ACTIVE, SrmFormat.parseZygiskState("phase=active injected=1")!!.phase)
        val bit64Only = SrmFormat.parseZygiskState(
            "phase=active injected=1 zygote32_status=- daemon32_status=- " +
                "zygote32_injected=0",
        )!!
        assertEquals(ZygiskPhase.ACTIVE, bit64Only.phase)
        assertEquals("", bit64Only.status.zygote32Status)
        assertEquals(false, bit64Only.status.zygote32Injected)
        assertEquals(ZygiskPhase.STARTING, SrmFormat.parseZygiskState("phase=starting")!!.phase)
        assertEquals(ZygiskPhase.STOPPING, SrmFormat.parseZygiskState("phase=stopping")!!.phase)
        assertEquals(ZygiskPhase.NEEDS_PERMISSIVE, SrmFormat.parseZygiskState("phase=needs-permissive")!!.phase)
        assertNull(SrmFormat.parseZygiskState("ERR zygisk status failed"))
        assertNull(SrmFormat.parseZygiskState(""))
    }

    @Test
    fun jailbreakStatusParsesProviderAndInjectionFields() {
        val state = SrmFormat.parseJailbreak(
            "zygote_pid=931 zygote_ctx=u:r:zygote:s0 zygote_maps=ok zygote_ns=ok " +
                "overlay=on overlay_modules=1 adb_root=off jailbreak=active policy=modified " +
                "zygisk_provider=zygisksu zygisk_providers=1 zygisk_legacy=rezygisk zygisk_conflict=0 " +
                "monitor_socket=alive monitor_status=tracing zygote_64_status=injected " +
                "daemon_64_status=running init_agent=0 modules_count=1 root_implementation=KernelSU",
        )!!
        val status = SrmFormat.parseZygiskStatus(
            "zygisk_provider=zygisksu monitor_status=tracing zygote_64_status=injected " +
                "daemon_64_status=running root_implementation=KernelSU",
        )!!
        assertEquals("zygisksu", state.zygiskProvider)
        assertEquals("1", state.zygiskProviders)
        assertEquals("rezygisk", state.zygiskLegacy)
        assertFalse(state.zygiskConflict)
        assertEquals("alive", state.monitorSocket)
        assertEquals("tracing", state.monitorStatus)
        assertEquals("injected", state.zygote64Status)
        assertEquals("running", state.daemon64Status)
        assertEquals("0", state.initAgent)
        assertEquals("1", state.modulesCount)
        assertEquals("KernelSU", state.rootImplementation)
        assertEquals("injected", status.zygote64Status)
        assertEquals("running", status.daemon64Status)
    }
}
