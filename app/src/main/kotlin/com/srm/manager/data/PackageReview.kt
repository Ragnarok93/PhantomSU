package com.srm.manager.data

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.util.zip.ZipFile

internal enum class PackageProvenanceKind {
    LOCAL_FILE, CATALOG;

    val label: String
        get() = when (this) {
            LOCAL_FILE -> "Local file"
            CATALOG -> "Repository catalog"
        }
}

internal data class PackageProvenance(
    val kind: PackageProvenanceKind,
    val label: String,
    val sourceUrl: String? = null,
    val expectedModuleId: String? = null,
)

internal enum class VersionChange {
    NEW_INSTALL, UPGRADE, DOWNGRADE, SAME_VERSION, UNKNOWN;

    val label: String
        get() = when (this) {
            NEW_INSTALL -> "New installation"
            UPGRADE -> "Upgrade"
            DOWNGRADE -> "Older than installed version"
            SAME_VERSION -> "Same version as installed"
            UNKNOWN -> "Version change unknown"
        }
}

/**
 * One review model for local and catalog packages. A structurally valid ZIP is
 * only a precondition for installation; it never implies trust.
 */
internal data class PackageReview(
    val provenance: PackageProvenance,
    val archiveName: String,
    val archiveBytes: Long,
    val computedSha256: String,
    var digestExpected: String? = null,
    val moduleId: String? = null,
    val moduleName: String? = null,
    val moduleVersion: String? = null,
    val moduleVersionCode: Int = 0,
    val installedVersion: String? = null,
    val installedVersionCode: Int? = null,
    val versionChange: VersionChange = VersionChange.UNKNOWN,
    val riskReasons: List<String> = emptyList(),
    val unknownEvidence: List<String> = emptyList(),
    val blockingReasons: List<String> = emptyList(),
    val warnings: List<String> = emptyList(),
) {
    val digestAvailable: Boolean get() = !digestExpected.isNullOrBlank()
    val confirmEnabled: Boolean get() = blockingReasons.isEmpty()

    val statusLabel: String
        get() = if (confirmEnabled) "Ready for explicit confirmation" else "Installation blocked"
}

private const val MAX_MODULE_PROP_BYTES = 64 * 1024
private val moduleIdPattern = Regex("^[A-Za-z0-9][A-Za-z0-9._-]*$")

private fun sha256(file: File): String {
    val digest = MessageDigest.getInstance("SHA-256")
    file.inputStream().use { input ->
        val buffer = ByteArray(16 * 1024)
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            if (read > 0) digest.update(buffer, 0, read)
        }
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
}

private fun parseModuleProp(text: String): Map<String, String> {
    val values = linkedMapOf<String, String>()
    text.lineSequence().forEach { raw ->
        val line = raw.trim()
        if (line.isEmpty() || line.startsWith("#")) return@forEach
        val separator = line.indexOf('=')
        if (separator <= 0) return@forEach
        val key = line.substring(0, separator).trim()
        val value = line.substring(separator + 1).trim()
        if (key.isNotEmpty()) values[key] = value
    }
    return values
}

private fun readModuleProp(file: File): Pair<String?, String?> {
    return try {
        ZipFile(file).use { zip ->
            val entry = zip.getEntry("module.prop")
                ?: return "The archive has no module.prop at its root." to null
            if (entry.isDirectory) return "module.prop is a directory, not a file." to null
            if (entry.size > MAX_MODULE_PROP_BYTES) return "module.prop exceeds 64 KiB." to null
            val bytes = zip.getInputStream(entry).use { input ->
                val out = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(4096)
                var total = 0
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    total += read
                    if (total > MAX_MODULE_PROP_BYTES) return "module.prop exceeds 64 KiB." to null
                    out.write(buffer, 0, read)
                }
                out.toByteArray()
            }
            val text = bytes.toString(Charsets.UTF_8)
            null to text
        }
    } catch (_: IOException) {
        "Invalid ZIP archive." to null
    } catch (_: RuntimeException) {
        "Invalid ZIP archive." to null
    }
}

/**
 * Validates and describes one package without trusting it. The file is not
 * modified, extracted or executed.
 */
