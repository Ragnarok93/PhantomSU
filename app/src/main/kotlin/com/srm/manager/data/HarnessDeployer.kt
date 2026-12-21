package com.srm.manager.data

import android.content.res.AssetManager
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.security.MessageDigest
import java.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Source of the SRM harness files packaged in the manager APK. */
interface HarnessAssetSource {
    fun list(): List<String>
    fun open(name: String): InputStream?
}

/** Reads files under `assets/srm/` from the installed APK. */
class AndroidHarnessSource(private val assets: AssetManager) : HarnessAssetSource {
    override fun list(): List<String> =
        runCatching { assets.list(ASSET_DIR)?.filterNotNull()?.filter { it.isNotBlank() }.orEmpty() }
            .getOrDefault(emptyList())

    override fun open(name: String): InputStream? =
        runCatching { assets.open("$ASSET_DIR/$name") }.getOrNull()

    private companion object {
        const val ASSET_DIR = "srm"
    }
}

/** In-memory source used by JVM tests. */
class MemoryHarnessSource(files: Map<String, ByteArray>) : HarnessAssetSource {
    private val files = files.toMap()
    override fun list(): List<String> = files.keys.sorted()
    override fun open(name: String): InputStream? = files[name]?.let(::ByteArrayInputStream)
}

/** Parsed `manifest.txt` shipped next to the harness files. */
data class HarnessManifest(
    val srmVersion: String,
    val managerVersion: String,
    val versionCode: Int,
    val files: List<String>,
    val hashes: Map<String, String>,
) {
    companion object {
        fun parse(text: String): HarnessManifest? {
            val values = LinkedHashMap<String, String>()
            for (raw in text.lineSequence()) {
                val line = raw.trim()
                if (line.isEmpty() || line.startsWith("#")) continue
                val split = line.indexOf('=')
                if (split <= 0) continue
                values[line.substring(0, split).trim()] = line.substring(split + 1).trim()
            }
            if (values["format"] != "1") return null
            val files = values["files"].orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() }
            if (files.isEmpty()) return null
            val hashes = files.mapNotNull { name -> values[name]?.takeIf { it.isNotEmpty() }?.let { name to it } }.toMap()
            if (hashes.size != files.size) return null
            return HarnessManifest(
                srmVersion = values["srm_version"].orEmpty(),
                managerVersion = values["manager_version"].orEmpty(),
                versionCode = values["manager_version_code"]?.toIntOrNull() ?: 0,
                files = files,
                hashes = hashes,
            )
        }
    }
}

/** Deploys the packaged harness before the manager talks to its gateway. */
interface HarnessInstaller {
    suspend fun ensureDeployed(gateway: SrmGateway): CommandResult
}

/**
 * Stages the packaged `assets/srm/` files under `/data/local/tmp/srm.next`, verifies the pinned
 * manifest hashes, swaps the directory into `/data/local/tmp/srm` while keeping
 * `db/` data and `pfd/`, and stops the old srmd so the next start runs the new
 * binary. A failed stage or swap leaves the previous harness in place.
 */
