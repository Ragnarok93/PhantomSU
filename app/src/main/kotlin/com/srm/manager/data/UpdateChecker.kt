package com.srm.manager.data

import com.typesafe.config.Config
import com.typesafe.config.ConfigException
import com.typesafe.config.ConfigFactory
import com.typesafe.config.ConfigParseOptions
import com.typesafe.config.ConfigRenderOptions
import com.typesafe.config.ConfigSyntax
import com.typesafe.config.ConfigValueType
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException
import java.security.cert.CertificateException
import java.util.concurrent.CancellationException
import javax.net.ssl.SSLException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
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
    val versionCode: Long? = null,
)

internal enum class UpdateState {
    UPDATE_AVAILABLE, CURRENT, MISSING_METADATA, RATE_LIMITED, OFFLINE, CANCELLED,
    DNS_ERROR, TIMEOUT, TLS_ERROR, INVALID_ENDPOINT, NOT_FOUND, NO_RELEASE, SERVER_ERROR,
}

internal class UpdateRateLimitException(message: String) : Exception(message)
internal class UpdateNoReleaseException(message: String) : Exception(message)
internal class UpdateNotFoundException(message: String) : Exception(message)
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
    const val RELEASES_URL = "https://api.github.com/repos/Ragnarok93/PhantomSU/releases?per_page=20"
    private const val MAX_BYTES = 512 * 1024
    private val TAG_CODE = Regex("""(?i)^(.*?)(?:[+(](\d+)\)?)$""")
    private val JSON_RENDER = ConfigRenderOptions.concise().setJson(true)

    internal fun parseReleaseVersion(rawTag: String): Pair<String, Long?> {
        val trimmed = rawTag.trim().removePrefix("v").removePrefix("V")
        val match = TAG_CODE.matchEntire(trimmed) ?: return trimmed to null
        val version = match.groupValues[1].trim()
        val code = match.groupValues[2].toLongOrNull()?.takeIf { it > 0L }
        return if (version.isEmpty()) trimmed to null else version to code
    }

    private fun versionCodeOf(root: Config): Long? {
        val keys = listOf("version_code", "versionCode")
        val key = keys.firstOrNull { runCatching { root.hasPath(it) }.getOrDefault(false) } ?: return null
        val value = runCatching { root.getValue(key).unwrapped() }.getOrNull() ?: return null
        val code = when (value) {
            is Number -> value.toLong()
            is String -> value.trim().toLongOrNull()
            else -> null
        }
        return code?.takeIf { it > 0L }
    }

    private fun parseReleaseObject(root: Config): ReleaseInfo {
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
        val (version, tagCode) = parseReleaseVersion(tag)
        require(version.isNotEmpty()) { "Release metadata has no version." }
        return ReleaseInfo(version, notes, url, prerelease, assets, versionCodeOf(root) ?: tagCode)
    }

    fun parseRelease(raw: String): ReleaseInfo {
        require(raw.length <= MAX_BYTES) { "Release reply is too large." }
        val root = try {
            ConfigFactory.parseString(raw, ConfigParseOptions.defaults().setSyntax(ConfigSyntax.JSON)).resolve()
        } catch (_: ConfigException) {
            throw IllegalArgumentException("Invalid release metadata.")
        }
        return parseReleaseObject(root)
    }

    /** Parses either one GitHub release object or the JSON array from /releases. */
    fun parseReleases(raw: String): List<ReleaseInfo> {
        require(raw.length <= MAX_BYTES) { "Release reply is too large." }
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) throw IllegalArgumentException("Invalid release metadata.")
        val root = try {
            if (trimmed.startsWith("[")) {
                ConfigFactory.parseString(
                    "{\"releases\":$trimmed}",
                    ConfigParseOptions.defaults().setSyntax(ConfigSyntax.JSON),
                ).resolve()
            } else {
                ConfigFactory.parseString(trimmed, ConfigParseOptions.defaults().setSyntax(ConfigSyntax.JSON)).resolve()
            }
        } catch (_: ConfigException) {
            throw IllegalArgumentException("Invalid release metadata.")
        }
        if (runCatching {
                root.hasPath("releases") && root.getValue("releases").valueType() == ConfigValueType.LIST
            }.getOrDefault(false)
        ) {
            val releases = root.getList("releases")
            require(releases.size <= 50) { "Release list is too large." }
            return releases.map { item -> parseReleaseObject(ConfigFactory.parseString(item.render(JSON_RENDER), ConfigParseOptions.defaults().setSyntax(ConfigSyntax.JSON)).resolve()) }
        }
        return listOf(parseReleaseObject(root))
    }

    suspend fun check(
        currentVersionName: String,
        currentVersionCode: Long = 0L,
        includePrereleases: Boolean = false,
        request: suspend () -> String = {
            fetch(if (includePrereleases) RELEASES_URL else DEFAULT_URL)
        },
    ): UpdateResult {
        val current = currentVersionName.removePrefix("v").removePrefix("V")
        return try {
            val raw = request()
            val releases = try {
                parseReleases(raw)
            } catch (error: IllegalArgumentException) {
                return UpdateResult(
                    UpdateState.MISSING_METADATA, current,
                    message = error.message ?: "Release metadata is incomplete.",
                )
            }
            val eligible = releases.filter { includePrereleases || !it.prerelease }
            if (eligible.isEmpty()) {
                val message = if (releases.any { it.prerelease }) {
                    "Only pre-release builds are published. Enable the pre-release channel to check them."
                } else {
                    "No published release was found for this project."
                }
                return UpdateResult(UpdateState.NO_RELEASE, current, message = message)
            }
            val release = eligible.maxWithOrNull { first, second ->
                val byName = compareVersionNames(first.version, second.version)
                if (byName != 0) byName else (first.versionCode ?: -1L).compareTo(second.versionCode ?: -1L)
            } ?: return UpdateResult(UpdateState.NO_RELEASE, current, message = "No published release was found for this project.")
            val comparison = compareVersionNames(release.version, current)
            val channel = if (release.prerelease) "Pre-release" else "Stable release"
            val result = when {
                comparison > 0 -> UpdateState.UPDATE_AVAILABLE to
                    "$channel ${release.version} is available (current $current)."
                comparison < 0 -> UpdateState.CURRENT to
                    "Current version $current is newer than the latest published release ${release.version}."
                release.versionCode == null -> {
                    if (currentVersionCode > 0L) {
                        UpdateState.MISSING_METADATA to
                            "Release ${release.version} has the same version name as installed $current but no versionCode metadata. Cannot prove it is current."
                    } else {
                        UpdateState.CURRENT to "PhantomSU $current is current ($channel)."
                    }
                }
                release.versionCode > currentVersionCode -> UpdateState.UPDATE_AVAILABLE to
                    "$channel ${release.version} (build ${release.versionCode}) is newer than installed build $currentVersionCode."
                else -> UpdateState.CURRENT to
                    "PhantomSU $current is current ($channel, build $currentVersionCode)."
            }
            UpdateResult(result.first, current, release, result.second)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: UpdateRateLimitException) {
            UpdateResult(
                UpdateState.RATE_LIMITED, current,
                message = error.message ?: "The update service is rate limited. Try again later.",
            )
        } catch (error: UpdateNotFoundException) {
            UpdateResult(
                UpdateState.NOT_FOUND, current,
                message = error.message ?: "The update endpoint returned HTTP 404. No release could be confirmed; check the channel and repository settings.",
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
        return@withContext withCancellableResponse(response) {
            when (response.status) {
                200 -> Unit
                403, 429 -> throw UpdateRateLimitException(
                    "The update service is rate limited (HTTP ${response.status}). Try again later.",
                )
                404 -> throw UpdateNotFoundException(
                    "The update endpoint returned HTTP 404. No release could be confirmed; check the channel and repository settings.",
                )
                else -> throw UpdateServerException(response.status)
            }
            if (response.contentLength > MAX_BYTES) throw IllegalArgumentException("Release reply is too large.")
            response.openBody().use { input ->
                val out = ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val count = input.read(buffer)
                    if (count < 0) break
                    if (out.size() + count > MAX_BYTES) {
                        throw IllegalArgumentException("Release reply is too large.")
                    }
                    out.write(buffer, 0, count)
                }
                out.toString("UTF-8")
            }
        }
    }
}
