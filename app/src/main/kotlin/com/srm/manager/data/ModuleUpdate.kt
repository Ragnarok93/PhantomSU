package com.srm.manager.data

import com.typesafe.config.ConfigException
import com.typesafe.config.ConfigFactory
import com.typesafe.config.ConfigParseOptions
import com.typesafe.config.ConfigSyntax
import java.io.File
import java.io.IOException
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
)

/** Keeps the displayed version short, single-line and free of control characters. */
internal fun sanitizeModuleUpdateVersion(raw: String): String = raw
    .map { if (it.code < 0x20 || it.code == 0x7f) ' ' else it }
    .joinToString("")
    .trim()
    .take(64)

/**
 * Parses the KernelSU-Next `update.json` contract (`version`, `versionCode`,
 * `zipUrl`, `changelog`). Only a strictly newer `versionCode` with a direct
 * public HTTPS `zipUrl` is offered; malformed or older documents return null.
 */
internal fun parseModuleUpdateJson(raw: String, currentVersionCode: Int): ModuleUpdateInfo? {
    val text = raw.trim()
    if (text.isEmpty() || text.length > MAX_UPDATE_JSON_BYTES || !text.startsWith("{")) return null
    val root = try {
        ConfigFactory.parseString(text, ConfigParseOptions.defaults().setSyntax(ConfigSyntax.JSON))
    } catch (_: ConfigException) {
        return null
    } catch (_: IllegalArgumentException) {
        return null
    }
    val code = try {
        when (val value = root.getAnyRef("versionCode")) {
            is Number -> value.toLong()
            is String -> value.trim().toLongOrNull()
            else -> null
        }
    } catch (_: ConfigException) {
        null
    } ?: return null
    if (code <= currentVersionCode.toLong()) return null
    val zip = try {
        root.getString("zipUrl").trim()
    } catch (_: ConfigException) {
        return null
    }
    val zipUrl = indexUrl(zip) ?: return null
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
    return ModuleUpdateInfo(
        version = sanitizeModuleUpdateVersion(version).ifBlank { code.toString() },
        versionCode = code,
        zipUrl = zipUrl,
        changelog = changelog,
    )
}

/**
 * Module update transport over [RepositoryDownloader]: bounded text fetches use
 * the same public-address, redirect, TLS and size checks as repository ZIPs.
 */
internal class ModuleUpdateClient(
    private val downloader: RepositoryDownloader = RepositoryDownloader(),
) {
    suspend fun check(updateJsonUrl: String, currentVersionCode: Int): ModuleUpdateInfo? {
        val raw = downloader.fetchText(updateJsonUrl, MAX_UPDATE_JSON_BYTES)
        return parseModuleUpdateJson(raw, currentVersionCode)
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

    /** Downloads the update ZIP to a fresh cache file; removes it on any failure. */
    suspend fun download(info: ModuleUpdateInfo, directory: File): File = withContext(Dispatchers.IO) {
        if (directory.exists() && !directory.isDirectory) {
            throw IOException("Update cache path is not a directory.")
        }
        if (!directory.exists() && !directory.mkdirs()) {
            throw IOException("Could not create the update cache directory.")
        }
        val file = File.createTempFile("phantom-update-", ".zip", directory)
        try {
            downloader.downloadUrl(info.zipUrl, file)
        } catch (failure: Throwable) {
            file.delete()
            throw failure
        }
    }
}
