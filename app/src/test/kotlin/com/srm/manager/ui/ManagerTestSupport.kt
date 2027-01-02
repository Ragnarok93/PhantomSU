package com.srm.manager.ui

import android.os.Looper
import com.srm.manager.ManagerController
import com.srm.manager.data.CommandResult
import com.srm.manager.data.DownloadResponse
import com.srm.manager.data.ManagerRepository
import com.srm.manager.data.ModuleInfo
import com.srm.manager.data.ModuleUpdateCheckResult
import com.srm.manager.data.ModuleUpdateClient
import com.srm.manager.data.ModuleUpdateInfo
import com.srm.manager.data.RepositoryDownloader
import com.srm.manager.data.SrmGateway
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.InetAddress
import java.net.URLEncoder
import java.util.Base64
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.robolectric.Shadows.shadowOf

internal fun testIdleMain() {
    shadowOf(Looper.getMainLooper()).idle()
}

internal class FakeManagerGateway : SrmGateway {
    override val available = true
    var modulePresent = true
    var moduleEnabled = true
    var moduleVersion = "1.0.3"
    var moduleVersionCode = 1
    var installResult = CommandResult(0, "installed fixture\n", "")
    var installCalls = 0
    var cleanupCalls = 0
    /** Inventory reported after one simulated install completes. */
    var afterInstallModule: ModuleInfo? = null
    private var installedOverride: ModuleInfo? = null
    private var nextSession = 1L

    /** Replaces the reported module inventory for a recovery/verification scenario. */
    fun reportInstalledModule(module: ModuleInfo) {
        installedOverride = module
        modulePresent = true
    }
    private val liveSessions = mutableListOf<Long>()
    private val uploads = mutableMapOf<String, ByteArrayOutputStream>()
    private val encoded = mutableMapOf<String, StringBuilder>()
    val srmCalls = mutableListOf<String>()

    private val denied = CommandResult(
        1,
        "",
        "srm: ERR module actions need an authorized session (SRM_SESSION)\n",
    )

    private fun live(session: Long?): Boolean = session != null && session in liveSessions

    override suspend fun srm(session: Long?, vararg args: String): CommandResult {
        srmCalls += args.joinToString(" ")
        return when (args.firstOrNull()) {
            "ping" -> CommandResult(0, "pong uid=2000 sessions=${liveSessions.size}", "")
            "sessions" -> CommandResult(
                0,
                "count=${liveSessions.size} " +
                    liveSessions.joinToString(" ") { "$it:2000:com.phantomsu.app" }.trim(),
                "",
            )
            "open" -> {
                val id = nextSession++
                liveSessions += id
                CommandResult(0, "OK session=$id uid=2000 pkg=com.phantomsu.app", "")
            }
            "modules" -> {
                if (!live(session)) denied
                else {
                    val override = installedOverride
                    if (override != null) {
                        CommandResult(0, "count=1 ${override.id}:enabled:${override.version}", "")
                    } else if (!modulePresent) {
                        CommandResult(0, "count=0", "")
                    } else {
                        CommandResult(
                            0,
                            "count=1 probe:${if (moduleEnabled) "enabled" else "disabled"}:" +
                                "$moduleVersion:webroot",
                            "",
                        )
                    }
                }
            }
            "moduleinfo" -> {
                if (!live(session)) denied
                else CommandResult(
                    0,
                    "OK id=probe state=${if (moduleEnabled) "enabled" else "disabled"} " +
                        "version=${encode(moduleVersion)} versionCode=$moduleVersionCode " +
                        "name=Probe%20Module author=Tester description=fixture " +
                        "dir=%2Fdata%2Flocal%2Ftmp%2Fsrm%2Fdb%2Fmodules%2Fprobe " +
                        "metamodule=0 action=0 web=1 " +
                        "updateJson=${encode("https://example.org/update.json")}",
                    "",
                )
            }
            "enable", "disable", "grant", "deny", "revoke", "approve", "reject" ->
                CommandResult(0, "OK", "")
            "pending" -> CommandResult(0, "count=0", "")
            "probe" -> CommandResult(0, "mounted=0 skipped=0 ok=1 why=ok", "")
            "diag" -> CommandResult(
                0,
                "db=/data/local/tmp/srm/db euid=2000 sessions=${liveSessions.size} ttl=300 token=present",
                "",
            )
            "selinux" -> CommandResult(0, "OK mode=Enforcing value=1 effective=enforcing", "")
            else -> CommandResult(0, "", "")
        }
    }

    private fun encode(value: String): String = URLEncoder.encode(value, "UTF-8")

    override suspend fun srmAs(pkg: String, session: Long?, vararg args: String): CommandResult =
        if (liveSessions.isEmpty()) denied else CommandResult(0, "ok", "")

