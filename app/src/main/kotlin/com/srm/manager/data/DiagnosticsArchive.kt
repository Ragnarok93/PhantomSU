package com.srm.manager.data

/** Redacted, shareable diagnostics preview that works even while the service is offline. */
internal object DiagnosticsArchive {
    private val PACKAGE = Regex("\\b[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+){2,}\\b")
    private val EMAIL = Regex("\\b[\\w.+-]+@[\\w.-]+\\.[A-Za-z]{2,}\\b")
    private val LONG_HEX = Regex("\\b[0-9a-fA-F]{24,}\\b")
    private val BEARER = Regex("(?i)\\bBearer\\s+[A-Za-z0-9._~+/=-]+")
    private val SECRET_ASSIGNMENT = Regex(
        "(?i)\\b(token|secret|password|passwd|authorization|session|api[_-]?key|credential|android_id|serial|imei|mac)\\s*[=:]\\s*[^\\s,;]+",
    )

    fun redact(text: String): String = text.lineSequence().joinToString("\n") { line ->
        line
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
        if (managerConfig.isEmpty()) {
            appendLine("configuration=unavailable")
        } else {
            managerConfig.toSortedMap().forEach { (key, value) ->
                if (key.length <= 64 && value.length <= 128) appendLine("${redact(key)}=${redact(value)}")
            }
        }
        appendLine()
        appendLine("[Dependencies]")
        if (dependencies.isEmpty()) {
            appendLine("dependencies=not reported")
        } else {
            dependencies.toSortedMap().forEach { (key, value) ->
                if (key.length <= 64 && value.length <= 128) appendLine("${redact(key)}=${redact(value)}")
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
            logs.takeLast(50).forEach { appendLine(redact(it).take(500)) }
        }
    }
}
