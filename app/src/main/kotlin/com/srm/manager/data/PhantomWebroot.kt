package com.srm.manager.data

import java.net.URI
import java.util.Locale

/** One file fetched from a module's webroot through srmd (`srm webroot --base64`). */
class WebrootAsset(val bytes: ByteArray? = null, val error: String? = null) {
    val ok: Boolean get() = error == null && bytes != null

    companion object {
        fun failure(message: String) = WebrootAsset(error = message.ifBlank { "webroot asset unavailable" })
    }
}

/** The WebView response built from one staged webroot file or a clean error. */
class WebrootResponse(
    val statusCode: Int,
    val reason: String,
    val mimeType: String,
    val encoding: String?,
    val bytes: ByteArray,
)

/**
 * Maps WebView requests for the synthetic https://phantomsu.local/ origin to
 * relative paths inside the module's webroot/. This layer only strips the
 * origin, ignores query/fragment, maps a directory URL to index.html and maps
 * daemon errors to HTTP statuses. Every file still goes through srmd's
 * openat/O_NOFOLLOW validator (`srm webroot --base64`), so traversal, control
 * characters and symlink escapes fail there.
 */
enum class NavigationAction { ALLOW, OPEN_EXTERNAL, BLOCK }

object PhantomWebroot {
    const val BASE_URL = "https://phantomsu.local/"
    private const val HOST = "phantomsu.local"

    private fun localUri(url: String?): URI? {
        if (url.isNullOrBlank()) return null
        val uri = try {
            URI(url)
        } catch (_: Exception) {
            return null
        }
        if (!"https".equals(uri.scheme, ignoreCase = true)) return null
        if (!HOST.equals(uri.host, ignoreCase = true)) return null
        if (uri.userInfo != null) return null
        if (uri.port != -1 && uri.port != 443) return null
        return uri
    }

    /** True only for the synthetic local origin that owns the module WebUI. */
    fun isTrustedPageUrl(url: String?): Boolean = localUri(url) != null

    /**
     * Main-frame navigation policy: local pages stay in the WebView, other
     * http(s) pages open in the browser, and every other scheme is blocked.
     */
    fun navigationAction(url: String?): NavigationAction {
        if (isTrustedPageUrl(url)) return NavigationAction.ALLOW
        val uri = try {
            URI(url ?: return NavigationAction.BLOCK)
        } catch (_: Exception) {
            return NavigationAction.BLOCK
        }
        val scheme = uri.scheme?.lowercase(Locale.ROOT)
        return if (scheme == "http" || scheme == "https") {
            NavigationAction.OPEN_EXTERNAL
        } else {
            NavigationAction.BLOCK
        }
    }

    fun blockedResponse(): WebrootResponse = WebrootResponse(
        403,
        "Forbidden",
        "text/plain",
        "utf-8",
        "blocked external request".toByteArray(Charsets.UTF_8),
    )

    fun requestPath(url: String): String? {
        val uri = localUri(url) ?: return null
        val raw = uri.path ?: ""
        val rel = raw.trimStart('/')
        if (rel.isEmpty()) return "index.html"
        // Control characters cannot cross the exec boundary. Route them to a
        // path the daemon rejects so the WebView gets a clean 400 instead of
        // a transport failure.
        if (rel.any { it.code < 0x20 || it.code == 0x7f }) return "../invalid"
        return if (rel.endsWith("/")) rel + "index.html" else rel
    }

    fun mimeType(path: String): String {
        val name = path.substringAfterLast('/').lowercase(Locale.ROOT)
        val ext = if ('.' in name) name.substringAfterLast('.') else ""
        return when (ext) {
            "html", "htm" -> "text/html"
            "js", "mjs" -> "text/javascript"
            "css" -> "text/css"
            "json" -> "application/json"
            "svg" -> "image/svg+xml"
            "png" -> "image/png"
            "jpg", "jpeg" -> "image/jpeg"
            "gif" -> "image/gif"
            "webp" -> "image/webp"
            "ico" -> "image/x-icon"
            "woff" -> "font/woff"
            "woff2" -> "font/woff2"
            "ttf" -> "font/ttf"
            "otf" -> "font/otf"
            "wasm" -> "application/wasm"
            "xml" -> "application/xml"
            "txt", "log", "md" -> "text/plain"
            "mp3" -> "audio/mpeg"
            "mp4" -> "video/mp4"
            else -> "application/octet-stream"
        }
    }

    fun encoding(mime: String): String? =
        if (mime.startsWith("text/") || mime == "application/json" ||
            mime == "application/javascript" || mime == "application/xml" ||
            mime == "image/svg+xml"
        ) "utf-8" else null

    fun response(path: String, asset: WebrootAsset): WebrootResponse {
        if (asset.ok) {
            val mime = mimeType(path)
            return WebrootResponse(200, "OK", mime, encoding(mime), asset.bytes ?: ByteArray(0))
        }
        val error = asset.error?.trim().orEmpty().ifEmpty { "webroot asset unavailable" }
        val lower = error.lowercase(Locale.ROOT)
        val (status, reason) = when {
            "invalid" in lower -> 400 to "Bad Request"
            "not found" in lower || "no webroot" in lower -> 404 to "Not Found"
            "session" in lower || "disabled" in lower || "remove-pending" in lower ->
                403 to "Forbidden"
            else -> 502 to "Bad Gateway"
        }
        return WebrootResponse(
            statusCode = status,
            reason = reason,
            mimeType = "text/plain",
            encoding = "utf-8",
            bytes = error.toByteArray(Charsets.UTF_8),
        )
    }
}
