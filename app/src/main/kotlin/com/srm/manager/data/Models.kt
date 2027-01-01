package com.srm.manager.data

/** Raw result of one on-device command. */
data class CommandResult(val exit: Int, val stdout: String, val stderr: String)

/** Why a page cannot show live data. */
enum class ServiceState {
    READY, DOWN, GATEWAY_UNAVAILABLE, SHIZUKU_UNAVAILABLE, PERMISSION_REQUIRED,
    VERIFICATION_FAILED, DENIED,
}

/** What the transport itself can report before any command reaches srmd. */
enum class GatewayStatus { READY, SHIZUKU_UNAVAILABLE, PERMISSION_REQUIRED, GATEWAY_UNAVAILABLE }

/**
 * Decides whether a command that failed means "the root service is not running"
 * or "the service answered and refused". A refusal is a *working* service: it
 * must never be shown as the service-down state.
 */
object ServiceClassifier {
    fun classify(result: CommandResult): ServiceState {
        val err = result.stderr.trim()
        val out = result.stdout.trim()
        if (err.contains("authentication failed", ignoreCase = true)) return ServiceState.DENIED
        // The srm client prints OK payloads without the prefix and exits 0.
        if (result.exit == 0) return ServiceState.READY
        if (out.startsWith("OK")) return ServiceState.READY
        if (err.contains("direct root gateway", ignoreCase = true)) {
            return ServiceState.GATEWAY_UNAVAILABLE
        }
        if (result.exit == 127 ||
            err.contains("cannot connect", ignoreCase = true) ||
            err.contains("No such file", ignoreCase = true) ||
            err.contains("not found", ignoreCase = true)
        ) {
            return ServiceState.DOWN
        }
        // ERR from the daemon: it is alive and refused this request. The srm
        // client prints that refusal on stderr, so both streams count.
        if (out.startsWith("ERR") || err.contains("ERR ")) return ServiceState.READY
        return if (result.exit == 0) ServiceState.READY else ServiceState.DOWN
    }
}

/** Everything the four pages render, gathered in one refresh. */
data class ManagerSnapshot(
    val service: ServiceState = ServiceState.DOWN,
    val serviceDetail: String = "",
    val sessions: List<SessionInfo> = emptyList(),
    val moduleSessionId: Long? = null,
    val modules: List<ModuleInfo> = emptyList(),
    val moduleError: String? = null,
    val policy: List<PolicyRule> = emptyList(),
    /** Userspace root profiles from `srm profile list` (default plus per-app). */
    val profiles: List<RootProfile> = emptyList(),
    val audit: List<AuditEntry> = emptyList(),
    /** Rows from `srm pending`: a client is waiting for an answer right now. */
    val requests: List<PendingRequest> = emptyList(),
    val diag: DiagInfo? = null,
    val probe: ProbeResult? = null,
    val selinux: String = "unavailable",
    val selinuxState: SelinuxState = SelinuxState(),
    val jailbreak: JailbreakState = JailbreakState(),
    /** Real Zygisk provider/injection state, probed through srmd and `srm su`. */
    val zygisk: ZygiskState = ZygiskState(),
    /** Scoped module-service reload job status from `srm soft-reboot status`. */
    val softRestart: SoftRestartStatus = SoftRestartStatus(),
    val bpfDiag: BpfDiagState = BpfDiagState(),
    val kernel: KernelInventory = KernelInventory(),
    val actorUid: Int = -1,
    /** GhostLock uid-0 client session, reported by the gateway (srm itself stays uid 2000). */
    val sessionLive: Boolean = false,
    val sessionPid: String = "",
    /** Outcome of a start attempt made while the service was down. */
    val startNote: String? = null,
    val refreshedAt: String = "",
) {
    /** Resolves a custom profile for [key], falling back to the default profile. */
    fun profileFor(key: String): RootProfile {
        val fallback = profiles.firstOrNull { it.key == "default" } ?: RootProfile()
        if (key == "default") return fallback
        return profiles.firstOrNull { it.key == key } ?: fallback.copy(key = key, custom = false)
    }
    /** Denied `auth` attempts from the audit log that have no rule yet. */
    val refused: List<AccessRequest> get() = SrmFormat.pendingRequests(audit, policy)
    val authorized: List<PolicyRule> get() = policy.filter { it.allow }
    /** Deny rules: each one vetoes any grant for the same package. */
    val vetoes: List<PolicyRule> get() = policy.filter { !it.allow }
    val serviceDown: Boolean get() = service != ServiceState.READY
}

