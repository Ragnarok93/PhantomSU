package com.srm.manager.data

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ZygiskInjectionTest {
    private val activeStatus =
        "phase=active state=ACTIVE provider=zygisksu adapter=nyazygisk " +
            "provider_name=NyaZygisk provider_version=v2.7%20%28439-1bb0d70-release%29 " +
            "providers=1 compatible=1 legacy=rezygisk unsupported= conflict=0 disabled=0 " +
            "selinux_effective=permissive selinux_mode=Enforcing monitor_alive=1 daemon_alive=1 " +
            "running=1 injected=1 monitor_socket=alive monitor_status=tracing " +
            "zygote64_status=injected daemon64_status=running zygote32_status=- daemon32_status=- " +
            "zygote32_injected=0 zygote64_pid=931 zygote32_pid=932 " +
            "init_tracer_pid=18881 init_agent=0 root_implementation=KernelSU modules_count=1 " +
            "modules_list=%5B%7B%22name%22%3A%22zygisk-assistant%22%2C%22target%22%3A%22zygote%22%2C" +
            "%22type%22%3A%22zygisk%22%7D%5D module_names=zygisk-assistant " +
            "provider_bin=%2Fdata%2Fadb%2Fmodules%2Fzygisksu%2Fbin%2Fzygisk-ptrace64 " +
            "root_exec=1 probe_ok=1 legacy_ids=rezygisk unsupported_ids= umount=com.example.app " +
            "detail=provider%20zygisksu%20injected%20zygote64"

    @Test
    fun refreshUsesSrmZygiskStatusAndParsesNormalizedReply() = runBlocking {
        val gateway = FakeGateway().apply {
            zygiskStatusReply = CommandResult(0, activeStatus, "")
        }
        val snapshot = ManagerRepository(gateway).refresh()

        assertTrue(snapshot.selinuxState.available)
        assertTrue(snapshot.selinuxState.effectivePermissive)
        assertTrue(snapshot.selinux.contains("Permissive"))

        val zygisk = snapshot.zygisk
        assertEquals(ZygiskPhase.ACTIVE, zygisk.phase)
        assertEquals("zygisksu", zygisk.providerId)
        assertEquals("NyaZygisk", zygisk.providerName)
        assertEquals("nyazygisk", zygisk.adapter)
        assertEquals("v2.7 (439-1bb0d70-release)", zygisk.providerVersion)
        assertEquals(listOf("rezygisk"), zygisk.legacyProviders)
        assertEquals(listOf("com.example.app"), zygisk.umountPackages)
        assertTrue(zygisk.rootExecAvailable)
        assertTrue(zygisk.selinuxEffectivePermissive)
        assertTrue(zygisk.injected)
        assertTrue(zygisk.running)
        assertTrue(zygisk.canInject)
        assertTrue(zygisk.canStop)
        assertFalse(zygisk.conflict)
        assertEquals("provider zygisksu injected zygote64", zygisk.detail)

        val status = zygisk.status
        assertTrue(status.available)
        assertTrue(status.normalized)
        assertEquals("/data/adb/modules/zygisksu/bin/zygisk-ptrace64", status.providerPath)
        assertEquals("alive", status.monitorSocket)
        assertEquals("tracing", status.monitorStatus)
        assertEquals("injected", status.zygote64Status)
        assertEquals("running", status.daemon64Status)
        assertEquals("", status.zygote32Status)
        assertEquals("", status.daemon32Status)
        assertEquals(false, status.zygote32Injected)
        assertEquals("0", status.initAgent)
        assertEquals("18881", status.initTracerPid)
        assertEquals("931", status.zygote64Pid)
        assertEquals("932", status.zygote32Pid)
        assertEquals("KernelSU", status.rootImplementation)
        assertEquals(1, status.loadedModuleCount)
        assertEquals(listOf("zygisk-assistant"), status.moduleNames)

        assertEquals(1, gateway.calls.count { it == "zygisk status" })
        assertTrue(gateway.srmAsCalls.isEmpty())
        assertTrue(gateway.calls.none { it.contains("jailbreak activate") })
        assertTrue(gateway.calls.none { it.contains(" su ") })
    }

    @Test
    fun refreshShowsNonInjectableStatesFromSrmd() = runBlocking {
        val conflict = ManagerRepository(FakeGateway().apply {
            zygiskStatusReply = CommandResult(
                0,
                "phase=conflict state=UNAVAILABLE provider= adapter= providers=2 compatible=2 " +
                    "legacy=rezygisk unsupported= conflict=1 disabled=0 selinux_effective=permissive " +
                    "selinux_mode=Enforcing monitor_alive=0 daemon_alive=0 running=0 injected=0 " +
                    "monitor_socket=- monitor_status=- zygote64_status=- daemon64_status=- " +
                    "zygote64_pid=- zygote32_pid=- init_tracer_pid=- init_agent=- root_implementation=- " +
                    "modules_count=0 modules_list= module_names= provider_bin=- root_exec=1 probe_ok=0 " +
                    "legacy_ids=rezygisk unsupported_ids= umount=- detail=two%20late-load%20providers",
                "",
            )
        }).refresh().zygisk
        assertEquals(ZygiskPhase.CONFLICT, conflict.phase)
        assertTrue(conflict.conflict)
        assertFalse(conflict.canInject)
        assertFalse(conflict.canStop)

        val legacyGateway = FakeGateway().apply {
            zygiskStatusReply = CommandResult(
                0,
                "phase=legacy-only state=UNAVAILABLE provider= adapter= providers=0 compatible=0 " +
                    "legacy=rezygisk unsupported= conflict=0 disabled=0 selinux_effective=permissive " +
                    "selinux_mode=Enforcing monitor_alive=0 daemon_alive=0 running=0 injected=0 " +
                    "monitor_socket=- monitor_status=- zygote64_status=- daemon64_status=- " +
                    "zygote64_pid=- zygote32_pid=- init_tracer_pid=- init_agent=- root_implementation=- " +
                    "modules_count=0 modules_list= module_names= provider_bin=- root_exec=1 probe_ok=0 " +
                    "legacy_ids=rezygisk unsupported_ids= umount=- detail=legacy%20provider%20only",
                "",
            )
        }
        val legacy = ManagerRepository(legacyGateway).refresh().zygisk
        assertEquals(ZygiskPhase.LEGACY_ONLY, legacy.phase)
        assertEquals("", legacy.providerId)
        assertEquals(listOf("rezygisk"), legacy.legacyProviders)
        assertFalse(legacy.canInject)
        assertTrue(legacyGateway.srmAsCalls.isEmpty())

        val unavailable = ManagerRepository(FakeGateway().apply {
            zygiskStatusReply = CommandResult(1, "", "ERR zygisk status failed")
        }).refresh().zygisk
        assertEquals(ZygiskPhase.UNSUPPORTED, unavailable.phase)
        assertTrue(unavailable.detail.contains("zygisk status failed"))
        assertFalse(unavailable.canInject)
    }

    @Test
    fun startSendsOneZygiskTransactionToSrmd() = runBlocking {
        val gateway = FakeGateway().apply {
            zygiskStartReply = CommandResult(0, activeStatus, "")
        }
        val repository = ManagerRepository(gateway)

        val result = repository.startZygiskInjection(7, "com.phantomsu.app")

        assertEquals(0, result.exit)
        assertTrue(result.stdout.contains("phase=active"))
        assertEquals(listOf("zygisk start"), gateway.calls)
        assertTrue(gateway.srmAsCalls.isEmpty())
    }

    @Test
    fun startPassesThroughTransactionRefusal() = runBlocking {
        val gateway = FakeGateway().apply {
            zygiskStartReply = CommandResult(
                1, "", "ERR zygisk start failed: provider did not confirm zygote64 injection",
            )
        }
        val result = ManagerRepository(gateway).startZygiskInjection()

        assertTrue(result.exit != 0)
        assertTrue(result.stderr.contains("did not confirm"))
        assertEquals(listOf("zygisk start"), gateway.calls)
    }

    @Test
    fun stopSendsZygiskStop() = runBlocking {
        val gateway = FakeGateway().apply {
            zygiskStopReply = CommandResult(0, "stopped provider=zygisksu", "")
        }
        val result = ManagerRepository(gateway).stopZygiskInjection()

        assertEquals(0, result.exit)
        assertTrue(result.stdout.contains("stopped provider=zygisksu"))
        assertEquals(listOf("zygisk stop"), gateway.calls)
    }

    @Test
    fun umountPolicySendsPerAppOnAndOff() = runBlocking {
        val gateway = FakeGateway()
        val repository = ManagerRepository(gateway)

        val on = repository.setZygiskUmount("com.example.app", true)
        val off = repository.setZygiskUmount("com.example.app", false)

        assertEquals(0, on.exit)
        assertEquals(0, off.exit)
        assertEquals(
            listOf("zygisk umount com.example.app on", "zygisk umount com.example.app off"),
            gateway.calls,
        )
    }

    private class FakeGateway : SrmGateway {
        override val available = true
        var zygiskStatusReply = CommandResult(0, "", "")
        var zygiskStartReply = CommandResult(0, "", "")
        var zygiskStopReply = CommandResult(0, "", "")
        var defaultSelinux = CommandResult(0, "mode=Enforcing value=1 effective=permissive probe_errno=22", "")
        val calls = mutableListOf<String>()
        val srmAsCalls = mutableListOf<String>()

        override suspend fun srm(session: Long?, vararg args: String): CommandResult {
            calls.add(args.joinToString(" "))
            return when (args.firstOrNull()) {
                "ping" -> CommandResult(0, "pong uid=2000 sessions=1", "")
                "sessions" -> CommandResult(0, "count=1 7:2000:com.phantomsu.app", "")
                "modules" -> CommandResult(0, "count=0", "")
                "selinux" -> defaultSelinux
                "zygisk" -> when (args.getOrNull(1)) {
                    "start" -> zygiskStartReply
                    "stop" -> zygiskStopReply
                    else -> zygiskStatusReply
                }
                else -> CommandResult(0, "", "")
            }
        }

        override suspend fun srmAs(pkg: String, session: Long?, vararg args: String): CommandResult {
            srmAsCalls.add("$pkg|${args.joinToString(" ")}")
            return CommandResult(0, "", "")
        }

        override suspend fun shell(script: String, stdin: String?): CommandResult =
            when {
                script == "uname -r" -> CommandResult(0, "4.19.113-test\n", "")
                script.startsWith("sh ") && script.endsWith(" session") ->
                    CommandResult(0, "session=live pid=42\n", "")
                else -> CommandResult(0, "", "")
            }
    }
}
