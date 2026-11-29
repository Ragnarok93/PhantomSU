package com.srm.manager.data

/** One row of `srm sessions`: "1:2000:com.example.app". */
data class SessionInfo(val id: Long, val uid: Int, val pkg: String)

/** One row of `srm modules`: "m3probe:enabled:1.0". */
data class ModuleInfo(val id: String, val state: String, val version: String) {
    val enabled: Boolean get() = state == "enabled"
    val removePending: Boolean get() = state == "remove-pending"
}

/** `srm probe`: what the firmware allowed this boot. */
data class ProbeResult(val mounted: Int, val skipped: Int, val ok: Boolean, val why: String) {
    val refused: Boolean get() = !ok
}

/** `srm diag`. */
data class DiagInfo(
    val db: String,
    val euid: Int,
    val sessions: Int,
    val ttl: Int,
    val tokenPresent: Boolean,
)

/** One line of policy.conf: "uid 2000 pkg com.example.app allow". */
data class PolicyRule(val uid: Int, val pkg: String, val allow: Boolean)

/** One line of audit.log. */
data class AuditEntry(
    val timestamp: String,
    val uid: Int,
    val pid: Int,
    val op: String,
    val decision: String,
    val detail: String,
)

/** A denied `auth` attempt that has no rule yet — what the Superuser page offers to grant. */
data class AccessRequest(val uid: Int, val pkg: String, val lastSeen: String)

object SrmFormat {