/** Read-only kernel facts, available independently of the SRM daemon. */
data class KernelInventory(
    val release: String? = null,
    val modules: List<String>? = null,
) {
    companion object {
        fun from(release: CommandResult, modules: CommandResult): KernelInventory = KernelInventory(
            release = release.stdout.trim().takeIf { release.exit == 0 && it.isNotEmpty() },
            modules = modules.stdout.lineSequence()
                .map { it.trim().substringBefore(' ') }
                .filter { it.isNotEmpty() }
                .sorted()
                .toList()
                .takeIf { modules.exit == 0 },
        )
    }
}

/** Gateway-reported GhostLock session state (see tools/srm_gateway.sh). */
data class SessionProbe(
    val live: Boolean = false,
    val pid: String = "",
    val clientUid: Int = -1,
    val srmUid: Int = -1,
    val reason: String = "",
)

/** `srm jailbreak status`: zygote reachability, module overlay, ADB root. */
data class JailbreakState(
    val available: Boolean = false,
    val zygotePid: String = "",
    val zygoteCtx: String = "",
    val zygotePids: String = "",
    val zygoteMaps: String = "na",
    val zygoteNs: String = "na",
    val overlay: Boolean = false,
    val appSu: Boolean = false,
    val overlayModules: Int = 0,
    val adbRoot: Boolean = false,
    val adbdPid: String = "",
    val adbdUid: String = "",
    val adbdCtx: String = "",
    val roDebuggable: String = "",
    val roAdbSecure: String = "",
    val serviceAdbRoot: String = "",
    val dataAdb: Boolean = false,
    val active: Boolean = false,
    val policy: String = "",
    val policySaved: Boolean = false,
    val firmwareMatch: String = "na",
    val buildHash: String = "",
    val policySha: String = "",
    val savedSha: String = "",
    val zygiskProvider: String = "",
    val monitorStatus: String = "",
    val zygote64Status: String = "",
    val daemon64Status: String = "",
    val initAgent: String = "",
    val modulesCount: String = "",
    val rootImplementation: String = "",
    val monitorSocket: String = "",
    val zygiskMaps: String = "",
    val zygiskProviders: String = "",
    val zygiskLegacy: String = "",
    val zygiskConflict: Boolean = false,
) {
    val zygoteAccessible: Boolean get() = available && zygoteMaps == "ok" && zygoteNs == "ok"
    val firmwareMatches: Boolean get() = firmwareMatch == "yes"
}

/**
 * Structured `srm selinux get` reply:
 * `mode=Enforcing value=1 effective=permissive probe_errno=22`.
 *
 * [effectivePermissive] is what the Zygisk injection path requires: the R5
 * policy keeps the global enforce word at 1 while the 6-domain policy
 * (zygote, system_server, shell, untrusted_app, su, adbd) grants effective
 * permission through the AVC node and merges module sepolicy.rule.
 */
data class SelinuxState(
    val available: Boolean = false,
    val mode: String = "",
    val value: String = "",
    val effective: String = "",
    val probeErrno: Int = 0,
) {
    val effectivePermissive: Boolean
        get() = available && (mode.equals("Permissive", true) || value == "0" ||
            effective.equals("permissive", true))

    val display: String
        get() = when {
            !available -> "unavailable"
            mode.equals("Permissive", true) || value == "0" -> "Permissive"
            effective.equals("permissive", true) -> "Permissive (effective · AVC node allow)"
            mode.equals("Enforcing", true) -> "Enforcing"
            else -> mode.ifBlank { "unavailable" }
        }
}

/** One installed Zygisk provider from `srm modules`. */
data class ZygiskProvider(
    val id: String,
    val version: String = "",
    val lateLoad: Boolean = true,
    val enabled: Boolean = true,
    val removePending: Boolean = false,
)

enum class ZygiskPhase {
    UNSUPPORTED, LEGACY_ONLY, CONFLICT, DISABLED, NEEDS_PERMISSIVE, READY,
    STARTING, ACTIVE, DEGRADED, STOPPING,
}

/**
 * Real Zygisk injection state: selected late-load provider, SELinux effective
 * permission and the live provider probe. [phase] is derived from these facts,
 * never from a hardcoded display row.
 */
