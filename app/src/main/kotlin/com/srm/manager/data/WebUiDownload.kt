package com.srm.manager.data

import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.net.URI
import java.net.URLDecoder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

internal const val MAX_WEBUI_DOWNLOAD_BYTES = 128L * 1024 * 1024
internal const val WEBUI_DOWNLOAD_MIME = "application/octet-stream"
internal const val MAX_WEBUI_FILENAME_LENGTH = 128

internal enum class WebUiFilenameError { EMPTY, TOO_LONG, INVALID_CHARACTER, RESERVED_NAME }

internal data class WebUiDownloadRequest(
    val path: String,
    val url: String,
    val suggestedFilename: String,
)

internal sealed interface WebUiDownloadSource {
    data class Available(val request: WebUiDownloadRequest) : WebUiDownloadSource
    data object Untrusted : WebUiDownloadSource
}

/**
 * Download policy for module WebUI pages. Only the synthetic local origin may
 * start a download; remote, file, content and javascript URLs are refused.
 * File names are reduced to a single safe path component before the Android
 * document picker receives them, and user edits are validated again.
 */
internal object WebUiDownloadPolicy {
    private val EXT_FILENAME = Regex("""filename\*\s*=\s*"?([^";]+)"?""", RegexOption.IGNORE_CASE)
    private val PLAIN_FILENAME = Regex(
        """filename\s*=\s*(?:"((?:[^"\\]|\\.)*)"|([^;]+))""",
        RegexOption.IGNORE_CASE,
    )
    private val UNSAFE_NAME_CHARS = setOf('/', '\\', ':', '*', '?', '"', '<', '>', '|')

    fun sourceFrom(url: String?, contentDisposition: String?): WebUiDownloadSource {
        if (!PhantomWebroot.isTrustedPageUrl(url)) return WebUiDownloadSource.Untrusted
        val path = PhantomWebroot.requestPath(url ?: "") ?: return WebUiDownloadSource.Untrusted
        return WebUiDownloadSource.Available(
            WebUiDownloadRequest(
                path = path,
                url = url!!,
                suggestedFilename = suggestedFilename(url, contentDisposition),
            ),
        )
    }

    fun validateFilename(raw: String): WebUiFilenameError? {
        val name = raw.trim()
        if (name.isEmpty()) return WebUiFilenameError.EMPTY
        if (name.length > MAX_WEBUI_FILENAME_LENGTH) return WebUiFilenameError.TOO_LONG
        if (name == "." || name == ".." || name.endsWith('.') || name.endsWith(' ')) {
            return WebUiFilenameError.RESERVED_NAME
        }
        if (name.any { it.isISOControl() || it in UNSAFE_NAME_CHARS }) {
            return WebUiFilenameError.INVALID_CHARACTER
        }
        return null
    }

    /** Returns the trimmed, validated name, or null when the user must edit it. */
    fun normalizeFilename(raw: String): String? {
        val name = raw.trim()
        return name.takeIf { validateFilename(it) == null }
    }

    fun suggestedFilename(url: String, contentDisposition: String?): String {
        val fromHeader = parseContentDispositionFilename(contentDisposition)
        val fromUrl = runCatching {
            URI(url).rawPath?.trimEnd('/')?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
                ?.let { percentDecode(it) }
        }.getOrNull()
        return sanitizeSuggestedFilename(fromHeader ?: fromUrl)
    }

    private fun parseContentDispositionFilename(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        EXT_FILENAME.find(raw)?.let { match ->
            val value = match.groupValues[1].trim().trim('"')
            val parts = value.split("'", limit = 3)
            val encoded = if (parts.size == 3) parts[2] else value
            val decoded = percentDecode(encoded).trim()
            if (decoded.isNotEmpty()) return decoded
        }
        PLAIN_FILENAME.find(raw)?.let { match ->
            val quoted = match.groups[1]?.value
            val value = if (quoted != null) {
                quoted.replace(Regex("""\\(.)"""), "$1")
            } else {
                match.groups[2]?.value.orEmpty().trim()
            }
            if (value.isNotBlank()) return value
        }
        return null
    }

    private fun percentDecode(value: String): String = try {
        URLDecoder.decode(value.replace("+", "%2B"), "UTF-8")
    } catch (_: Exception) {
        value
    }

