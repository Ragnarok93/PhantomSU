package com.srm.manager.data

import java.io.IOException
import java.io.InputStream
import java.net.InetAddress
import java.net.Socket
import java.net.URI
import java.net.URL
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

private const val CONNECT_TIMEOUT_MS = 10_000
private const val READ_TIMEOUT_MS = 30_000

internal val systemHostResolver: (String) -> List<InetAddress> =
    { InetAddress.getAllByName(it).toList() }

/** Rejects private, loopback, link-local, carrier-grade NAT and multicast destinations. */
internal fun isPublicAddress(address: InetAddress): Boolean {
    if (address.isAnyLocalAddress || address.isLoopbackAddress || address.isLinkLocalAddress ||
        address.isSiteLocalAddress || address.isMulticastAddress) return false
    val raw = address.address
    if (raw.size == 4) {
        val b0 = raw[0].toInt() and 0xff
        val b1 = raw[1].toInt() and 0xff
        val b2 = raw[2].toInt() and 0xff
        if (b0 == 0 || b0 == 10 || b0 == 127) return false
        if (b0 == 100 && b1 in 64..127) return false
        if (b0 == 169 && b1 == 254) return false
        if (b0 == 172 && b1 in 16..31) return false
        if (b0 == 192 && b1 == 168) return false
        if (b0 == 192 && b1 == 0 && b2 == 0) return false
        if (b0 == 198 && (b1 == 18 || b1 == 19)) return false
        if (b0 >= 224) return false
        return true
    }
    if (raw.size == 16) {
        val b0 = raw[0].toInt() and 0xff
        if ((b0 and 0xfe) == 0xfc) return false // fc00::/7 unique local
        var mapped = true
        for (i in 0 until 10) {
            if (raw[i].toInt() != 0) {
                mapped = false
                break
            }
        }
        if (mapped) {
            val hi = raw[10].toInt() and 0xff
            val lo = raw[11].toInt() and 0xff
            if ((hi == 0xff && lo == 0xff) || (hi == 0 && lo == 0)) {
                return isPublicAddress(InetAddress.getByAddress(raw.copyOfRange(12, 16)))
            }
        }
        return true
    }
    return false
}

/** DNS failure, kept as an IllegalArgumentException for existing callers. */
internal class DownloadHostResolutionException(message: String, cause: Throwable? = null) :
    IllegalArgumentException(message, cause)

private fun resolveAddresses(
    host: String,
    resolve: (String) -> List<InetAddress>,
): List<InetAddress> = try {
    resolve(host)
} catch (cancelled: java.util.concurrent.CancellationException) {
    throw cancelled
} catch (failure: Exception) {
    throw DownloadHostResolutionException("Could not resolve download host.", failure)
}

/** A URL that passed validation together with the resolved address to connect to. */
internal class ValidatedDownload(val url: String, val address: InetAddress)

/** Validates syntax and every resolved address before a connection is opened. */
internal fun resolvePublicDownload(
    raw: String,
    resolve: (String) -> List<InetAddress> = systemHostResolver,
): ValidatedDownload {
    val normalized = indexUrl(raw)
        ?: throw IllegalArgumentException("Download URL must be a direct public HTTPS URL.")
    val host = URI(normalized).host
        ?: throw IllegalArgumentException("Download URL must be a direct public HTTPS URL.")
    val addresses = resolveAddresses(host, resolve)
    if (addresses.isEmpty() || addresses.any { !isPublicAddress(it) }) {
        throw IllegalArgumentException("Use a public HTTPS host.")
    }
    return ValidatedDownload(normalized, addresses.first())
}

internal fun validatePublicDownloadUrl(
    raw: String,
    resolve: (String) -> List<InetAddress> = systemHostResolver,
): String = resolvePublicDownload(raw, resolve).url

/** One response from the HTTP transport; tests supply fakes through [RepositoryDownloader]. */
internal class DownloadResponse(
    val status: Int,
    val location: String? = null,
    val contentLength: Long = -1,
    private val body: InputStream? = null,
    private val onClose: (() -> Unit)? = null,
) {
    fun openBody(): InputStream = body ?: throw IOException("Response has no body.")
    fun close() {
        runCatching { body?.close() }
        runCatching { onClose?.invoke() }
    }
}

/**
 * Runs [block] with [response] and closes the response as soon as the calling
 * coroutine is cancelled. Closing the body unblocks stalled socket reads, so a
 * cancelled download stops promptly instead of waiting for the read timeout.
 */
