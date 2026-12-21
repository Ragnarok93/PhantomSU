package com.srm.manager.data

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.util.zip.ZipFile

internal enum class PackageProvenanceKind {
    LOCAL_FILE, CATALOG
}

internal data class PackageProvenance(
    val kind: PackageProvenanceKind,
    val label: String,
    val sourceUrl: String? = null,
    val expectedModuleId: String? = null,
)

internal enum class VersionChange {
    NEW_INSTALL, UPGRADE, DOWNGRADE, SAME_VERSION, UNKNOWN
}

internal enum class PackageRisk {
    STRUCTURAL_ONLY,
    ROOT_SCRIPTS,
    NO_PUBLISHER_SIGNATURE,
    LOCAL_PROVENANCE,
    CATALOG_PROVENANCE,
}

internal enum class PackageUnknownEvidence {
    EXPECTED_DIGEST_NOT_PROVIDED,
    PUBLISHER_IDENTITY_UNAVAILABLE,
    DEVICE_COMPATIBILITY_UNVERIFIED,
    INSTALLED_VERSION_CODE_UNAVAILABLE,
    ARCHIVE_VERSION_CODE_AVAILABLE,
}

internal sealed interface ModulePropProblem {
    data object MissingProp : ModulePropProblem
    data object PropIsDirectory : ModulePropProblem
    data object PropTooLarge : ModulePropProblem
    data object NoModuleId : ModulePropProblem
    data class InvalidModuleId(val id: String) : ModulePropProblem
    data object InvalidVersionCode : ModulePropProblem
    data class CatalogIdMismatch(val moduleId: String, val expectedModuleId: String) : ModulePropProblem
}

internal sealed interface PackageBlockingReason {
    data object DigestMismatch : PackageBlockingReason
    data object DigestUnavailable : PackageBlockingReason
    data class Archive(val problem: ZipValidationProblem) : PackageBlockingReason
    data class ModuleProp(val problem: ModulePropProblem) : PackageBlockingReason
    data object ArchiveUnreadable : PackageBlockingReason
}

internal sealed interface PackageWarning {
    data class Downgrade(val installedVersion: String, val archiveVersion: String?) : PackageWarning
}

enum class LocalPackageError {
    CACHE_NOT_DIRECTORY,
    REVIEW_STORAGE_UNAVAILABLE,
    ARCHIVE_TOO_LARGE,
    ARCHIVE_EMPTY,
}

internal class LocalPackageException(val error: LocalPackageError) : IOException(error.name)