    fun sanitizeSuggestedFilename(raw: String?): String {
        val base = raw.orEmpty().substringAfterLast('/').substringAfterLast('\\')
        val cleaned = buildString {
            for (ch in base) {
                when {
                    ch.isISOControl() -> Unit
                    ch in UNSAFE_NAME_CHARS -> append('_')
                    else -> append(ch)
                }
            }
        }.trim().trimStart('.').trimEnd('.', ' ')
        if (cleaned.isEmpty()) return "download.bin"
        if (cleaned.length <= MAX_WEBUI_FILENAME_LENGTH) return cleaned
        val dot = cleaned.lastIndexOf('.')
        val ext = if (dot > 0 && cleaned.length - dot <= 16) cleaned.substring(dot) else ""
        val stem = if (ext.isEmpty()) cleaned else cleaned.substring(0, dot)
        val room = (MAX_WEBUI_FILENAME_LENGTH - ext.length).coerceAtLeast(1)
        return (stem.take(room).trimEnd('.', ' ') + ext).ifEmpty { "download.bin" }
    }
}

internal enum class WebUiDownloadPhase { FETCHING, SAVING }

internal data class WebUiDownloadProgress(
    val phase: WebUiDownloadPhase,
    val written: Long = 0L,
    val total: Long = -1L,
) {
    /** Fraction in 0..1 once the module file bytes are known; null while fetching. */
    val fraction: Float?
        get() = when {
            phase != WebUiDownloadPhase.SAVING || total < 0L -> null
            total == 0L -> 1f
            else -> (written.toDouble() / total).coerceIn(0.0, 1.0).toFloat()
        }
}

internal class WebUiDownloadException(message: String) : IOException(message)

/**
 * Fetches one module WebUI file into a private temporary file and copies it to
 * the user-selected destination. Progress reports the fetch and the copy as
 * separate phases. The temporary file is always removed, including failure and
 * cancellation paths; callers remove a partially written destination.
 */
internal suspend fun transferWebUiDownload(
    tempDirectory: File,
    fetch: suspend () -> WebrootAsset,
    openDestination: () -> OutputStream?,
    maxBytes: Long = MAX_WEBUI_DOWNLOAD_BYTES,
    onProgress: suspend (WebUiDownloadProgress) -> Unit = {},
): Long = withContext(Dispatchers.IO) {
    if (tempDirectory.exists() && !tempDirectory.isDirectory) {
        throw WebUiDownloadException("Download cache path is not a directory.")
    }
    if (!tempDirectory.exists() && !tempDirectory.mkdirs()) {
        throw WebUiDownloadException("Could not create the download directory.")
    }
    val temp = File.createTempFile("phantom-webui-", ".part", tempDirectory)
    try {
        onProgress(WebUiDownloadProgress(WebUiDownloadPhase.FETCHING, 0L, -1L))
        currentCoroutineContext().ensureActive()
        val asset = fetch()
        currentCoroutineContext().ensureActive()
        if (!asset.ok) {
            throw WebUiDownloadException(asset.error?.trim().orEmpty().ifEmpty { "WebUI file unavailable" })
        }
        val bytes = asset.bytes ?: ByteArray(0)
        if (bytes.size.toLong() > maxBytes) {
            throw WebUiDownloadException("Downloaded file exceeds the size limit.")
        }
        temp.outputStream().use { output ->
            var offset = 0
            while (offset < bytes.size) {
                currentCoroutineContext().ensureActive()
                val count = minOf(16 * 1024, bytes.size - offset)
                output.write(bytes, offset, count)
                offset += count
            }
            output.flush()
        }
        currentCoroutineContext().ensureActive()
        val total = bytes.size.toLong()
        val destination = openDestination()
            ?: throw WebUiDownloadException("Could not open the selected file for writing.")
        var written = 0L
        destination.use { output ->
            onProgress(WebUiDownloadProgress(WebUiDownloadPhase.SAVING, 0L, total))
            temp.inputStream().use { input ->
                val buffer = ByteArray(16 * 1024)
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val read = input.read(buffer)
                    if (read < 0) break
                    if (read == 0) continue
                    output.write(buffer, 0, read)
                    written += read
                    onProgress(WebUiDownloadProgress(WebUiDownloadPhase.SAVING, written, total))
                }
            }
            output.flush()
        }
        written
    } finally {
        temp.delete()
        runCatching {
            if (tempDirectory.list()?.isEmpty() == true) tempDirectory.delete()
        }
    }
}

