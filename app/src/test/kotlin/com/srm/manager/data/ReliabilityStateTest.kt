package com.srm.manager.data

import java.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** P0-B: distinct transport/service failures and safe concurrent deployment. */
class ReliabilityStateTest {

    private class FailingGateway(
        override val status: GatewayStatus,
    ) : SrmGateway {
        override val available: Boolean = status == GatewayStatus.READY
        val commands = mutableListOf<String>()

        override suspend fun srm(session: Long?, vararg args: String): CommandResult =
            CommandResult(0, "OK pong uid=2000 sessions=0\n", "")

        override suspend fun shell(script: String, stdin: String?): CommandResult {
            commands += script
            return CommandResult(0, "", "")
        }
    }

    @Test
    fun shizukuUnavailableIsNotPermissionMissingOrOffline() = runBlocking {
        val gateway = FailingGateway(GatewayStatus.SHIZUKU_UNAVAILABLE)
        val snapshot = ManagerRepository(gateway).refresh()

        assertEquals(ServiceState.SHIZUKU_UNAVAILABLE, snapshot.service)
        assertTrue(snapshot.serviceDetail.contains("Shizuku"))
        assertEquals("Shizuku unavailable", ServiceText.headline(snapshot.service))
        assertTrue(snapshot.serviceDown)
        assertTrue("no shell command runs without a transport", gateway.commands.isEmpty())
    }

    @Test
    fun permissionRequiredIsItsOwnState() = runBlocking {
        val gateway = FailingGateway(GatewayStatus.PERMISSION_REQUIRED)
        val snapshot = ManagerRepository(gateway).refresh()

        assertEquals(ServiceState.PERMISSION_REQUIRED, snapshot.service)
        assertEquals("Shizuku permission required", ServiceText.headline(snapshot.service))
        assertTrue(snapshot.serviceDetail.contains("Grant PhantomSU"))
        assertTrue(gateway.commands.isEmpty())
    }

    @Test
    fun missingDirectGatewayStaysSeparateFromShizukuStates() = runBlocking {
        val gateway = FailingGateway(GatewayStatus.GATEWAY_UNAVAILABLE)
        val snapshot = ManagerRepository(gateway).refresh()

        assertEquals(ServiceState.GATEWAY_UNAVAILABLE, snapshot.service)
        assertTrue(snapshot.serviceDetail.contains("gateway"))
        assertTrue(gateway.commands.isEmpty())
    }

    @Test
    fun verificationFailureIsSeparateFromGatewayAndServiceOffline() = runBlocking {
        val gateway = FailingGateway(GatewayStatus.READY)
        val harness = object : HarnessInstaller {
            override suspend fun ensureDeployed(gateway: SrmGateway): CommandResult =
                CommandResult(65, "", "harness deploy failed: packaged harness file srmd failed its manifest hash check")
        }
        val snapshot = ManagerRepository(gateway, harness = harness).refresh()

        assertEquals(ServiceState.VERIFICATION_FAILED, snapshot.service)
        assertEquals("Harness verification failed", ServiceText.headline(snapshot.service))
        assertTrue(snapshot.serviceDetail.contains("hash check"))
        assertTrue(gateway.commands.none { it.contains("--root-exec") })
    }

    @Test
    fun sessionInactiveIsDistinctFromTransportAndServiceStates() {
        val snapshot = ManagerSnapshot(service = ServiceState.READY, sessionLive = false)
        assertEquals(ServiceState.READY, snapshot.service)
        assertTrue(!snapshot.sessionLive)
        assertTrue(!snapshot.serviceDown)
    }

