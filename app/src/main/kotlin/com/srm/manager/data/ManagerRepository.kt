package com.srm.manager.data

import android.util.Base64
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
        val ping = gateway.srm(null, "ping")
        // `srm ping` answers with the *client's* uid (the peer srmd sees); that is
        // the identity the policy rule and the grant form must follow.
        val clientUid = SrmFormat.pingUid(ping.stdout)
        val state = ServiceClassifier.classify(ping)
        if (state != ServiceState.READY) {
            return ManagerSnapshot(
                service = state,
                serviceDetail = ping.stderr.ifBlank { ping.stdout },
                kernel = kernel,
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
        val selinux = SrmFormat.selinuxMode(
            gateway.shell("getenforce 2>/dev/null || cat /sys/fs/selinux/enforce 2>/dev/null").stdout,
        )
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
            kernel = kernel,
            actorUid = if (clientUid >= 0) clientUid else (diag?.euid ?: -1),
            sessionLive = sessionProbe.live,
            sessionPid = sessionProbe.pid,
            refreshedAt = System.currentTimeMillis().toString(),
        )
    }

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

    suspend fun setModuleEnabled(session: Long, id: String, enable: Boolean): CommandResult =
        gateway.srm(session, if (enable) "enable" else "disable", id)

    suspend fun removeModule(session: Long, id: String, immediate: Boolean): CommandResult =
        if (immediate) {
            gateway.srm(session, "remove", id, "now")
        } else {
            gateway.srm(session, "remove", id)
        }

    /**
     * Copies a picked Magisk zip to the device and installs it through srmd.
     *
     * The staging directory is created with mode 0755, not with `mktemp -d`, which
     * makes a 0700 tree. The install runs as uid 0 in the *shell* SELinux domain
     * (`u:r:shell:s0`); that domain may not hold `dac_override` on
     * `shell_data_file`, so a 0700 parent is refused with
     * `cd: …/mod: Permission denied` and the copy step fails (measured on the
     * device: 0700 parent fails, 0755 parent installs). The extracted tree is also
     * made world-readable for the same reason.
     */
    suspend fun installModuleZip(session: Long, bytes: ByteArray): CommandResult {
        val encoded = withContext(Dispatchers.Default) { Base64.encodeToString(bytes, Base64.NO_WRAP) }
        val script = buildString {
            append("work=/data/local/tmp/srm/import.\$\$ || exit 2; ")
            append("umask 022; rm -rf -- \"\$work\"; mkdir -m 755 \"\$work\" || exit 2; ")
            append("trap 'rm -rf -- \"\$work\"' EXIT; ")
            append("mkdir -m 755 \"\$work/mod\" && base64 -d > \"\$work/package.zip\" || exit 2; ")
            append("unzip -q \"\$work/package.zip\" -d \"\$work/mod\" || exit 2; ")
            append("chmod -R a+rX \"\$work\" || exit 2; ")
            append("set -- \"\$work/mod/module.prop\" \"\$work/mod\"/*/module.prop; ")
            append("D=; for meta do ")
            append("[ -f \"\$meta\" ] || continue; ")
            append("[ -z \"\$D\" ] || { echo 'Multiple module.prop files in package' >&2; exit 2; }; ")
            append("D=${'$'}{meta%/*}; done; ")
            append("[ -n \"\$D\" ] || { echo 'module.prop not found in zip' >&2; exit 2; }; ")
            append("SRM_SESSION=").append(session).append(" sh ").append(gatewayScript)
            append(" install \"\$D\"")
        }
        return gateway.shell(script, stdin = encoded)
    }
}
