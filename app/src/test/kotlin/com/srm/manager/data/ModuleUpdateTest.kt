package com.srm.manager.data

import java.io.File
import java.net.InetAddress
import java.net.URL
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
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
}
