package com.srm.manager.data

import com.typesafe.config.ConfigException
import com.typesafe.config.ConfigFactory
import com.typesafe.config.ConfigParseOptions
import com.typesafe.config.ConfigSyntax
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.net.URI
import java.net.URL
import java.net.UnknownHostException
import java.security.cert.CertificateException
import java.util.Locale
import java.util.concurrent.CancellationException
import javax.net.ssl.SSLException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal data class ReleaseAsset(
    val name: String,
    val url: String,
    val size: Long,
    val digest: String,
)

internal data class ReleaseInfo(
    val version: String,
    val notes: String,
    val releaseUrl: String?,
    val prerelease: Boolean = false,
    val assets: List<ReleaseAsset> = emptyList(),
)

internal enum class UpdateState {
    UPDATE_AVAILABLE, CURRENT, MISSING_METADATA, RATE_LIMITED, OFFLINE, CANCELLED,
    DNS_ERROR, TIMEOUT, TLS_ERROR, INVALID_ENDPOINT, NO_RELEASE, SERVER_ERROR,
}

internal class UpdateRateLimitException(message: String) : Exception(message)
internal class UpdateNoReleaseException(message: String) : Exception(message)
internal class UpdateServerException(val status: Int) : Exception("HTTP $status")
internal class UpdateEndpointException(message: String) : IllegalArgumentException(message)

internal data class UpdateResult(
    val state: UpdateState,
    val currentVersion: String,
    val latest: ReleaseInfo? = null,
    val message: String,
)

internal object UpdateChecker {
    const val DEFAULT_URL = "https://api.github.com/repos/Ragnarok93/PhantomSU/releases/latest"
    private const val MAX_BYTES = 256 * 1024

    fun parseRelease(raw: String): ReleaseInfo {
        require(raw.length <= MAX_BYTES) { "Release reply is too large." }
        val root = try {
            ConfigFactory.parseString(raw, ConfigParseOptions.defaults().setSyntax(ConfigSyntax.JSON)).resolve()
        } catch (_: ConfigException) {
            throw IllegalArgumentException("Invalid release metadata.")
        }
        val tag = runCatching { root.getString("tag_name") }.getOrNull()?.trim().orEmpty()
        require(tag.isNotEmpty() && tag.length <= 64) { "Release metadata has no version." }
        val notes = runCatching { root.getString("body") }.getOrNull().orEmpty().take(8192)
        val url = runCatching { root.getString("html_url") }.getOrNull()?.let { indexUrl(it) }
        val prerelease = runCatching { root.getBoolean("prerelease") }.getOrDefault(false)
        val assets = runCatching {
            if (!root.hasPath("assets")) emptyList() else root.getList("assets").take(50).mapNotNull { item ->
                val map = item.unwrapped() as? Map<*, *> ?: return@mapNotNull null
                val name = (map["name"] as? String)?.trim()?.take(160).orEmpty()
                val download = (map["browser_download_url"] as? String)?.let { indexUrl(it) } ?: return@mapNotNull null
                if (name.isEmpty()) return@mapNotNull null
                val size = (map["size"] as? Number)?.toLong() ?: 0L
                val digest = (map["digest"] as? String)?.trim().orEmpty().take(128)
                ReleaseAsset(name, download, size, digest)
            }
        }.getOrDefault(emptyList())
        return ReleaseInfo(tag.removePrefix("v"), notes, url, prerelease, assets)
    }

