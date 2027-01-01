package com.srm.manager.data

/** Redacted, shareable diagnostics preview that works even while the service is offline. */
internal object DiagnosticsArchive {
    const val MAX_LOGS = 50

    // Only fields the diagnostics screen deliberately publishes belong in this report.
    private val CONFIG_FIELDS = setOf(
        "theme_mode", "navigation_style", "dynamic_colors", "amoled", "language",
        "webui_debug_logging", "manager_lock_enabled", "relock_seconds",
    )
    private val DEPENDENCY_FIELDS = setOf("service", "catalog_supported", "module_inventory")

    private val PACKAGE = Regex("\\b[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+\\b")
    private val EMAIL = Regex("\\b[\\w.+-]+@[\\w.-]+\\.[A-Za-z]{2,}\\b")
    private val LONG_HEX = Regex("\\b[0-9a-fA-F]{24,}\\b")
    private val BEARER = Regex("(?i)\\bBearer\\s+[A-Za-z0-9._~+/=-]+")
    private val AUTH_HEADER = Regex("""(?i)\b(?:proxy-)?authorization\s*:\s*.*""")
    private val QUOTED_SECRET = Regex(
        """(?i)["']?\b(?:[\w-]{1,40}[_-])?(?:token|secret|password|passwd|authorization|session|api[_-]?key|credential|android_id|serial|imei|mac)["']?\s*[=:]\s*["'].*""",
    )
    private val SECRET_ASSIGNMENT = Regex(
        "(?i)\\b((?:access[_-]?|refresh[_-]?|auth[_-]?)?token|secret|password|passwd|authorization|session|api[_-]?key|credential|android_id|serial|imei|mac)\\s*[=:]\\s*[^\\s,;]+",
    )

    fun redact(text: String): String = text.lineSequence().joinToString("\n") { line ->
        line
            .replace(AUTH_HEADER, "Authorization <redacted-token>")
            .replace(QUOTED_SECRET, "<redacted>")
            .replace(BEARER, "Bearer <redacted-token>")
            .replace(SECRET_ASSIGNMENT, "$1=<redacted>")
            .replace(EMAIL, "<redacted-email>")
            .replace(LONG_HEX, "<redacted-token>")
            .replace(PACKAGE, "<redacted-package>")
    }

    fun build(
        appVersion: String,
        appVersionCode: Int,
        deviceModel: String,
        androidRelease: String,
        sdkInt: Int,
        snapshot: ManagerSnapshot,
        catalogSupported: Boolean,
        logs: List<String> = emptyList(),
        managerConfig: Map<String, String> = emptyMap(),
        dependencies: Map<String, String> = emptyMap(),
    ): String = buildString {
        appendLine("PhantomSU diagnostics archive v1 (redacted by default)")
        appendLine()
        appendLine("[Build]")
        appendLine("app.version=$appVersion")
        appendLine("app.versionCode=$appVersionCode")
        appendLine("backend=SRM userspace service")
        appendLine()
        appendLine("[Device]")
        appendLine("model=${redact(deviceModel)}")
        appendLine("android=${redact(androidRelease)} (SDK $sdkInt)")
        appendLine("kernel=${redact(snapshot.kernel.release ?: "unavailable")}")
        appendLine("catalogSupported=$catalogSupported")
        appendLine()
        appendLine("[Service]")
        appendLine("state=${snapshot.service.name}")
        appendLine("headline=${ServiceText.headline(snapshot.service)}")
        if (snapshot.serviceDown) {
            appendLine("detail=${redact(ServiceText.detail(snapshot.service, snapshot.serviceDetail))}")
        }
        appendLine("sessionLive=${snapshot.sessionLive}")
        appendLine("sessionPidPresent=${snapshot.sessionPid.isNotBlank()}")
        appendLine("actorUidPresent=${snapshot.actorUid >= 0}")
        appendLine()
        appendLine("[Manager configuration]")
        val config = managerConfig.filterKeys { it in CONFIG_FIELDS }
        if (config.isEmpty()) {
            appendLine("configuration=unavailable")
        } else {
            config.toSortedMap().forEach { (key, value) ->
                if (value.length <= 128 && value.none { it.isISOControl() }) appendLine("$key=${redact(value)}")
            }
        }
        appendLine()
        appendLine("[Dependencies]")
        val reported = dependencies.filterKeys { it in DEPENDENCY_FIELDS }
        if (reported.isEmpty()) {
            appendLine("dependencies=not reported")
        } else {
            reported.toSortedMap().forEach { (key, value) ->
                if (value.length <= 128 && value.none { it.isISOControl() }) appendLine("$key=${redact(value)}")
            }
        }
        appendLine()
        appendLine("[Capabilities]")
        appendLine("selinux=${redact(snapshot.selinux)}")
        appendLine("selinux.effectivePermissive=${snapshot.selinuxState.effectivePermissive}")
        appendLine("jailbreak.available=${snapshot.jailbreak.available}")
        appendLine("jailbreak.active=${snapshot.jailbreak.active}")
        appendLine("jailbreak.overlay=${snapshot.jailbreak.overlay}")
        appendLine("zygisk.phase=${snapshot.zygisk.phase.name}")
        appendLine("zygisk.detail=${redact(snapshot.zygisk.detail)}")
        appendLine("bpf.running=${snapshot.bpfDiag.running}")
        appendLine("probe.refused=${snapshot.probe?.refused}")
        appendLine()
        appendLine("[Feature availability]")
        featureAvailabilityArchiveLines(snapshot.softRestart.state).forEach { appendLine(it) }
        appendLine()
        appendLine("[Inventory counts]")
        appendLine("sessions=${snapshot.sessions.size}")
        appendLine("modules=${snapshot.modules.size} enabled=${snapshot.modules.count { it.enabled }} " +
            "removePending=${snapshot.modules.count { it.removePending }}")
        appendLine("policyRules=${snapshot.policy.size} grants=${snapshot.authorized.size} vetoes=${snapshot.vetoes.size}")
        appendLine("pendingRequests=${snapshot.requests.size}")
        appendLine("auditEntriesLoaded=${snapshot.audit.size} (bounded recent view)")
        appendLine("kernelModules=${snapshot.kernel.modules?.size ?: -1} (-1 means unavailable)")
        appendLine()
        appendLine("[Pending operations]")
        appendLine("requests=${snapshot.requests.size}")
        appendLine("pendingModuleRemovals=${snapshot.modules.count { it.removePending }}")
        appendLine("sessionInactive=${!snapshot.sessionLive}")
        appendLine()
        appendLine("[Errors]")
        appendLine("moduleError=${redact(snapshot.moduleError ?: "none")}")
        appendLine("serviceError=${redact(if (snapshot.serviceDown) snapshot.serviceDetail.ifBlank { "none" } else "none")}")
        if (logs.isNotEmpty()) {
            appendLine()
            appendLine("[Recent logs]")
            logs.takeLast(MAX_LOGS).forEach { entry ->
                appendLine(redact(entry).replace('\n', ' ').take(500))
            }
        }
    }
}