/**
 * One review model for local and catalog packages. A structurally valid ZIP is
 * only a precondition for installation; it never implies trust. Reasons are
 * structured so the UI can localize them without changing review decisions.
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
    val riskReasons: List<PackageRisk> = emptyList(),
    val unknownEvidence: List<PackageUnknownEvidence> = emptyList(),
    val blockingReasons: List<PackageBlockingReason> = emptyList(),
    val warnings: List<PackageWarning> = emptyList(),
) {
    val digestAvailable: Boolean get() = !digestExpected.isNullOrBlank()
    val confirmEnabled: Boolean get() = blockingReasons.isEmpty()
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

private sealed interface PropRead {
    data class Ok(val text: String) : PropRead
    data class Failed(val reason: PackageBlockingReason) : PropRead
}

private fun readModuleProp(file: File): PropRead {
    return try {
        ZipFile(file).use { zip ->
            val entry = zip.getEntry("module.prop")
                ?: return PropRead.Failed(PackageBlockingReason.ModuleProp(ModulePropProblem.MissingProp))
            if (entry.isDirectory) {
                return PropRead.Failed(PackageBlockingReason.ModuleProp(ModulePropProblem.PropIsDirectory))
            }
            if (entry.size > MAX_MODULE_PROP_BYTES) {
                return PropRead.Failed(PackageBlockingReason.ModuleProp(ModulePropProblem.PropTooLarge))
            }
            val bytes = zip.getInputStream(entry).use { input ->
                val out = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(4096)
                var total = 0
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    total += read
                    if (total > MAX_MODULE_PROP_BYTES) {
                        return PropRead.Failed(PackageBlockingReason.ModuleProp(ModulePropProblem.PropTooLarge))
                    }
                    out.write(buffer, 0, read)
                }
                out.toByteArray()
            }
            PropRead.Ok(bytes.toString(Charsets.UTF_8))
        }
    } catch (_: IOException) {
        PropRead.Failed(PackageBlockingReason.Archive(ZipValidationProblem.InvalidZip))
    } catch (_: RuntimeException) {
        PropRead.Failed(PackageBlockingReason.Archive(ZipValidationProblem.InvalidZip))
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
    val blocking = mutableListOf<PackageBlockingReason>()
    val warnings = mutableListOf<PackageWarning>()
    val risk = mutableListOf<PackageRisk>()
    val unknown = mutableListOf<PackageUnknownEvidence>()

    risk += PackageRisk.STRUCTURAL_ONLY
    risk += PackageRisk.ROOT_SCRIPTS
    risk += PackageRisk.NO_PUBLISHER_SIGNATURE
    risk += when (provenance.kind) {
        PackageProvenanceKind.LOCAL_FILE -> PackageRisk.LOCAL_PROVENANCE
        PackageProvenanceKind.CATALOG -> PackageRisk.CATALOG_PROVENANCE
    }
    if (digest.isNotEmpty()) {
        if (expectedDigest.isNullOrBlank()) {
            unknown += PackageUnknownEvidence.EXPECTED_DIGEST_NOT_PROVIDED
        } else if (!expectedDigest.equals(digest, ignoreCase = true)) {
            blocking += PackageBlockingReason.DigestMismatch
        }
    } else {
        blocking += PackageBlockingReason.DigestUnavailable
    }

    val validationError = runCatching {
        file.inputStream().use { input -> ModuleZipValidator.validate(input) }
    }.getOrElse { ZipValidationProblem.InvalidZip }
    if (validationError != null) {
        blocking += PackageBlockingReason.Archive(validationError)
    }

    var moduleId: String? = null
    var moduleName: String? = null
    var moduleVersion: String? = null
    var moduleVersionCode = 0
    var versionChange = VersionChange.UNKNOWN

    if (validationError == null) {
        when (val prop = readModuleProp(file)) {
            is PropRead.Failed -> blocking += prop.reason
            is PropRead.Ok -> {
                val props = parseModuleProp(prop.text)
                val id = props["id"].orEmpty()
                when {
                    id.isEmpty() -> blocking += PackageBlockingReason.ModuleProp(ModulePropProblem.NoModuleId)
                    id.length > 128 || !moduleIdPattern.matches(id) ->
                        blocking += PackageBlockingReason.ModuleProp(ModulePropProblem.InvalidModuleId(id))
                    else -> moduleId = id
                }
                val rawCode = props["versionCode"].orEmpty()
                if (rawCode.isNotEmpty()) {
                    val code = rawCode.toIntOrNull()
                    if (code == null || code < 0) {
                        blocking += PackageBlockingReason.ModuleProp(ModulePropProblem.InvalidVersionCode)
                    } else {
                        moduleVersionCode = code
                    }
                }
                moduleName = props["name"]?.takeIf { it.isNotBlank() }
                moduleVersion = props["version"]?.takeIf { it.isNotBlank() }
                if (provenance.expectedModuleId != null && moduleId != null &&
                    !moduleId.equals(provenance.expectedModuleId, ignoreCase = true)
                ) {
                    blocking += PackageBlockingReason.ModuleProp(
                        ModulePropProblem.CatalogIdMismatch(moduleId, provenance.expectedModuleId),
                    )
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
                        warnings += PackageWarning.Downgrade(current.version, moduleVersion)
                    }
                    if (installedVersionCode == null) {
                        unknown += PackageUnknownEvidence.INSTALLED_VERSION_CODE_UNAVAILABLE
                    }
                } else if (moduleId != null) {
                    versionChange = VersionChange.NEW_INSTALL
                }
            }
        }
    }
    unknown += PackageUnknownEvidence.PUBLISHER_IDENTITY_UNAVAILABLE
    unknown += PackageUnknownEvidence.DEVICE_COMPATIBILITY_UNVERIFIED
    if (moduleVersionCode > 0 && installedVersionCode == null) {
        unknown += PackageUnknownEvidence.ARCHIVE_VERSION_CODE_AVAILABLE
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
 * installer validator, reviews it, and removes the temporary copy. The input
 * stream is closed on every path, including cache setup failures.
 */
internal fun prepareLocalPackageReview(
    input: InputStream,
    cacheDir: File,
    displayName: String,
    installed: List<ModuleInfo>,
): PackageReview {
    input.use { source ->
        if (cacheDir.exists() && !cacheDir.isDirectory) {
            throw LocalPackageException(LocalPackageError.CACHE_NOT_DIRECTORY)
        }
        if (!cacheDir.exists() && !cacheDir.mkdirs()) {
            throw LocalPackageException(LocalPackageError.REVIEW_STORAGE_UNAVAILABLE)
        }
        val temp = try {
            File.createTempFile("phantom-review-", ".zip", cacheDir)
        } catch (_: IOException) {
            throw LocalPackageException(LocalPackageError.REVIEW_STORAGE_UNAVAILABLE)
        }
        try {
            var bytes = 0L
            FileOutputStream(temp).use { output ->
                val buffer = ByteArray(16 * 1024)
                while (true) {
                    val read = source.read(buffer)
                    if (read < 0) break
                    if (read == 0) continue
                    bytes += read
                    if (bytes > ModuleZipValidator.MAX_ARCHIVE_BYTES) {
                        throw LocalPackageException(LocalPackageError.ARCHIVE_TOO_LARGE)
                    }
                    output.write(buffer, 0, read)
                }
            }
            if (bytes == 0L) throw LocalPackageException(LocalPackageError.ARCHIVE_EMPTY)
            return reviewModulePackage(
                file = temp,
                provenance = PackageProvenance(PackageProvenanceKind.LOCAL_FILE, displayName),
                installed = installed,
            ).copy(archiveName = displayName)
        } finally {
            temp.delete()
        }
    }
}