data class ZygiskState(
    val phase: ZygiskPhase = ZygiskPhase.UNSUPPORTED,
    val providerId: String = "",
    val providerVersion: String = "",
    val providers: List<ZygiskProvider> = emptyList(),
    val legacyProviders: List<String> = emptyList(),
    val conflict: Boolean = false,
    val selinuxEffectivePermissive: Boolean = false,
    val status: ZygiskStatus = ZygiskStatus(),
    val detail: String = "",
    val providerName: String = "",
    val adapter: String = "",
    val umountPackages: List<String> = emptyList(),
    val rootExecAvailable: Boolean = true,
) {
    val injected: Boolean get() = status.injected
    val running: Boolean get() = status.running

    /** True only when one enabled late-load provider can be driven. */
    val canInject: Boolean
        get() = phase == ZygiskPhase.READY || phase == ZygiskPhase.NEEDS_PERMISSIVE ||
            phase == ZygiskPhase.ACTIVE || phase == ZygiskPhase.DEGRADED

    /** Stop is meaningful only while the supervisor reports an active or degraded provider. */
    val canStop: Boolean
        get() = phase == ZygiskPhase.ACTIVE || phase == ZygiskPhase.DEGRADED

    val headline: String
        get() = when (phase) {
            ZygiskPhase.ACTIVE -> if (status.running) "Injected · monitor and daemon running" else "Injected"
            ZygiskPhase.READY -> "Ready · late-load provider selected"
            ZygiskPhase.NEEDS_PERMISSIVE -> "Needs SELinux effective permission"
            ZygiskPhase.STARTING -> "Starting · provider transaction in progress"
            ZygiskPhase.DEGRADED -> "Degraded · provider needs attention"
            ZygiskPhase.STOPPING -> "Stopping · provider teardown in progress"
            ZygiskPhase.CONFLICT -> "Conflict · more than one provider"
            ZygiskPhase.LEGACY_ONLY -> "Skipped · legacy provider only"
            ZygiskPhase.DISABLED -> "Disabled · late-load provider"
            ZygiskPhase.UNSUPPORTED -> "Unsupported · no late-load provider"
        }

    companion object {
        fun from(
            modules: List<ModuleInfo>,
            jailbreak: JailbreakState,
            selinux: SelinuxState,
            status: ZygiskStatus = ZygiskStatus(),
        ): ZygiskState {
            val late = modules.filter { it.isZygisk }
                .map { ZygiskProvider(it.id, it.version, lateLoad = true, enabled = it.enabled, removePending = it.removePending) }
            val legacy = modules.filter { it.isZygiskLegacyProvider && !it.isZygisk }
                .map { ZygiskProvider(it.id, it.version, lateLoad = false, enabled = it.enabled, removePending = it.removePending) }
            val legacyIds = legacy.map { it.id }.ifEmpty {
                jailbreak.zygiskLegacy
                    .takeIf { it.isNotBlank() && it != "0" && it != "none" && it != "-" }
                    ?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty()
            }
            // The daemon's jailbreak status can carry provider info when the module list is unavailable.
            val daemonProviders = jailbreak.zygiskProvider
                .takeIf { it.isNotBlank() && it != "none" && it != "-" }
                ?.let { listOf(it) }.orEmpty()
            val candidates = late.map { it.id }.ifEmpty { daemonProviders }
            val enabledLate = late.filter { it.enabled && !it.removePending }
            val conflict = enabledLate.size > 1 || late.size > 1 || jailbreak.zygiskConflict ||
                (jailbreak.zygiskProviders.toIntOrNull() ?: 0) > 1
            val selected = enabledLate.firstOrNull()
            val providerId = selected?.id ?: candidates.firstOrNull().orEmpty()
            val providerVersion = selected?.version
                ?: late.firstOrNull { it.id == providerId }?.version.orEmpty()
            val effectiveStatus = status.mergeFrom(jailbreak)
            val phase = when {
                conflict -> ZygiskPhase.CONFLICT
                selected == null && late.isNotEmpty() -> ZygiskPhase.DISABLED
                selected == null && legacyIds.isNotEmpty() -> ZygiskPhase.LEGACY_ONLY
                selected == null && candidates.isEmpty() -> ZygiskPhase.UNSUPPORTED
                effectiveStatus.injected -> ZygiskPhase.ACTIVE
                !selinux.effectivePermissive -> ZygiskPhase.NEEDS_PERMISSIVE
                else -> ZygiskPhase.READY
            }
            val detail = when (phase) {
                ZygiskPhase.CONFLICT ->
                    "More than one late-load Zygisk provider is enabled. Disable all but one before injection."
                ZygiskPhase.DISABLED ->
                    "A late-load Zygisk provider is installed but disabled or pending removal."
                ZygiskPhase.LEGACY_ONLY ->
                    "Legacy provider (${legacyIds.joinToString(", ")}) has no late-load.sh; KernelSU-Next late-load skips it."
                ZygiskPhase.UNSUPPORTED ->
                    "No supported Zygisk provider is installed (needs NyaZygisk late-load.sh with bin/zygisk-ptrace64/lib64, or Zygisk Next with bin/zygiskd64)."
                ZygiskPhase.NEEDS_PERMISSIVE ->
                    "Provider $providerId is present, but SELinux effective permission is not permissive for zygote. " +
                        "Start Zygisk injection to load the effective-permissive policy and run the late-load stage."
                ZygiskPhase.READY ->
                    "Provider $providerId is ready. Start Zygisk injection loads the effective-permissive policy, " +
                        "mounts the module overlay and starts the provider adapter (NyaZygisk late-load, or Zygisk Next daemon with one Zygote restart)."
                ZygiskPhase.ACTIVE ->
                    "Provider $providerId reported zygote_64_status=injected" +
                        (if (effectiveStatus.running) " with monitor/daemon running." else ".")
                ZygiskPhase.STARTING -> "srmd is running the start transaction for provider $providerId."
                ZygiskPhase.DEGRADED -> "Provider $providerId is degraded; check the monitor, daemon, Zygote and root session."
                ZygiskPhase.STOPPING -> "srmd is stopping provider $providerId."
            }
            return ZygiskState(
                phase = phase,
                providerId = providerId,
                providerVersion = providerVersion,
                providers = late + legacy,
                legacyProviders = legacyIds,
                conflict = conflict,
                selinuxEffectivePermissive = selinux.effectivePermissive,
                status = effectiveStatus,
                detail = detail,
            )
        }
    }
}

