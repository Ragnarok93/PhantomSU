package com.srm.manager.data

/** One row of `srm sessions`: "1:2000:com.example.app". Expiry metadata is optional;
 * reason=unlimited means the session has no inactivity expiry (remaining=0). */
data class SessionInfo(
    val id: Long,
    val uid: Int,
    val pkg: String,
    val remainingSeconds: Long? = null,
    val expiryReason: String = "",
)

/** One row of `srm modules`: "m3probe:enabled:1.0[:metamodule][:action][:webroot]". */
data class ModuleInfo(
    val id: String,
    val state: String,
    val version: String,
    val metamodule: Boolean = false,
    val hasAction: Boolean = false,
    val hasWebroot: Boolean = false,
    val hasZygisk: Boolean = false,
    val zygisk: Boolean = false,
    val zygiskProvider: Boolean = false,
    val isZygiskProvider: Boolean = false,
    val hasZygiskLegacy: Boolean = false,
    val zygiskLegacy: Boolean = false,
    val isZygiskLegacy: Boolean = false,
) {
    val isZygisk: Boolean get() = hasZygisk || zygisk || zygiskProvider || isZygiskProvider
    val isZygiskLegacyProvider: Boolean get() = hasZygiskLegacy || zygiskLegacy || isZygiskLegacy
    val enabled: Boolean get() = state == "enabled"
    val removePending: Boolean get() = state == "remove-pending"
}

/** One `srm moduleinfo <id>` reply; string fields are URL-encoded by srmd. */
data class ModuleDetail(
    val id: String,
    val state: String,
    val version: String,
    val versionCode: Int,
    val name: String,
    val author: String,
    val description: String,
    val dir: String,
    val metamodule: Boolean,
    val hasAction: Boolean,
    val hasWebroot: Boolean,
    val hasZygisk: Boolean = false,
    val zygisk: Boolean = false,
    val zygiskProvider: Boolean = false,
    val isZygiskProvider: Boolean = false,
    val hasZygiskLegacy: Boolean = false,
    val zygiskLegacy: Boolean = false,
    val isZygiskLegacy: Boolean = false,
    /** Optional backend-reported storage size. Null when the backend does not report it. */
    val sizeBytes: Long? = null,
    /** Optional backend-reported last update timestamp. */
    val updatedAt: String = "",
    /** Resolved absolute webuiIcon path from module.prop, or empty. */
    val webuiIcon: String = "",
    /** Resolved absolute actionIcon path from module.prop, or empty. */
    val actionIcon: String = "",
    /** Module-proxied module.prop updateJson URL, or empty. */
    val updateJson: String = "",
) {
    val isZygisk: Boolean get() = hasZygisk || zygisk || zygiskProvider || isZygiskProvider
    val isZygiskLegacyProvider: Boolean get() = hasZygiskLegacy || zygiskLegacy || isZygiskLegacy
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
    /** Configured inactivity limit in seconds; 0 means no inactivity expiry. */
    val ttl: Int,
    val tokenPresent: Boolean,
)

/**
 * One line of policy.conf: `uid 2000 pkg com.example.app allow [once|until <epoch>]`.
 * A deny line is a veto and never carries a duration.
 */
data class PolicyRule(
    val uid: Int,
    val pkg: String,
    val allow: Boolean,
    val once: Boolean = false,
    val expiresAt: Long = 0L,
) {
    val permanent: Boolean get() = allow && !once && expiresAt == 0L
}

/** Mount namespace mode for a userspace root profile (`srm profile`). */
enum class RootProfileNamespace(val wire: String) {
    INHERITED("inherit"),
    GLOBAL("global"),
    INDIVIDUAL("individual");

    companion object {
        fun fromWire(value: String): RootProfileNamespace? = entries.firstOrNull { it.wire == value }
    }
}