class HarnessDeployer(
    private val source: HarnessAssetSource,
    private val installDir: String = "/data/local/tmp/srm",
) : HarnessInstaller {
    private val mutex = Mutex()

    override suspend fun ensureDeployed(gateway: SrmGateway): CommandResult = withContext(Dispatchers.IO) {
        // Rotation, refreshes and retry taps can overlap. Serialize them so only
        // one staging/swap transaction runs at a time.
        mutex.withLock { deployLocked(gateway) }
    }

    private suspend fun deployLocked(gateway: SrmGateway): CommandResult {
        if (gateway.status != GatewayStatus.READY) {
            val message = when (gateway.status) {
                GatewayStatus.SHIZUKU_UNAVAILABLE -> "Shizuku is not running or not installed"
                GatewayStatus.PERMISSION_REQUIRED -> "Shizuku permission is required"
                else -> "PhantomSU direct root gateway is not installed"
            }
            return CommandResult(69, "", message)
        }
        val manifestText = source.open(MANIFEST_NAME)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
            ?: return failure("packaged harness manifest is missing", VERIFICATION_EXIT)
        val manifest = HarnessManifest.parse(manifestText)
            ?: return failure("packaged harness manifest is invalid", VERIFICATION_EXIT)
        val payloads = LinkedHashMap<String, ByteArray>()
        for (name in manifest.files) {
            val bytes = source.open(name)?.use { it.readBytes() }
                ?: return failure("packaged harness file is missing: $name", VERIFICATION_EXIT)
            val actual = sha256(bytes)
            if (!actual.equals(manifest.hashes[name], ignoreCase = true)) {
                return failure("packaged harness file $name failed its manifest hash check", VERIFICATION_EXIT)
            }
            payloads[name] = bytes
        }
        val missing = REQUIRED_FILES.filterNot { it in payloads }
        if (missing.isNotEmpty()) {
            return failure("packaged harness is incomplete: missing ${missing.joinToString(", ")}", VERIFICATION_EXIT)
        }

        val installed = gateway.shell("cat ${quote("$installDir/$MANIFEST_NAME")} 2>/dev/null")
        val installedReady = gateway.shell(
            "test -x ${quote("$installDir/srmd")} && test -x ${quote("$installDir/srm")} && " +
                "test -x ${quote("$installDir/ksud")} && test -f ${quote("$installDir/gateway.sh")} && " +
                "test -f ${quote("$installDir/boot_hook.sh")} && echo ok || echo no",
        ).stdout.trim() == "ok"
        if (installed.exit == 0 && installed.stdout == manifestText && installedReady) {
            return CommandResult(0, "harness up to date srm=${manifest.srmVersion}\n", "")
        }

        val running = gateway.shell("pgrep -x srmd >/dev/null 2>&1 && echo yes || echo no").stdout.trim() == "yes"
        val stage = "$installDir.next"
        val prepare = gateway.shell("rm -rf ${quote(stage)} && mkdir -p ${quote(stage)} && chmod 755 ${quote(stage)}")
        if (prepare.exit != 0) return failure("cannot create staging directory $stage: ${detail(prepare)}")

        val entries = LinkedHashMap(payloads)
        entries[MANIFEST_NAME] = manifestText.toByteArray(Charsets.UTF_8)
        for ((name, bytes) in entries) {
            val mode = if (isExecutable(name)) "755" else "644"
            val encoded = withContext(Dispatchers.Default) { Base64.getEncoder().encodeToString(bytes) }
            val put = gateway.shell(
                "base64 -d > ${quote("$stage/$name")} && chmod $mode ${quote("$stage/$name")}",
                stdin = encoded,
            )
            if (put.exit != 0) {
                gateway.shell("rm -rf ${quote(stage)} 2>/dev/null || true")
                return failure("cannot stage harness file $name: ${detail(put)}")
            }
        }
        val stagedReady = gateway.shell(
            "test -x ${quote("$stage/srmd")} && test -x ${quote("$stage/srm")} && " +
                "test -x ${quote("$stage/ksud")} && test -f ${quote("$stage/gateway.sh")} && " +
                "test -f ${quote("$stage/boot_hook.sh")} && test -f ${quote("$stage/$MANIFEST_NAME")} && " +
                "echo ok || echo no",
        ).stdout.trim() == "ok"
        if (!stagedReady) {
            gateway.shell("rm -rf ${quote(stage)} 2>/dev/null || true")
            return failure("staged harness is incomplete", VERIFICATION_EXIT)
        }

        val swap = gateway.shell(swapScript(stage, running))
        if (swap.exit != 0 || !swap.stdout.contains("harness upgraded")) {
            return failure("cannot swap harness into $installDir: ${detail(swap)}")
        }
        val note = buildString {
            append("harness upgraded srm=").append(manifest.srmVersion)
            append(" manager=").append(manifest.managerVersion)
            append(" (").append(manifest.versionCode).append(')')
            if (running) append(" · old srmd stopped")
        }
        return CommandResult(0, "$note\n", "")
    }

    private fun swapScript(stage: String, stopDaemon: Boolean): String = buildString {
        val qStage = quote(stage)
        val qInstall = quote(installDir)
        append("stage=").append(qStage).append("; install=").append(qInstall).append("; ")
        // Keep runtime data and the page-fault dir outside the replaced files.
        for (dataDir in listOf("db", "pfd")) {
            append("if [ -d \"\$install/$dataDir\" ]; then rm -rf \"\$stage/$dataDir\"; ")
            append("mv \"\$install/$dataDir\" \"\$stage/$dataDir\" || exit 11; fi; ")
        }
        append("mkdir -p \"\$stage/db\" \"\$stage/pfd\" && chmod 755 \"\$stage/db\" \"\$stage/pfd\" || exit 12; ")
        append("rm -rf \"\$install.prev\" 2>/dev/null; ")
        append("if [ -e \"\$install\" ]; then mv \"\$install\" \"\$install.prev\" || exit 13; fi; ")
        append("if ! mv \"\$stage\" \"\$install\"; then ")
        append("if [ -e \"\$install.prev\" ]; then mv \"\$install.prev\" \"\$install\" 2>/dev/null; fi; ")
        for (dataDir in listOf("db", "pfd")) {
            append("if [ -d \"\$stage/$dataDir\" ] && [ ! -d \"\$install/$dataDir\" ]; then ")
            append("mv \"\$stage/$dataDir\" \"\$install/$dataDir\" 2>/dev/null || true; fi; ")
        }
        append("exit 14; fi; ")
        append("rm -rf \"\$install.prev\" 2>/dev/null || true; ")
        if (stopDaemon) {
            append("pkill -x srmd 2>/dev/null || true; ")
            append("i=0; while pgrep -x srmd >/dev/null 2>&1 && [ \"\$i\" -lt 30 ]; do ")
            append("sleep 0.1; i=\$((i+1)); done; ")
        }
        append("echo harness upgraded")
    }

    private fun isExecutable(name: String): Boolean =
        name in EXECUTABLE_FILES || name.endsWith(".sh")

    private fun failure(message: String, exitCode: Int = 1): CommandResult =
        CommandResult(exitCode, "", "harness deploy failed: $message")

    private fun detail(result: CommandResult): String =
        result.stderr.trim().ifBlank { result.stdout.trim() }.ifBlank { "exit ${result.exit}" }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it.toInt() and 0xff) }

    private fun quote(value: String): String = "'" + value.replace("'", "'\\''") + "'"

    private companion object {
        const val VERIFICATION_EXIT = 65
        const val MANIFEST_NAME = "manifest.txt"
        val REQUIRED_FILES = listOf("srmd", "srm", "ksud", "busybox", "gateway.sh", "boot_hook.sh")
        val EXECUTABLE_FILES = setOf("srmd", "srm", "ksud", "su", "bpf_diag", "busybox")
    }
}
