package com.srm.manager.data

/**
 * Stable feature-availability classification for the Manager UI and redacted
 * diagnostics archive. Kernel-backed capabilities stay explicitly unsupported
 * instead of being simulated or shown as if they were enforced.
 */
internal enum class FeatureAvailability(val key: String, val supported: Boolean) {
    ROOT_GRANT("root_grant", true),
    MODULE_MANAGEMENT("module_management", true),
    MODULE_SERVICE_RELOAD("module_service_reload", true),
    WEBUI_DOWNLOAD("webui_download", true),
    ROOT_PROFILES("root_profiles", true),
    KERNEL_PROFILES("kernel_profiles", false),
    LIVE_SELINUX_POLICY("live_selinux_policy", false),
    KERNEL_FEATURES("kernel_features", false),
    SECONDARY_USERS("secondary_users", false),
    USERSPACE_REBOOT("userspace_reboot", false),
}

internal fun featureAvailabilityArchiveLines(
    reloadState: String? = null,
): List<String> = FeatureAvailability.entries.map { feature ->
    val status = if (feature.supported) "supported" else "unsupported"
    if (feature == FeatureAvailability.MODULE_SERVICE_RELOAD && !reloadState.isNullOrBlank()) {
        "${feature.key}=$status state=${reloadState.lowercase()}"
    } else {
        "${feature.key}=$status"
    }
}
