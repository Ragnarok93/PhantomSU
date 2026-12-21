package com.srm.manager.data

import android.content.pm.PackageManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import rikka.shizuku.Shizuku
import java.io.ByteArrayOutputStream
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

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
        runInterruptible(Dispatchers.IO) { executeBlocking(script, stdin) }

    private fun executeBlocking(script: String, stdin: String?): CommandResult {
        if (!runCatching { Shizuku.pingBinder() }.getOrDefault(false)) {
            return CommandResult(127, "", "Shizuku not running")
        }
        return try {
            val process = newProcess(arrayOf("sh", "-c", script))
            runProcess(process, stdin, SRM_PROCESS_TIMEOUT_MS)
        } catch (t: Throwable) {
            CommandResult(127, "", "Shizuku: ${t.message ?: t::class.java.simpleName}")
        }
    }

    private companion object {
        const val SRM_PROCESS_TIMEOUT_MS = 180_000L
    }
}

/**
 * Drains stdout and stderr concurrently while waiting for a bounded time. Reading
 * one pipe before the other can deadlock when a child fills the other pipe, and
 * an unbounded wait leaves the Manager busy forever. On timeout or coroutine
 * interruption the process is destroyed and exit 124 is returned.
 */
internal fun runProcess(process: Process, stdin: String?, timeoutMs: Long): CommandResult {
    val out = ByteArrayOutputStream()
    val err = ByteArrayOutputStream()
    val outReader = thread(isDaemon = true, name = "srm-stdout") {
        runCatching { process.inputStream.use { it.copyTo(out) } }
    }
    val errReader = thread(isDaemon = true, name = "srm-stderr") {
        runCatching { process.errorStream.use { it.copyTo(err) } }
    }
    runCatching {
        if (stdin != null) process.outputStream.use { it.write(stdin.toByteArray(Charsets.UTF_8)) }
        else process.outputStream.close()
    }
    // ShizukuRemoteProcess does not override Process.waitFor(timeout, unit). The
    // JDK default calls exitValue() and only catches IllegalThreadStateException,
    // but Shizuku throws IllegalArgumentException while the command is running.
    // Wait with blocking waitFor() on a helper thread and bound it with join().
    val exitCode = AtomicInteger(-1)
    val exited = AtomicBoolean(false)
    val waiter = thread(isDaemon = true, name = "srm-wait") {
        runCatching { process.waitFor() }
            .onSuccess { exitCode.set(it) }
            .onFailure { exitCode.set(-1) }
        exited.set(true)
    }
    var interrupted = false
    try {
        waiter.join(timeoutMs)
    } catch (_: InterruptedException) {
        interrupted = true
        Thread.currentThread().interrupt()
    }
    val finished = exited.get() && !waiter.isAlive
    if (!finished) {
        runCatching { process.destroyForcibly() }
        runCatching { process.waitFor(2, TimeUnit.SECONDS) }
        runCatching { waiter.join(2_000) }
    }
    outReader.join(2_000)
    errReader.join(2_000)
    val stdout = out.toString("UTF-8")
    val stderr = err.toString("UTF-8")
    if (!finished) {
        val timeout = if (interrupted) "Command interrupted." else "Command timed out after ${timeoutMs / 1000}s."
        return CommandResult(124, stdout, listOf(timeout, stderr.trim()).filter { it.isNotEmpty() }.joinToString(" "))
    }
    return CommandResult(exitCode.get(), stdout, stderr)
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
