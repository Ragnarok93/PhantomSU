package com.srm.manager.data

import com.typesafe.config.ConfigException
import com.typesafe.config.ConfigFactory
import com.typesafe.config.ConfigParseOptions
import com.typesafe.config.ConfigSyntax
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.InetAddress
import java.net.URI
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** Matches the native install limit and ModuleZipValidator.MAX_ARCHIVE_BYTES. */
internal const val MAX_REPOSITORY_ZIP_BYTES = 128L * 1024 * 1024
internal const val MAX_REPOSITORY_REDIRECTS = 5
private const val MAX_GITHUB_JSON_BYTES = 2L * 1024 * 1024
internal const val MAX_REPOSITORY_TEXT_BYTES = 256L * 1024

/** Bytes received for one active ZIP download; total is -1 when the server did not declare it. */
internal data class DownloadProgress(val written: Long, val total: Long = -1L) {
    /** Fraction in 0..1 when the size is known; null means indeterminate progress. */
    val fraction: Float?
        get() = total.takeIf { it > 0L }?.let { (written.toDouble() / it).coerceIn(0.0, 1.0).toFloat() }
}

internal data class GithubRepo(val owner: String, val repo: String) {
    val apiUrl: String get() = "https://api.github.com/repos/$owner/$repo/releases?per_page=1"
}

private val githubPartPattern = Regex("^[A-Za-z0-9_.-]{1,100}$")

private fun validGithubPart(part: String): Boolean =
    part != "." && part != ".." && githubPartPattern.matches(part)

/** Parses only a plain public GitHub repository URL; subpaths and other hosts are rejected. */
internal fun githubRepoFromProject(projectUrl: String): GithubRepo? {
    val normalized = indexUrl(projectUrl) ?: return null
    val uri = URI(normalized)
    if (!uri.host.equals("github.com", ignoreCase = true)) return null
    if (uri.rawQuery != null) return null
    val parts = uri.rawPath.trim('/').split('/').filter { it.isNotEmpty() }
    if (parts.size != 2) return null
    val owner = parts[0]
    val repo = parts[1].removeSuffix(".git")
    if (!validGithubPart(owner) || !validGithubPart(repo)) return null
    return GithubRepo(owner, repo)
}

/** True when an entry can be turned into a downloadable ZIP without guessing a page format. */
internal fun CatalogModule.hasDownloadSource(): Boolean =
    downloadUrl != null || githubRepoFromProject(project) != null

/**
 * Selects the first ZIP release asset from GitHub's `releases?per_page=1` JSON.
 * When several ZIPs exist, an asset whose name contains the module id/name wins.
 */
internal fun selectGithubZipAsset(json: String, preferred: String = ""): String? {
    val trimmed = json.trim()
    if (!trimmed.startsWith("[")) return null
    val releases = try {
        val options = ConfigParseOptions.defaults().setSyntax(ConfigSyntax.JSON)
        ConfigFactory.parseString("{\"releases\":$trimmed}", options).getList("releases")
    } catch (_: ConfigException) {
        return null
    } catch (_: IllegalArgumentException) {
        return null
    }
    val first = releases.firstOrNull()?.unwrapped() as? Map<*, *> ?: return null
    val assets = first["assets"] as? List<*> ?: return null
    var fallback: String? = null
    for (asset in assets) {
        val entry = asset as? Map<*, *> ?: continue
        val name = (entry["name"] as? String).orEmpty()
        if (!name.endsWith(".zip", ignoreCase = true)) continue
        val url = (entry["browser_download_url"] as? String)?.let { indexUrl(it) } ?: continue
        if (preferred.isNotBlank() && name.contains(preferred, ignoreCase = true)) return url
        if (fallback == null) fallback = url
    }
    return fallback
}

private fun limitLabel(bytes: Long): String = when {
    bytes >= 1024L * 1024 -> "${bytes / (1024 * 1024)} MiB"
    bytes >= 1024L -> "${bytes / 1024} KiB"
    else -> "$bytes bytes"
}

/**
 * Resolves a catalog entry to a ZIP URL (explicit HTTPS download URL first, then
 * the latest GitHub release ZIP) and downloads it with redirect, host and size
 * checks. It produces a reopenable file for ModuleZipValidator/ManagerController.
 */
