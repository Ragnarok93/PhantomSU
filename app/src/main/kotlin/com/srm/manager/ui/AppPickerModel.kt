package com.srm.manager.ui

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import java.util.concurrent.CancellationException

/**
 * One installed package as the picker sees it. Identity is Android user 0 plus
 * the package name, so two packages with the same label stay separate rows.
 */
internal data class InstalledApp(
    val packageName: String,
    val label: String?,
    val uid: Int,
    val enabled: Boolean,
    val system: Boolean,
    val sharedUidPackages: List<String> = emptyList(),
) {
    val displayName: String
        get() = label?.trim().orEmpty().ifEmpty { packageName }

    /** Stable identity: this backend only manages Android user 0. */
    val identity: String get() = "0:$packageName"

    val sharesUid: Boolean get() = sharedUidPackages.size > 1
}

/** Raw metadata read from a package source (Android PackageManager or a test fake). */
internal data class RawInstalledPackage(
    val packageName: String,
    val label: String?,
    val uid: Int,
    val enabled: Boolean = true,
    val system: Boolean = false,
    val packagesForUid: List<String> = listOf(packageName),
)

internal fun interface AppPackageSource {
    fun readInstalledPackages(): List<RawInstalledPackage>
}

internal sealed interface AppDiscovery {
    data class Ready(
        val apps: List<InstalledApp>,
        val excludedDisabled: Int = 0,
        val excludedUnsupportedUid: Int = 0,
        val excludedSelf: Int = 0,
    ) : AppDiscovery

    data class Failed(val message: String) : AppDiscovery
}

internal const val APP_PICKER_LOAD_ERROR =
    "Could not read installed apps. Check package access and try again."

internal fun discoverInstalledApps(source: AppPackageSource, callerUid: Int): AppDiscovery {
    val raw = try {
        source.readInstalledPackages()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        return AppDiscovery.Failed(APP_PICKER_LOAD_ERROR)
    }
    var disabled = 0
    var unsupported = 0
    var self = 0
    val eligible = raw
        .distinctBy { it.packageName }
        .mapNotNull { entry ->
            if (entry.packageName.isBlank()) return@mapNotNull null
            // Keep the existing profile: ordinary app UIDs only (not system,
            // isolated, or app-zygote UIDs), never the Manager's own UID.
            if (entry.uid !in 10000..19999) {
                unsupported++
                return@mapNotNull null
            }
            if (entry.uid == callerUid) {
                self++
                return@mapNotNull null
            }
            if (!entry.enabled) {
                disabled++
                return@mapNotNull null
            }
            val uidPackages = (entry.packagesForUid + entry.packageName)
                .filter { it.isNotBlank() }
                .distinct()
                .sorted()
            InstalledApp(
                packageName = entry.packageName,
                label = entry.label?.trim()?.takeIf { it.isNotEmpty() },
                uid = entry.uid,
                enabled = true,
                system = entry.system,
                sharedUidPackages = uidPackages,
            )
        }
        .sortedWith(compareBy({ it.displayName.lowercase() }, { it.packageName }))
    return AppDiscovery.Ready(eligible, disabled, unsupported, self)
}

internal data class AppPickerFilter(
    val query: String = "",
    val showSystem: Boolean = false,
) {
    val active: Boolean get() = query.isNotBlank() || showSystem
    val description: String
        get() = listOfNotNull(
            query.trim().takeIf { it.isNotEmpty() }?.let { "Search \"$it\"" },
            "Showing system apps".takeIf { showSystem },
        ).joinToString(" · ").ifEmpty { "No filters" }

    fun reset(): AppPickerFilter = AppPickerFilter()
}

internal fun filterInstalledApps(
    apps: List<InstalledApp>,
    query: String,
    showSystem: Boolean,
): List<InstalledApp> {
    val needle = query.trim()
    return apps.filter { app ->
        (showSystem || !app.system) &&
            (needle.isEmpty() ||
                app.displayName.contains(needle, ignoreCase = true) ||
                app.packageName.contains(needle, ignoreCase = true) ||
                app.uid.toString().contains(needle))
    }
}

/** Android PackageManager source. Uses normal app visibility (QUERY_ALL_PACKAGES). */
internal class AndroidAppPackageSource(context: Context) : AppPackageSource {
    private val appContext = context.applicationContext
    private val pm: PackageManager get() = appContext.packageManager

    @Suppress("DEPRECATION")
    override fun readInstalledPackages(): List<RawInstalledPackage> =
        pm.getInstalledApplications(0).map { info ->
            val state = runCatching { pm.getApplicationEnabledSetting(info.packageName) }
                .getOrDefault(PackageManager.COMPONENT_ENABLED_STATE_DEFAULT)
            val disabledState = state == PackageManager.COMPONENT_ENABLED_STATE_DISABLED ||
                state == PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER ||
                state == PackageManager.COMPONENT_ENABLED_STATE_DISABLED_UNTIL_USED
            val label = runCatching { info.loadLabel(pm).toString() }.getOrNull()
            val packages = runCatching { pm.getPackagesForUid(info.uid)?.toList() }
                .getOrNull()
                ?: listOf(info.packageName)
            RawInstalledPackage(
                packageName = info.packageName,
                label = label,
                uid = info.uid,
                enabled = info.enabled && !disabledState,
                system = info.flags and ApplicationInfo.FLAG_SYSTEM != 0 ||
                    info.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP != 0,
                packagesForUid = packages,
            )
        }
}