/** `zygisk-ptrace64 status` + provider module.prop/config.prop state. */
data class ZygiskStatus(
    val available: Boolean = false,
    val providerPath: String = "",
    val monitorSocket: String = "",
    val monitorStatus: String = "",
    val zygote64Status: String = "",
    val daemon64Status: String = "",
    val initAgent: String = "",
    val initTracerPid: String = "",
    val version: String = "",
    val description: String = "",
    val modulesCount: String = "",
    val rootImplementation: String = "",
    val modules: String = "",
    val zygoteMaps: Int = 0,
    val zygote64Pid: String = "",
    val zygote32Pid: String = "",
    val zygote32Status: String = "",
    val daemon32Status: String = "",
    val monitorAlive: Boolean = false,
    val daemonAlive: Boolean = false,
    val normalized: Boolean = false,
    val confirmedInjected: Boolean = false,
    val zygote32Injected: Boolean = false,
) {
    val running: Boolean
        get() = if (normalized) {
            monitorAlive && daemonAlive
        } else {
            daemon64Status.equals("running", true) || monitorStatus.equals("tracing", true)
        }
    val injected: Boolean
        get() = if (normalized) confirmedInjected else zygote64Status.equals("injected", true)

    /** Names from the provider's modules_list JSON, for status display. */
    val moduleNames: List<String>
        get() = Regex("\"name\"\\s*:\\s*\"((?:\\\\.|[^\"\\\\])*)\"")
            .findAll(modules).map { it.groupValues[1].replace("\\\"", "\"") }.toList()

    val loadedModuleCount: Int
        get() = modulesCount.toIntOrNull() ?: moduleNames.size
}

/** Fills missing probe fields from a newer `srm jailbreak status` reply. */
private fun ZygiskStatus.mergeFrom(jailbreak: JailbreakState): ZygiskStatus {
    val hasJailbreakStatus = listOf(
        jailbreak.monitorStatus, jailbreak.zygote64Status, jailbreak.daemon64Status,
        jailbreak.rootImplementation, jailbreak.modulesCount, jailbreak.initAgent,
    ).any { it.isNotBlank() }
    if (!available && !hasJailbreakStatus) return this
    return copy(
        available = true,
        monitorSocket = monitorSocket.ifBlank { jailbreak.monitorSocket },
        monitorStatus = monitorStatus.ifBlank { jailbreak.monitorStatus },
        zygote64Status = zygote64Status.ifBlank { jailbreak.zygote64Status },
        daemon64Status = daemon64Status.ifBlank { jailbreak.daemon64Status },
        initAgent = initAgent.ifBlank { jailbreak.initAgent },
        modulesCount = modulesCount.ifBlank { jailbreak.modulesCount },
        rootImplementation = rootImplementation.ifBlank { jailbreak.rootImplementation },
    )
}

/** `srm soft-reboot status`: module/services-only restart job state. */
data class SoftRestartStatus(
    val available: Boolean = false,
    val job: String = "",
    val state: String = "idle",
    val step: String = "",
    val ok: Boolean = false,
    val error: String = "",
    val detail: String = "",
) {
    val running: Boolean get() = state == "running"
    val failed: Boolean get() = state == "failed"
    val complete: Boolean get() = state == "complete"
}