    /** srm prints one reply block: "OK <detail>" or "ERR <detail>". */
    fun parseReply(stdout: String): Pair<Boolean, String> {
        val line = stdout.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() } ?: return false to ""
        val ok = line.startsWith("OK")
        val detail = line.removePrefix("OK").removePrefix("ERR").trim()
        return ok to detail
    }

    private fun payloadAfterCount(text: String): List<String> {
        val idx = text.indexOf("count=")
        if (idx < 0) return emptyList()
        var i = idx + "count=".length
        while (i < text.length && text[i].isDigit()) i++
        return text.substring(i).trim().split(' ').filter { it.isNotEmpty() }
    }

    fun parseSessions(text: String): List<SessionInfo> = payloadAfterCount(text).mapNotNull { token ->
        val parts = token.split(':')
        if (parts.size < 3) return@mapNotNull null
        val id = parts[0].toLongOrNull() ?: return@mapNotNull null
        val uid = parts[1].toIntOrNull() ?: return@mapNotNull null
        SessionInfo(id, uid, parts.drop(2).joinToString(":"))
    }

    fun parseModules(text: String): List<ModuleInfo> = payloadAfterCount(text).mapNotNull { token ->
        val parts = token.split(':')
        if (parts.size < 3) return@mapNotNull null
        ModuleInfo(parts[0], parts[1], parts.drop(2).joinToString(":"))
    }

    fun parseProbe(text: String): ProbeResult? {
        val m = Regex("""mounted=(-?\d+)\s+skipped=(-?\d+)\s+ok=(-?\d+)\s*why=(.*)""")
            .find(text.trim()) ?: return null
        return ProbeResult(
            mounted = m.groupValues[1].toIntOrNull() ?: 0,
            skipped = m.groupValues[2].toIntOrNull() ?: 0,
            ok = m.groupValues[3] == "1",
            why = m.groupValues[4].trim(),
        )
    }

    fun parseDiag(text: String): DiagInfo? {
        val fields = Regex("""([A-Za-z_]+)=([^\s]+)""").findAll(text)
            .associate { it.groupValues[1] to it.groupValues[2] }
        if (fields.isEmpty()) return null
        return DiagInfo(
            db = fields["db"] ?: "",
            euid = fields["euid"]?.toIntOrNull() ?: -1,
            sessions = fields["sessions"]?.toIntOrNull() ?: 0,
            ttl = fields["ttl"]?.toIntOrNull() ?: 0,
            tokenPresent = fields["token"] == "present",
        )
    }

    fun parsePolicy(text: String): List<PolicyRule> = text.lineSequence().mapNotNull { raw ->
        val parts = raw.trim().split(Regex("""\s+"""))
        if (parts.size < 5 || parts[0] != "uid" || parts[2] != "pkg") return@mapNotNull null
        val uid = parts[1].toIntOrNull() ?: return@mapNotNull null
        PolicyRule(uid, parts[3], parts[4] == "allow")
    }.toList()

    fun parseAudit(text: String): List<AuditEntry> {
        val re = Regex("""^(\S+)\s+uid=(\d+)\s+pid=(-?\d+)\s+op=(\S+)\s+decision=(\S+)\s*(.*)$""")
        return text.lineSequence().mapNotNull { line ->
            val m = re.find(line.trim()) ?: return@mapNotNull null
            AuditEntry(
                timestamp = m.groupValues[1],
                uid = m.groupValues[2].toIntOrNull() ?: -1,
                pid = m.groupValues[3].toIntOrNull() ?: 0,
                op = m.groupValues[4],
                decision = m.groupValues[5],
                detail = m.groupValues[6].trim(),
            )
        }.toList()
    }

    /**
     * Requests = denied `auth` attempts in the audit log that have no rule yet.
     * Any rule (allow or an explicit deny) means the request has been decided, so
     * a decided row disappears instead of looking like an ignored tap. The newest
     * denial per (uid, package) wins, so dismissing one is durable until that app
     * asks again.
     */
    fun pendingRequests(audit: List<AuditEntry>, policy: List<PolicyRule>): List<AccessRequest> {
        val decided = policy.map { it.uid to it.pkg }.toSet()
        val latest = LinkedHashMap<Pair<Int, String>, AccessRequest>()
        for (entry in audit) {
            if (entry.op != "auth" || entry.decision != "deny") continue
            val pkg = entry.detail.substringBefore(' ').trim()
            if (pkg.isEmpty()) continue
            val key = entry.uid to pkg
            if (key in decided) continue
            latest[key] = AccessRequest(entry.uid, pkg, entry.timestamp)
        }
        return latest.values.sortedByDescending { it.lastSeen }
    }

    /** `srm ping` answers `pong uid=2000 sessions=0`; that uid is the caller's. */
    fun pingUid(text: String): Int =
        Regex("(?:^|\\s)uid=(\\d+)").find(text.trim())?.groupValues?.get(1)?.toIntOrNull() ?: -1

    /**
     * `gateway.sh session` -> `live=1 pid=123 client_uid=0 srm_uid=2000 reason=defex`.
     * The manager never becomes root itself; this only reports whether the
     * GhostLock uid-0 client is alive and what uid srm actually runs as.
     */
    fun parseSessionProbe(text: String): SessionProbe {
        val t = text.trim()
        fun field(key: String): String? =
            Regex("(?:^|\\s)" + Regex.escape(key) + "=(\\S+)").find(t)?.groupValues?.get(1)
        val pid = field("pid") ?: ""
        val clientUid = field("client_uid")?.toIntOrNull() ?: -1
        val live = field("live") == "1" && clientUid == 0 &&
            (pid.toIntOrNull()?.let { it > 0 } == true)
        return SessionProbe(
            live = live,
            pid = pid,
            clientUid = clientUid,
            srmUid = field("srm_uid")?.toIntOrNull() ?: -1,
            reason = field("reason") ?: "",
        )
    }

    /** A failed command cannot supply a live session report. */
    fun sessionReportState(result: CommandResult): SessionReportState {
        if (result.exit != 0) return SessionReportState.UNAVAILABLE
        val flag = Regex("(?:^|\\s)live=(\\S+)").findAll(result.stdout)
            .singleOrNull()?.groupValues?.get(1)
        return when {
            flag == "0" -> SessionReportState.INACTIVE
            flag == "1" && parseSessionProbe(result.stdout).live -> SessionReportState.REPORTED_LIVE
            else -> SessionReportState.INVALID
        }
    }

    /** /sys/fs/selinux/enforce is "1"/"0"; `getenforce` prints Enforcing/Permissive/Disabled. */
    fun selinuxMode(text: String): String {
        val t = text.trim()
        return when {
            t.equals("1", true) || t.startsWith("Enforcing", true) -> "Enforcing"
            t.equals("0", true) || t.startsWith("Permissive", true) -> "Permissive"
            t.startsWith("Disabled", true) -> "Disabled"
            t.isEmpty() -> "unavailable"
            else -> t
        }
    }

    fun procModulesBytes(text: String): Int = text.trim().toIntOrNull() ?: -1
}