internal fun reviewModulePackage(
    file: File,
    provenance: PackageProvenance,
    installed: List<ModuleInfo>,
    installedVersionCode: Int? = null,
    expectedDigest: String? = null,
): PackageReview {
    val archiveBytes = file.length().takeIf { it >= 0L } ?: 0L
    val digest = runCatching { sha256(file) }.getOrNull().orEmpty()
    val blocking = mutableListOf<String>()
    val warnings = mutableListOf<String>()
    val risk = mutableListOf<String>()
    val unknown = mutableListOf<String>()

    risk += "Structural check only: a valid ZIP archive is not proof that this package is safe or trusted."
    risk += "Installing a module can execute scripts as root (including customize.sh, action.sh and service scripts). " +
        "Review the source and the files before confirming."
    risk += "No package signature or verified publisher identity is available."
    when (provenance.kind) {
        PackageProvenanceKind.LOCAL_FILE ->
            risk += "Local provenance is unknown: the archive is only the file selected on this device."
        PackageProvenanceKind.CATALOG ->
            risk += "Catalog provenance: ${provenance.label}. The repository owner and catalog index control " +
                "the archive and its metadata; neither is a trust verdict."
    }
    if (!digest.isEmpty()) {
        if (expectedDigest.isNullOrBlank()) {
            unknown += "Expected digest: not provided by the source. Computed SHA-256 is shown for record only."
        } else if (!expectedDigest.equals(digest, ignoreCase = true)) {
            blocking += "Archive digest does not match the expected SHA-256."
        }
    } else {
        blocking += "Could not compute the archive SHA-256."
    }

    val validationError = runCatching {
        file.inputStream().use { input -> ModuleZipValidator.validate(input) }
    }.getOrElse { "Could not read the archive." }
    if (validationError != null) {
        blocking += validationError
    }

    var moduleId: String? = null
    var moduleName: String? = null
    var moduleVersion: String? = null
    var moduleVersionCode = 0
    var versionChange = VersionChange.UNKNOWN

    if (validationError == null) {
        run {
            val (error, text) = readModuleProp(file)
            if (error != null || text == null) {
                blocking += error ?: "Could not read module.prop."
            } else {
                    val props = parseModuleProp(text)
                    val id = props["id"].orEmpty()
                    when {
                        id.isEmpty() -> blocking += "module.prop has no module id."
                        id.length > 128 || !moduleIdPattern.matches(id) ->
                            blocking += "module.prop has an invalid module id: $id."
                        else -> moduleId = id
                    }
                    val rawCode = props["versionCode"].orEmpty()
                    if (rawCode.isNotEmpty()) {
                        val code = rawCode.toIntOrNull()
                        if (code == null || code < 0) {
                            blocking += "module.prop has an invalid versionCode."
                        } else {
                            moduleVersionCode = code
                        }
                    }
                    moduleName = props["name"]?.takeIf { it.isNotBlank() }
                    moduleVersion = props["version"]?.takeIf { it.isNotBlank() }
                    if (provenance.expectedModuleId != null && moduleId != null &&
                        !moduleId.equals(provenance.expectedModuleId, ignoreCase = true)
                    ) {
                        blocking += "Archive module id $moduleId does not match catalog module id " +
                            "${provenance.expectedModuleId}."
                    }
                    val current = moduleId?.let { idValue ->
                        installed.firstOrNull { it.id.equals(idValue, ignoreCase = true) }
                    }
                    if (current != null && moduleId != null) {
                        versionChange = when {
                            installedVersionCode != null && moduleVersionCode > 0 ->
                                when {
                                    moduleVersionCode > installedVersionCode -> VersionChange.UPGRADE
                                    moduleVersionCode < installedVersionCode -> VersionChange.DOWNGRADE
                                    else -> VersionChange.SAME_VERSION
                                }
                            moduleVersion.isNullOrBlank() || current.version.isBlank() -> VersionChange.UNKNOWN
                            else -> {
                                val compared = compareVersionNames(moduleVersion, current.version)
                                when {
                                    compared > 0 -> VersionChange.UPGRADE
                                    compared < 0 -> VersionChange.DOWNGRADE
                                    else -> VersionChange.SAME_VERSION
                                }
                            }
                        }
                        if (versionChange == VersionChange.DOWNGRADE) {
                            warnings += "This archive is older than the installed version " +
                                "(${current.version} to ${moduleVersion ?: "unknown"})."
                        }
                        if (installedVersionCode == null) {
                            unknown += "Installed versionCode: unavailable; version comparison uses version names only."
                        }
                    } else if (moduleId != null) {
                        versionChange = VersionChange.NEW_INSTALL
                    }
            }
        }
    }
    unknown += "Publisher identity: unavailable."
    unknown += "Device compatibility: not verified for this device."
    if (moduleVersionCode > 0 && installedVersionCode == null) {
        unknown += "Installed versionCode: unavailable; the archive reports versionCode $moduleVersionCode."
    }

    return PackageReview(
        provenance = provenance,
        archiveName = file.name,
        archiveBytes = archiveBytes,
        computedSha256 = digest,
        digestExpected = expectedDigest?.takeIf { it.isNotBlank() },
        moduleId = moduleId,
        moduleName = moduleName,
        moduleVersion = moduleVersion,
        moduleVersionCode = moduleVersionCode,
        installedVersion = installed.firstOrNull {
            moduleId != null && it.id.equals(moduleId, ignoreCase = true)
        }?.version,
        installedVersionCode = installedVersionCode,
        versionChange = versionChange,
        riskReasons = risk,
        unknownEvidence = unknown.distinct(),
        blockingReasons = blocking,
        warnings = warnings,
    )
}

/**
 * Copies a selected stream into cache storage with the same size limit as the
 * installer validator, reviews it, and removes the temporary copy.
 */
internal fun prepareLocalPackageReview(
    input: InputStream,
    cacheDir: File,
    displayName: String,
    installed: List<ModuleInfo>,
): PackageReview {
    if (cacheDir.exists() && !cacheDir.isDirectory) throw IOException("Cache path is not a directory.")
    if (!cacheDir.exists() && !cacheDir.mkdirs()) throw IOException("Could not create review storage.")
    val temp = File.createTempFile("phantom-review-", ".zip", cacheDir)
    try {
        var bytes = 0L
        FileOutputStream(temp).use { output ->
            input.use { source ->
                val buffer = ByteArray(16 * 1024)
                while (true) {
                    val read = source.read(buffer)
                    if (read < 0) break
                    if (read == 0) continue
                    bytes += read
                    if (bytes > ModuleZipValidator.MAX_ARCHIVE_BYTES) {
                        throw IllegalArgumentException("Archive exceeds 128 MiB.")
                    }
                    output.write(buffer, 0, read)
                }
            }
        }
        if (bytes == 0L) throw IllegalArgumentException("Archive is empty.")
        return reviewModulePackage(
            file = temp,
            provenance = PackageProvenance(PackageProvenanceKind.LOCAL_FILE, displayName),
            installed = installed,
        ).copy(archiveName = displayName)
    } finally {
        temp.delete()
    }
}
