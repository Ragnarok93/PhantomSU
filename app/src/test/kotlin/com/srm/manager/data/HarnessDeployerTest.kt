package com.srm.manager.data

import java.security.MessageDigest
import java.util.Base64
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HarnessDeployerTest {
    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it.toInt() and 0xff) }

    private fun manifest(
        files: Map<String, ByteArray>,
        srmVersion: String = "0.4.0",
        managerVersion: String = "0.1",
        versionCode: Int = 42,
    ): String = buildString {
        appendLine("format=1")
        appendLine("srm_version=$srmVersion")
        appendLine("manager_version=$managerVersion")
        appendLine("manager_version_code=$versionCode")
        for ((name, bytes) in files) appendLine("$name=${sha256(bytes)}")
        appendLine("files=${files.keys.joinToString(",")}")
    }

    private fun harnessFiles(): Map<String, ByteArray> = mapOf(
        "srmd" to "#!/bin/elf srmd".toByteArray(),
        "srm" to "#!/bin/elf srm".toByteArray(),
        "ksud" to "#!/bin/elf ksud".toByteArray(),
        "busybox" to "#!/bin/elf busybox".toByteArray(),
        "gateway.sh" to "#!/system/bin/sh\necho gateway\n".toByteArray(),
        "boot_hook.sh" to "#!/system/bin/sh\necho hook\n".toByteArray(),
        "libjailbreak.so" to byteArrayOf(0x7f, 'E'.code.toByte(), 'L'.code.toByte(), 'F'.code.toByte(), 0),
    )

    private fun source(files: Map<String, ByteArray>): MemoryHarnessSource {
        val manifestText = manifest(files)
        return MemoryHarnessSource(files + ("manifest.txt" to manifestText.toByteArray()))
    }

    @Test
    fun upToDateHarnessSkipsStaging() = runBlocking {
        val files = harnessFiles()
        val manifestText = manifest(files)
        val gateway = FakeGateway().apply {
            installedManifest = manifestText
            installedReady = true
        }
        val result = HarnessDeployer(source(files)).ensureDeployed(gateway)

        assertEquals(0, result.exit)
        assertTrue(result.stdout.startsWith("harness up to date srm=0.4.0"))
        assertEquals(2, gateway.scripts.size)
        assertTrue(gateway.scripts.none { it.contains("base64 -d") })
        assertTrue(gateway.scripts.none { it.contains("harness upgraded") })
    }

    @Test
    fun deployStagesVerifiedFilesAndSwapsAtomicallyKeepingDb() = runBlocking {
        val files = harnessFiles()
        val gateway = FakeGateway()
        val result = HarnessDeployer(source(files)).ensureDeployed(gateway)

        assertEquals(0, result.exit)
        assertEquals("", result.stderr)
        assertTrue(result.stdout.startsWith("harness upgraded srm=0.4.0 manager=0.1 (42)"))
        assertFalse(result.stdout.contains("old srmd stopped"))

        val prepare = gateway.scripts.first { it.startsWith("rm -rf '/data/local/tmp/srm.next'") }
        assertTrue(prepare.contains("rm -rf '/data/local/tmp/srm.next' && mkdir -p '/data/local/tmp/srm.next'"))

        val staged = gateway.scripts.filter { it.startsWith("base64 -d >") }
        assertEquals(files.size + 1, staged.size)
        val stagedNames = staged.map { Regex("""/srm\.next/([A-Za-z0-9._-]+)""").find(it)?.groupValues?.get(1) ?: "" }
        assertTrue(stagedNames.containsAll(files.keys + "manifest.txt"))
        val srmdIndex = stagedNames.indexOf("srmd")
        assertTrue(staged[srmdIndex].contains("chmod 755 '/data/local/tmp/srm.next/srmd'"))
        val libIndex = stagedNames.indexOf("libjailbreak.so")
        assertTrue(staged[libIndex].contains("chmod 644 '/data/local/tmp/srm.next/libjailbreak.so'"))
        val decodedSrmd = Base64.getDecoder().decode(gateway.stdinFor("srm.next/srmd"))
        assertEquals("#!/bin/elf srmd", String(decodedSrmd))
        val decodedLib = Base64.getDecoder().decode(gateway.stdinFor("srm.next/libjailbreak.so"))
        assertTrue(decodedLib.contentEquals(files.getValue("libjailbreak.so")))

        val swap = gateway.scripts.last()
        assertTrue(swap.contains("if [ -d \"\$install/db\" ]"))
        assertTrue(swap.contains("mv \"\$install/db\" \"\$stage/db\""))
        assertTrue(swap.contains("if [ -d \"\$install/pfd\" ]"))
        assertTrue(swap.contains("mv \"\$install/pfd\" \"\$stage/pfd\""))
        assertTrue("a failed swap restores the old pfd", swap.contains("mv \"\$stage/pfd\" \"\$install/pfd\""))
        assertTrue(swap.contains("mv \"\$install\" \"\$install.prev\""))
        assertTrue(swap.contains("mv \"\$stage\" \"\$install\""))
        assertTrue(swap.contains("echo harness upgraded"))
        assertTrue("a failed swap restores the old install and db", swap.contains("mv \"\$stage/db\" \"\$install/db\""))
        assertFalse(swap.contains("pkill -x srmd"))
    }

    @Test
    fun upgradeStopsTheRunningDaemonForRestart() = runBlocking {
        val gateway = FakeGateway().apply { running = true }
        val result = HarnessDeployer(source(harnessFiles())).ensureDeployed(gateway)

        assertEquals(0, result.exit)
        assertTrue(result.stdout.contains("old srmd stopped"))
        val swap = gateway.scripts.last()
        assertTrue(swap.contains("pkill -x srmd"))
        assertTrue(swap.contains("while pgrep -x srmd"))
    }

    @Test
    fun hashMismatchFailsBeforeAnyDeviceChange() = runBlocking {
        val files = harnessFiles()
        val manifestText = manifest(files)
        val tampered = files + ("srmd" to "#!/bin/elf evil".toByteArray())
        val gateway = FakeGateway()
        val result = HarnessDeployer(
            MemoryHarnessSource(tampered + ("manifest.txt" to manifestText.toByteArray())),
        ).ensureDeployed(gateway)

        assertEquals(65, result.exit)
        assertTrue(result.stderr.contains("hash check"))
        assertTrue(gateway.scripts.isEmpty())
    }

    @Test
    fun stagingFailureCleansUpAndLeavesInstalledHarness() = runBlocking {
        val gateway = FakeGateway().apply { failFile = "srmd" }
        val result = HarnessDeployer(source(harnessFiles())).ensureDeployed(gateway)

        assertTrue(result.exit != 0)
        assertTrue(result.stderr.contains("cannot stage harness file srmd"))
        assertTrue(gateway.scripts.any { it == "rm -rf '/data/local/tmp/srm.next' 2>/dev/null || true" })
        assertTrue(gateway.scripts.none { it.contains("harness upgraded") })
    }

    @Test
    fun incompletePackagedHarnessIsRefusedBeforeStaging() = runBlocking {
        val files = mapOf("srm" to "#!/bin/elf srm".toByteArray())
        val gateway = FakeGateway()
        val result = HarnessDeployer(source(files)).ensureDeployed(gateway)

        assertTrue(result.exit != 0)
        assertTrue(result.stderr.contains("incomplete"))
        assertTrue(result.stderr.contains("srmd"))
        assertTrue(gateway.scripts.isEmpty())
    }

    private class FakeGateway : SrmGateway {
        override val available = true
        var installedManifest: String? = null
        var installedReady = false
        var running = false
        var failFile: String? = null
        val scripts = mutableListOf<String>()
        val stdins = mutableListOf<String?>()

        fun stdinFor(marker: String): String {
            val index = scripts.indexOfFirst { it.startsWith("base64 -d >") && it.contains(marker) }
            check(index >= 0) { "no base64 script for $marker" }
            return checkNotNull(stdins[index]) { "no stdin for $marker" }
        }

        override suspend fun srm(session: Long?, vararg args: String): CommandResult = CommandResult(0, "", "")

        override suspend fun shell(script: String, stdin: String?): CommandResult {
            scripts.add(script)
            stdins.add(stdin)
            return when {
                script.startsWith("cat '") -> if (installedManifest != null) {
                    CommandResult(0, installedManifest!!, "")
                } else {
                    CommandResult(1, "", "")
                }
                script.contains("echo ok || echo no") && script.contains("/srm.next/srmd") ->
                    CommandResult(0, "ok\n", "")
                script.contains("echo ok || echo no") && script.contains("/srm/srmd") ->
                    CommandResult(0, if (installedReady) "ok\n" else "no\n", "")
                script.startsWith("pgrep -x srmd >/dev/null") ->
                    CommandResult(0, if (running) "yes\n" else "no\n", "")
                script.startsWith("base64 -d >") -> {
                    val path = Regex(""" > '([^']+)'""").find(script)?.groupValues?.get(1).orEmpty()
                    if (failFile != null && path.endsWith("/$failFile")) {
                        CommandResult(1, "", "disk full")
                    } else {
                        CommandResult(0, "", "")
                    }
                }
                script.contains("echo harness upgraded") -> CommandResult(0, "harness upgraded\n", "")
                else -> CommandResult(0, "", "")
            }
        }
    }
}
