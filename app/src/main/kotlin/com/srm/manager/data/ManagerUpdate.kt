package com.srm.manager.data

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.InetAddress
import java.net.URI
import java.net.URL
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** Upper bound for a downloaded Manager update APK. */
internal const val MAX_UPDATE_APK_BYTES = 300L * 1024 * 1024
private const val MAX_UPDATE_REDIRECTS = 5
private val SHA256_DIGEST = Regex("^sha256:([0-9a-fA-F]{64})$")

/**
 * Canonical production asset name shared by CI and the Manager selector. The
 * release workflow reads the same value from gradle.properties. Test and debug
 * artifacts never use this name and are not eligible for in-place updates.
 */
internal const val RELEASE_APK_ABI = "arm64-v8a"
internal const val PRODUCTION_APK_NAME = "PhantomSU-arm64-v8a-release.apk"
internal fun productionApkName(abi: String): String = "PhantomSU-$abi-release.apk"

/**
 * Selects exactly one canonical arm64-v8a release APK with a valid size and
 * SHA-256 digest. Duplicate matching assets are ambiguous and rejected.
 */
internal fun selectUpdateAsset(release: ReleaseInfo, abi: String = RELEASE_APK_ABI): ReleaseAsset? {
    val expectedName = productionApkName(abi)
    val matches = release.assets.filter { asset ->
        asset.name == expectedName &&
            !asset.name.contains("debug", ignoreCase = true) &&
            !asset.name.contains("test", ignoreCase = true) &&
            asset.size in 1..MAX_UPDATE_APK_BYTES &&
            SHA256_DIGEST.matches(asset.digest)
    }
    return matches.singleOrNull()
}

internal fun updateAssetLabel(asset: ReleaseAsset): String =
    "${asset.name} · ${formatByteSize(asset.size)}"

/** Pure digest check used before the APK is offered to the Android installer. */
internal fun updateDigestMatches(actualHex: String, expected: String): Boolean {
    val match = SHA256_DIGEST.matchEntire(expected.trim()) ?: return false
    return match.groupValues[1].equals(actualHex.trim(), ignoreCase = true)
}

internal fun sha256Hex(file: File): String {
    val digest = MessageDigest.getInstance("SHA-256")
    file.inputStream().use { input ->
        val buffer = ByteArray(32 * 1024)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            digest.update(buffer, 0, count)
        }
    }
    return digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
}

/**
 * Downloads a release APK over validated public HTTPS with redirect checks,
 * bounded size and progress, then verifies its SHA-256 digest. A failed or
 * cancelled download always removes the partial file.
 */
internal class UpdateDownloader(
    private val maxBytes: Long = MAX_UPDATE_APK_BYTES,
    private val maxRedirects: Int = MAX_UPDATE_REDIRECTS,
    private val resolveHost: (String) -> List<InetAddress> = systemHostResolver,
    private val openResponse: (URL, InetAddress) -> DownloadResponse = ::openHttpsResponse,
) {
    private fun validateUrl(raw: String): ValidatedDownload =
        resolvePublicDownload(raw, resolveHost)

    private fun nextRedirect(current: ValidatedDownload, location: String?): ValidatedDownload {
        if (location.isNullOrBlank()) throw IllegalArgumentException("Download redirect has no location.")
        val resolved = try {
            URI(current.url).resolve(location.trim()).toString()
        } catch (_: Exception) {
            throw IllegalArgumentException("Download redirected to an invalid URL.")
        }
        return validateUrl(resolved)
    }

    suspend fun download(
        asset: ReleaseAsset,
        directory: File,
        onProgress: (downloaded: Long, total: Long) -> Unit = { _, _ -> },
    ): File = withContext(Dispatchers.IO) {
        require(SHA256_DIGEST.matches(asset.digest)) { "Release asset has no valid SHA-256 digest." }
        require(asset.size in 1..maxBytes) { "Update APK size is outside the allowed limit." }
        if (directory.exists() && !directory.isDirectory) {
            throw IOException("Update cache path is not a directory.")
        }
        if (!directory.exists() && !directory.mkdirs()) {
            throw IOException("Could not create the update cache directory.")
        }
        val dest = File.createTempFile("phantom-update-", ".apk", directory)
        try {
            var current = validateUrl(asset.url)
            var redirects = 0
            val digest = MessageDigest.getInstance("SHA-256")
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
                        if (response.contentLength > maxBytes || response.contentLength > asset.size) {
                            throw IllegalArgumentException("Downloaded APK is larger than the release metadata.")
                        }
                        var written = false
                        try {
                            FileOutputStream(dest).use { output ->
                                response.openBody().use { input ->
                                    val buffer = ByteArray(32 * 1024)
                                    var total = 0L
                                    while (true) {
                                        currentCoroutineContext().ensureActive()
                                        val read = input.read(buffer)
                                        if (read < 0) break
                                        if (read == 0) continue
                                        total += read
                                        if (total > maxBytes || total > asset.size) {
                                            throw IllegalArgumentException("Downloaded APK is larger than the release metadata.")
                                        }
                                        currentCoroutineContext().ensureActive()
                                        output.write(buffer, 0, read)
                                        digest.update(buffer, 0, read)
                                        onProgress(total, asset.size)
                                    }
                                    if (total != asset.size) {
                                        throw IllegalArgumentException("Downloaded APK size does not match the release metadata.")
                                    }
                                }
                                written = true
                            }
                        } finally {
                            if (!written) dest.delete()
                        }
                        null
                    }
                }
                if (next == null) break
                current = next
            }
            val actual = digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
            if (!updateDigestMatches(actual, asset.digest)) {
                throw IllegalArgumentException("Update APK SHA-256 digest does not match the release metadata.")
            }
            dest
        } catch (failure: Throwable) {
            dest.delete()
            throw failure
        }
    }
}

internal fun formatByteSize(bytes: Long): String = when {
    bytes >= 1024L * 1024 * 1024 -> "%.2f GiB".format(bytes / (1024.0 * 1024 * 1024))
    bytes >= 1024L * 1024 -> "%.1f MiB".format(bytes / (1024.0 * 1024))
    bytes >= 1024L -> "%.1f KiB".format(bytes / 1024.0)
    else -> "$bytes B"
}
