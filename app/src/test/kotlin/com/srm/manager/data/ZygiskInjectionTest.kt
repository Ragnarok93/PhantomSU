package com.srm.manager.data

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.ArrayDeque

class ZygiskInjectionTest {
    private val providerStatus = """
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
    """.trimIndent()

    private val lateProvider = "count=1 zygisksu:enabled:v2.7%20(439-1bb0d70-release):webroot:zygisk"
    private val legacyProvider = "count=1 rezygisk:enabled:v1.0:zygisk-legacy"

    @Test
    fun refreshWiresRealProviderProbeAndSelinuxState() = runBlocking {
        val gateway = FakeGateway().apply {
            modulesReply = CommandResult(0, "count=2 zygisksu:enabled:v2.7%20(439-1bb0d70-release):webroot:zygisk rezygisk:enabled:v1.0:zygisk-legacy", "")
            suReply = CommandResult(0, providerStatus, "")
        }
        val snapshot = ManagerRepository(gateway).refresh()

        assertTrue(snapshot.selinuxState.available)
        assertTrue(snapshot.selinuxState.effectivePermissive)
        assertTrue(snapshot.selinux.contains("Permissive"))

        val zygisk = snapshot.zygisk
        assertEquals(ZygiskPhase.ACTIVE, zygisk.phase)
        assertEquals("zygisksu", zygisk.providerId)
        assertEquals("v2.7 (439-1bb0d70-release)", zygisk.providerVersion)
        assertEquals(listOf("rezygisk"), zygisk.legacyProviders)
        assertTrue(zygisk.selinuxEffectivePermissive)
        assertTrue(zygisk.injected)
        assertTrue(zygisk.running)
        assertFalse(zygisk.conflict)

        val status = zygisk.status
        assertTrue(status.available)
        assertEquals("/data/adb/modules/zygisksu/bin/zygisk-ptrace64", status.providerPath)
        assertEquals("alive", status.monitorSocket)
        assertEquals("tracing", status.monitorStatus)
        assertEquals("injected", status.zygote64Status)
        assertEquals("running", status.daemon64Status)
        assertEquals("0", status.initAgent)
        assertEquals("18881", status.initTracerPid)
        assertEquals("KernelSU", status.rootImplementation)
        assertEquals(1, status.loadedModuleCount)
        assertEquals(listOf("zygisk-assistant"), status.moduleNames)

        assertEquals(listOf(7L), gateway.moduleSessions)
        val probe = gateway.srmAsCalls.single()
        assertTrue(probe.startsWith("com.phantomsu.app|su -c "))
        assertTrue(probe.contains("/data/adb/modules/zygisksu"))
        assertTrue(probe.contains("/data/local/tmp/srm/db/modules/zygisksu"))
        assertTrue(probe.contains("bin/zygisk-ptrace64"))
        assertTrue(probe.contains("/data/system_de/nyazygisk/module.prop"))
        assertTrue(probe.contains("/data/system_de/nyazygisk/config.prop"))
    }

    @Test
    fun refreshSkipsProbeForLegacyOnlyProviderAndShowsConflict() = runBlocking {
        val legacyGateway = FakeGateway().apply {
            modulesReply = CommandResult(0, legacyProvider, "")
        }
        val legacy = ManagerRepository(legacyGateway).refresh().zygisk
        assertEquals(ZygiskPhase.LEGACY_ONLY, legacy.phase)
        assertEquals("", legacy.providerId)
        assertFalse(legacy.canInject)
        assertTrue(legacyGateway.srmAsCalls.isEmpty())

        val conflictGateway = FakeGateway().apply {
            modulesReply = CommandResult(
                0,
                "count=2 zygisksu:enabled:v2.7:zygisk otherzygisk:enabled:v1:zygisk",
                "",
            )
        }
        val conflict = ManagerRepository(conflictGateway).refresh().zygisk
        assertEquals(ZygiskPhase.CONFLICT, conflict.phase)
        assertTrue(conflict.conflict)
        assertFalse(conflict.canInject)
        assertTrue(conflictGateway.srmAsCalls.isEmpty())
    }

