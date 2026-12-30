package com.srm.manager.data

import java.io.File
import java.net.InetAddress
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.CancellationException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ManagerUpdateTest {
    @get:Rule
    val temp = TemporaryFolder()

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it.toInt() and 0xff) }

    private val publicAddress = InetAddress.getByName("93.184.216.34")

    private fun releaseWithAssets(jsonAssets: String): ReleaseInfo = UpdateChecker.parseRelease(
        """{"tag_name":"v0.2","body":"Notes","html_url":"https://github.com/Ragnarok93/PhantomSU/releases/tag/v0.2","assets":[$jsonAssets]}""",
    )

    @Test
    fun selectsOnlyVerifiedArm64ApkAsset() {
        val digest = "sha256:" + "a".repeat(64)
        val release = releaseWithAssets(
            """
            {"name":"PhantomSU-arm64-v8a-debug.apk","browser_download_url":"https://github.com/Ragnarok93/PhantomSU/releases/download/v0.2/debug.apk","size":1000,"digest":"$digest"},
            {"name":"PhantomSU-test-123-1.apk","browser_download_url":"https://github.com/Ragnarok93/PhantomSU/releases/download/v0.2/test.apk","size":1000,"digest":"$digest"},
            {"name":"PhantomSU-arm64-v8a-release.apk","browser_download_url":"https://github.com/Ragnarok93/PhantomSU/releases/download/v0.2/app.apk","size":1000,"digest":"not-a-digest"},
            {"name":"PhantomSU-arm64-v8a-release.apk","browser_download_url":"https://github.com/Ragnarok93/PhantomSU/releases/download/v0.2/app.apk","size":1000},
            {"name":"PhantomSU-arm64-v8a-release.apk","browser_download_url":"https://github.com/Ragnarok93/PhantomSU/releases/download/v0.2/app.apk","size":1000,"digest":"$digest"},
            {"name":"PhantomSU-armeabi-v7a-release.apk","browser_download_url":"https://github.com/Ragnarok93/PhantomSU/releases/download/v0.2/arm.apk","size":1000,"digest":"$digest"}
            """,
        )
        assertEquals(6, release.assets.size)
        val asset = selectUpdateAsset(release)
        assertTrue(asset != null)
        assertEquals("PhantomSU-arm64-v8a-release.apk", asset!!.name)
        assertEquals("https://github.com/Ragnarok93/PhantomSU/releases/download/v0.2/app.apk", asset.url)
        assertTrue(updateDigestMatches("a".repeat(64), asset.digest))
        assertFalse(updateDigestMatches("b".repeat(64), asset.digest))
        assertFalse(updateDigestMatches("a".repeat(64), "sha256:short"))
        assertTrue(formatByteSize(2L * 1024 * 1024).contains("MiB"))
    }

    @Test
    fun rejectsReleaseWithoutUsableApkAsset() {
        val release = releaseWithAssets(
            """{"name":"notes.txt","browser_download_url":"https://github.com/Ragnarok93/PhantomSU/releases/download/v0.2/notes.txt","size":10,"digest":"sha256:${"a".repeat(64)}"}""",
        )
        assertNull(selectUpdateAsset(release))
        val empty = UpdateChecker.parseRelease("""{"tag_name":"v0.2"}""")
        assertTrue(empty.assets.isEmpty())
    }

    @Test
    fun downloadVerifiesDigestSizeProgressAndRedirects() = runBlocking {
        val bytes = ByteArray(64 * 1024) { (it % 251).toByte() }
        val digest = "sha256:" + sha256(bytes)
        val asset = ReleaseAsset("PhantomSU-arm64-v8a.apk", "https://github.com/Ragnarok93/PhantomSU/releases/download/v0.2/app.apk", bytes.size.toLong(), digest)
        val progress = mutableListOf<Long>()
        val calls = mutableListOf<String>()
        val downloader = UpdateDownloader(
            resolveHost = { listOf(publicAddress) },
            openResponse = { url, _ ->
                calls += url.toString()
                if (calls.size == 1) {
                    DownloadResponse(302, location = "https://objects.githubusercontent.com/app.apk")
                } else {
                    DownloadResponse(200, contentLength = bytes.size.toLong(), body = bytes.inputStream())
                }
            },
        )
        val file = downloader.download(asset, temp.root) { done, total ->
            assertEquals(bytes.size.toLong(), total)
            progress += done
        }
        assertEquals(bytes.toList(), file.readBytes().toList())
        assertEquals(2, calls.size)
        assertEquals(bytes.size.toLong(), progress.last())
        assertTrue(progress.first() <= progress.last())
    }

    @Test
    fun updateFetchRunsBlockingNetworkWorkOffTheCallerThread() = runBlocking {
        val caller = Thread.currentThread().name
        var resolverThread = ""
        val json = """{"tag_name":"v0.2"}"""
        val body = UpdateChecker.fetch(
            UpdateChecker.DEFAULT_URL,
            resolveHost = {
                resolverThread = Thread.currentThread().name
                listOf(publicAddress)
            },
            openResponse = { _, _, _, _ ->
                assertFalse("network callback must leave caller thread", Thread.currentThread().name == caller)
                DownloadResponse(200, contentLength = json.toByteArray().size.toLong(), body = json.byteInputStream())
            },
        )
        assertEquals(json, body)
        assertFalse("resolver must leave caller thread", resolverThread == caller)
    }

    @Test
    fun updateFetchMapsHttpAndTransportFailures(): Unit = runBlocking {
        suspend fun fetchWith(
            resolve: (String) -> List<InetAddress> = { listOf(publicAddress) },
            status: Int = 200,
        ) = UpdateChecker.fetch(
            UpdateChecker.DEFAULT_URL,
            resolveHost = resolve,
            openResponse = { _, _, _, _ -> DownloadResponse(status, body = "{}".byteInputStream()) },
        )
        assertThrows(UpdateRateLimitException::class.java) { runBlocking { fetchWith(status = 403) } }
        assertThrows(UpdateRateLimitException::class.java) { runBlocking { fetchWith(status = 429) } }
        assertThrows(UpdateNotFoundException::class.java) { runBlocking { fetchWith(status = 404) } }
        assertThrows(UpdateServerException::class.java) { runBlocking { fetchWith(status = 503) } }
        assertThrows(DownloadHostResolutionException::class.java) {
            runBlocking { fetchWith(resolve = { throw java.net.UnknownHostException("api.github.com") }) }
        }
        assertThrows(UpdateEndpointException::class.java) {
            runBlocking { fetchWith(resolve = { listOf(InetAddress.getByName("10.0.0.5")) }) }
        }
        assertThrows(UpdateEndpointException::class.java) {
            runBlocking { UpdateChecker.fetch("https://example.org/release") }
        }
    }

    @Test
    fun updateCheckDistinguishesFailureStates() = runBlocking {
        suspend fun stateFor(error: Exception): UpdateState =
            UpdateChecker.check("0.1") { throw error }.state
        assertEquals(UpdateState.RATE_LIMITED, stateFor(UpdateRateLimitException("HTTP 429")))
        assertEquals(UpdateState.NO_RELEASE, stateFor(UpdateNoReleaseException("none")))
        assertEquals(UpdateState.NOT_FOUND, stateFor(UpdateNotFoundException("HTTP 404")))
        assertEquals(UpdateState.SERVER_ERROR, stateFor(UpdateServerException(500)))
        assertEquals(UpdateState.INVALID_ENDPOINT, stateFor(UpdateEndpointException("bad endpoint")))
        assertEquals(UpdateState.DNS_ERROR,
            stateFor(DownloadHostResolutionException("dns", java.net.UnknownHostException("host"))))
        assertEquals(UpdateState.TIMEOUT,
            stateFor(DownloadHostResolutionException("dns", java.net.SocketTimeoutException("timeout"))))
        assertEquals(UpdateState.TIMEOUT, stateFor(java.net.SocketTimeoutException("timeout")))
        assertEquals(UpdateState.DNS_ERROR, stateFor(java.net.UnknownHostException("host")))
        assertEquals(UpdateState.TLS_ERROR, stateFor(javax.net.ssl.SSLHandshakeException("bad cert")))
        assertEquals(UpdateState.OFFLINE, stateFor(java.io.IOException("offline")))
        assertEquals(UpdateState.MISSING_METADATA, stateFor(IllegalArgumentException("incomplete")))
        val cancelled = runCatching { UpdateChecker.check("0.1") { throw CancellationException("cancelled") } }
        assertTrue(cancelled.exceptionOrNull() is CancellationException)
    }

    @Test
    fun failedDownloadRemovesPartialFile() = runBlocking {
        val bytes = ByteArray(1024) { 1 }
        val asset = ReleaseAsset("PhantomSU-arm64-v8a.apk", "https://github.com/Ragnarok93/PhantomSU/releases/download/v0.2/app.apk", bytes.size.toLong(), "sha256:" + "0".repeat(64))
        val downloader = UpdateDownloader(
            resolveHost = { listOf(publicAddress) },
            openResponse = { _, _ -> DownloadResponse(200, contentLength = bytes.size.toLong(), body = bytes.inputStream()) },
        )
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { downloader.download(asset, temp.root) }
        }
        assertTrue(temp.root.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun oversizedAndMismatchedDownloadsFail() = runBlocking {
        val bytes = ByteArray(100) { 2 }
        val asset = ReleaseAsset("PhantomSU-arm64-v8a.apk", "https://github.com/Ragnarok93/PhantomSU/releases/download/v0.2/app.apk", 50, "sha256:" + sha256(bytes))
        val downloader = UpdateDownloader(
            resolveHost = { listOf(publicAddress) },
            openResponse = { _, _ -> DownloadResponse(200, contentLength = bytes.size.toLong(), body = bytes.inputStream()) },
        )
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { downloader.download(asset, temp.root) }
        }
        val cancelledAsset = asset.copy(size = bytes.size.toLong())
        var opened = false
        val cancelling = UpdateDownloader(
            resolveHost = { listOf(publicAddress) },
            openResponse = { _, _ ->
                opened = true
                throw CancellationException("cancelled")
            },
        )
        assertThrows(CancellationException::class.java) {
            runBlocking { cancelling.download(cancelledAsset, temp.root) }
        }
        assertTrue(opened)
        assertTrue(temp.root.listFiles().orEmpty().isEmpty())
    }

    private class StalledBodyInputStream : java.io.InputStream() {
        val started = CountDownLatch(1)
        val closed = CountDownLatch(1)
        private val release = CountDownLatch(1)
        private var first = true

        override fun read(): Int = error("bulk read expected")

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            if (first) {
                first = false
                buffer[offset] = 1
                return 1
            }
            started.countDown()
            release.await()
            throw java.io.IOException("closed")
        }

        override fun close() {
            closed.countDown()
            release.countDown()
        }

        fun release() = release.countDown()
    }

    @Test
    fun cancelledUpdateDownloadClosesStalledReadAndRemovesPartialFile() = runBlocking {
        val bytes = ByteArray(4096) { 1 }
        val asset = ReleaseAsset(
            "PhantomSU-arm64-v8a-release.apk",
            "https://github.com/Ragnarok93/PhantomSU/releases/download/v0.2/PhantomSU-arm64-v8a-release.apk",
            bytes.size.toLong(),
            "sha256:" + sha256(bytes),
        )
        val body = StalledBodyInputStream()
        val downloader = UpdateDownloader(
            resolveHost = { listOf(publicAddress) },
            openResponse = { _, _ -> DownloadResponse(200, contentLength = -1, body = body) },
        )
        val result = CompletableDeferred<Result<File>>()
        val job = launch(Dispatchers.Default) {
            result.complete(runCatching { downloader.download(asset, temp.root) })
        }
        try {
            assertTrue("Read did not stall", body.started.await(5, TimeUnit.SECONDS))
            job.cancel()
            val finished = withTimeoutOrNull(1_500) {
                job.join()
                true
            } == true
            assertTrue("Cancel waited for the stalled read", finished)
            assertTrue("Response body was not closed on cancel", body.closed.await(1, TimeUnit.SECONDS))
            val failure = result.await().exceptionOrNull()
            assertTrue("Expected cancellation, got $failure", failure is CancellationException)
            assertTrue("Partial update file left after cancel", temp.root.listFiles().orEmpty().isEmpty())
        } finally {
            body.release()
            withTimeoutOrNull(1_000) { job.join() }
        }
    }

    @Test
    fun cancelledUpdateFetchClosesStalledRead() = runBlocking {
        val body = StalledBodyInputStream()
        val result = CompletableDeferred<Result<String>>()
        val job = launch(Dispatchers.Default) {
            result.complete(runCatching {
                UpdateChecker.fetch(
                    UpdateChecker.DEFAULT_URL,
                    resolveHost = { listOf(publicAddress) },
                    openResponse = { _, _, _, _ ->
                        DownloadResponse(200, contentLength = -1, body = body)
                    },
                )
            })
        }
        try {
            assertTrue("Read did not stall", body.started.await(5, TimeUnit.SECONDS))
            job.cancel()
            val finished = withTimeoutOrNull(1_500) {
                job.join()
                true
            } == true
            assertTrue("Cancel waited for the stalled read", finished)
            assertTrue("Response body was not closed on cancel", body.closed.await(1, TimeUnit.SECONDS))
            val failure = result.await().exceptionOrNull()
            assertTrue("Expected cancellation, got $failure", failure is CancellationException)
        } finally {
            body.release()
            withTimeoutOrNull(1_000) { job.join() }
        }
    }
}
