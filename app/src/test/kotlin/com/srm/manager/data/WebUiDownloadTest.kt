package com.srm.manager.data

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.OutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class WebUiDownloadTest {
    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun policyAcceptsOnlyTrustedLocalOrigin() {
        val ok = WebUiDownloadPolicy.sourceFrom(
            "https://phantomsu.local/downloads/tool.zip?token=1",
            "attachment; filename=\"tool.zip\"",
        )
        assertTrue(ok is WebUiDownloadSource.Available)
        val request = (ok as WebUiDownloadSource.Available).request
        assertEquals("downloads/tool.zip", request.path)
        assertEquals("https://phantomsu.local/downloads/tool.zip?token=1", request.url)
        assertEquals("tool.zip", request.suggestedFilename)

        for (url in listOf(
            null,
            "",
            "http://phantomsu.local/tool.zip",
            "https://evil.example/tool.zip",
            "https://phantomsu.local.evil.example/tool.zip",
            "https://phantomsu.local@evil.example/tool.zip",
            "https://phantomsu.local:8443/tool.zip",
            "https://user@phantomsu.local/tool.zip",
            "file:///etc/passwd",
            "content://com.example/tool.zip",
            "javascript:alert(1)",
        )) {
            assertEquals("expected untrusted: $url", WebUiDownloadSource.Untrusted, WebUiDownloadPolicy.sourceFrom(url, null))
        }
    }

    @Test
    fun suggestedFilenameUsesContentDispositionRfc5987PlainAndUrlFallbacks() {
        assertEquals(
            "report (final).zip",
            WebUiDownloadPolicy.suggestedFilename(
                "https://phantomsu.local/download?id=1",
                "attachment; filename=\"fallback.bin\"; filename*=UTF-8''report%20%28final%29.zip",
            ),
        )
        assertEquals(
            "my report.txt",
            WebUiDownloadPolicy.suggestedFilename(
                "https://phantomsu.local/files/ignored.bin",
                "attachment; filename=\"my report.txt\"",
            ),
        )
        assertEquals(
            "plain.txt",
            WebUiDownloadPolicy.suggestedFilename(
                "https://phantomsu.local/files/ignored.bin",
                "attachment; filename=plain.txt",
            ),
        )
        assertEquals(
            "report 2026.pdf",
            WebUiDownloadPolicy.suggestedFilename("https://phantomsu.local/files/report%202026.pdf", null),
        )
        assertEquals(
            "download.bin",
            WebUiDownloadPolicy.suggestedFilename("https://phantomsu.local/", null),
        )
        assertEquals(
            "passwd",
            WebUiDownloadPolicy.suggestedFilename("https://phantomsu.local/x", "attachment; filename=\"../../etc/passwd\""),
        )
        assertEquals(
            "win.ini",
            WebUiDownloadPolicy.suggestedFilename("https://phantomsu.local/x", "attachment; filename=\"..\\\\..\\\\win.ini\""),
        )
        assertEquals(
            "_bad__name_.txt",
            WebUiDownloadPolicy.suggestedFilename("https://phantomsu.local/x", "attachment; filename=\"<bad>|name?.txt\""),
        )
        assertEquals(
            "_bad__name_.txt",
            WebUiDownloadPolicy.suggestedFilename("https://phantomsu.local/files/%3Cbad%3E%7Cname%3F.txt", null),
        )
        val long = WebUiDownloadPolicy.suggestedFilename("https://phantomsu.local/x", "attachment; filename=\"" + "a".repeat(200) + ".gz\"")
        assertEquals(MAX_WEBUI_FILENAME_LENGTH, long.length)
        assertTrue(long.endsWith(".gz"))
        assertEquals(
            "download.bin",
            WebUiDownloadPolicy.sanitizeSuggestedFilename(".."),
        )
        assertEquals(
            "download.bin",
            WebUiDownloadPolicy.sanitizeSuggestedFilename("/"),
        )
    }

    @Test
    fun validateFilenameRejectsEmptyLongUnsafeAndReservedNames() {
        assertEquals(WebUiFilenameError.EMPTY, WebUiDownloadPolicy.validateFilename(""))
        assertEquals(WebUiFilenameError.EMPTY, WebUiDownloadPolicy.validateFilename("   "))
        assertEquals(WebUiFilenameError.TOO_LONG, WebUiDownloadPolicy.validateFilename("a".repeat(MAX_WEBUI_FILENAME_LENGTH + 1)))
        for (bad in listOf("a/b", "a\\b", "a:b", "a*b", "a?b", "a\"b", "a<b", "a>b", "a|b", "a\u0001b", "a\u007fb")) {
            assertEquals("expected invalid character: $bad", WebUiFilenameError.INVALID_CHARACTER, WebUiDownloadPolicy.validateFilename(bad))
        }
        for (reserved in listOf(".", "..", "name.", "name. ")) {
            assertEquals("expected reserved name: $reserved", WebUiFilenameError.RESERVED_NAME, WebUiDownloadPolicy.validateFilename(reserved))
        }
        assertNull(WebUiDownloadPolicy.validateFilename("report (final).zip"))
        assertNull(WebUiDownloadPolicy.validateFilename("report.zip"))
        assertEquals("report.zip", WebUiDownloadPolicy.normalizeFilename("  report.zip  "))
        assertEquals("name", WebUiDownloadPolicy.normalizeFilename("name "))
        assertNull(WebUiDownloadPolicy.normalizeFilename("bad/name"))
    }

    @Test
    fun transferCopiesAndReportsIndeterminateThenDeterminateProgress() = runBlocking {
        val directory = File(temp.root, "webui-download")
        val destination = ByteArrayOutputStream()
        val progress = mutableListOf<WebUiDownloadProgress>()
        val bytes = ByteArray(40_000) { (it % 251).toByte() }
        val written = transferWebUiDownload(
            tempDirectory = directory,
            fetch = { WebrootAsset(bytes = bytes) },
            openDestination = { destination },
            onProgress = { progress += it },
        )
        assertEquals(bytes.size.toLong(), written)
        assertTrue(destination.toByteArray().contentEquals(bytes))
        assertEquals(WebUiDownloadPhase.FETCHING, progress.first().phase)
        assertNull(progress.first().fraction)
        val saving = progress.filter { it.phase == WebUiDownloadPhase.SAVING }
        assertEquals(WebUiDownloadProgress(WebUiDownloadPhase.SAVING, 0L, bytes.size.toLong()), saving.first())
        assertEquals(WebUiDownloadProgress(WebUiDownloadPhase.SAVING, bytes.size.toLong(), bytes.size.toLong()), saving.last())
        assertEquals(1f, saving.last().fraction)
        assertTrue(saving.size >= 3)
        assertTrue(directory.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun transferRemovesTempOnFetchFailureWithoutOpeningDestination() {
        val directory = File(temp.root, "fetch-failure")
        var opens = 0
        val failure = assertThrows(WebUiDownloadException::class.java) {
            runBlocking {
                transferWebUiDownload(
                    tempDirectory = directory,
                    fetch = { WebrootAsset.failure("webroot file not found") },
                    openDestination = { opens++; ByteArrayOutputStream() },
                )
            }
        }
        assertEquals("webroot file not found", failure.message)
        assertEquals(0, opens)
        assertTrue(directory.listFiles().orEmpty().isEmpty())

        val thrown = assertThrows(IOException::class.java) {
            runBlocking {
                transferWebUiDownload(
                    tempDirectory = directory,
                    fetch = { throw IOException("transport failed") },
                    openDestination = { opens++; ByteArrayOutputStream() },
                )
            }
        }
        assertEquals("transport failed", thrown.message)
        assertEquals(0, opens)
        assertTrue(directory.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun transferRejectsOversizeAndMissingDestinationWithoutLeavingTemp() {
        val directory = File(temp.root, "limits")
        var opens = 0
        val oversize = assertThrows(WebUiDownloadException::class.java) {
            runBlocking {
                transferWebUiDownload(
                    tempDirectory = directory,
                    fetch = { WebrootAsset(bytes = ByteArray(9)) },
                    openDestination = { opens++; ByteArrayOutputStream() },
                    maxBytes = 8,
                )
            }
        }
        assertTrue(oversize.message.orEmpty().contains("exceeds"))
        assertEquals(0, opens)
        assertTrue(directory.listFiles().orEmpty().isEmpty())

        val missing = assertThrows(WebUiDownloadException::class.java) {
            runBlocking {
                transferWebUiDownload(
                    tempDirectory = directory,
                    fetch = { WebrootAsset(bytes = ByteArray(4)) },
                    openDestination = { opens++; null },
                )
            }
        }
        assertTrue(missing.message.orEmpty().contains("open"))
        assertEquals(1, opens)
        assertTrue(directory.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun transferCleansTempWhenSavingIsCancelled() {
        val directory = File(temp.root, "cancel")
        var opened = 0
        val output = object : OutputStream() {
            override fun write(b: Int) {
                throw CancellationException("cancelled while saving")
            }
        }
        val cancelled = assertThrows(CancellationException::class.java) {
            runBlocking {
                transferWebUiDownload(
                    tempDirectory = directory,
                    fetch = { WebrootAsset(bytes = ByteArray(32 * 1024)) },
                    openDestination = { opened++; output },
                )
            }
        }
        assertTrue(cancelled.message.orEmpty().contains("cancelled"))
        assertEquals(1, opened)
        assertTrue(directory.listFiles().orEmpty().isEmpty())
        assertFalse(directory.exists())
    }

    @Test
    fun transferHandlesEmptyFileAndProgressFraction() = runBlocking {
        val directory = File(temp.root, "empty")
        val destination = ByteArrayOutputStream()
        val progress = mutableListOf<WebUiDownloadProgress>()
        val written = transferWebUiDownload(
            tempDirectory = directory,
            fetch = { WebrootAsset(bytes = ByteArray(0)) },
            openDestination = { destination },
            onProgress = { progress += it },
        )
        assertEquals(0L, written)
        assertEquals(0, destination.size())
        assertEquals(WebUiDownloadProgress(WebUiDownloadPhase.SAVING, 0L, 0L), progress.last())
        assertEquals(1f, progress.last().fraction)
        assertTrue(directory.listFiles().orEmpty().isEmpty())

        assertNull(WebUiDownloadProgress(WebUiDownloadPhase.FETCHING, 5L, 10L).fraction)
        assertEquals(0.5f, WebUiDownloadProgress(WebUiDownloadPhase.SAVING, 5L, 10L).fraction)
        assertEquals(1f, WebUiDownloadProgress(WebUiDownloadPhase.SAVING, 50L, 10L).fraction)
        assertNull(WebUiDownloadProgress(WebUiDownloadPhase.SAVING, 5L, -1L).fraction)
    }
}
