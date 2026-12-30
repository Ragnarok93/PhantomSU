package com.srm.manager.data

import java.io.File
import java.net.InetAddress
import java.net.URL
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ModuleUpdateTest {
    private val publicResolver: (String) -> List<InetAddress> = {
        listOf(InetAddress.getByName("93.184.216.34"))
    }

    private fun downloader(
        body: String,
        status: Int = 200,
        location: String? = null,
        contentLength: Long = body.toByteArray().size.toLong(),
        calls: MutableList<String>? = null,
    ) = RepositoryDownloader(
        resolveHost = publicResolver,
        openResponse = { url: URL, _: InetAddress ->
            calls?.add(url.toString())
            DownloadResponse(
                status = status,
                location = location,
                contentLength = contentLength,
                body = if (status == 200) body.byteInputStream() else null,
            )
        },
    )

    private suspend fun expectIllegalArgument(block: suspend () -> Unit) {
        try {
            block()
        } catch (_: IllegalArgumentException) {
            return
        }
        throw AssertionError("Expected IllegalArgumentException")
    }

    @Test
    fun parsesNewerUpdateAndSanitizesVersion() {
        val parsed = parseModuleUpdateJson(
            """
                {"version":"v1.2\n<next>","versionCode":12,
                 "zipUrl":"https://example.org/mod.zip",
                 "changelog":"https://example.org/notes.md"}
            """.trimIndent(),
            11,
        )
        assertNotNull(parsed)
        assertEquals("v1.2 <next>", parsed!!.version)
        assertEquals(12L, parsed.versionCode)
        assertEquals("https://example.org/mod.zip", parsed.zipUrl)
        assertEquals("https://example.org/notes.md", parsed.changelog)

        val stringCode = parseModuleUpdateJson(
            """{"version":"","versionCode":"42","zipUrl":"https://example.org/a.zip"}""",
            11,
        )!!
        assertEquals("42", stringCode.version)
        assertEquals(42L, stringCode.versionCode)
        assertEquals("", stringCode.changelog)
    }

    @Test
    fun rejectsSameOrOlderOrUnsafeUpdateDocuments() {
        assertNull(parseModuleUpdateJson(
            """{"version":"v1","versionCode":11,"zipUrl":"https://example.org/a.zip"}""", 11))
        assertNull(parseModuleUpdateJson(
            """{"version":"v0","versionCode":10,"zipUrl":"https://example.org/a.zip"}""", 11))
        assertNull(parseModuleUpdateJson(
            """{"version":"v12","zipUrl":"https://example.org/a.zip"}""", 11))
        assertNull(parseModuleUpdateJson(
            """{"version":"v12","versionCode":"abc","zipUrl":"https://example.org/a.zip"}""", 11))
        assertNull(parseModuleUpdateJson(
            """{"version":"v12","versionCode":12}""", 11))
        assertNull(parseModuleUpdateJson(
            """{"version":"v12","versionCode":12,"zipUrl":"http://example.org/a.zip"}""", 11))
        assertNull(parseModuleUpdateJson(
            """{"version":"v12","versionCode":12,"zipUrl":"https://127.0.0.1/a.zip"}""", 11))
        assertNull(parseModuleUpdateJson("not json", 11))
        assertNull(parseModuleUpdateJson("""[{"versionCode":12}]""", 11))
    }

    @Test
    fun clientChecksUpdateOverPinnedTransportAndFollowsRedirects() {
        runBlocking {
            val calls = mutableListOf<String>()
            val redirecting = ModuleUpdateClient(
                downloader(
                    body = "{}",
                    status = 302,
                    location = "https://cdn.example.org/update.json",
                    calls = calls,
                ),
            )
            expectIllegalArgument {
                redirecting.check("https://example.org/update.json", 1)
            }
            assertTrue(calls.size > 1)
            assertTrue(calls.all { it.startsWith("https://") })

            val update = ModuleUpdateClient(
                downloader(
                    """{"version":"1.1","versionCode":2,"zipUrl":"https://example.org/mod.zip"}""",
                ),
            ).check("https://example.org/update.json", 1)!!
            assertEquals("1.1", update.version)
            assertEquals(2L, update.versionCode)

            assertNull(
                ModuleUpdateClient(
                    downloader(
                        """{"version":"1.0","versionCode":1,"zipUrl":"https://example.org/mod.zip"}""",
                    ),
                ).check("https://example.org/update.json", 1),
            )
        }
    }

    @Test
    fun clientRejectsOversizeOrFailedUpdateDocuments() {
        runBlocking {
            val oversized = ModuleUpdateClient(
                downloader("{}", contentLength = MAX_UPDATE_JSON_BYTES + 1L),
            )
            expectIllegalArgument {
                oversized.check("https://example.org/update.json", 1)
            }
            val failed = ModuleUpdateClient(downloader("", status = 503, contentLength = -1))
            try {
                failed.check("https://example.org/update.json", 1)
                throw AssertionError("Expected HTTP failure")
            } catch (failure: IllegalArgumentException) {
                assertTrue(failure.message.orEmpty().contains("HTTP 503"))
            }
            val privateUrl = ModuleUpdateClient(downloader("{}"))
            expectIllegalArgument {
                privateUrl.check("http://example.org/update.json", 1)
            }
        }
    }

    @Test
    fun changelogSupportsInlineTextAndPublicUrl() {
        runBlocking {
            val inline = ModuleUpdateInfo("1.1", 2, "https://example.org/mod.zip", "Inline notes\nline 2")
            assertEquals("Inline notes\nline 2", ModuleUpdateClient(downloader("")).changelog(inline))

            val fromUrl = ModuleUpdateInfo(
                "1.1", 2, "https://example.org/mod.zip", "https://example.org/notes.md",
            )
            assertEquals("# Notes", ModuleUpdateClient(downloader("# Notes")).changelog(fromUrl))

            val badUrl = ModuleUpdateInfo(
                "1.1", 2, "https://example.org/mod.zip", "http://example.org/notes.md",
            )
            expectIllegalArgument {
                ModuleUpdateClient(downloader("x")).changelog(badUrl)
            }
            val empty = ModuleUpdateInfo("1.1", 2, "https://example.org/mod.zip", "")
            assertEquals("", ModuleUpdateClient(downloader("")).changelog(empty))
        }
    }

    @Test
    fun downloadWritesUpdateZipAndCleansUpFailures() {
        runBlocking {
            val directory = Files.createTempDirectory("module-update-test").toFile()
            val info = ModuleUpdateInfo("1.1", 2, "https://example.org/mod.zip", "")
            val client = ModuleUpdateClient(downloader("PKupdate"))
            try {
                val file = client.download(info, File(directory, "nested"))
                assertTrue(file.exists())
                assertEquals("PKupdate", file.readText())
                assertTrue(file.name.endsWith(".zip"))
                file.delete()

                val bad = ModuleUpdateInfo("1.1", 2, "http://example.org/mod.zip", "")
                expectIllegalArgument {
                    client.download(bad, directory)
                }
                assertTrue(directory.listFiles().orEmpty().none { it.name.endsWith(".zip") })
            } finally {
                directory.deleteRecursively()
            }
        }
    }

    @Test
    fun downloadReportsByteProgressForKnownAndUnknownSizes() {
        runBlocking {
            val directory = Files.createTempDirectory("module-update-progress").toFile()
            val info = ModuleUpdateInfo("1.1", 2, "https://example.org/mod.zip", "")
            try {
                val known = mutableListOf<DownloadProgress>()
                val file = ModuleUpdateClient(downloader("PKupdate")).download(info, directory) { known += it }
                assertEquals(DownloadProgress(0, 8), known.first())
                assertEquals(DownloadProgress(8, 8), known.last())
                assertEquals(1f, known.last().fraction ?: 0f)
                file.delete()

                val unknown = mutableListOf<DownloadProgress>()
                val partial = ModuleUpdateClient(downloader("PK", contentLength = -1))
                    .download(info, directory) { unknown += it }
                assertEquals(DownloadProgress(0, -1), unknown.first())
                assertEquals(DownloadProgress(2, -1), unknown.last())
                assertNull(unknown.last().fraction)
                partial.delete()
            } finally {
                directory.deleteRecursively()
            }
        }
    }

    @Test
    fun checkResultDistinguishesUpToDateMalformedTransportAndMetadata() {
        runBlocking {
            val upToDate = ModuleUpdateClient(
                downloader("""{"version":"1.0","versionCode":1,"zipUrl":"https://example.org/mod.zip"}"""),
            ).checkResult("https://example.org/update.json", 1)
            assertEquals(ModuleUpdateCheckResult.UpToDate, upToDate)

            val malformed = ModuleUpdateClient(downloader("not json")).checkResult(
                "https://example.org/update.json",
                1,
            )
            assertEquals(ModuleUpdateCheckResult.Malformed, malformed)

            val badCode = ModuleUpdateClient(
                downloader("""{"version":"2.0","versionCode":"abc","zipUrl":"https://example.org/mod.zip"}"""),
            ).checkResult("https://example.org/update.json", 1)
            assertEquals(ModuleUpdateCheckResult.Malformed, badCode)

            val transport = ModuleUpdateClient(downloader("", status = 503, contentLength = -1))
                .checkResult("https://example.org/update.json", 1)
            assertTrue(transport is ModuleUpdateCheckResult.TransportFailure)
            assertTrue((transport as ModuleUpdateCheckResult.TransportFailure).detail.contains("HTTP 503"))

            val missing = ModuleUpdateClient(downloader("{}")).checkResult("", 1)
            assertEquals(ModuleUpdateCheckResult.MetadataUnavailable, missing)
            val unknownCode = ModuleUpdateClient(downloader("{}")).checkResult(
                "https://example.org/update.json",
                null,
            )
            assertEquals(ModuleUpdateCheckResult.MetadataUnavailable, unknownCode)

            val available = ModuleUpdateClient(
                downloader("""{"version":"2.0","versionCode":2,"zipUrl":"https://cdn.example.org/mod.zip"}"""),
            ).checkResult("https://example.org/update.json", 1)
            assertTrue(available is ModuleUpdateCheckResult.Available)
            assertEquals("cdn.example.org", (available as ModuleUpdateCheckResult.Available).info.sourceHost)
        }
    }

    @Test
    fun interruptedOrCancelledDownloadRemovesPartialFile() {
        runBlocking {
            val directory = Files.createTempDirectory("module-update-interrupt").toFile()
            try {
                val info = ModuleUpdateInfo("2.0", 2, "https://example.org/mod.zip", "")
                val interruptedBody = object : java.io.InputStream() {
                    private var sent = 0
                    override fun read(): Int {
                        if (sent++ < 4) return 'P'.code
                        throw java.io.IOException("connection reset")
                    }
                }
                val interrupted = ModuleUpdateClient(
                    RepositoryDownloader(
                        resolveHost = publicResolver,
                        openResponse = { _, _ ->
                            DownloadResponse(200, contentLength = -1, body = interruptedBody)
                        },
                    ),
                )
                try {
                    interrupted.download(info, directory)
                    throw AssertionError("Expected interrupted download to fail")
                } catch (failure: java.io.IOException) {
                    assertTrue(failure.message.orEmpty().contains("reset"))
                }
                assertTrue(directory.listFiles().orEmpty().none { it.name.endsWith(".zip") })

                val cancelledBody = object : java.io.InputStream() {
                    private var sent = 0
                    override fun read(): Int {
                        if (sent++ < 2) return 'P'.code
                        throw kotlinx.coroutines.CancellationException("cancelled")
                    }
                }
                val cancelled = ModuleUpdateClient(
                    RepositoryDownloader(
                        resolveHost = publicResolver,
                        openResponse = { _, _ ->
                            DownloadResponse(200, contentLength = -1, body = cancelledBody)
                        },
                    ),
                )
                try {
                    cancelled.download(info, directory)
                    throw AssertionError("Expected cancelled download to fail")
                } catch (_: kotlinx.coroutines.CancellationException) {
                    // expected
                }
                assertTrue(directory.listFiles().orEmpty().none { it.name.endsWith(".zip") })
            } finally {
                directory.deleteRecursively()
            }
        }
    }

    @Test
    fun cancelledDownloadClosesStalledResponseAndCleansArchive() = runBlocking {
        val directory = Files.createTempDirectory("module-update-cancel-stalled").toFile()
        val started = CountDownLatch(1)
        val closed = CountDownLatch(1)
        val release = CountDownLatch(1)
        val stalledBody = object : java.io.InputStream() {
            private var first = true
            override fun read(): Int = error("bulk read expected")
            override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                if (first) {
                    first = false
                    buffer[offset] = 'P'.code.toByte()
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
        }
        val info = ModuleUpdateInfo("2.0", 2, "https://example.org/mod.zip", "")
        val client = ModuleUpdateClient(
            RepositoryDownloader(
                resolveHost = publicResolver,
                openResponse = { _, _ ->
                    DownloadResponse(200, contentLength = -1, body = stalledBody)
                },
            ),
        )
        val result = CompletableDeferred<Result<File>>()
        val job = launch(Dispatchers.Default) {
            result.complete(runCatching { client.download(info, directory) })
        }
        try {
            assertTrue("Read did not stall", started.await(5, TimeUnit.SECONDS))
            job.cancel()
            val finished = withTimeoutOrNull(1_500) {
                job.join()
                true
            } == true
            assertTrue("Cancel waited for the stalled read", finished)
            assertTrue("Response body was not closed on cancel", closed.await(1, TimeUnit.SECONDS))
            val failure = result.await().exceptionOrNull()
            assertTrue("Expected cancellation, got $failure", failure is CancellationException)
            assertTrue("Archive left after cancel", directory.listFiles().orEmpty().isEmpty())
        } finally {
            release.countDown()
            withTimeoutOrNull(1_000) { job.join() }
            directory.deleteRecursively()
        }
    }
}
