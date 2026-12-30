package com.srm.manager.data

import com.typesafe.config.ConfigException
import com.typesafe.config.ConfigFactory
import com.typesafe.config.ConfigParseOptions
import com.typesafe.config.ConfigSyntax
import java.io.File
import java.io.IOException
import java.net.URI
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal const val MAX_UPDATE_JSON_BYTES = 256L * 1024
internal const val MAX_UPDATE_CHANGELOG_BYTES = 64L * 1024
private const val MAX_UPDATE_CHANGELOG_TEXT = 8000

/** One newer module release advertised by a module's `updateJson` document. */
internal data class ModuleUpdateInfo(
    val version: String,
    val versionCode: Long,
    val zipUrl: String,
    val changelog: String,
) {
    val sourceHost: String?
        get() = runCatching { URI(zipUrl).host }.getOrNull()?.takeIf { it.isNotBlank() }
}

/** The distinct outcomes of checking one module's update metadata. */
internal sealed interface ModuleUpdateCheckResult {
    data class Available(val info: ModuleUpdateInfo) : ModuleUpdateCheckResult
    data object UpToDate : ModuleUpdateCheckResult
    data object MetadataUnavailable : ModuleUpdateCheckResult
    data object Malformed : ModuleUpdateCheckResult
    data class TransportFailure(val detail: String) : ModuleUpdateCheckResult
}

/** Keeps the displayed version short, single-line and free of control characters. */
internal fun sanitizeModuleUpdateVersion(raw: String): String = raw
    .map { if (it.code < 0x20 || it.code == 0x7f) ' ' else it }
    .joinToString("")
    .trim()
    .take(64)

/**
 * Parses the KernelSU-Next `update.json` contract (`version`, `versionCode`,
 * `zipUrl`, `changelog`) and keeps up-to-date, malformed and newer separate.
 */
internal fun parseModuleUpdateCheck(raw: String, currentVersionCode: Int): ModuleUpdateCheckResult {
    val text = raw.trim()
    if (text.isEmpty() || text.length > MAX_UPDATE_JSON_BYTES || !text.startsWith("{")) {
        return ModuleUpdateCheckResult.Malformed
    }
    val root = try {
        ConfigFactory.parseString(text, ConfigParseOptions.defaults().setSyntax(ConfigSyntax.JSON))
    } catch (_: ConfigException) {
        return ModuleUpdateCheckResult.Malformed
    } catch (_: IllegalArgumentException) {
        return ModuleUpdateCheckResult.Malformed
    }
    val code = try {
        when (val value = root.getAnyRef("versionCode")) {
            is Number -> value.toLong()
            is String -> value.trim().toLongOrNull()
            else -> null
        }
    } catch (_: ConfigException) {
        null
    } ?: return ModuleUpdateCheckResult.Malformed
    if (code <= 0L) return ModuleUpdateCheckResult.Malformed
    if (code <= currentVersionCode.toLong()) return ModuleUpdateCheckResult.UpToDate
    val zip = try {
        root.getString("zipUrl").trim()
    } catch (_: ConfigException) {
        return ModuleUpdateCheckResult.Malformed
    }
    val zipUrl = indexUrl(zip) ?: return ModuleUpdateCheckResult.Malformed
    val version = try {
        root.getString("version")
    } catch (_: ConfigException) {
        ""
    }
    val changelog = try {
        root.getString("changelog").trim().take(2048)
    } catch (_: ConfigException) {
        ""
    }
    return ModuleUpdateCheckResult.Available(
        ModuleUpdateInfo(
            version = sanitizeModuleUpdateVersion(version).ifBlank { code.toString() },
            versionCode = code,
            zipUrl = zipUrl,
            changelog = changelog,
        ),
    )
}

/**
 * Compatibility wrapper: returns an update only when one is available.
 * Malformed, up-to-date and transport failures stay distinct in [parseModuleUpdateCheck]
 * and [ModuleUpdateClient.checkResult].
 */
internal fun parseModuleUpdateJson(raw: String, currentVersionCode: Int): ModuleUpdateInfo? =
    (parseModuleUpdateCheck(raw, currentVersionCode) as? ModuleUpdateCheckResult.Available)?.info

/**
 * Module update transport over [RepositoryDownloader]: bounded text fetches use
 * the same public-address, redirect, TLS and size checks as repository ZIPs.
 */
internal open class ModuleUpdateClient(
    private val downloader: RepositoryDownloader = RepositoryDownloader(),
) {
    suspend fun check(updateJsonUrl: String, currentVersionCode: Int): ModuleUpdateInfo? {
        val raw = downloader.fetchText(updateJsonUrl, MAX_UPDATE_JSON_BYTES)
        return parseModuleUpdateJson(raw, currentVersionCode)
    }

    /**
     * Checks one module's metadata and reports why it is not offering an update:
     * missing installed code or URL, up-to-date, malformed metadata or transport
     * failure. Cancellation is rethrown so callers cannot treat it as a failure.
     */
    open suspend fun checkResult(updateJsonUrl: String, currentVersionCode: Int?): ModuleUpdateCheckResult {
        val url = updateJsonUrl.trim()
        if (url.isEmpty() || currentVersionCode == null || currentVersionCode <= 0) {
            return ModuleUpdateCheckResult.MetadataUnavailable
        }
        val raw = try {
            downloader.fetchText(url, MAX_UPDATE_JSON_BYTES)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            val detail = failure.message?.takeIf { it.isNotBlank() }
            return ModuleUpdateCheckResult.TransportFailure(detail ?: "transport failure")
        }
        return parseModuleUpdateCheck(raw, currentVersionCode)
    }

    /** Returns Markdown release notes, or bounded inline text when changelog is not a URL. */
    suspend fun changelog(info: ModuleUpdateInfo, maxBytes: Long = MAX_UPDATE_CHANGELOG_BYTES): String {
        val raw = info.changelog.trim()
        if (raw.isEmpty()) return ""
        if (raw.startsWith("https://", ignoreCase = true) ||
            raw.startsWith("http://", ignoreCase = true)
        ) {
            return downloader.fetchText(raw, maxBytes)
        }
        return raw.take(MAX_UPDATE_CHANGELOG_TEXT)
    }

    /** Downloads the update ZIP to a fresh cache file; removes it on any failure or cancellation. */
    suspend fun download(
        info: ModuleUpdateInfo,
        directory: File,
        onProgress: (DownloadProgress) -> Unit = {},
    ): File {
        var created: File? = null
        try {
            withContext(Dispatchers.IO) {
                if (directory.exists() && !directory.isDirectory) {
                    throw IOException("Update cache path is not a directory.")
                }
                if (!directory.exists() && !directory.mkdirs()) {
                    throw IOException("Could not create the update cache directory.")
                }
                val file = File.createTempFile("phantom-update-", ".zip", directory)
                created = file
                downloader.downloadUrl(info.zipUrl, file, onProgress)
            }
        } catch (failure: Throwable) {
            created?.delete()
            throw failure
        }
        return created ?: throw IOException("Could not create the update cache file.")
    }
}
