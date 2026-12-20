package com.srm.manager.data

import com.typesafe.config.ConfigException
import com.typesafe.config.ConfigFactory
import com.typesafe.config.ConfigParseOptions
import com.typesafe.config.ConfigSyntax
import java.net.URI
import java.util.Locale
import java.util.concurrent.CancellationException
import javax.net.ssl.HttpsURLConnection

internal data class ReleaseInfo(
    val version: String,
    val notes: String,
    val releaseUrl: String?,
)

internal enum class UpdateState { UPDATE_AVAILABLE, CURRENT, MISSING_METADATA, OFFLINE }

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
        return ReleaseInfo(tag.removePrefix("v"), notes, url)
    }

    suspend fun check(
        currentVersionName: String,
        request: suspend () -> String = { fetch(DEFAULT_URL) },
    ): UpdateResult {
        val current = currentVersionName.removePrefix("v")
        return try {
            val release = parseRelease(request())
            val comparison = compareVersionNames(release.version, current)
            when {
                comparison > 0 -> UpdateResult(
                    UpdateState.UPDATE_AVAILABLE, current, release,
                    "Version ${release.version} is available (current $current).",
                )
                comparison < 0 -> UpdateResult(
                    UpdateState.CURRENT, current, release,
                    "Current version $current is newer than the latest published release ${release.version}.",
                )
                else -> UpdateResult(UpdateState.CURRENT, current, release, "PhantomSU $current is current.")
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: IllegalArgumentException) {
            UpdateResult(UpdateState.MISSING_METADATA, current, message = error.message ?: "Release metadata is incomplete.")
        } catch (_: Exception) {
            UpdateResult(UpdateState.OFFLINE, current, message = "Could not reach the update service. Try again later.")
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

    private fun fetch(address: String): String {
        val url = URI(address).toURL()
        require(url.protocol == "https" && url.host.equals("api.github.com", ignoreCase = true)) {
            "Update checks only use the public HTTPS update endpoint."
        }
        val connection = url.openConnection() as HttpsURLConnection
        try {
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 10_000
            connection.readTimeout = 12_000
            connection.setRequestProperty("Accept", "application/vnd.github+json")
            connection.setRequestProperty("User-Agent", "PhantomSU-Manager")
            require(connection.responseCode == 200) { "HTTP ${connection.responseCode}" }
            require(connection.contentLengthLong <= MAX_BYTES) { "Release reply is too large." }
            return connection.inputStream.use { input ->
                val out = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    require(out.size() + count <= MAX_BYTES) { "Release reply is too large." }
                    out.write(buffer, 0, count)
                }
                out.toString("UTF-8")
            }
        } finally {
            connection.disconnect()
        }
    }
}
