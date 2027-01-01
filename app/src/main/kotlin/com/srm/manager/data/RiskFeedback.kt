package com.srm.manager.data

/**
 * What the Manager can observe about the install risk scanner through the
 * existing `ksud module risk status` command. This is protection status only;
 * it never classifies a package as safe or scanned.
 */
enum class RiskProtectionState {
    ENABLED, DISABLED, UNKNOWN
}

/** Parses the compiled `ksud module risk status` reply (`Enabled`/`Disabled`). */
internal fun parseRiskProtectionStatus(raw: String): RiskProtectionState =
    when (raw.trim().lineSequence().firstOrNull { it.isNotBlank() }?.trim()) {
        "Enabled" -> RiskProtectionState.ENABLED
        "Disabled" -> RiskProtectionState.DISABLED
        else -> RiskProtectionState.UNKNOWN
    }

/**
 * Final install outcomes that the current synchronous gateway can report. The
 * live "scan in progress" and "waiting for physical confirmation" states need a
 * streaming contract and are not inferred here.
 */
enum class InstallRiskOutcome {
    COMPLETE,
    COMPLETE_CONFIRMED,
    BLOCKED,
    EXPIRED,
    FAILED,
}

/** Classifies a completed install result without treating unknown output as success. */
internal fun classifyInstallRiskOutcome(exit: Int, stdout: String, stderr: String): InstallRiskOutcome {
    val text = buildString {
        append(stdout)
        if (isNotEmpty() && stderr.isNotBlank()) append('\n')
        append(stderr)
    }
    // Risk markers win over the exit code so an expired or blocked result can
    // never be reported as a completed install, even with inconsistent output.
    return when {
        text.contains("Permission confirmation timed out") || text.contains("Installation Stopped") ->
            InstallRiskOutcome.EXPIRED
        text.contains("Risk scan failed") -> InstallRiskOutcome.FAILED
        text.contains("Installation Blocked") -> InstallRiskOutcome.BLOCKED
        exit == 0 && text.contains("Installation allowed after user confirmation.") ->
            InstallRiskOutcome.COMPLETE_CONFIRMED
        exit == 0 -> InstallRiskOutcome.COMPLETE
        else -> InstallRiskOutcome.FAILED
    }
}

/** True only for a completed install; scanner failure markers win over exit 0. */
internal fun installResultSucceeded(result: CommandResult): Boolean =
    classifyInstallRiskOutcome(result.exit, result.stdout, result.stderr) in setOf(
        InstallRiskOutcome.COMPLETE,
        InstallRiskOutcome.COMPLETE_CONFIRMED,
    )

/** Extracts the scanner reason line for display without inventing one. */
internal fun extractRiskReason(raw: String): String? {
    val line = raw.lineSequence()
        .map { it.trim().trim('│', '┌', '└', '─').trim() }
        .firstOrNull { it.startsWith("Reason:") }
        ?: return null
    return line.removePrefix("Reason:").trim().takeIf { it.isNotEmpty() }
}

/**
 * Guard for one explicit downloaded-update handoff. The review is consumed once;
 * repeated taps and late callbacks cannot trigger a second install.
 */
internal class SingleUpdateHandoff {
    private var consumed = false

    fun consume(): Boolean {
        if (consumed) return false
        consumed = true
        return true
    }
}