    suspend fun check(
        currentVersionName: String,
        request: suspend () -> String = { fetch(DEFAULT_URL) },
    ): UpdateResult {
        val current = currentVersionName.removePrefix("v")
        return try {
            val raw = request()
            val release = try {
                parseRelease(raw)
            } catch (error: IllegalArgumentException) {
                return UpdateResult(
                    UpdateState.MISSING_METADATA, current,
                    message = error.message ?: "Release metadata is incomplete.",
                )
            }
            val comparison = compareVersionNames(release.version, current)
            val channel = if (release.prerelease) "Pre-release" else "Stable release"
            when {
                comparison > 0 -> UpdateResult(
                    UpdateState.UPDATE_AVAILABLE, current, release,
                    "$channel ${release.version} is available (current $current).",
                )
                comparison < 0 -> UpdateResult(
                    UpdateState.CURRENT, current, release,
                    "Current version $current is newer than the latest published release ${release.version}.",
                )
                else -> UpdateResult(
                    UpdateState.CURRENT, current, release,
                    "PhantomSU $current is current ($channel).",
                )
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: UpdateRateLimitException) {
            UpdateResult(
                UpdateState.RATE_LIMITED, current,
                message = error.message ?: "The update service is rate limited. Try again later.",
            )
        } catch (error: UpdateNoReleaseException) {
            UpdateResult(
                UpdateState.NO_RELEASE, current,
                message = error.message ?: "No published release was found for this project.",
            )
        } catch (error: UpdateServerException) {
            UpdateResult(
                UpdateState.SERVER_ERROR, current,
                message = "The update service returned HTTP ${error.status}. Try again later.",
            )
        } catch (error: UpdateEndpointException) {
            UpdateResult(
                UpdateState.INVALID_ENDPOINT, current,
                message = error.message ?: "The update endpoint is invalid.",
            )
        } catch (error: DownloadHostResolutionException) {
            val timedOut = failureChain(error).any {
                it is SocketTimeoutException || it.message?.contains("timed out", ignoreCase = true) == true
            }
            if (timedOut) {
                UpdateResult(
                    UpdateState.TIMEOUT, current,
                    message = "The update host lookup timed out. Check your connection and try again.",
                )
            } else {
                UpdateResult(
                    UpdateState.DNS_ERROR, current,
                    message = "Could not resolve the update host (DNS). Check the connection and DNS settings.",
                )
            }
        } catch (error: UnknownHostException) {
            UpdateResult(
                UpdateState.DNS_ERROR, current,
                message = "Could not resolve the update host (DNS). Check the connection and DNS settings.",
            )
        } catch (error: SocketTimeoutException) {
            UpdateResult(
                UpdateState.TIMEOUT, current,
                message = "The update service timed out. Check your connection and try again.",
            )
        } catch (error: SSLException) {
            UpdateResult(
                UpdateState.TLS_ERROR, current,
                message = "TLS verification failed for the update host. Check the device clock and network.",
            )
        } catch (error: CertificateException) {
            UpdateResult(
                UpdateState.TLS_ERROR, current,
                message = "TLS verification failed for the update host. Check the device clock and network.",
            )
        } catch (error: IllegalArgumentException) {
            UpdateResult(UpdateState.MISSING_METADATA, current, message = error.message ?: "Release metadata is incomplete.")
        } catch (_: Exception) {
            UpdateResult(UpdateState.OFFLINE, current, message = "Could not reach the update service. Check your connection and try again.")
        }
    }

    private fun failureChain(root: Throwable): Sequence<Throwable> = sequence {
        var current: Throwable? = root
        var depth = 0
        while (current != null && depth < 8) {
            yield(current)
            current = current.cause
            depth++
        }
    }

    /** The Android installer still enforces signature compatibility; this is the pre-check we can do. */
    fun isUpgradeCompatible(
        currentVersionCode: Int,
        currentSignerSha256: String,
        candidateVersionCode: Int,
        candidateSignerSha256: String,
    ): Boolean {
        val signer = Regex("[0-9a-fA-F]{64}")
        return candidateVersionCode > currentVersionCode &&
            signer.matches(currentSignerSha256) && signer.matches(candidateSignerSha256) &&
            currentSignerSha256.equals(candidateSignerSha256, ignoreCase = true)
    }

    /**
     * Runs DNS, connect and read on the IO dispatcher. Blocking network calls on
     * the main thread fail with NetworkOnMainThreadException on Android, which
     * the resolver catch reported as a DNS failure.
     */
    internal suspend fun fetch(
        address: String,
        resolveHost: (String) -> List<InetAddress> = systemHostResolver,
        openResponse: (URL, InetAddress, String, Int) -> DownloadResponse =
            { url, resolved, accept, timeout -> openHttpsResponse(url, resolved, accept, timeout) },
    ): String = withContext(Dispatchers.IO) {
        val validated = try {
            resolvePublicDownload(address, resolveHost)
        } catch (error: DownloadHostResolutionException) {
            throw error
        } catch (error: IllegalArgumentException) {
            throw UpdateEndpointException(error.message ?: "The update endpoint is invalid.")
        }
        val url = URL(validated.url)
        if (url.protocol != "https" || !url.host.equals("api.github.com", ignoreCase = true)) {
            throw UpdateEndpointException("Update checks only use the public HTTPS update endpoint.")
        }
        val response = openResponse(url, validated.address, "application/vnd.github+json", 12_000)
        try {
            when (response.status) {
                200 -> Unit
                403, 429 -> throw UpdateRateLimitException(
                    "The update service is rate limited (HTTP ${response.status}). Try again later.",
                )
                404 -> throw UpdateNoReleaseException("No published release was found for this project.")
                else -> throw UpdateServerException(response.status)
            }
            if (response.contentLength > MAX_BYTES) throw IllegalArgumentException("Release reply is too large.")
            return@withContext response.openBody().use { input ->
                val out = ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    if (out.size() + count > MAX_BYTES) {
                        throw IllegalArgumentException("Release reply is too large.")
                    }
                    out.write(buffer, 0, count)
                }
                out.toString("UTF-8")
            }
        } finally {
            response.close()
        }
    }
}
