package com.srm.manager.data

import java.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Reads state and performs actions by running the existing `srm` client.
 * Nothing here holds privileges: the shell that runs the client is the
 * GhostLock session (uid 0) or the plain shell (uid 2000), exactly as before.
 */
class ManagerRepository(
    private val gateway: SrmGateway,
    private val db: String = "/data/local/tmp/srm/db",
    private val gatewayScript: String = "/data/local/tmp/srm/gateway.sh",
) {

    suspend fun refresh(moduleSessionId: Long? = null, sessionPkg: String = "com.phantomsu.app"): ManagerSnapshot {
        if (!gateway.available) {
            return ManagerSnapshot(
                service = ServiceState.GATEWAY_UNAVAILABLE,
                serviceDetail = "PhantomSU direct root gateway is not installed",
                refreshedAt = System.currentTimeMillis().toString(),
            )
        }
        val kernel = KernelInventory.from(gateway.shell("uname -r"), gateway.shell("cat /proc/modules"))
        var ping = gateway.srm(null, "ping")
        var state = ServiceClassifier.classify(ping)
        var startNote: String? = null
        // A stopped daemon is the normal state after a reboot: nothing starts
        // srmd for the user, so the page showed "Root service not running" and
        // Retry only re-sent the ping. Start it here and re-read the state.
        if (state == ServiceState.DOWN) {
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
            return ManagerSnapshot(
                service = state,
                serviceDetail = listOfNotNull(
                    ping.stderr.ifBlank { ping.stdout },
                    startNote,
                ).joinToString(" · "),
                kernel = kernel,
                startNote = startNote,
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
        val audit = SrmFormat.parseAudit(
            gateway.shell("tail -n 200 $db/audit.log 2>/dev/null").stdout,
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
        val preliminaryZygisk = ZygiskState.from(modules, jailbreak, selinuxState)
        val zygisk = if (preliminaryZygisk.providerId.isNotEmpty() &&
            preliminaryZygisk.phase != ZygiskPhase.CONFLICT &&
            preliminaryZygisk.phase != ZygiskPhase.DISABLED
        ) {
            val probe = probeZygiskStatus(sessionPkg, preliminaryZygisk.providerId)
            val status = SrmFormat.parseZygiskStatus(probe.stdout) ?: ZygiskStatus()
            ZygiskState.from(modules, jailbreak, selinuxState, status)
        } else {
            preliminaryZygisk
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
            audit = audit,
            requests = requests,
            diag = diag,
            probe = probe,
            selinux = selinux,
            selinuxState = selinuxState,
            jailbreak = jailbreak,
            zygisk = zygisk,
            bpfDiag = bpfDiag,
            kernel = kernel,
            actorUid = if (clientUid >= 0) clientUid else (diag?.euid ?: -1),
            sessionLive = sessionProbe.live,
            sessionPid = sessionProbe.pid,
            startNote = startNote,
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
            append("'./srmd --root-exec /data/local/tmp/gl/a55_root_client")
            append(" --boot-hook /data/local/tmp/rm/boot_hook.sh --boot-pfd /data/local/tmp/rm/pfd'")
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

    /**
     * Builds the uid-0 provider probe command.
     *
     * `zygisk-ptrace64 status` only reports the live injection state as uid 0:
     * uid 2000 cannot read `/data/system_de/nyazygisk/module.prop`, so the
     * probe goes through `srm su -c` under the manager package grant. The
     * provider id is validated and shell-quoted before it reaches the command.
     */
    internal fun zygiskProbeCommand(providerId: String): String {
        if (!Regex("[A-Za-z0-9._-]+").matches(providerId)) return ""
        val dirs = listOf(
            "/data/adb/modules/$providerId",
            "/data/local/tmp/srm/db/modules/$providerId",
        ).joinToString(" ") { WebUiCommand.shellQuote(it) }
        return "for d in $dirs; do " +
            "p=\"\$d/bin/zygisk-ptrace64\"; " +
            "if [ -x \"\$p\" ]; then echo \"provider_bin=\$p\"; \"\$p\" status; break; fi; " +
            "done; " +
            "for f in /data/system_de/nyazygisk/module.prop /data/system_de/nyazygisk/config.prop; do " +
            "[ -r \"\$f\" ] && { echo \"--- \$f\"; cat \"\$f\"; }; done"
    }

    /** Reads real provider status through the delegated uid-0 `srm su` path. */
    internal suspend fun probeZygiskStatus(pkg: String, providerId: String): CommandResult {
        val command = zygiskProbeCommand(providerId)
        if (command.isEmpty()) return CommandResult(1, "", "invalid Zygisk provider id")
        return gateway.srmAs(pkg, null, "su", "-c", command)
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
     * Runs the KernelSU-Next late-load Zygisk injection path through srmd.
     *
     * The provider's own `late-load.sh` is what starts its daemon and injects
     * zygote; the manager only drives srmd's existing `jailbreak activate`
     * stage runner. That stage merges the provider's `sepolicy.rule`, loads
     * the effective-permissive 6-domain policy (zygote and system_server
     * included), mounts the module overlay and runs `late-load.sh`. Success is
     * reported only when `srm su` then reads `zygote_64_status=injected` from
     * the provider and SELinux effective permission is still permissive.
     */
    suspend fun startZygiskInjection(session: Long?, pkg: String = "com.phantomsu.app"): CommandResult {
        val modules = loadModules(session, pkg)
        val jailbreakReply = gateway.srm(null, "jailbreak", "status")
        val jailbreak = if (jailbreakReply.exit == 0) {
            SrmFormat.parseJailbreak(jailbreakReply.stdout) ?: JailbreakState()
        } else {
            JailbreakState()
        }
        val selinuxBefore = readSelinuxState()
        val before = ZygiskState.from(modules, jailbreak, selinuxBefore)
        when (before.phase) {
            ZygiskPhase.CONFLICT ->
                return CommandResult(1, "", "ERR Zygisk conflict: more than one late-load provider is enabled")
            ZygiskPhase.DISABLED ->
                return CommandResult(1, "", "ERR Zygisk late-load provider is disabled or pending removal")
            ZygiskPhase.LEGACY_ONLY ->
                return CommandResult(1, "", "ERR legacy Zygisk provider skipped: it has no late-load.sh")
            ZygiskPhase.UNSUPPORTED ->
                return CommandResult(1, "", "ERR no late-load Zygisk provider installed")
            else -> Unit
        }
        val providerId = before.providerId
        if (providerId.isEmpty() || !Regex("[A-Za-z0-9._-]+").matches(providerId)) {
            return CommandResult(1, "", "ERR Zygisk provider id is unavailable")
        }
        // Real injection path: srmd loads saved/module-merged policy (all 6
        // domains effective permissive), mounts the overlay, then runs the
        // provider's late-load.sh, which execs zygisk-ptrace64 stage late-load.
        val activate = gateway.srm(null, "jailbreak", "activate")
        if (activate.exit != 0 || activate.stdout.contains("=failed")) {
            val detail = activate.stderr.trim().ifBlank { activate.stdout.trim() }
                .ifBlank { "jailbreak activate failed with exit ${activate.exit}" }
            return CommandResult(1, "", "ERR Zygisk injection failed: $detail")
        }
        val selinuxAfter = readSelinuxState()
        if (!selinuxAfter.effectivePermissive) {
            return CommandResult(
                1, "",
                "ERR SELinux effective permission is ${selinuxAfter.display}; zygote domain injection is denied. " +
                    "Enable jailbreak effective-permissive policy first.",
            )
        }
        val probe = probeZygiskStatus(pkg, providerId)
        val status = SrmFormat.parseZygiskStatus(probe.stdout)
            ?: return CommandResult(
                1, "",
                "ERR Zygisk provider status is unavailable: " +
                    (probe.stderr.trim().ifBlank { probe.stdout.trim() }.ifBlank { "empty probe reply" }),
            )
        if (!status.injected) {
            return CommandResult(
                1, "",
                "ERR Zygisk provider did not report zygote_64_status=injected " +
                    "(zygote64=${status.zygote64Status.ifEmpty { "unknown" }}, " +
                    "daemon64=${status.daemon64Status.ifEmpty { "unknown" }}).",
            )
        }
        val activateFields = keyValueFields(activate.stdout)
        val summary = buildString {
            append("provider=").append(providerId)
            append(" injected=yes")
            append(" zygote64=").append(status.zygote64Status.ifEmpty { "-" })
            append(" monitor=").append(status.monitorStatus.ifEmpty { "-" })
            append(" daemon64=").append(status.daemon64Status.ifEmpty { "-" })
            append(" root=").append(status.rootImplementation.ifEmpty { "-" })
            append(" modules=").append(status.loadedModuleCount)
            if (status.moduleNames.isNotEmpty()) {
                append(" module_list=").append(status.moduleNames.joinToString(","))
            }
            append(" selinux=").append(selinuxAfter.display)
            activateFields["late_load"]?.takeIf { it != "-" }?.let { append(" late_load=").append(it) }
            activateFields["overlay"]?.takeIf { it != "-" }?.let { append(" overlay=").append(it) }
            activateFields["sepolicy"]?.takeIf { it != "-" }?.let { append(" sepolicy=").append(it) }
        }
        return CommandResult(0, summary, "")
    }

    private suspend fun loadModules(session: Long?, pkg: String): List<ModuleInfo> {
        var sid = session
        if (sid == null) {
            val sessionsReply = gateway.srm(null, "sessions")
            if (sessionsReply.exit == 0) {
                val pingUid = SrmFormat.pingUid(gateway.srm(null, "ping").stdout)
                sid = SrmFormat.parseSessions(sessionsReply.stdout)
                    .filter { it.pkg == pkg }
                    .firstOrNull { pingUid < 0 || it.uid == pingUid }?.id
            }
        }
        if (sid == null) return emptyList()
        val reply = gateway.srm(sid, "modules")
        return if (reply.exit == 0) SrmFormat.parseModules(reply.stdout) else emptyList()
    }

    private fun keyValueFields(text: String): Map<String, String> =
        Regex("""(?:^|\s)([A-Za-z0-9_]+)=(\S+)""").findAll(text)
            .associate { it.groupValues[1] to it.groupValues[2] }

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
    suspend fun installModuleZip(session: Long, bytes: ByteArray): CommandResult {
        val encoded = withContext(Dispatchers.Default) { Base64.getEncoder().encodeToString(bytes) }
        val script = buildString {
            append("work=/data/local/tmp/srm/import.\$\$ || exit 2; ")
            append("umask 022; rm -rf -- \"\$work\"; mkdir -m 755 \"\$work\" || exit 2; ")
            append("trap 'rm -rf -- \"\$work\"' EXIT; ")
            append("base64 -d > \"\$work/package.zip\" || exit 2; ")
            append("chmod 644 \"\$work/package.zip\" || exit 2; ")
            append("SRM_SESSION=").append(session).append(" sh ").append(gatewayScript)
            append(" install \"\$work/package.zip\"")
        }
        return gateway.shell(script, stdin = encoded)
    }
}
