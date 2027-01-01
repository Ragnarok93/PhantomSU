package com.srm.manager.data

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class ManagerRepositoryTest {
    @Test
    fun inventoryIsAvailableEvenWhenSrmIsDown() = runBlocking {
        val gateway = FakeGateway().apply {
            ping = CommandResult(1, "", "cannot connect")
            inventory = CommandResult(0, "zeta 512 0 - Live 0x0\nalpha 512 0 - Live 0x0\n", "")
        }

        val snapshot = ManagerRepository(gateway).refresh()

        assertEquals(ServiceState.DOWN, snapshot.service)
        assertEquals("4.19.113-test", snapshot.kernel.release)
        assertEquals(listOf("alpha", "zeta"), snapshot.kernel.modules)
    }

    @Test
    fun emptyInventoryAndUnreadableInventoryAreDistinct() = runBlocking {
        val gateway = FakeGateway()
        val repository = ManagerRepository(gateway)
        assertEquals(emptyList<String>(), repository.refresh().kernel.modules)

        gateway.inventory = CommandResult(1, "", "Permission denied")
        assertNull(repository.refresh().kernel.modules)
    }

    @Test
    fun expiredSessionCannotReadRegistryAndAnOwnedSessionCanBeAdopted() = runBlocking {
        val gateway = FakeGateway()
        val repository = ManagerRepository(gateway)
        gateway.sessions = CommandResult(0, "count=2 4:10001:com.phantomsu.app 5:2000:com.example.other", "")
        assertNull(repository.refresh(moduleSessionId = 3).moduleSessionId)
        assertEquals(emptyList<Long>(), gateway.moduleReads)

        gateway.sessions = CommandResult(0, "count=3 4:10001:com.phantomsu.app 5:2000:com.example.other 6:2000:com.phantomsu.app", "")
        assertEquals(6L, repository.refresh(moduleSessionId = 3).moduleSessionId)
        assertEquals(listOf(6L), gateway.moduleReads)
    }

    @Test
    fun unreadableRegistryKeepsItsError() = runBlocking {
        val gateway = FakeGateway().apply {
            sessions = CommandResult(0, "count=1 6:2000:com.phantomsu.app", "")
            modules = CommandResult(1, "", "ERR session expired")
        }

        val snapshot = ManagerRepository(gateway).refresh()

        assertEquals("ERR session expired", snapshot.moduleError)
        assertEquals(emptyList<ModuleInfo>(), snapshot.modules)
    }

    @Test
    fun jailbreakStatusAndActionReachGateway() = runBlocking {
        val gateway = FakeGateway().apply {
            jailbreakStatus = CommandResult(
                0,
                "zygote_pid=926 zygote_ctx=u:r:zygote:s0 zygote_pids=926,927 zygote_maps=ok " +
                    "zygote_ns=ok overlay=on overlay_modules=1 adb_root=on adbd_pid=14764 " +
                    "adbd_uid=0 adbd_ctx=u:r:su:s0 ro_debuggable=1 ro_adb_secure=0 " +
                    "service_adb_root=1 data_adb=ok jailbreak=active policy=modified " +
                    "policy_saved=yes firmware_match=yes build_hash=da1456c9c414 " +
                    "policy_sha=18cfb3773efbc saved_sha=18cfb3773efbc",
                "",
            )
        }
        val repository = ManagerRepository(gateway)
        val snapshot = repository.refresh()

        val jb = snapshot.jailbreak
        assertTrue(jb.available)
        assertTrue(jb.zygoteAccessible)
        assertEquals("926", jb.zygotePid)
        assertTrue(jb.overlay)
        assertTrue(jb.adbRoot)
        assertEquals("0", jb.adbdUid)
        assertTrue(jb.dataAdb)
        assertTrue(jb.active)
        assertTrue(jb.policySaved)
        assertTrue(jb.firmwareMatches)

        val result = repository.jailbreak("adb-root", "off")
        assertEquals(0, result.exit)
        assertEquals(0, repository.jailbreak("activate").exit)
        assertEquals(0, repository.jailbreak("save").exit)
        assertEquals(listOf("status", "adb-root off", "activate", "save"), gateway.jailbreakCalls)
    }

    @Test
    fun moduleWebrootBytesFetchesIndexAndRelativeAssetsThroughTheSafeCall() = runBlocking {
        val gateway = FakeGateway().apply {
            webrootAssets["index.html"] = "<h1>WEBPROBE_INDEX_OK</h1>".toByteArray()
            webrootAssets["assets/app.js"] = "console.log('WEBPROBE_ASSET_OK')".toByteArray()
            webrootAssets["data/info.json"] = "{\"ok\":true}".toByteArray()
            webrootAssets["assets/logo.png"] = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
        }
        val repository = ManagerRepository(gateway)

        val index = repository.moduleWebrootBytes(7, "webprobe", "index.html")
        assertTrue(index.ok)
        assertEquals("<h1>WEBPROBE_INDEX_OK</h1>", String(index.bytes!!))
        val asset = repository.moduleWebrootBytes(7, "webprobe", "assets/app.js")
        assertTrue(asset.ok)
        assertEquals("console.log('WEBPROBE_ASSET_OK')", String(asset.bytes!!))
        val info = repository.moduleWebrootBytes(7, "webprobe", "data/info.json")
        assertTrue(info.ok)
        assertEquals("{\"ok\":true}", String(info.bytes!!))
        val png = repository.moduleWebrootBytes(7, "webprobe", "assets/logo.png")
        assertTrue(png.ok)
        assertTrue(png.bytes!!.contentEquals(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)))
        assertEquals(
            listOf(
                "webroot --base64 webprobe index.html",
                "webroot --base64 webprobe assets/app.js",
                "webroot --base64 webprobe data/info.json",
                "webroot --base64 webprobe assets/logo.png",
            ),
            gateway.webrootCalls,
        )
        assertTrue(gateway.webrootSessions.all { it == 7L })

        val invalid = repository.moduleWebrootBytes(7, "webprobe", "../module.prop")
        assertFalse(invalid.ok)
        assertTrue(invalid.error!!.contains("invalid webroot path"))
        val missing = repository.moduleWebrootBytes(7, "webprobe", "assets/missing.js")
        assertFalse(missing.ok)
        assertTrue(missing.error!!.contains("webroot file not found"))
    }

    @Test
    fun moduleInfoAndWebUiExecReachGateway() = runBlocking {
        val gateway = FakeGateway().apply {
            moduleInfoReply = CommandResult(
                0,
                "OK id=webprobe state=enabled version=1.0 versionCode=1 name=Web%20Probe " +
                    "author=tester description=probe%20ui dir=%2Fdata%2Flocal%2Ftmp%2Fsrm%2Fdb%2Fmodules%2Fwebprobe " +
                    "metamodule=0 action=1 web=1",
                "",
            )
            execResult = CommandResult(7, "OUT_MULTI\n", "ERR_LINE\n")
        }
        val repository = ManagerRepository(gateway)

        val info = repository.moduleInfo(7, "webprobe")
        assertEquals(0, info.exit)
        val detail = SrmFormat.parseModuleInfo(info.stdout)!!
        assertEquals("Web Probe", detail.name)
        assertTrue(detail.hasWebroot)

        val exec = repository.moduleWebUiExec(
            "com.phantomsu.app",
            "echo ONE\necho TWO",
            """{"cwd":"/tmp","env":{"A":"b"}}""",
        )
        assertEquals(7, exec.exit)
        assertEquals("OUT_MULTI\n", exec.stdout)
        assertEquals("ERR_LINE\n", exec.stderr)
        assertEquals(listOf("7|webprobe"), gateway.moduleInfoCalls)
        assertEquals(
            listOf("com.phantomsu.app|su -c cd '/tmp'; export A='b'; echo ONE\necho TWO"),
            gateway.srmAsCalls,
        )
    }

    @Test
    fun bpfDiagStatusAndActionsReachGateway() = runBlocking {
        val gateway = FakeGateway().apply {
            bpfDiagStatus = CommandResult(
                0,
                "state=running pid=4242 samples=12 matches=12 last_syscall=174 " +
                    "last_pid=4242 last_tid=4242 last_comm=bpf_diag error=- helper=present",
                "",
            )
        }
        val repository = ManagerRepository(gateway)
        val snapshot = repository.refresh()

        assertTrue(snapshot.bpfDiag.available)
        assertTrue(snapshot.bpfDiag.running)
        assertEquals(4242, snapshot.bpfDiag.pid)
        assertEquals(12L, snapshot.bpfDiag.matches)
        assertEquals("bpf_diag", snapshot.bpfDiag.lastComm)
        assertTrue(snapshot.bpfDiag.helperPresent)

        assertEquals(0, repository.bpfDiag("start").exit)
        assertEquals(0, repository.bpfDiag("stop").exit)
        assertEquals(listOf("status", "start", "stop"), gateway.bpfDiagCalls)
    }

    @Test
    fun moduleIconReadUsesShellAndRejectsUnsafePaths() = runBlocking {
        val gateway = FakeGateway().apply {
            iconShellResult = CommandResult(0, "aGVsbG8=\n", "")
        }
        val repository = ManagerRepository(gateway)
        assertEquals("aGVsbG8=", repository.readModuleIconBase64("/data/adb/modules/demo/icon.png"))
        assertNull(repository.readModuleIconBase64("relative/icon.png"))
        assertNull(repository.readModuleIconBase64("/data/adb/modules/demo/icon\n.png"))
        assertNull(repository.readModuleIconBase64("/" + "a".repeat(600)))
        gateway.iconShellResult = CommandResult(1, "", "denied")
        assertNull(repository.readModuleIconBase64("/data/adb/modules/demo/icon.png"))
        gateway.iconShellResult = CommandResult(0, "a".repeat(700_001), "")
        assertNull(repository.readModuleIconBase64("/data/adb/modules/demo/icon.png"))
    }

    @Test
    fun softRestartStatusAndStartReachGateway() = runBlocking {
        val gateway = FakeGateway().apply {
            softRestartStatus = CommandResult(
                0,
                "job=7 state=complete step=done ok=1 error=none scope=phantom " +
                    "android_userspace=untouched root_session=preserved detail=cleanup term=2",
                "",
            )
        }
        val repository = ManagerRepository(gateway)
        val snapshot = repository.refresh()
        assertTrue(snapshot.softRestart.available)
        assertTrue(snapshot.softRestart.complete)
        assertTrue(snapshot.softRestart.ok)

        val started = repository.softRestart()
        assertEquals(0, started.exit)
        assertEquals(listOf("status", "start", "status"), gateway.softRestartCalls)
    }

    @Test
    fun softRestartFailureUnreadableAndUnconfirmedStatusCannotReportSuccess() = runBlocking {
        val gateway = FakeGateway()
        val repository = ManagerRepository(gateway)

        gateway.softRestartStatus = CommandResult(
            0,
            "job=7 state=failed step=cleanup ok=0 error=verify-protected scope=phantom",
            "",
        )
        val failed = repository.softRestart()
        assertEquals(1, failed.exit)
        assertTrue(failed.stdout.contains("reload failed: verify-protected"))

        gateway.softRestartStatus = CommandResult(0, "", "")
        val unreadable = repository.softRestart()
        assertEquals(1, unreadable.exit)
        assertTrue(unreadable.stdout.contains("status reply was unreadable"))

        gateway.softRestartStatus = CommandResult(1, "", "status denied")
        val statusError = repository.softRestart()
        assertEquals(1, statusError.exit)
        assertTrue(statusError.stdout.contains("status command failed (exit 1)"))

        gateway.softRestartStatus = CommandResult(
            0,
            "job=7 state=complete step=done ok=0 error=verify-protected scope=phantom",
            "",
        )
        val completeWithoutOk = repository.softRestart()
        assertEquals(1, completeWithoutOk.exit)
        assertTrue(completeWithoutOk.stdout.contains("reload failed: verify-protected"))

        gateway.softRestartStatus = CommandResult(0, "job=7 state=idle", "")
        val idleAfterStart = repository.softRestart()
        assertEquals(1, idleAfterStart.exit)
        assertTrue(idleAfterStart.stdout.contains("no active or completed job"))
    }

    @Test
    fun profilesRefreshAndMutationsReachGateway() = runBlocking {
        val gateway = FakeGateway().apply {
            profileReply = CommandResult(
                0,
                "count=2 truncated=0 default custom=0 uid=0 gid=0 groups=0 " +
                    "caps=3fffffffff ctx=u:r:su:s0 ns=inherit flags=0|" +
                    "com.example.app custom=1 uid=2000 gid=2000 groups=2000,3003 " +
                    "caps=ff ctx=u:r:su:s0 ns=global flags=1",
                "",
            )
        }
        val repository = ManagerRepository(gateway)
        val snapshot = repository.refresh()
        assertEquals(2, snapshot.profiles.size)
        assertEquals(2000, snapshot.profileFor("com.example.app").uid)
        assertTrue(snapshot.profileFor("com.example.app").noNewPrivs)

        val updated = snapshot.profileFor("com.example.app").copy(uid = 0, noNewPrivs = true)
        assertEquals(0, repository.setProfile("com.example.app", updated).exit)
        assertEquals(0, repository.resetProfile("com.example.app").exit)
        assertEquals(
            listOf(
                "profile list",
                "profile set com.example.app uid=0;gid=2000;groups=2000,3003;caps=ff;ctx=u:r:su:s0;ns=global;flags=1",
                "profile reset com.example.app",
            ),
            gateway.profileCalls,
        )
    }

    private class FakeGateway : SrmGateway {
        override val available = true
        var iconShellResult: CommandResult? = null
        var profileReply = CommandResult(0, "", "")
        val profileCalls = mutableListOf<String>()
        var ping = CommandResult(0, "pong uid=2000", "")
        var sessions = CommandResult(0, "count=0", "")
        var inventory = CommandResult(0, "", "")
        var modules = CommandResult(0, "count=0", "")
        var jailbreakStatus = CommandResult(0, "", "")
        var bpfDiagStatus = CommandResult(0, "", "")
        var softRestartStatus = CommandResult(0, "", "")
        var moduleInfoReply = CommandResult(0, "", "")
        var execResult = CommandResult(0, "", "")
        val moduleReads = mutableListOf<Long>()
        val jailbreakCalls = mutableListOf<String>()
        val bpfDiagCalls = mutableListOf<String>()
        val softRestartCalls = mutableListOf<String>()
        val webrootCalls = mutableListOf<String>()
        val webrootSessions = mutableListOf<Long?>()
        val moduleInfoCalls = mutableListOf<String>()
        val srmAsCalls = mutableListOf<String>()
        val webrootAssets = mutableMapOf<String, ByteArray>()

        override suspend fun srmAs(pkg: String, session: Long?, vararg args: String): CommandResult {
            srmAsCalls.add("$pkg|${args.joinToString(" ")}")
            return execResult
        }

        override suspend fun srm(session: Long?, vararg args: String): CommandResult = when (args.first()) {
            "ping" -> ping
            "sessions" -> sessions
            "modules" -> {
                moduleReads.add(checkNotNull(session))
                modules
            }
            "moduleinfo" -> {
                moduleInfoCalls.add("${session ?: "-"}|${args.drop(1).joinToString(" ")}")
                moduleInfoReply
            }
            "jailbreak" -> {
                val call = args.drop(1).joinToString(" ")
                jailbreakCalls.add(call)
                if (args.getOrNull(1) == "status") jailbreakStatus else CommandResult(0, "OK", "")
            }
            "bpf-diag" -> {
                val action = args.getOrNull(1) ?: "status"
                bpfDiagCalls.add(action)
                if (action == "status") bpfDiagStatus else CommandResult(0, "OK", "")
            }
            "soft-reboot" -> {
                val action = args.getOrNull(1) ?: "start"
                softRestartCalls.add(action)
                if (action == "status") softRestartStatus else CommandResult(0, "job=7 state=running", "")
            }
            "profile" -> {
                profileCalls.add(args.joinToString(" "))
                if (args.getOrNull(1) == "list") profileReply else CommandResult(0, "OK", "")
            }
            "webroot" -> {
                webrootSessions.add(session)
                webrootCalls.add(args.joinToString(" "))
                val path = args.last()
                when {
                    path == "../module.prop" -> CommandResult(1, "", "srm: ERR invalid webroot path\n")
                    path == "assets/missing.js" -> CommandResult(1, "", "srm: ERR webroot file not found\n")
                    else -> {
                        val bytes = webrootAssets[path] ?: ByteArray(0)
                        val encoded = Base64.getEncoder().encodeToString(bytes)
                        CommandResult(0, encoded + "\n", "")
                    }
                }
            }
            else -> CommandResult(0, "", "")
        }

        override suspend fun shell(script: String, stdin: String?): CommandResult = when (script) {
            "uname -r" -> CommandResult(0, "4.19.113-test\n", "")
            "cat /proc/modules" -> inventory
            else -> iconShellResult ?: CommandResult(0, "", "")
        }
    }
}