    @Test
    fun startInjectionRunsLateLoadActivatePathAndVerifiesProviderStatus() = runBlocking {
        val gateway = FakeGateway().apply {
            modulesReply = CommandResult(0, lateProvider, "")
            suReply = CommandResult(0, providerStatus, "")
        }
        val repository = ManagerRepository(gateway)

        val result = repository.startZygiskInjection(7, "com.phantomsu.app")

        assertEquals(0, result.exit)
        assertEquals("", result.stderr)
        assertTrue(result.stdout.contains("provider=zygisksu"))
        assertTrue(result.stdout.contains("injected=yes"))
        assertTrue(result.stdout.contains("zygote64=injected"))
        assertTrue(result.stdout.contains("daemon64=running"))
        assertTrue(result.stdout.contains("root=KernelSU"))
        assertTrue(result.stdout.contains("modules=1"))
        assertTrue(result.stdout.contains("module_list=zygisk-assistant"))
        assertTrue(result.stdout.contains("selinux=Permissive (effective"))
        assertTrue(result.stdout.contains("late_load=ok"))
        assertTrue(result.stdout.contains("overlay=on"))
        assertTrue(result.stdout.contains("sepolicy=merged"))

        assertEquals(1, gateway.calls.count { it == "jailbreak activate" })
        assertEquals(2, gateway.calls.count { it == "selinux get" })
        assertEquals(1, gateway.calls.count { it == "jailbreak status" })
        assertTrue(gateway.calls.contains("modules"))
        assertEquals(1, gateway.srmAsCalls.size)
        assertTrue(gateway.srmAsCalls.single().contains("zygisk-ptrace64"))
    }

    @Test
    fun startInjectionRejectsLegacyProviderAndConflictWithoutActivating() = runBlocking {
        val legacyGateway = FakeGateway().apply {
            modulesReply = CommandResult(0, legacyProvider, "")
        }
        val legacy = ManagerRepository(legacyGateway).startZygiskInjection(7, "com.phantomsu.app")
        assertTrue(legacy.exit != 0)
        assertTrue(legacy.stderr.contains("legacy Zygisk provider skipped"))
        assertFalse(legacyGateway.calls.contains("jailbreak activate"))
        assertTrue(legacyGateway.srmAsCalls.isEmpty())

        val conflictGateway = FakeGateway().apply {
            modulesReply = CommandResult(0, "count=2 zygisksu:enabled:v2.7:zygisk otherzygisk:enabled:v1:zygisk", "")
        }
        val conflict = ManagerRepository(conflictGateway).startZygiskInjection(7, "com.phantomsu.app")
        assertTrue(conflict.exit != 0)
        assertTrue(conflict.stderr.contains("Zygisk conflict"))
        assertFalse(conflictGateway.calls.contains("jailbreak activate"))
        assertTrue(conflictGateway.srmAsCalls.isEmpty())
    }

    @Test
    fun startInjectionRequiresEffectiveSelinuxPermissionAfterPolicyLoad() = runBlocking {
        val gateway = FakeGateway().apply {
            modulesReply = CommandResult(0, lateProvider, "")
            suReply = CommandResult(0, providerStatus, "")
            selinuxReplies.add(
                CommandResult(0, "mode=Enforcing value=1 effective=permissive probe_errno=22", ""),
            )
            selinuxReplies.add(
                CommandResult(0, "mode=Enforcing value=1 effective=enforcing probe_errno=13", ""),
            )
        }
        val result = ManagerRepository(gateway).startZygiskInjection(7, "com.phantomsu.app")

        assertTrue(result.exit != 0)
        assertTrue(result.stdout.isEmpty())
        assertTrue(result.stderr.contains("SELinux effective permission"))
        assertTrue(result.stderr.contains("zygote domain injection is denied"))
        assertEquals(1, gateway.calls.count { it == "jailbreak activate" })
        assertEquals(2, gateway.calls.count { it == "selinux get" })
        // No success claim and no post-gate provider status probe when SELinux is not effective.
        assertTrue(gateway.srmAsCalls.isEmpty())
    }