/**
 * One default or per-package root profile. The built-in default matches the
 * KernelSU-Next default profile: UID 0, GID 0, group 0, full capabilities,
 * SELinux `u:r:su:s0`, inherited mount namespace and no flags.
 */
data class RootProfile(
    val key: String = "default",
    val custom: Boolean = false,
    val uid: Int = 0,
    val gid: Int = 0,
    val groups: List<Int> = listOf(0),
    val caps: Long = ROOT_PROFILE_FULL_CAPS,
    val context: String = "u:r:su:s0",
    val namespace: RootProfileNamespace = RootProfileNamespace.INHERITED,
    val noNewPrivs: Boolean = false,
) {
    /** Canonical specification accepted by `srm profile set KEY SPEC`. */
    fun toSpec(): String = listOf(
        "uid=$uid",
        "gid=$gid",
        "groups=${if (groups.isEmpty()) "-" else groups.joinToString(",")}",
        "caps=${caps.toString(16)}",
        "ctx=$context",
        "ns=${namespace.wire}",
        "flags=${if (noNewPrivs) "1" else "0"}",
    ).joinToString(";")

    companion object {
        const val FULL_CAPS = ROOT_PROFILE_FULL_CAPS
    }
}

const val ROOT_PROFILE_FULL_CAPS = 0x3fffffffffL