    override suspend fun shell(script: String, stdin: String?): CommandResult {
        if (script == "uname -r") return CommandResult(0, "4.19.113-test", "")
        if (script.startsWith("sh /data/local/tmp/srm/gateway.sh session")) {
            return CommandResult(
                0,
                "live=1 pid=123 client_uid=0 srm_uid=2000 reason=defex",
                "",
            )
        }
        if (script.contains("policy.conf")) {
            return CommandResult(0, "uid 2000 pkg com.phantomsu.app allow\n", "")
        }
        if (script.startsWith("umask 022; rm -rf -- ")) {
            val work = Regex("""mkdir -m 755 '([^']+)'""").find(script)?.groupValues?.get(1)
                ?: return CommandResult(2, "", "bad init")
            uploads[work] = ByteArrayOutputStream()
            encoded[work] = StringBuilder()
            return CommandResult(0, "", "")
        }
        if (script.startsWith("base64 -d ")) {
            val work = Regex("""'(/data/local/tmp/srm/import\.[a-f0-9]+)'/package\.zip""")
                .find(script)?.groupValues?.get(1) ?: return CommandResult(2, "", "bad upload")
            encoded.getValue(work).append(stdin.orEmpty())
            return CommandResult(0, "", "")
        }
        if (script.contains(" install ") && script.startsWith("chmod 644 ")) {
            val work = Regex("""'(/data/local/tmp/srm/import\.[a-f0-9]+)'/package\.zip""")
                .find(script)?.groupValues?.get(1) ?: return CommandResult(2, "", "bad install")
            uploads[work]?.write(Base64.getDecoder().decode(encoded.getValue(work).toString()))
            installCalls++
            if (installResult.exit == 0 && afterInstallModule != null) {
                installedOverride = afterInstallModule
                modulePresent = true
            }
            return installResult
        }
        if (script.startsWith("rm -rf -- '")) {
            cleanupCalls++
            return CommandResult(0, "", "")
        }
        return CommandResult(0, "", "")
    }
}

internal fun refreshedController(gateway: SrmGateway): ManagerController {
    val controller = ManagerController(ManagerRepository(gateway))
    controller.refresh()
    testIdleMain()
    return controller
}

internal fun moduleZip(
    id: String = "probe",
    version: String = "2.0.0",
    versionCode: String? = "2",
): ByteArray {
    val prop = buildString {
        append("id=$id\n")
        append("name=Probe Module\n")
        append("version=$version\n")
        if (versionCode != null) append("versionCode=$versionCode\n")
    }
    return ByteArrayOutputStream().also { bytes ->
        ZipOutputStream(bytes).use { zip ->
            zip.putNextEntry(ZipEntry("module.prop"))
            zip.write(prop.toByteArray())
            zip.closeEntry()
            zip.putNextEntry(ZipEntry("readme.txt"))
            zip.write("fixture".toByteArray())
            zip.closeEntry()
        }
    }.toByteArray()
}

internal fun fakeDownloader(openBody: () -> InputStream): RepositoryDownloader = RepositoryDownloader(
    resolveHost = { listOf(InetAddress.getByName("93.184.216.34")) },
    openResponse = { _, _ ->
        DownloadResponse(
            status = 200,
            location = null,
            contentLength = -1,
            body = openBody(),
        )
    },
)

internal class FakeUpdateClient(
    downloader: RepositoryDownloader,
    private val outcomes: ArrayDeque<ModuleUpdateCheckResult>,
    private val fallback: ModuleUpdateCheckResult = defaultUpdate(),
) : ModuleUpdateClient(downloader) {
    var checkCalls = 0
    val requestedUrls = mutableListOf<String>()

    override suspend fun checkResult(updateJsonUrl: String, currentVersionCode: Int?): ModuleUpdateCheckResult {
        if (updateJsonUrl.isBlank() || currentVersionCode == null || currentVersionCode <= 0) {
            return ModuleUpdateCheckResult.MetadataUnavailable
        }
        checkCalls++
        requestedUrls += updateJsonUrl
        return outcomes.removeFirstOrNull() ?: fallback
    }

    companion object {
        fun defaultUpdate(): ModuleUpdateCheckResult = ModuleUpdateCheckResult.Available(
            ModuleUpdateInfo(
                version = "2.0.0",
                versionCode = 2,
                zipUrl = "https://cdn.example.org/probe.zip",
                changelog = "Fake update notes",
            ),
        )
    }
}

internal class GatedInputStream(private val bytes: ByteArray) : InputStream() {
    @Volatile
    var release = false
    private var index = 0

    override fun read(): Int {
        while (!release) {
            try {
                Thread.sleep(5)
            } catch (_: InterruptedException) {
                // keep waiting until the test releases the fake transport
            }
        }
        if (index >= bytes.size) return -1
        return bytes[index++].toInt() and 0xff
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        val value = read()
        if (value < 0) return -1
        b[off] = value.toByte()
        return 1
    }
}