    @Test
    fun startInjectionFailsWhenProviderDoesNotReportInjected() = runBlocking {
        val gateway = FakeGateway().apply {
            modulesReply = CommandResult(0, lateProvider, "")
            suReply = CommandResult(
                0,
                providerStatus
                    .replace("zygote_64_status=injected", "zygote_64_status=not-injected")
                    .replace("daemon_64_status=running", "daemon_64_status=stopped"),
                "",
            )
        }
        val result = ManagerRepository(gateway).startZygiskInjection(7, "com.phantomsu.app")

        assertTrue(result.exit != 0)
        assertTrue(result.stdout.isEmpty())
        assertTrue(result.stderr.contains("did not report zygote_64_status=injected"))
        assertTrue(result.stderr.contains("zygote64=not-injected"))
        assertTrue(result.stderr.contains("daemon64=stopped"))
        assertEquals(1, gateway.srmAsCalls.size)
    }

    @Test
    fun startInjectionFailsWhenLateLoadStageFails() = runBlocking {
        val gateway = FakeGateway().apply {
            modulesReply = CommandResult(0, lateProvider, "")
            activateReply = CommandResult(
                0,
                "jailbreak=active policy=modified loaded=1 late_load=failed overlay=on sepolicy=merged",
                "",
            )
        }
        val result = ManagerRepository(gateway).startZygiskInjection(7, "com.phantomsu.app")

        assertTrue(result.exit != 0)
        assertTrue(result.stdout.isEmpty())
        assertTrue(result.stderr.contains("late_load=failed"))
        assertEquals(1, gateway.calls.count { it == "jailbreak activate" })
        assertTrue(gateway.srmAsCalls.isEmpty())
    }

    private class FakeGateway : SrmGateway {
        override val available = true
        var modulesReply = CommandResult(0, "count=0", "")
        var jailbreakStatus = CommandResult(0, "zygote_pid=931 adb_root=off jailbreak=active policy=modified", "")
        var activateReply = CommandResult(
            0,
            "jailbreak=active policy=modified loaded=1 late_load=ok post_mount=ok overlay=on sepolicy=merged",
            "",
        )
        var suReply = CommandResult(0, "", "")
        var defaultSelinux = CommandResult(0, "mode=Enforcing value=1 effective=permissive probe_errno=22", "")
        val selinuxReplies = ArrayDeque<CommandResult>()
        val calls = mutableListOf<String>()
        val srmAsCalls = mutableListOf<String>()
        val moduleSessions = mutableListOf<Long?>()

        override suspend fun srm(session: Long?, vararg args: String): CommandResult {
            calls.add(args.joinToString(" "))
            return when (args.first()) {
                "ping" -> CommandResult(0, "pong uid=2000 sessions=1", "")
                "sessions" -> CommandResult(0, "count=1 7:2000:com.phantomsu.app", "")
                "modules" -> {
                    moduleSessions.add(session)
                    modulesReply
                }
                "selinux" -> if (args.getOrNull(1) == "get") {
                    selinuxReplies.pollFirst() ?: defaultSelinux
                } else {
                    CommandResult(0, "", "")
                }
                "jailbreak" -> when (args.getOrNull(1)) {
                    "status" -> jailbreakStatus
                    "activate" -> activateReply
                    else -> CommandResult(0, "OK", "")
                }
                else -> CommandResult(0, "", "")
            }
        }

        override suspend fun srmAs(pkg: String, session: Long?, vararg args: String): CommandResult {
            srmAsCalls.add("$pkg|${args.joinToString(" ")}")
            return suReply
        }

        override suspend fun shell(script: String, stdin: String?): CommandResult =
            if (script == "uname -r") CommandResult(0, "4.19.113-test\n", "")
            else CommandResult(0, "", "")
    }
}
