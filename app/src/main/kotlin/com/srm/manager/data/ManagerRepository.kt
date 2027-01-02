package com.srm.manager.data

import java.io.InputStream
import java.util.Base64
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** Matches the reviewed native check in srm/src/srmd.c and srm/src/ksud.c. */
internal const val MAX_MODULE_ZIP_BYTES = 128L * 1024 * 1024
/** Multiple of 3 so each intermediate base64 chunk has no padding. */
internal const val ZIP_UPLOAD_CHUNK_BYTES = 384 * 1024

/**
 * Reads state and performs actions by running the existing `srm` client.
 * Nothing here holds privileges: the shell that runs the client is the
 * GhostLock session (uid 0) or the plain shell (uid 2000), exactly as before.
 */
class ManagerRepository(
    private val gateway: SrmGateway,
    private val db: String = "/data/local/tmp/srm/db",
    private val gatewayScript: String = "/data/local/tmp/srm/gateway.sh",
    private val harness: HarnessInstaller? = null,
) {

    suspend fun refresh(
        moduleSessionId: Long? = null,
        sessionPkg: String = "com.phantomsu.app",
        startService: Boolean = false,
    ): ManagerSnapshot {
        val gatewayStatus = gateway.status
        if (gatewayStatus != GatewayStatus.READY) {
            val (service, detail) = when (gatewayStatus) {
                GatewayStatus.SHIZUKU_UNAVAILABLE ->
                    ServiceState.SHIZUKU_UNAVAILABLE to "Shizuku is not running or not installed"
                GatewayStatus.PERMISSION_REQUIRED ->
                    ServiceState.PERMISSION_REQUIRED to "Shizuku permission is required"
                GatewayStatus.GATEWAY_UNAVAILABLE, GatewayStatus.READY ->
                    ServiceState.GATEWAY_UNAVAILABLE to "PhantomSU direct root gateway is not installed"
            }
            return ManagerSnapshot(
                service = service,
                serviceDetail = ServiceText.detail(service, detail),
                refreshedAt = System.currentTimeMillis().toString(),
            )
        }
        val kernel = KernelInventory.from(gateway.shell("uname -r"), gateway.shell("cat /proc/modules"))
        var harnessNote: String? = null
        if (harness != null) {
            val deploy = harness.ensureDeployed(gateway)
            if (deploy.exit != 0) {
                val detail = deploy.stderr.trim().ifBlank { deploy.stdout.trim() }
                    .ifBlank { "Harness deployment failed with exit ${deploy.exit}." }
                val service = if (deploy.exit == 65) ServiceState.VERIFICATION_FAILED else ServiceState.GATEWAY_UNAVAILABLE
                return ManagerSnapshot(
                    service = service,
                    serviceDetail = if (service == ServiceState.VERIFICATION_FAILED) ServiceText.detail(service, detail) else detail,
                    kernel = kernel,
                    refreshedAt = System.currentTimeMillis().toString(),
                )
            }
            deploy.stdout.trim().takeIf { it.startsWith("harness upgraded") }?.let { harnessNote = it }
        }
        var ping = gateway.srm(null, "ping")
        var state = ServiceClassifier.classify(ping)
        var startNote: String? = null
        // A stopped daemon is the normal state after a reboot. Start it only
        // when the caller opts in (after an explicit "Start root session" run),
        // then re-read the state.
        if (state == ServiceState.DOWN && startService) {
            val start = startService()
            startNote = start.stdout.trim().lineSequence().firstOrNull { it.isNotBlank() }
                ?: start.stderr.trim().lineSequence().firstOrNull { it.isNotBlank() }
            if (start.exit != 0 && startNote != null) startNote = "Start failed: $startNote"
            ping = gateway.srm(null, "ping")
            state = ServiceClassifier.classify(ping)
        }
        // `srm ping` answers with the *client's* uid (the peer srmd sees); that is
        // the identity the policy rule and the grant form must follow.
        val clientUid = SrmFormat.pingUid(ping.stdout)
        if (state != ServiceState.READY) {
            val notes = listOfNotNull(startNote, harnessNote).joinToString(" · ").takeIf { it.isNotEmpty() }
            return ManagerSnapshot(
                service = state,
                serviceDetail = listOfNotNull(
                    ping.stderr.ifBlank { ping.stdout },
                    startNote,
                    harnessNote,
                ).joinToString(" · "),
                kernel = kernel,
                startNote = notes,
                refreshedAt = System.currentTimeMillis().toString(),
            )
        }

        val sessionProbe = SrmFormat.parseSessionProbe(gateway.shell("sh $gatewayScript session").stdout)
        val sessionsReply = gateway.srm(null, "sessions")
        val sessions = if (sessionsReply.exit == 0) SrmFormat.parseSessions(sessionsReply.stdout) else emptyList()
        val ownSessions = sessions.filter { it.uid == clientUid && it.pkg == sessionPkg }
        val activeSession = ownSessions.firstOrNull { it.id == moduleSessionId } ?: ownSessions.firstOrNull()
        val modulesReply = activeSession?.let { gateway.srm(it.id, "modules") }
        val modules = modulesReply?.takeIf { it.exit == 0 }
            ?.let { SrmFormat.parseModules(it.stdout) }.orEmpty()
        val policy = SrmFormat.parsePolicy(
            gateway.shell("cat $db/policy.conf 2>/dev/null").stdout,
        )
        val profileReply = gateway.srm(null, "profile", "list")
        val profiles = if (profileReply.exit == 0) {
            SrmFormat.parseProfiles(profileReply.stdout)
        } else {
            emptyList()
        }
        val audit = SrmFormat.parseAudit(
            gateway.shell("tail -n $AUDIT_TAIL_LIMIT $db/audit.log 2>/dev/null").stdout,
        )
        // `srm pending` is the request table itself: a client is waiting now.
        val pendingReply = gateway.srm(null, "pending")
        val requests = if (pendingReply.exit == 0) {
            SrmFormat.parsePending(pendingReply.stdout)
        } else {
            emptyList()
        }
        val diag = SrmFormat.parseDiag(gateway.srm(null, "diag").stdout)
        val probe = SrmFormat.parseProbe(gateway.srm(null, "probe").stdout)
        val jailbreakReply = gateway.srm(null, "jailbreak", "status")
        val jailbreak = if (jailbreakReply.exit == 0) {
            SrmFormat.parseJailbreak(jailbreakReply.stdout) ?: JailbreakState()
        } else {
            JailbreakState()
        }
        val bpfDiagReply = gateway.srm(null, "bpf-diag", "status")
        val bpfDiag = if (bpfDiagReply.exit == 0) {
            SrmFormat.parseBpfDiag(bpfDiagReply.stdout) ?: BpfDiagState()
        } else {
            BpfDiagState()
        }
        val selinuxState = readSelinuxState()
        val selinux = selinuxState.display
        val softRestartReply = gateway.srm(null, "soft-reboot", "status")
        val softRestart = if (softRestartReply.exit == 0) {
            SrmFormat.parseSoftRestartStatus(softRestartReply.stdout) ?: SoftRestartStatus()
        } else {
            SoftRestartStatus()
        }
        val zygiskReply = gateway.srm(null, "zygisk", "status")
        val zygisk = if (zygiskReply.exit == 0) {
            SrmFormat.parseZygiskState(zygiskReply.stdout)
                ?: ZygiskState(detail = "Zygisk status reply could not be parsed.")
        } else {
            ZygiskState(
                detail = zygiskReply.stderr.trim().ifBlank { zygiskReply.stdout.trim() }
                    .ifBlank { "Zygisk status failed with exit ${zygiskReply.exit}." },
            )
        }
        val moduleError = when {
            sessionsReply.exit != 0 -> "Could not verify the manager session."
            modulesReply != null && modulesReply.exit != 0 ->
                modulesReply.stderr.trim().ifBlank { modulesReply.stdout.trim() }
                    .ifBlank { "Could not read the session package registry." }
            else -> null
        }
        return ManagerSnapshot(
            service = ServiceState.READY,
            sessions = sessions,
            moduleSessionId = activeSession?.id,
            modules = modules,
            moduleError = moduleError,
            policy = policy,
            profiles = profiles,
            audit = audit,
            requests = requests,
            diag = diag,
            probe = probe,
            selinux = selinux,
            selinuxState = selinuxState,
            jailbreak = jailbreak,
            zygisk = zygisk,
            softRestart = softRestart,
            bpfDiag = bpfDiag,
            kernel = kernel,
            actorUid = if (clientUid >= 0) clientUid else (diag?.euid ?: -1),
            sessionLive = sessionProbe.live,
            sessionPid = sessionProbe.pid,
            startNote = listOfNotNull(startNote, harnessNote).joinToString(" · ").takeIf { it.isNotEmpty() },
            refreshedAt = System.currentTimeMillis().toString(),
        )
    }

    /**
     * Starts the root service when it is not running, and answers the same way
     * a shell would.
     *
     * Nothing else in the app started srmd: after the chain was armed on a new
     * boot, `srm ping` answered `cannot connect to srmd: Connection refused`,
     * and Retry re-sent that ping, so the page stayed on "Root service not
     * running" and the button looked dead. srmd runs as the shell uid, so the
     * Shizuku shell the app already uses can start it; no extra privilege is
     * involved and the daemon still enforces its own policy.
     *
     * The command is the cold-start line proven on this device: `env -i`,
     * `setsid`, the pinned uid-0 client, the boot hook and its page-fault trace.
     * The wait loop stops as soon as `srm ping` answers.
     */
    suspend fun startService(): CommandResult {
        val script = buildString {
            append("log=").append(db).append("/srmd.out; ")
            append("if pgrep -x srmd >/dev/null 2>&1; then ");
            append("echo \"already running pid=\$(pgrep -x srmd)\"; exit 0; fi; ")
            append("cd /data/local/tmp/srm || { echo 'missing /data/local/tmp/srm' >&2; exit 2; }; ")
            append("[ -x ./srmd ] || { echo 'srmd binary is missing' >&2; exit 2; }; ")
            append("setsid /system/bin/env -i /system/bin/sh -c ")
            append("'./srmd --root-exec /data/local/tmp/gl/a55_root_client --tcp 0")
            append(" --boot-hook /data/local/tmp/srm/boot_hook.sh --boot-pfd /data/local/tmp/srm/pfd'")
            append(" >> \"\$log\" 2>&1 & ")
            append("i=0; while [ \$i -lt 20 ]; do ./srm ping >/dev/null 2>&1 && break; ")
            append("i=\$((i+1)); sleep 0.5; done; ")
            append("pid=\$(pgrep -x srmd | tr '\\n' ' '); ")
            append("if [ -n \"\$pid\" ]; then echo \"started pid=\$pid\"; ")
            // At boot the daemon exits on purpose when the uid-0 client cannot
            // prove root yet: name that reason instead of "did not start".
            append("else echo \"srmd did not start: \$(grep -a 'srmd:' \"\$log\" | tail -n 1)\" >&2; exit 3; fi")
        }
        return gateway.shell(script)
    }

    /** True when the daemon process exists; used before a restart request. */
    suspend fun isServiceRunning(): Boolean =
        gateway.shell("pgrep -x srmd >/dev/null 2>&1 && echo yes || echo no").stdout.trim() == "yes"

    /**
     * srmd only lets uid 0 authorize *another* uid; a shell-uid client may only
     * change its own rule ("grant <pkg>"). Use the caller form for ourselves so
     * the manager works without a root session, and the explicit form otherwise.
     */
    suspend fun grant(uid: Int, pkg: String, actorUid: Int = -1): CommandResult =
        if (uid == actorUid) {
            gateway.srm(null, "grant", pkg)
        } else {
            gateway.srm(null, "grant", uid.toString(), pkg)
        }

    suspend fun deny(uid: Int, pkg: String, actorUid: Int = -1): CommandResult =
        if (uid == actorUid) {
            gateway.srm(null, "deny", pkg)
        } else {
            gateway.srm(null, "deny", uid.toString(), pkg)
        }

    /**
     * Answers a waiting request. [spec] is the duration srmd expects: "once" for one
     * use, a number of seconds for a timed grant, or "" for a permanent one.
     */
    suspend fun approve(id: Int, spec: String): CommandResult =
        if (spec.isEmpty()) {
            gateway.srm(null, "approve", id.toString())
        } else {
            gateway.srm(null, "approve", id.toString(), spec)
        }

    suspend fun reject(id: Int): CommandResult = gateway.srm(null, "reject", id.toString())

    /** Removes the deny veto on one package of the caller's uid. */
    suspend fun undeny(pkg: String): CommandResult = gateway.srm(null, "undeny", pkg)

    suspend fun revoke(uid: Int, actorUid: Int = -1): CommandResult =
        if (uid == actorUid) {
            gateway.srm(null, "revoke", "-")
        } else {
            gateway.srm(null, "revoke", uid.toString())
        }

    /** Writes a default or per-package root profile enforced by the userspace su helper. */
    suspend fun setProfile(key: String, profile: RootProfile): CommandResult =
        gateway.srm(null, "profile", "set", key, profile.toSpec())

    /** Removes a custom profile so the key falls back to the built-in default. */
    suspend fun resetProfile(key: String): CommandResult =
        gateway.srm(null, "profile", "reset", key)

    suspend fun openSession(pkg: String): Pair<Long?, CommandResult> {
        val result = gateway.srm(null, "open", pkg)
        val id = Regex("""session=(\d+)""").find(result.stdout)?.groupValues?.get(1)?.toLongOrNull()
        return id.takeIf { result.exit == 0 } to result
    }

    suspend fun closeSession(id: Long): CommandResult = gateway.srm(null, "close", id.toString())

    /**
     * Reads or changes the device SELinux mode through srmd.
     *
     * The daemon performs the write in the uid-0 child, the same delegated
     * capability module install and removal already use; the app never holds
     * privilege itself. [mode] is "get" (answer what the kernel reports),
     * "permissive" or "enforcing". The reply names the mode the device is in
     * after the attempt, so a refused write is reported, not assumed.
     */
    suspend fun selinux(session: Long?, mode: String): CommandResult =
        gateway.srm(session, "selinux", mode)

    /** Starts, stops or reads the read-only BPF trace diagnostic. */
    suspend fun bpfDiag(action: String): CommandResult =
        gateway.srm(null, "bpf-diag", action)

    /** Runs `srm jailbreak <action> [option]`; actions include `activate`, `save`, `overlay` and `adb-root`. */
    suspend fun jailbreak(action: String, option: String? = null): CommandResult =
        if (option == null) {
            gateway.srm(null, "jailbreak", action)
        } else {
            gateway.srm(null, "jailbreak", action, option)
        }

    /** Reads structured `srm selinux get`, falling back to the kernel enforce word. */
    private suspend fun readSelinuxState(): SelinuxState {
        val reply = gateway.srm(null, "selinux", "get")
        if (reply.exit == 0) {
            SrmFormat.parseSelinux(reply.stdout)?.let { return it }
        }
        val fallback = SrmFormat.selinuxMode(
            gateway.shell("getenforce 2>/dev/null || cat /sys/fs/selinux/enforce 2>/dev/null").stdout,
        )
        return SelinuxState(
            available = fallback != "unavailable",
            mode = when {
                fallback.startsWith("Permissive") -> "Permissive"
                fallback == "Enforcing" -> "Enforcing"
                fallback == "unavailable" -> ""
                else -> fallback
            },
            value = when {
                fallback.startsWith("Permissive") -> "0"
                fallback == "Enforcing" -> "1"
                else -> ""
            },
            effective = when {
                fallback.startsWith("Permissive") -> "permissive"
                fallback == "Enforcing" -> "enforcing"
                else -> ""
            },
        )
    }

    /**
     * Runs `srm zygisk start`: srmd validates firmware, root session, provider
     * adapter, SELinux policy, overlay, provider start and status confirmation,
     * and rolls back on failure. The manager only sends the transaction request.
     */
    suspend fun startZygiskInjection(session: Long? = null, pkg: String = "com.phantomsu.app"): CommandResult =
        gateway.srm(null, "zygisk", "start")

    /** Runs `srm zygisk stop`: srmd stops the provider and tears down the overlay. */
    suspend fun stopZygiskInjection(): CommandResult =
        gateway.srm(null, "zygisk", "stop")

    /**
     * Starts `srm soft-reboot` and polls its status briefly so the Manager shows
     * the settled job instead of only the accepted request. Dry-run and status
     * stay direct calls for read-only use.
     */
    suspend fun softRestart(action: String = "start"): CommandResult {
        if (action != "start") return gateway.srm(null, "soft-reboot", action)
        val started = gateway.srm(null, "soft-reboot", "start")
        if (started.exit != 0) return started
        var latest: CommandResult? = null
        repeat(25) {
            val reply = gateway.srm(null, "soft-reboot", "status")
            if (reply.exit != 0) {
                return softRestartUnconfirmed(reply, "status command failed (exit ${reply.exit})")
            }
            latest = reply
            val status = SrmFormat.parseSoftRestartStatus(reply.stdout)
                ?: return softRestartUnconfirmed(reply, "status reply was unreadable")
            if (status.running) {
                delay(200)
            } else if (status.complete && status.ok) {
                return reply
            } else if (status.failed || status.complete) {
                val reason = status.error.trim().ifBlank { status.step.trim() }.ifBlank { "job failed" }
                return softRestartUnconfirmed(reply, "reload failed: $reason")
            } else {
                return softRestartUnconfirmed(reply, "no active or completed job was reported")
            }
        }
        return softRestartUnconfirmed(latest, "job was still running when status polling ended")
    }

    /** An accepted request or unreadable status is never reported as a successful reload. */
    private fun softRestartUnconfirmed(reply: CommandResult?, reason: String): CommandResult =
        CommandResult(
            exit = 1,
            stdout = "Module service reload could not be confirmed: $reason",
            stderr = reply?.stdout.orEmpty(),
        )

    /** Sets the per-app `Umount modules` policy consumed by the provider shim. */
    suspend fun setZygiskUmount(pkg: String, enabled: Boolean): CommandResult =
        gateway.srm(null, "zygisk", "umount", pkg, if (enabled) "on" else "off")

    suspend fun setModuleEnabled(session: Long, id: String, enable: Boolean): CommandResult =
        gateway.srm(session, if (enable) "enable" else "disable", id)

    suspend fun removeModule(session: Long, id: String, immediate: Boolean): CommandResult =
        if (immediate) {
            gateway.srm(session, "remove", id, "now")
        } else {
            gateway.srm(session, "remove", id)
        }

    /** Undoes a deferred removal marker (KernelSU-Next `module restore`). */
    suspend fun restoreModule(session: Long, id: String): CommandResult =
        gateway.srm(session, "restore", id)

    /**
     * Reads the installed risk-scanner switch through the existing compiled
     * `ksud module risk status` command. This reports protection status only and
     * never marks a package as scanned or safe.
     */
    suspend fun riskProtectionStatus(): CommandResult =
        gateway.shell("SRM_DB=" + quoteShell(db) + " /data/local/tmp/srm/ksud module risk status 2>/dev/null")

    /** Runs the module's action.sh on demand as uid 0; the reply includes its log path. */
    suspend fun runModuleAction(session: Long, id: String): CommandResult =
        gateway.srm(session, "action", id)

    /** Reads the action log written by srmd for the full-screen action output. */
    suspend fun readActionLog(path: String): CommandResult =
        gateway.shell("cat " + WebUiCommand.shellQuote(path))

    /** Reads one module's metadata (name, author, description, path, flags). */
    suspend fun moduleInfo(session: Long, id: String): CommandResult =
        gateway.srm(session, "moduleinfo", id)

    /**
     * Reads a module icon that srmd already resolved inside the module directory.
     * The shell is the ordinary Shizuku uid 2000 process; module directories are
     * group-readable (0770 root:2000) after install or boot migration. Returns
     * null for absolute/traversal-looking paths, non-zero exits, or oversized data.
     */
    suspend fun readModuleIconBase64(path: String): String? {
        if (!path.startsWith("/") || path.length > 511) return null
        if (path.any { it.code < 0x20 || it.code == 0x7f }) return null
        val result = gateway.shell("base64 " + quoteShell(path))
        if (result.exit != 0) return null
        val encoded = result.stdout.filterNot { it.isWhitespace() }
        if (encoded.isEmpty() || encoded.length > 700_000) return null
        return encoded
    }

    /**
     * Runs one command for a module WebUI through `srm su` under the manager's
     * package grant. `srm su` opens and closes its own session and applies the
     * `cwd`/`env` options from the KernelSU WebUI API first.
     */
    suspend fun moduleWebUiExec(pkg: String, command: String, options: String? = null): CommandResult {
        val finalCommand = WebUiCommand.build(command, options)
        return gateway.srmAs(pkg, null, "su", "-c", finalCommand)
    }

    /**
     * Fetches a file from a module's webroot on demand (default index.html).
     * `srm webroot --base64` stages the file through srmd's traversal-checked
     * openat path and prints base64 so text and binary assets cross the shell
     * transport intact; this decodes the exact bytes.
     */
    suspend fun moduleWebrootBytes(session: Long, id: String, path: String = "index.html"): WebrootAsset {
        val result = gateway.srm(session, "webroot", "--base64", id, path)
        if (result.exit != 0) {
            val detail = result.stderr.trim().lineSequence().firstOrNull()?.trim().orEmpty()
                .ifBlank { result.stdout.trim().lineSequence().firstOrNull()?.trim().orEmpty() }
                .ifBlank { "Exit code ${result.exit}" }
            return WebrootAsset.failure(detail)
        }
        val encoded = result.stdout.filterNot { it.isWhitespace() }
        if (encoded.isEmpty()) return WebrootAsset(bytes = ByteArray(0))
        return try {
            WebrootAsset(bytes = Base64.getDecoder().decode(encoded))
        } catch (failure: IllegalArgumentException) {
            WebrootAsset.failure("webroot decode failed: ${failure.message ?: "bad base64"}")
        }
    }

    /** UTF-8 view of [moduleWebrootBytes]; used by the initial index.html probe. */
    suspend fun moduleWebroot(session: Long, id: String, path: String = "index.html"): CommandResult {
        val asset = moduleWebrootBytes(session, id, path)
        if (!asset.ok) return CommandResult(1, "", asset.error ?: "webroot failed")
        return CommandResult(0, String(asset.bytes ?: ByteArray(0), Charsets.UTF_8), "")
    }

    /**
     * Copies a picked module zip to the device and installs it through srmd.
     *
     * The original zip is kept: srmd runs the KernelSU-compatible installer
     * (customize.sh, SKIPUNZIP=1, TMPDIR, MODPATH and the standard installer
     * functions) in its privileged uid-0 child and installs directly into the
     * module registry. The staging directory is created with mode 0755 so the
     * root child can read it, and is removed when the gateway call returns.
     */
    suspend fun installModuleZip(session: Long, bytes: ByteArray): CommandResult =
        bytes.inputStream().use { installModuleZip(session, it) }

    /**
     * Uploads through the existing shell transport in bounded chunks, then hands
     * the completed zip to the existing `srm install` command. No whole-package
     * byte array or base64 string is held in memory; the default limit matches
     * the native 128 MiB check, while the native side remains the final guard.
     */
    suspend fun installModuleZip(
        session: Long,
        input: InputStream,
        maxBytes: Long = MAX_MODULE_ZIP_BYTES,
        chunkBytes: Int = ZIP_UPLOAD_CHUNK_BYTES,
    ): CommandResult {
        require(chunkBytes > 0 && chunkBytes % 3 == 0) { "chunkBytes must be a positive multiple of 3" }
        val work = "/data/local/tmp/srm/import." + UUID.randomUUID().toString().replace("-", "")
        val qWork = quoteShell(work)
        val qGateway = quoteShell(gatewayScript)
        val init = gateway.shell("umask 022; rm -rf -- $qWork; mkdir -m 755 $qWork || exit 2")
        if (init.exit != 0) {
            return CommandResult(init.exit, "", init.stderr.ifBlank { "Could not create package staging directory." })
        }
        try {
            val buffer = ByteArray(chunkBytes)
            var total = 0L
            var first = true
            while (true) {
                currentCoroutineContext().ensureActive()
                var filled = 0
                var eof = false
                while (filled < buffer.size) {
                    val count = input.read(buffer, filled, buffer.size - filled)
                    if (count == -1) {
                        eof = true
                        break
                    }
                    if (count == 0) continue
                    filled += count
                }
                if (filled == 0) break
                if (total + filled > maxBytes) {
                    val label = if (maxBytes >= 1024 * 1024) "${maxBytes / (1024 * 1024)} MiB" else "$maxBytes bytes"
                    return CommandResult(1, "", "Package exceeds the $label limit.")
                }
                val data = if (filled == buffer.size) buffer else buffer.copyOf(filled)
                val encoded = Base64.getEncoder().encodeToString(data)
                val redirect = if (first) ">" else ">>"
                val put = gateway.shell("base64 -d $redirect ${qWork}/package.zip || exit 2", stdin = encoded)
                if (put.exit != 0) {
                    return CommandResult(put.exit, "", put.stderr.ifBlank { "Could not upload package." })
                }
                total += filled
                first = false
                if (eof) break
            }
            if (total == 0L) return CommandResult(1, "", "Package is empty.")
            val script = buildString {
                append("chmod 644 ${qWork}/package.zip || exit 2; ")
                append("SRM_SESSION=").append(session).append(" sh ").append(qGateway)
                append(" install ${qWork}/package.zip")
            }
            return gateway.shell(script)
        } finally {
            withContext(NonCancellable) {
                runCatching { gateway.shell("rm -rf -- $qWork") }
            }
        }
    }

    private fun quoteShell(value: String): String = "'" + value.replace("'", "'\\''") + "'"
}