internal class RepositoryDownloader(
    private val maxBytes: Long = MAX_REPOSITORY_ZIP_BYTES,
    private val maxRedirects: Int = MAX_REPOSITORY_REDIRECTS,
    private val resolveHost: (String) -> List<InetAddress> = systemHostResolver,
    private val openResponse: (URL, InetAddress) -> DownloadResponse = ::openHttpsResponse,
) {
    private fun validateUrl(raw: String): ValidatedDownload = resolvePublicDownload(raw, resolveHost)

    private fun nextRedirect(current: ValidatedDownload, location: String?): ValidatedDownload {
        if (location.isNullOrBlank()) throw IllegalArgumentException("Download redirect has no location.")
        val resolved = try {
            URI(current.url).resolve(location.trim()).toString()
        } catch (_: Exception) {
            throw IllegalArgumentException("Download redirected to an invalid URL.")
        }
        return validateUrl(resolved)
    }

    suspend fun resolveDownloadUrl(module: CatalogModule): String? {
        module.downloadUrl?.let { return validateUrl(it).url }
        val repo = githubRepoFromProject(module.project) ?: return null
        val apiUrl = validateUrl(repo.apiUrl)
        val json = fetchText(
            apiUrl,
            MAX_GITHUB_JSON_BYTES,
            { "GitHub release lookup failed (HTTP $it)." },
            "GitHub release response is too large.",
        )
        val asset = selectGithubZipAsset(json, module.id.ifBlank { module.name }) ?: return null
        return validateUrl(asset).url
    }

    /** Fetches a bounded UTF-8 text document from a validated public HTTPS URL. */
    suspend fun fetchText(rawUrl: String, maxBytes: Long = MAX_REPOSITORY_TEXT_BYTES): String =
        fetchText(
            validateUrl(rawUrl),
            maxBytes,
            { "Download failed: HTTP $it." },
            "Response exceeds the ${limitLabel(maxBytes)} limit.",
        )

    private suspend fun fetchText(
        startUrl: ValidatedDownload,
        maxBytes: Long,
        httpError: (Int) -> String,
        tooLarge: String,
    ): String = withContext(Dispatchers.IO) {
        var current = startUrl
        var redirects = 0
        var text = ""
        while (true) {
            currentCoroutineContext().ensureActive()
            val response = openResponse(URL(current.url), current.address)
            val next: ValidatedDownload? = withCancellableResponse(response) {
                val status = response.status
                if (status in 300..399) {
                    if (redirects >= maxRedirects) throw IllegalArgumentException("Too many download redirects.")
                    redirects++
                    nextRedirect(current, response.location)
                } else {
                    if (status != 200) throw IllegalArgumentException(httpError(status))
                    if (response.contentLength > maxBytes) throw IllegalArgumentException(tooLarge)
                    val output = ByteArrayOutputStream()
                    val buffer = ByteArray(16 * 1024)
                    response.openBody().use { input ->
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val read = input.read(buffer)
                            if (read < 0) break
                            if (read == 0) continue
                            if (output.size() + read > maxBytes) throw IllegalArgumentException(tooLarge)
                            output.write(buffer, 0, read)
                        }
                    }
                    text = output.toString("UTF-8")
                    null
                }
            }
            if (next == null) break
            current = next
        }
        text
    }

    suspend fun download(
        module: CatalogModule,
        directory: File,
        onProgress: (DownloadProgress) -> Unit = {},
    ): File {
        val url = resolveDownloadUrl(module)
            ?: throw IllegalArgumentException("No ZIP download is available for ${module.name}.")
        if (directory.exists() && !directory.isDirectory) {
            throw IOException("Download cache path is not a directory.")
        }
        if (!directory.exists() && !directory.mkdirs()) {
            throw IOException("Could not create the download directory.")
        }
        val file = File.createTempFile("phantom-module-", ".zip", directory)
        return try {
            downloadUrl(url, file, onProgress)
        } catch (failure: Throwable) {
            file.delete()
            throw failure
        }
    }

    suspend fun downloadUrl(
        url: String,
        dest: File,
        onProgress: (DownloadProgress) -> Unit = {},
    ): File = withContext(Dispatchers.IO) {
        var current = validateUrl(url)
        var redirects = 0
        val limit = limitLabel(maxBytes)
        while (true) {
            currentCoroutineContext().ensureActive()
            val response = openResponse(URL(current.url), current.address)
            val next: ValidatedDownload? = withCancellableResponse(response) {
                val status = response.status
                if (status in 300..399) {
                    if (redirects >= maxRedirects) throw IllegalArgumentException("Too many download redirects.")
                    redirects++
                    nextRedirect(current, response.location)
                } else {
                    if (status != 200) throw IllegalArgumentException("Download failed: HTTP $status.")
                    if (response.contentLength > maxBytes) {
                        throw IllegalArgumentException("Module ZIP exceeds the $limit limit.")
                    }
                    val expectedBytes = response.contentLength.takeIf { it > 0L } ?: -1L
                    onProgress(DownloadProgress(0L, expectedBytes))
                    var completed = false
                    try {
                        FileOutputStream(dest).use { output ->
                            response.openBody().use { input ->
                                val buffer = ByteArray(16 * 1024)
                                var received = 0L
                                while (true) {
                                    currentCoroutineContext().ensureActive()
                                    val read = input.read(buffer)
                                    if (read < 0) break
                                    if (read == 0) continue
                                    received += read
                                    if (received > maxBytes) {
                                        throw IllegalArgumentException("Module ZIP exceeds the $limit limit.")
                                    }
                                    currentCoroutineContext().ensureActive()
                                    output.write(buffer, 0, read)
                                    onProgress(DownloadProgress(received, expectedBytes))
                                }
                                if (received == 0L) throw IllegalArgumentException("Downloaded ZIP is empty.")
                            }
                            completed = true
                        }
                    } finally {
                        if (!completed) dest.delete()
                    }
                    null
                }
            }
            if (next == null) break
            current = next
        }
        dest
    }
}