    private fun sha256(bytes: ByteArray): String =
        java.security.MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it.toInt() and 0xff) }

    private fun files(): Map<String, ByteArray> = mapOf(
        "srmd" to "#!/bin/elf srmd".toByteArray(),
        "srm" to "#!/bin/elf srm".toByteArray(),
        "ksud" to "#!/bin/elf ksud".toByteArray(),
        "su" to "#!/bin/elf su".toByteArray(),
        "bpf_diag" to "#!/bin/elf bpf_diag".toByteArray(),
        "busybox" to "#!/bin/elf busybox".toByteArray(),
        "libjailbreak.so" to byteArrayOf(0x7f, 69, 76, 70),
        "libexecshim.so" to byteArrayOf(0x7f, 69, 76, 70, 1),
        "gateway.sh" to "#!/system/bin/sh\n".toByteArray(),
        "boot_hook.sh" to "#!/system/bin/sh\n".toByteArray(),
        "module_install.sh" to "#!/system/bin/sh\n".toByteArray(),
    )

    private fun manifestText(map: Map<String, ByteArray>): String = buildString {
        appendLine("format=1")
        appendLine("srm_version=0.4.0")
        appendLine("manager_version=0.1")
        appendLine("manager_version_code=42")
        for ((name, bytes) in map) appendLine("$name=${sha256(bytes)}")
        appendLine("files=${map.keys.joinToString(",")}")
    }

    private class UpgradableFakeGateway : SrmGateway {
        override val available = true
        @Volatile var installedManifest: String? = null
        @Volatile var installedReady = false
        @Volatile var upgraded = 0
        val scripts = mutableListOf<String>()
        val stdins = mutableListOf<String?>()
        private val manifests = mutableMapOf<String, String>()

        override suspend fun srm(session: Long?, vararg args: String): CommandResult =
            CommandResult(0, "", "")

        override suspend fun shell(script: String, stdin: String?): CommandResult {
            synchronized(scripts) {
                scripts += script
                stdins += stdin
            }
            return when {
                script.startsWith("cat '") ->
                    if (installedManifest != null) CommandResult(0, installedManifest!!, "")
                    else CommandResult(1, "", "")
                script.contains("echo ok || echo no") && script.contains("/srm.next/srmd") ->
                    CommandResult(0, "ok\n", "")
                script.contains("echo ok || echo no") && script.contains("/srm/srmd") ->
                    CommandResult(0, if (installedReady) "ok\n" else "no\n", "")
                script.startsWith("pgrep -x srmd >/dev/null") -> CommandResult(0, "no\n", "")
                script.startsWith("base64 -d >") -> {
                    val path = Regex(""" > '([^']+)'""").find(script)?.groupValues?.get(1).orEmpty()
                    if (path.endsWith("/manifest.txt") && stdin != null) {
                        manifests[path] = String(Base64.getDecoder().decode(stdin))
                    }
                    CommandResult(0, "", "")
                }
                script.contains("echo harness upgraded") -> {
                    kotlinx.coroutines.delay(100)
                    synchronized(this) {
                        val staged = manifests.entries.maxByOrNull { it.key }?.value
                        if (staged != null && installedManifest == null) {
                            installedManifest = staged
                            installedReady = true
                            upgraded++
                        }
                    }
                    CommandResult(0, "harness upgraded\n", "")
                }
                else -> CommandResult(0, "", "")
            }
        }
    }

    @Test
    fun concurrentDeployRequestsStageAndSwapOnlyOnce() = runBlocking {
        val map = files()
        val source = MemoryHarnessSource(map + ("manifest.txt" to manifestText(map).toByteArray()))
        val gateway = UpgradableFakeGateway()
        val deployer = HarnessDeployer(source)

        val results = listOf(
            async(Dispatchers.Default) { deployer.ensureDeployed(gateway) },
            async(Dispatchers.Default) { deployer.ensureDeployed(gateway) },
        ).awaitAll()

        assertEquals(1, gateway.upgraded)
        assertEquals(1, results.count { it.exit == 0 && it.stdout.startsWith("harness upgraded") })
        assertEquals(1, results.count { it.exit == 0 && it.stdout.startsWith("harness up to date") })
        val staged = gateway.scripts.count { it.startsWith("base64 -d >") }
        assertEquals("one staging payload", map.size + 1, staged)
    }
}