internal suspend fun <T> withCancellableResponse(
    response: DownloadResponse,
    block: suspend () -> T,
): T {
    try {
        currentCoroutineContext().ensureActive()
        return coroutineScope {
            val closer = launch(start = CoroutineStart.UNDISPATCHED) {
                try {
                    awaitCancellation()
                } finally {
                    response.close()
                }
            }
            try {
                val value = block()
                currentCoroutineContext().ensureActive()
                value
            } catch (failure: Throwable) {
                currentCoroutineContext().ensureActive()
                throw failure
            } finally {
                closer.cancel()
            }
        }
    } catch (failure: Throwable) {
        response.close()
        throw failure
    }
}

/** Keeps TLS SNI and certificate checks on the URL host while sockets target the pinned address. */
private class PinnedSslSocketFactory(
    private val delegate: SSLSocketFactory,
    private val tlsHost: String,
    private val pinnedAddress: InetAddress,
) : SSLSocketFactory() {
    private fun withSni(socket: Socket): Socket {
        if (socket is SSLSocket) {
            val params = socket.sslParameters
            params.serverNames = listOf(SNIHostName(tlsHost))
            socket.sslParameters = params
        }
        return socket
    }

    override fun getDefaultCipherSuites(): Array<String> = delegate.defaultCipherSuites
    override fun getSupportedCipherSuites(): Array<String> = delegate.supportedCipherSuites
    override fun createSocket(s: Socket, host: String, port: Int, autoClose: Boolean): Socket =
        withSni(delegate.createSocket(s, tlsHost, port, autoClose))
    override fun createSocket(host: String, port: Int): Socket =
        withSni(delegate.createSocket(pinnedAddress, port))
    override fun createSocket(host: String, port: Int, localHost: InetAddress, localPort: Int): Socket =
        withSni(delegate.createSocket(pinnedAddress, port, localHost, localPort))
    override fun createSocket(host: InetAddress, port: Int): Socket =
        withSni(delegate.createSocket(pinnedAddress, port))
    override fun createSocket(address: InetAddress, port: Int, localAddress: InetAddress, localPort: Int): Socket =
        withSni(delegate.createSocket(pinnedAddress, port, localAddress, localPort))
    override fun createSocket(): Socket = withSni(delegate.createSocket())
}

/** Replaces the host with the validated IP; path and query stay unchanged. */
internal fun pinnedHttpsUrl(url: URL, address: InetAddress): URL {
    val host = if (address.address.size == 16) "[${address.hostAddress}]" else address.hostAddress
    return URL("https://$host${url.file}")
}

internal fun openHttpsResponse(url: URL, address: InetAddress): DownloadResponse {
    val accept = if (url.host.equals("api.github.com", ignoreCase = true)) {
        "application/vnd.github+json"
    } else {
        "application/octet-stream, application/zip, */*"
    }
    return openHttpsResponse(url, address, accept, READ_TIMEOUT_MS)
}

internal fun openHttpsResponse(
    url: URL,
    address: InetAddress,
    accept: String,
    readTimeoutMs: Int,
): DownloadResponse {
    val originalHost = url.host
    val connection = pinnedHttpsUrl(url, address).openConnection() as HttpsURLConnection
    val defaultVerifier = HttpsURLConnection.getDefaultHostnameVerifier()
    try {
        connection.instanceFollowRedirects = false
        connection.connectTimeout = CONNECT_TIMEOUT_MS
        connection.readTimeout = readTimeoutMs
        connection.useCaches = false
        connection.requestMethod = "GET"
        connection.sslSocketFactory = PinnedSslSocketFactory(
            HttpsURLConnection.getDefaultSSLSocketFactory(),
            originalHost,
            address,
        )
        connection.hostnameVerifier = HostnameVerifier { _, session ->
            defaultVerifier.verify(originalHost, session)
        }
        connection.setRequestProperty("Host", originalHost)
        connection.setRequestProperty("User-Agent", "PhantomSU")
        connection.setRequestProperty("Accept", accept)
        val status = connection.responseCode
        val location = if (status in 300..399) connection.getHeaderField("Location") else null
        val length = connection.contentLengthLong
        if (status != 200) {
            return DownloadResponse(status, location, length, onClose = { connection.disconnect() })
        }
        val body = connection.inputStream
        return DownloadResponse(status, location, length, body = body, onClose = {
            runCatching { body.close() }
            connection.disconnect()
        })
    } catch (failure: Throwable) {
        runCatching { connection.disconnect() }
        throw failure
    }
}