/** One row of `srm pending`: "1:2000:com.example.app:7s:600s". */
data class PendingRequest(
    val id: Int,
    val uid: Int,
    val pkg: String,
    /** Seconds the client still has to wait, as srmd reports it ("7s"). */
    val left: String,
    /** What the client asked for: "once", "permanent" or "<n>s". */
    val want: String,
)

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

    fun parseSessions(text: String): List<SessionInfo> {
        val meta = mutableMapOf<Long, Pair<Long?, String>>()
        val rows = mutableListOf<SessionInfo>()
        for (token in payloadAfterCount(text)) {
            val parts = token.split(':')
            if (parts.size >= 3 && parts[0] == "meta") {
                val id = parts[1].toLongOrNull() ?: continue
                var left: Long? = null
                var reason = ""
                for (part in parts.drop(2)) {
                    when {
                        part.startsWith("left=") -> left = part.removePrefix("left=").toLongOrNull()
                        part.startsWith("reason=") -> reason = part.removePrefix("reason=")
                    }
                }
                meta[id] = left to reason
                continue
            }
            if (parts.size < 3) continue
            val id = parts[0].toLongOrNull() ?: continue
            val uid = parts[1].toIntOrNull() ?: continue
            rows += SessionInfo(id, uid, parts.drop(2).joinToString(":"))
        }
        return rows.map { row ->
            val m = meta[row.id]
            if (m == null) row else row.copy(remainingSeconds = m.first, expiryReason = m.second)
        }
    }

    fun parseModules(text: String): List<ModuleInfo> = payloadAfterCount(text).mapNotNull { token ->
        val parts = token.split(':')
        if (parts.size < 3) return@mapNotNull null
        val flags = mutableSetOf<String>()
        var end = parts.size
        while (end > 3 && parts[end - 1] in setOf("metamodule", "action", "webroot", "zygisk", "zygisk-legacy")) {
            flags.add(parts[--end])
        }
        val rawVersion = parts.subList(2, end).joinToString(":")
        val version = runCatching {
            java.net.URLDecoder.decode(rawVersion, "UTF-8")
        }.getOrDefault(rawVersion)
        val zygisk = "zygisk" in flags
        val zygiskLegacy = "zygisk-legacy" in flags
        ModuleInfo(
            id = parts[0],
            state = parts[1],
            version = version,
            metamodule = "metamodule" in flags,
            hasAction = "action" in flags,
            hasWebroot = "webroot" in flags,
            hasZygisk = zygisk,
            zygisk = zygisk,
            zygiskProvider = zygisk,
            isZygiskProvider = zygisk,
            hasZygiskLegacy = zygiskLegacy,
            zygiskLegacy = zygiskLegacy,
            isZygiskLegacy = zygiskLegacy,
        )
    }

    fun parseModuleInfo(text: String): ModuleDetail? {
        val lines = text.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
        // `srm` strips the OK prefix before printing, while raw daemon replies
        // and test fixtures keep it; accept both forms.
        val line = lines.firstOrNull { it.startsWith("OK") }
            ?: lines.firstOrNull { Regex("""(?:^|\s)id=""").containsMatchIn(it) }
            ?: return null
        val body = line.removePrefix("OK").trim()
        val fields = Regex("""(?:^|\s)([A-Za-z_][A-Za-z0-9_]*)=([^\s]*)""").findAll(body)
            .associate { it.groupValues[1] to it.groupValues[2] }
        val id = fields["id"].orEmpty()
        if (id.isEmpty()) return null
        fun decoded(key: String): String = runCatching {
            java.net.URLDecoder.decode(fields[key].orEmpty(), "UTF-8")
        }.getOrDefault("")
        return ModuleDetail(
            id = id,
            state = fields["state"] ?: "enabled",
            version = decoded("version"),
            versionCode = fields["versionCode"]?.toIntOrNull() ?: 0,
            name = decoded("name"),
            author = decoded("author"),
            description = decoded("description"),
            dir = decoded("dir"),
            metamodule = fields["metamodule"] == "1",
            hasAction = fields["action"] == "1",
            hasWebroot = fields["web"] == "1",
            hasZygisk = fields["zygisk"] == "1",
            zygisk = fields["zygisk"] == "1",
            zygiskProvider = fields["zygisk"] == "1",
            isZygiskProvider = fields["zygisk"] == "1",
            hasZygiskLegacy = fields["zygisk_legacy"] == "1",
            zygiskLegacy = fields["zygisk_legacy"] == "1",
            isZygiskLegacy = fields["zygisk_legacy"] == "1",
            sizeBytes = fields["size"]?.toLongOrNull()?.takeIf { it >= 0L },
            updatedAt = decoded("updatedAt"),
            webuiIcon = decoded("webuiIcon"),
            actionIcon = decoded("actionIcon"),
            updateJson = decoded("updateJson"),
        )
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
        val allow = parts[4] == "allow"
        val once = allow && parts.size > 5 && parts[5] == "once"
        val until = if (allow && parts.size > 6 && parts[5] == "until") {
            parts[6].toLongOrNull() ?: 0L
        } else {
            0L
        }
        PolicyRule(uid, parts[3], allow, once = once, expiresAt = until)
    }.toList()

    /**
     * Parses `srm profile list`:
     * `count=2 truncated=0 default custom=0 ...|com.app custom=1 ...`.
     * Accepts an optional `OK` prefix from raw daemon replies.
     */
    fun parseProfiles(text: String): List<RootProfile> {
        val raw = text.lineSequence().map { it.trim() }
            .firstOrNull { it.contains("count=") && it.contains("truncated=") }
            ?: return emptyList()
        val marker = Regex("""count=\d+\s+truncated=\d+""").find(raw) ?: return emptyList()
        val payload = raw.substring(marker.range.last + 1).trim()
        if (payload.isEmpty()) return emptyList()
        return payload.split('|').mapNotNull { parseProfileLine(it.trim()) }
    }

    /** Parses one `KEY custom=N uid=... gid=... groups=... caps=... ctx=... ns=... flags=...` line. */
    fun parseProfileLine(line: String): RootProfile? {
        val trimmed = line.trim().removePrefix("OK").trim()
        val parts = trimmed.split(Regex("""\s+""")).filter { it.isNotEmpty() }
        if (parts.size < 2) return null
        val key = parts[0]
        if (key.contains('=') || key.contains('|')) return null
        val fields = Regex("""(?:^|\s)([A-Za-z_][A-Za-z0-9_]*)=([^\s]+)""")
            .findAll(trimmed.substringAfter(key))
            .associate { it.groupValues[1] to it.groupValues[2] }
        val uid = fields["uid"]?.toIntOrNull() ?: return null
        val gid = fields["gid"]?.toIntOrNull() ?: return null
        val groupsRaw = fields["groups"] ?: return null
        val groups = if (groupsRaw == "-") emptyList() else groupsRaw.split(',').map {
            it.toIntOrNull() ?: return null
        }
        val caps = fields["caps"]?.toLongOrNull(16) ?: return null
        if (caps < 0L) return null
        val context = fields["ctx"]?.takeIf { it.isNotEmpty() } ?: return null
        val namespace = RootProfileNamespace.fromWire(fields["ns"] ?: return null) ?: return null
        val flags = fields["flags"]?.toLongOrNull(16) ?: 0L
        return RootProfile(
            key = key,
            custom = fields["custom"] == "1",
            uid = uid,
            gid = gid,
            groups = groups,
            caps = caps,
            context = context,
            namespace = namespace,
            noNewPrivs = (flags and 1L) != 0L,
        )
    }

    /** `srm pending` -> "count=2 1:2000:com.x:7s:once 4:2000:com.y:3s:600s". */
    fun parsePending(text: String): List<PendingRequest> = payloadAfterCount(text).mapNotNull { token ->
        val parts = token.split(':')
        if (parts.size < 5) return@mapNotNull null
        val id = parts[0].toIntOrNull() ?: return@mapNotNull null
        val uid = parts[1].toIntOrNull() ?: return@mapNotNull null
        PendingRequest(id, uid, parts[2], parts[3], parts.drop(4).joinToString(":"))
    }

    /** The duration a request or a grant carries, in words the user can read. */
    fun wantLabel(want: String): String {
        val w = want.trim()
        if (w.isEmpty()) return "always"
        if (w == "once") return "one use"
        if (w == "permanent") return "always"
        val seconds = Regex("""^(\d+)s$""").find(w)?.groupValues?.get(1)?.toLongOrNull()
            ?: return w
        return secondsLabel(seconds)
    }

    private fun secondsLabel(seconds: Long): String = when {
        seconds <= 0L -> "expired"
        seconds < 90L -> "$seconds s"
        seconds < 5400L -> "${(seconds + 30) / 60} min"
        seconds < 172800L -> "${(seconds + 1800) / 3600} h"
        else -> "${(seconds + 43200) / 86400} d"
    }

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
        return SessionProbe(
            live = field("live") == "1",
            pid = field("pid") ?: "",
            clientUid = field("client_uid")?.toIntOrNull() ?: -1,
            srmUid = field("srm_uid")?.toIntOrNull() ?: -1,
            reason = field("reason") ?: "",
        )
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

    /**
     * Parses one line or several lines of `key=value` output. Single-key lines
     * keep spaces in the value (descriptions and JSON module lists); lines with
     * several space-separated keys are split at the next key boundary.
     */
    private fun keyValues(text: String): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        val keyRe = Regex("""(?:^|\s)([A-Za-z0-9_]+)=""")
        for (raw in text.lineSequence()) {
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("#")) continue
            val matches = keyRe.findAll(line).toList()
            if (matches.isEmpty()) continue
            for ((index, match) in matches.withIndex()) {
                val end = if (index + 1 < matches.size) matches[index + 1].range.first else line.length
                val value = line.substring(match.range.last + 1, end).trim()
                out[match.groupValues[1]] = value
            }
        }
        return out
    }

    /** Structured form of [selinuxEffectiveMode]; null when no `mode=` field exists. */
    fun parseSelinux(text: String): SelinuxState? {
        val fields = keyValues(text)
        val mode = fields["mode"]?.takeUnless { it.isEmpty() || it == "-" } ?: return null
        return SelinuxState(
            available = true,
            mode = mode,
            value = fields["value"] ?: "",
            effective = fields["effective"] ?: "",
            probeErrno = fields["probe_errno"]?.toIntOrNull() ?: 0,
        )
    }

    /**
     * Parses the extended `srm selinux get` reply:
     * `mode=Enforcing value=1 effective=permissive probe_errno=22`.
     * `effective=permissive` with `mode=Enforcing` is the R5 AVC-node allow:
     * the global getenforce word stays 1 while the security-class AVC node
     * grants denied permissions.
     */
    fun selinuxEffectiveMode(text: String): String? = parseSelinux(text)?.display

    /**
     * Parses `srm jailbreak status`: one line of `key=value` fields, for example
     * `zygote_pid=926 zygote_ctx=u:r:zygote:s0 ... overlay=on ... adb_root=off`.
     * Returns null for a reply that carries none of the jailbreak fields.
     */
    fun parseJailbreak(text: String): JailbreakState? {
        val t = text.trim()
        if (t.isEmpty()) return null
        val fields = Regex("""(?:^|\s)([A-Za-z0-9_]+)=(\S+)""").findAll(t)
            .associate { it.groupValues[1] to it.groupValues[2] }
        if (!fields.containsKey("zygote_pid") && !fields.containsKey("adb_root")) return null
        fun value(key: String): String = fields[key]?.takeUnless { it == "-" } ?: ""
        return JailbreakState(
            available = true,
            zygotePid = value("zygote_pid"),
            zygoteCtx = value("zygote_ctx"),
            zygotePids = value("zygote_pids"),
            zygoteMaps = fields["zygote_maps"] ?: "na",
            zygoteNs = fields["zygote_ns"] ?: "na",
            overlay = fields["overlay"] == "on",
            appSu = fields["app_su"] == "on",
            overlayModules = fields["overlay_modules"]?.toIntOrNull() ?: 0,
            adbRoot = fields["adb_root"] == "on",
            adbdPid = value("adbd_pid"),
            adbdUid = value("adbd_uid"),
            adbdCtx = value("adbd_ctx"),
            roDebuggable = value("ro_debuggable"),
            roAdbSecure = value("ro_adb_secure"),
            serviceAdbRoot = value("service_adb_root"),
            dataAdb = fields["data_adb"] == "ok",
            active = fields["jailbreak"] == "active" || fields["policy"] == "modified",
            policy = fields["policy"] ?: "",
            policySaved = fields["policy_saved"] == "yes",
            firmwareMatch = fields["firmware_match"] ?: "na",
            buildHash = value("build_hash"),
            policySha = value("policy_sha"),
            savedSha = value("saved_sha"),
            zygiskProvider = value("zygisk_provider"),
            monitorStatus = value("monitor_status"),
            zygote64Status = value("zygote_64_status"),
            daemon64Status = value("daemon_64_status"),
            initAgent = value("init_agent"),
            modulesCount = value("modules_count"),
            rootImplementation = value("root_implementation"),
            monitorSocket = value("monitor_socket"),
            zygiskMaps = value("zygote_maps"),
            zygiskProviders = value("zygisk_providers"),
            zygiskLegacy = value("zygisk_legacy"),
            zygiskConflict = fields["zygisk_conflict"] == "1",
        )
    }

    /**
     * Parses `srm soft-reboot status`: `job=... state=complete step=done ok=1
     * error=none scope=phantom ... detail=...`, or the idle form
     * `state=idle scope=phantom android_userspace=untouched root_session=preserved`.
     * Returns null for an empty or unrelated reply.
     */
    fun parseSoftRestartStatus(text: String): SoftRestartStatus? {
        val t = text.trim().lineSequence().firstOrNull()?.trim().orEmpty()
        if (t.isEmpty()) return null
        val fields = Regex("""(?:^|\s)([A-Za-z_]+)=(\S*)""").findAll(t)
            .associate { it.groupValues[1] to it.groupValues[2] }
        val state = fields["state"]?.takeIf { it.isNotEmpty() } ?: return null
        val detail = t.substringAfter(" detail=", "").trim()
        val errorRaw = Regex("""(?:^|\s)error=(.*?)(?=\s+scope=\S+|$)""").find(t)
            ?.groupValues?.get(1)?.trim().orEmpty()
        val error = if (errorRaw == "-" || errorRaw == "none") "" else errorRaw
        fun value(key: String): String = fields[key]?.takeUnless { it == "-" || it == "none" } ?: ""
        return SoftRestartStatus(
            available = fields["scope"] == "phantom" || fields.containsKey("job") || state == "idle",
            job = value("job"),
            state = state,
            step = value("step"),
            ok = fields["ok"] == "1",
            error = error,
            detail = detail,
        )
    }

    /**
     * Parses `srm bpf-diag status`: one line of key=value fields, for example
     * `state=running pid=123 samples=12 matches=12 last_syscall=174 ... helper=present`.
     * Returns null for an empty or unrelated reply.
     */
    fun parseBpfDiag(text: String): BpfDiagState? {
        val t = text.trim()
        if (t.isEmpty()) return null
        val fields = Regex("""(?:^|\s)([A-Za-z_]+)=(\S+)""").findAll(t)
            .associate { it.groupValues[1] to it.groupValues[2] }
        if (!fields.containsKey("state") && !fields.containsKey("helper")) return null
        fun value(key: String): String = fields[key]?.takeUnless { it == "-" } ?: ""
        return BpfDiagState(
            available = true,
            state = fields["state"] ?: "stopped",
            pid = fields["pid"]?.toIntOrNull() ?: -1,
            samples = fields["samples"]?.toLongOrNull() ?: 0,
            matches = fields["matches"]?.toLongOrNull() ?: 0,
            lastSyscall = fields["last_syscall"]?.toLongOrNull() ?: 0,
            lastPid = fields["last_pid"]?.toIntOrNull() ?: 0,
            lastTid = fields["last_tid"]?.toIntOrNull() ?: 0,
            lastComm = value("last_comm"),
            error = value("error"),
            helperPresent = fields["helper"] == "present",
        )
    }

    fun procModulesBytes(text: String): Int = text.trim().toIntOrNull() ?: -1

    /**
     * Parses `zygisk-ptrace64 status` output and/or module.prop fields:
     * `monitor_socket=alive monitor_status=tracing zygote_64_status=injected
     *  daemon_64_status=running init_agent=0 modules_count=1
     *  root_implementation=KernelSU`.
     */
    private fun decodeField(value: String): String {
        if (value.isEmpty() || value == "-") return ""
        return runCatching { java.net.URLDecoder.decode(value, "UTF-8") }.getOrDefault(value)
    }

    private fun csvField(value: String): List<String> =
        value.split(',').map { it.trim() }.filter { it.isNotEmpty() && it != "-" }

    /**
     * Parses the normalized one-line `srm zygisk status` reply from srmd.
     * srmd selects the provider adapter, performs the transaction and computes
     * the phase; the manager only decodes fields and shows them.
     */
    fun parseZygiskState(text: String): ZygiskState? {
        val fields = keyValues(text)
        if (!fields.containsKey("phase")) return null
        fun value(key: String): String = fields[key]?.takeUnless { it == "-" } ?: ""
        fun decoded(key: String): String = decodeField(value(key))
        fun flag(key: String): Boolean = value(key) == "1"
        val phase = when (value("phase").lowercase()) {
            "active" -> ZygiskPhase.ACTIVE
            "ready" -> ZygiskPhase.READY
            "starting" -> ZygiskPhase.STARTING
            "degraded" -> ZygiskPhase.DEGRADED
            "stopping" -> ZygiskPhase.STOPPING
            "needs-permissive" -> ZygiskPhase.NEEDS_PERMISSIVE
            "conflict" -> ZygiskPhase.CONFLICT
            "legacy-only" -> ZygiskPhase.LEGACY_ONLY
            "disabled" -> ZygiskPhase.DISABLED
            else -> ZygiskPhase.UNSUPPORTED
        }
        val providerId = decoded("provider")
        val providerVersion = decoded("provider_version")
        val providerName = decoded("provider_name")
        val adapter = decoded("adapter")
        val legacy = csvField(decoded("legacy_ids")).ifEmpty { csvField(decoded("legacy")) }
        val unsupported = csvField(decoded("unsupported_ids")).ifEmpty { csvField(decoded("unsupported")) }
        val probeOk = flag("probe_ok")
        val status = ZygiskStatus(
            available = probeOk,
            providerPath = decoded("provider_bin"),
            monitorSocket = value("monitor_socket"),
            monitorStatus = value("monitor_status"),
            zygote64Status = value("zygote64_status"),
            daemon64Status = value("daemon64_status"),
            zygote32Status = value("zygote32_status"),
            daemon32Status = value("daemon32_status"),
            initAgent = value("init_agent"),
            initTracerPid = value("init_tracer_pid"),
            version = providerVersion,
            description = decoded("detail"),
            modulesCount = value("modules_count"),
            rootImplementation = decoded("root_implementation"),
            modules = decoded("modules_list"),
            zygote64Pid = value("zygote64_pid"),
            zygote32Pid = value("zygote32_pid"),
            monitorAlive = flag("monitor_alive"),
            daemonAlive = flag("daemon_alive"),
            normalized = true,
            confirmedInjected = flag("injected"),
            zygote32Injected = flag("zygote32_injected"),
        )
        val providers = buildList {
            if (providerId.isNotEmpty()) {
                add(ZygiskProvider(providerId, providerVersion, lateLoad = true, enabled = true))
            }
        }
        return ZygiskState(
            phase = phase,
            providerId = providerId,
            providerVersion = providerVersion,
            providers = providers,
            legacyProviders = legacy,
            conflict = flag("conflict") || phase == ZygiskPhase.CONFLICT,
            selinuxEffectivePermissive = value("selinux_effective") == "permissive",
            status = status,
            detail = decoded("detail"),
            providerName = providerName,
            adapter = adapter,
            umountPackages = csvField(decoded("umount")),
            rootExecAvailable = flag("root_exec"),
        )
    }

    fun parseZygiskStatus(text: String): ZygiskStatus? {
        val fields = keyValues(text)
        val statusKeys = setOf(
            "monitor_socket", "monitor_status", "zygote_64_status", "daemon_64_status",
            "zygote_32_status", "daemon_32_status",
            "init_agent", "init_tracer_pid", "root_implementation", "modules_count",
            "modules_list", "modules", "provider_bin", "version",
        )
        if (fields.keys.none { it in statusKeys }) return null
        fun value(key: String): String = fields[key]?.takeUnless { it == "-" } ?: ""
        val modules = value("modules_list").ifEmpty { value("modules") }
        val names = Regex("\"name\"\\s*:\\s*\"([^\"]+)\"").findAll(modules)
            .map { it.groupValues[1] }.toList()
        return ZygiskStatus(
            available = true,
            providerPath = value("provider_bin").ifEmpty { value("provider_path") },
            monitorSocket = value("monitor_socket"),
            monitorStatus = value("monitor_status"),
            zygote64Status = value("zygote_64_status"),
            daemon64Status = value("daemon_64_status"),
            zygote32Status = value("zygote_32_status"),
            daemon32Status = value("daemon_32_status"),
            initAgent = value("init_agent"),
            initTracerPid = value("init_tracer_pid"),
            version = value("version"),
            description = value("description"),
            modulesCount = value("modules_count").ifEmpty { names.size.toString().takeIf { names.isNotEmpty() } ?: "" },
            rootImplementation = value("root_implementation"),
            modules = modules,
            zygoteMaps = value("zygote_maps").toIntOrNull() ?: 0,
        )
    }
}