/** `srm bpf-diag status`: read-only tracepoint + perf ring diagnostic. */
data class BpfDiagState(
    val available: Boolean = false,
    val state: String = "stopped",
    val pid: Int = -1,
    val samples: Long = 0,
    val matches: Long = 0,
    val lastSyscall: Long = 0,
    val lastPid: Int = 0,
    val lastTid: Int = 0,
    val lastComm: String = "",
    val error: String = "",
    val helperPresent: Boolean = false,
) {
    val running: Boolean get() = state == "running"
    val failed: Boolean get() = state == "error"
}

/** Settings persisted in SharedPreferences; the codec is host-testable. */
data class ManagerSettings(
    val useDirectGateway: Boolean = true,
    val autoCloseMinutes: Int = 5,
    val auditRetentionDays: Int = 7,
)

object SettingsCodec {
    const val KEY_USE_DIRECT_GATEWAY = "use_direct_gateway"
    const val KEY_AUTO_CLOSE_MINUTES = "auto_close_minutes"
    const val KEY_AUDIT_RETENTION_DAYS = "audit_retention_days"

    val DEFAULTS = ManagerSettings()

    fun encode(settings: ManagerSettings): Map<String, String> = mapOf(
        KEY_USE_DIRECT_GATEWAY to settings.useDirectGateway.toString(),
        KEY_AUTO_CLOSE_MINUTES to settings.autoCloseMinutes.toString(),
        KEY_AUDIT_RETENTION_DAYS to settings.auditRetentionDays.toString(),
    )

    /** Strict validation for values read from a backup; local reads remain lenient. */
    fun backupValuesValid(values: Map<String, String>): Boolean {
        val allowed = setOf(KEY_USE_DIRECT_GATEWAY, KEY_AUTO_CLOSE_MINUTES, KEY_AUDIT_RETENTION_DAYS)
        if (values.keys.any { it !in allowed }) return false
        values[KEY_USE_DIRECT_GATEWAY]?.let { if (it.toBooleanStrictOrNull() == null) return false }
        values[KEY_AUTO_CLOSE_MINUTES]?.let {
            val minutes = it.toIntOrNull() ?: return false
            if (minutes !in 0..120) return false
        }
        values[KEY_AUDIT_RETENTION_DAYS]?.let {
            val days = it.toIntOrNull() ?: return false
            if (days !in 1..365) return false
        }
        return true
    }

    /** Unknown or malformed values fall back to the default, never crash. */
    fun decode(values: Map<String, String?>): ManagerSettings {
        val useDirectGateway = values[KEY_USE_DIRECT_GATEWAY]?.toBooleanStrictOrNull() ?: DEFAULTS.useDirectGateway
        val autoClose = values[KEY_AUTO_CLOSE_MINUTES]?.toIntOrNull()
            ?.coerceIn(0, 120) ?: DEFAULTS.autoCloseMinutes
        val retention = values[KEY_AUDIT_RETENTION_DAYS]?.toIntOrNull()
            ?.coerceIn(1, 365) ?: DEFAULTS.auditRetentionDays
        return ManagerSettings(useDirectGateway, autoClose, retention)
    }
}

/** User-facing text for a page that has no live service. */
object ServiceText {
    fun headline(state: ServiceState): String = when (state) {
        ServiceState.READY -> "Root service running"
        ServiceState.DOWN -> "Root service not running"
        ServiceState.GATEWAY_UNAVAILABLE -> "Direct root gateway unavailable"
        ServiceState.SHIZUKU_UNAVAILABLE -> "Shizuku unavailable"
        ServiceState.PERMISSION_REQUIRED -> "Shizuku permission required"
        ServiceState.VERIFICATION_FAILED -> "Harness verification failed"
        ServiceState.DENIED -> "Authentication refused"
    }

    fun detail(state: ServiceState, raw: String): String = when (state) {
        ServiceState.READY -> raw
        ServiceState.DOWN ->
            "srmd is not listening. Retry starts it through the GhostLock shell; arm the session if the start fails."
        ServiceState.GATEWAY_UNAVAILABLE ->
            "The GhostLock uid 0 gateway is not available. Do not start a second chain; return after the gateway is installed."
        ServiceState.SHIZUKU_UNAVAILABLE ->
            "Shizuku is not running or not installed. Start Shizuku, then retry."
        ServiceState.PERMISSION_REQUIRED ->
            "Grant PhantomSU access in Shizuku, then retry."
        ServiceState.VERIFICATION_FAILED ->
            raw.ifBlank { "The packaged SRM harness failed its integrity check. Reinstall the Manager." }
        ServiceState.DENIED -> "srmd refused the shared token: restart srmd and retry."
    }
}
