package com.srm.manager.data

import android.content.pm.PackageManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import rikka.shizuku.Shizuku
import java.io.ByteArrayOutputStream

/** Transport boundary for PhantomSU's policy and package manager. */
interface SrmGateway {
    val available: Boolean
    /** More precise than [available], when the transport can tell why it is unavailable. */
    val status: GatewayStatus
        get() = if (available) GatewayStatus.READY else GatewayStatus.GATEWAY_UNAVAILABLE
    suspend fun srm(session: Long? = null, vararg args: String): CommandResult
    suspend fun shell(script: String, stdin: String? = null): CommandResult

    /** Same call with `SRM_PKG` set, used by `srm su` for module WebUI commands. */
    suspend fun srmAs(pkg: String, session: Long? = null, vararg args: String): CommandResult =
        srm(session, *args)
}

/**
 * Runs the same `srm` client a shell user would, through the Shizuku shell the
 * app already needs for the payload. No new privilege path is added here: the
 * gateway script decides whether the shell is the GhostLock uid-0 session or
 * plain uid 2000, and srmd keeps enforcing its own policy either way.
 */
class ShizukuGateway(
    private val gatewayScript: String = "/data/local/tmp/srm/gateway.sh",
) : SrmGateway {

    override val status: GatewayStatus
        get() {
            val binder = runCatching { Shizuku.pingBinder() }.getOrDefault(false)
            if (!binder) return GatewayStatus.SHIZUKU_UNAVAILABLE
            val granted = runCatching {
                Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
            }.getOrDefault(false)
            return if (granted) GatewayStatus.READY else GatewayStatus.PERMISSION_REQUIRED
        }

    override val available: Boolean
        get() = status == GatewayStatus.READY

    override suspend fun srm(session: Long?, vararg args: String): CommandResult {
        val command = buildString {
            if (session != null) append("SRM_SESSION=").append(session).append(' ')
            append("sh ").append(quote(gatewayScript))
            for (arg in args) append(' ').append(quote(arg))
        }
        return execute(command)
    }

    override suspend fun srmAs(pkg: String, session: Long?, vararg args: String): CommandResult {
        val command = buildString {
            append("SRM_PKG=").append(quote(pkg)).append(' ')
            if (session != null) append("SRM_SESSION=").append(session).append(' ')
            append("sh ").append(quote(gatewayScript))
            for (arg in args) append(' ').append(quote(arg))
        }
        return execute(command)
    }

    override suspend fun shell(script: String, stdin: String?): CommandResult =
        execute(script, stdin)

    private fun quote(value: String): String = "'" + value.replace("'", "'\\''") + "'"

    /**
     * Shizuku 13.1.5 keeps `newProcess` private; it is the only entry point that
     * spawns a process through the Shizuku server. The same reflection is used by
     * GhostlockViewModel's runner against the pinned API version.
     */
    @Suppress("PrivateApi")
    private fun newProcess(command: Array<String>): Process {
        val method = Shizuku::class.java.getDeclaredMethod(
            "newProcess",
            Array<String>::class.java,
            Array<String>::class.java,
            String::class.java,
        )
        method.isAccessible = true
        return method.invoke(null, command, null, null) as Process
    }

    /**
     * Spawns the shell and drains both pipes. This blocks until the child exits,
     * so it runs on [Dispatchers.IO]: the controller calls it from
     * `Dispatchers.Main.immediate`, and after a reboot the first spawn is slow
     * enough that the main thread hit the 5 s input timeout and Android showed
     * "PhantomSU isn't responding".
     */
    private suspend fun execute(script: String, stdin: String? = null): CommandResult =
        withContext(Dispatchers.IO) { executeBlocking(script, stdin) }

    private fun executeBlocking(script: String, stdin: String?): CommandResult {
        if (!runCatching { Shizuku.pingBinder() }.getOrDefault(false)) {
            return CommandResult(127, "", "Shizuku not running")
        }
        return try {
            val process = newProcess(arrayOf("sh", "-c", script))
            if (stdin != null) {
                process.outputStream.use { it.write(stdin.toByteArray()) }
            } else {
                process.outputStream.close()
            }
            val out = process.inputStream.use { readAll(it) }
            val err = process.errorStream.use { readAll(it) }
            val exit = process.waitFor()
            CommandResult(exit, out, err)
        } catch (t: Throwable) {
            CommandResult(127, "", "Shizuku: ${t.message ?: t::class.java.simpleName}")
        }
    }

    private fun readAll(stream: java.io.InputStream): String {
        val buffer = ByteArrayOutputStream()
        val chunk = ByteArray(4096)
        while (true) {
            val read = stream.read(chunk)
            if (read <= 0) break
            buffer.write(chunk, 0, read)
        }
        return buffer.toString("UTF-8")
    }
}

/**
 * Fail-closed stand-in kept for builds without Shizuku (unit tests, previews).
 * Every call reports the gateway is missing instead of silently selecting a
 * different privilege provider.
 */
class PendingGhostlockGateway : SrmGateway {
    override val available: Boolean = false
    override val status: GatewayStatus = GatewayStatus.GATEWAY_UNAVAILABLE

    override suspend fun srm(session: Long?, vararg args: String): CommandResult = unavailable()

    override suspend fun shell(script: String, stdin: String?): CommandResult = unavailable()

    private fun unavailable(): CommandResult = CommandResult(
        exit = 69,
        stdout = "",
        stderr = "PhantomSU direct root gateway is not installed",
    )
}
