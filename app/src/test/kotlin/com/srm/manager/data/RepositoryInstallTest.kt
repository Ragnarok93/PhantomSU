package com.srm.manager.data

import java.io.File
import java.net.InetAddress
import java.net.URL
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class RepositoryInstallTest {
    private val publicResolver: (String) -> List<InetAddress> = {
        listOf(InetAddress.getByName("93.184.216.34"))
    }

    private fun module(
        id: String = "mod",
        name: String = "Module",
        project: String = "https://github.com/acme/mod",
        downloadUrl: String? = null,
    ) = CatalogModule(
        name = name,
        author = "A",
        description = "D",
        license = "MIT",
        project = project,
        id = id,
        downloadUrl = downloadUrl,
    )

    @Test
    fun githubRepoParsingRejectsNonRepoUrls() {
        assertEquals(GithubRepo("acme", "mod"), githubRepoFromProject("https://github.com/acme/mod"))
        assertEquals(GithubRepo("acme", "mod"), githubRepoFromProject("https://github.com/acme/mod/"))
        assertEquals(GithubRepo("acme", "mod"), githubRepoFromProject("https://github.com/acme/mod.git"))
        assertNull(githubRepoFromProject("https://gitlab.com/acme/mod"))
        assertNull(githubRepoFromProject("https://github.com/acme/mod/tree/main"))
        assertNull(githubRepoFromProject("https://github.com/acme"))
        assertNull(githubRepoFromProject("https://github.com/acme/.."))
        assertNull(githubRepoFromProject("http://github.com/acme/mod"))
        assertNull(githubRepoFromProject("https://github.com/acme/mod?tab=readme"))
    }

    @Test
    fun downloadSourceRequiresDirectUrlOrGithubRepo() {
        assertTrue(module().hasDownloadSource())
        assertFalse(module(project = "https://example.org/mod").hasDownloadSource())
        assertTrue(module(project = "https://example.org/mod", downloadUrl = "https://example.org/mod.zip").hasDownloadSource())
    }

    @Test
    fun picksZipReleaseAssetAndPrefersMatchingName() {
        val json = """
            [{"tag_name":"v1.0","assets":[
              {"name":"notes.txt","browser_download_url":"https://github.com/acme/mod/releases/download/v1.0/notes.txt"},
              {"name":"other.zip","browser_download_url":"https://github.com/acme/mod/releases/download/v1.0/other.zip"},
              {"name":"mod-v1.0.zip","browser_download_url":"https://github.com/acme/mod/releases/download/v1.0/mod-v1.0.zip"},
              {"name":"bad.zip","browser_download_url":"http://github.com/acme/mod/releases/download/v1.0/bad.zip"}
            ]}]
        """.trimIndent()
        assertEquals(
            "https://github.com/acme/mod/releases/download/v1.0/mod-v1.0.zip",
            selectGithubZipAsset(json, preferred = "mod"),
        )
        assertEquals(
            "https://github.com/acme/mod/releases/download/v1.0/other.zip",
            selectGithubZipAsset(json, preferred = "unknown"),
        )
        assertNull(selectGithubZipAsset("""[{"assets":[{"name":"a.txt","browser_download_url":"https://github.com/a/b.zip"}]}]"""))
        assertNull(selectGithubZipAsset("""{"message":"Not Found"}"""))
        assertNull(selectGithubZipAsset("not json"))
        assertNull(selectGithubZipAsset("[]"))
    }

    @Test
    fun publicAddressCheckRejectsPrivateAndSpecialRanges() {
        for (address in listOf(
            "0.0.0.0", "10.0.0.1", "100.64.0.1", "127.0.0.1", "169.254.1.2",
            "172.16.0.1", "192.168.1.1", "198.18.0.1", "224.0.0.1",
            "::", "::1", "fc00::1", "fd12::1", "fe80::1", "ff02::1",
        )) {
            assertFalse("$address must be rejected", isPublicAddress(InetAddress.getByName(address)))
        }
        assertTrue(isPublicAddress(InetAddress.getByName("8.8.8.8")))
        assertTrue(isPublicAddress(InetAddress.getByName("1.1.1.1")))
        assertTrue(isPublicAddress(InetAddress.getByName("2606:4700:4700::1111")))
    }

    @Test
    fun validatesHttpsSyntaxAndResolvedHost() {
        assertEquals(
            "https://example.org/mod.zip",
            validatePublicDownloadUrl("HTTPS://EXAMPLE.org:443/a/../mod.zip", publicResolver),
        )
        for (bad in listOf(
            "http://example.org/mod.zip",
            "https://user@example.org/mod.zip",
            "https://example.org/mod.zip#frag",
            "https://127.0.0.1/mod.zip",
            "https://localhost/mod.zip",
            "https://example.org:8443/mod.zip",
            "file:///tmp/mod.zip",
        )) {
            assertThrows(IllegalArgumentException::class.java) {
                validatePublicDownloadUrl(bad, publicResolver)
            }
        }
        assertThrows(IllegalArgumentException::class.java) {
            validatePublicDownloadUrl("https://private.example.org/mod.zip") {
                listOf(InetAddress.getByName("10.1.2.3"))
            }
        }
        assertThrows(IllegalArgumentException::class.java) {
            validatePublicDownloadUrl("https://private.example.org/mod.zip") {
                throw java.net.UnknownHostException("none")
            }
        }
    }

    @Test
    fun pinsUrlToCheckedAddressForIpv4AndIpv6() {
        assertEquals(
            "https://93.184.216.34/mod.zip?x=1",
            pinnedHttpsUrl(
                URL("https://example.org/mod.zip?x=1"),
                InetAddress.getByName("93.184.216.34"),
            ).toString(),
        )
        val ipv6 = InetAddress.getByName("2606:4700:4700::1111")
        assertEquals(
            "https://[${ipv6.hostAddress}]/mod.zip",
            pinnedHttpsUrl(URL("https://example.org/mod.zip"), ipv6).toString(),
        )
    }

    @Test
    fun resolvesExplicitDownloadUrlWithoutGithubLookup(): Unit = runBlocking {
        var fetched = 0
        val downloader = RepositoryDownloader(
            resolveHost = publicResolver,
            openResponse = { _, _ ->
                fetched++
                DownloadResponse(500)
            },
        )
        val url = downloader.resolveDownloadUrl(
            module(downloadUrl = "https://example.org/files/mod.zip"),
        )
        assertEquals("https://example.org/files/mod.zip", url)
        assertEquals(0, fetched)
    }

    @Test
    fun resolvesLatestGithubZipAsset(): Unit = runBlocking {
        val requested = mutableListOf<String>()
        val json = """[{"assets":[{"name":"mod.zip","browser_download_url":"https://github.com/acme/mod/releases/download/v1/mod.zip"}]}]"""
        val downloader = RepositoryDownloader(
            resolveHost = publicResolver,
            openResponse = { url, _ ->
                requested += url.toString()
                DownloadResponse(200, contentLength = json.toByteArray().size.toLong(), body = json.byteInputStream())
            },
        )
        val url = downloader.resolveDownloadUrl(module())
        assertEquals("https://github.com/acme/mod/releases/download/v1/mod.zip", url)
        assertEquals(listOf("https://api.github.com/repos/acme/mod/releases?per_page=1"), requested)

        assertNull(
            RepositoryDownloader(
                resolveHost = publicResolver,
                openResponse = { _, _ -> DownloadResponse(200, body = "[]".byteInputStream()) },
            ).resolveDownloadUrl(module(id = "other")),
        )
        assertNull(downloader.resolveDownloadUrl(module(project = "https://example.org/mod")))
    }

    @Test
    fun followsValidatedRedirectsAndWritesFile(): Unit = runBlocking {
        val directory = Files.createTempDirectory("repo-download-test").toFile()
        val dest = File(directory, "mod.zip")
        val calls = mutableListOf<String>()
        val downloader = RepositoryDownloader(
            resolveHost = publicResolver,
            openResponse = { url, _ ->
                calls += url.toString()
                when (url.host) {
                    "example.org" -> DownloadResponse(302, location = "https://cdn.example.org/mod.zip")
                    else -> DownloadResponse(200, contentLength = 5, body = "PKabc".byteInputStream())
                }
            },
        )
        try {
            val progress = mutableListOf<DownloadProgress>()
            downloader.downloadUrl("https://example.org/mod.zip", dest) { progress += it }
            assertEquals("PKabc", dest.readText())
            assertEquals(
                listOf("https://example.org/mod.zip", "https://cdn.example.org/mod.zip"),
                calls,
            )
            assertEquals(DownloadProgress(0, 5), progress.first())
            assertEquals(DownloadProgress(5, 5), progress.last())
            assertEquals(1f, progress.last().fraction ?: 0f)
        } finally {
            dest.delete()
            directory.delete()
        }
    }

    @Test
    fun connectsToValidatedAddressWhenDnsChanges(): Unit = runBlocking {
        val directory = Files.createTempDirectory("repo-download-test").toFile()
        val dest = File(directory, "mod.zip")
        val publicAddress = InetAddress.getByName("93.184.216.34")
        val changedAddress = InetAddress.getByName("192.168.1.9")
        var lookups = 0
        val connected = mutableListOf<InetAddress>()
        val downloader = RepositoryDownloader(
            resolveHost = {
                lookups++
                listOf(if (lookups == 1) publicAddress else changedAddress)
            },
            openResponse = { _, address ->
                connected += address
                DownloadResponse(200, contentLength = 5, body = "PKabc".byteInputStream())
            },
        )
        try {
            downloader.downloadUrl("https://changing.example.org/mod.zip", dest)
            assertEquals("validation must resolve once", 1, lookups)
            assertEquals(listOf(publicAddress), connected)
            assertEquals("PKabc", dest.readText())
        } finally {
            dest.delete()
            directory.delete()
        }
    }

    @Test
    fun downloadReportsIndeterminateProgressWhenSizeIsUnknown(): Unit = runBlocking {
        val directory = Files.createTempDirectory("repo-download-test").toFile()
        val dest = File(directory, "mod.zip")
        try {
            val downloader = RepositoryDownloader(
                resolveHost = publicResolver,
                openResponse = { _, _ ->
                    DownloadResponse(200, contentLength = -1, body = "PK".byteInputStream())
                },
            )
            val progress = mutableListOf<DownloadProgress>()
            downloader.downloadUrl("https://example.org/mod.zip", dest) { progress += it }
            assertEquals(DownloadProgress(0, -1), progress.first())
            assertEquals(DownloadProgress(2, -1), progress.last())
            assertNull(progress.last().fraction)
        } finally {
            dest.delete()
            directory.delete()
        }
    }

    @Test
    fun rejectsUnsafeRedirectBeforeOpeningTarget(): Unit = runBlocking {
        val directory = Files.createTempDirectory("repo-download-test").toFile()
        val dest = File(directory, "mod.zip")
        var calls = 0
        try {
            val privateTarget = RepositoryDownloader(
                resolveHost = { host ->
                    if (host == "private.example.org") listOf(InetAddress.getByName("192.168.1.9"))
                    else listOf(InetAddress.getByName("93.184.216.34"))
                },
                openResponse = { _, _ ->
                    calls++
                    DownloadResponse(302, location = "https://private.example.org/mod.zip")
                },
            )
            assertThrows(IllegalArgumentException::class.java) {
                runBlocking { privateTarget.downloadUrl("https://example.org/mod.zip", dest) }
            }
            assertEquals("target must not be opened", 1, calls)
            assertFalse(dest.exists())

            val downgrade = RepositoryDownloader(
                resolveHost = publicResolver,
                openResponse = { _, _ ->
                    calls++
                    DownloadResponse(302, location = "http://example.org/mod.zip")
                },
            )
            assertThrows(IllegalArgumentException::class.java) {
                runBlocking { downgrade.downloadUrl("https://example.org/mod.zip", dest) }
            }
            assertEquals(2, calls)
            assertFalse(dest.exists())
        } finally {
            dest.delete()
            directory.delete()
        }
    }

    @Test
    fun enforcesRedirectLimitAndSizeLimit(): Unit = runBlocking {
        val directory = Files.createTempDirectory("repo-download-test").toFile()
        val dest = File(directory, "mod.zip")
        try {
            val looping = RepositoryDownloader(
                maxRedirects = 2,
                resolveHost = publicResolver,
                openResponse = { _, _ -> DownloadResponse(302, location = "https://example.org/loop.zip") },
            )
            val redirectError = assertThrows(IllegalArgumentException::class.java) {
                runBlocking { looping.downloadUrl("https://example.org/loop.zip", dest) }
            }
            assertTrue(redirectError.message.orEmpty().contains("redirect", ignoreCase = true))

            val tooBigDeclared = RepositoryDownloader(
                maxBytes = 4,
                resolveHost = publicResolver,
                openResponse = { _, _ -> DownloadResponse(200, contentLength = 5, body = "12345".byteInputStream()) },
            )
            val declaredError = assertThrows(IllegalArgumentException::class.java) {
                runBlocking { tooBigDeclared.downloadUrl("https://example.org/big.zip", dest) }
            }
            assertTrue(declaredError.message.orEmpty().contains("exceeds", ignoreCase = true))
            assertFalse(dest.exists())

            val tooBigStreaming = RepositoryDownloader(
                maxBytes = 4,
                resolveHost = publicResolver,
                openResponse = { _, _ -> DownloadResponse(200, contentLength = -1, body = "12345".byteInputStream()) },
            )
            val streamedError = assertThrows(IllegalArgumentException::class.java) {
                runBlocking { tooBigStreaming.downloadUrl("https://example.org/big.zip", dest) }
            }
            assertTrue(streamedError.message.orEmpty().contains("exceeds", ignoreCase = true))
            assertFalse(dest.exists())

            val empty = RepositoryDownloader(
                resolveHost = publicResolver,
                openResponse = { _, _ -> DownloadResponse(200, body = ByteArray(0).inputStream()) },
            )
            val emptyError = assertThrows(IllegalArgumentException::class.java) {
                runBlocking { empty.downloadUrl("https://example.org/empty.zip", dest) }
            }
            assertTrue(emptyError.message.orEmpty().contains("empty", ignoreCase = true))
            assertFalse(dest.exists())
        } finally {
            dest.delete()
            directory.delete()
        }
    }

    @Test
    fun downloadReturnsTempFileAndRejectsMissingSource(): Unit = runBlocking {
        val directory = Files.createTempDirectory("repo-download-test").toFile()
        try {
            val downloader = RepositoryDownloader(
                resolveHost = publicResolver,
                openResponse = { _, _ -> DownloadResponse(200, body = "PK".byteInputStream()) },
            )
            val file = downloader.download(
                module(downloadUrl = "https://example.org/mod.zip"),
                File(directory, "cache"),
            )
            assertNotNull(file)
            assertTrue(file.exists())
            assertEquals("PK", file.readText())
            file.delete()

            assertThrows(IllegalArgumentException::class.java) {
                runBlocking {
                    downloader.download(
                        module(project = "https://example.org/mod"),
                        File(directory, "cache"),
                    )
                }
            }
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun sizeLimitMatchesValidatorAndNativeLimit() {
        assertEquals(128L * 1024 * 1024, MAX_REPOSITORY_ZIP_BYTES)
        assertEquals(ModuleZipValidator.MAX_ARCHIVE_BYTES, MAX_REPOSITORY_ZIP_BYTES)
    }
}
