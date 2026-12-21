package com.srm.manager.ui

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.CursorWrapper
import android.database.MatrixCursor
import android.net.Uri
import android.provider.OpenableColumns
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

class FakeDocumentProvider : ContentProvider() {
    override fun onCreate(): Boolean = true
    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor? = handler?.invoke(uri)

    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0

    companion object {
        var handler: ((Uri) -> Cursor?)? = null
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LocalPackageNameTest {
    private val context: Context = RuntimeEnvironment.getApplication()

    private fun providerName(displayName: String?): Cursor = MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME)).apply {
        if (displayName != null) addRow(arrayOf(displayName)) else addRow(arrayOfNulls<Any?>(1))
    }

    @Test
    fun providerDisplayNameIsPreferredForDownloadsAndSecondProvider() {
        Robolectric.setupContentProvider(FakeDocumentProvider::class.java, "downloads")
        Robolectric.setupContentProvider(FakeDocumentProvider::class.java, "media")
        FakeDocumentProvider.handler = { uri ->
            when (uri.authority) {
                "downloads" -> providerName("module-download.zip")
                "media" -> providerName("共享 模块.zip")
                else -> null
            }
        }
        val downloads = Uri.parse("content://downloads/document/msf:1000636821")
        val media = Uri.parse("content://media/document/msf:1000636822")
        assertEquals("module-download.zip", LocalPackageName.resolve(context.contentResolver, downloads))
        assertEquals("共享 模块.zip", LocalPackageName.resolve(context.contentResolver, media))
    }

    @Test
    fun duplicateUnicodeAndLongNamesArePreservedForPresentation() {
        Robolectric.setupContentProvider(FakeDocumentProvider::class.java, "docs")
        val longName = "long-" + "模块".repeat(80) + ".zip"
        FakeDocumentProvider.handler = { uri ->
            when (uri.lastPathSegment) {
                "one" -> providerName("same.zip")
                "two" -> providerName("same.zip")
                "unicode" -> providerName("备份 2026-12-21.zip")
                "long" -> providerName(longName)
                else -> null
            }
        }
        val resolver = context.contentResolver
        val one = Uri.parse("content://docs/document/one")
        val two = Uri.parse("content://docs/document/two")
        assertEquals("same.zip", LocalPackageName.resolve(resolver, one))
        assertEquals("same.zip", LocalPackageName.resolve(resolver, two))
        assertEquals("备份 2026-12-21.zip", LocalPackageName.resolve(resolver, Uri.parse("content://docs/document/unicode")))
        assertEquals(longName, LocalPackageName.resolve(resolver, Uri.parse("content://docs/document/long")))
    }

    @Test
    fun absentMetadataFallsBackToRecognizableFilenameOrNull() {
        Robolectric.setupContentProvider(FakeDocumentProvider::class.java, "downloads")
        FakeDocumentProvider.handler = { providerName(null) }
        val resolver = context.contentResolver
        assertEquals(
            "module.zip",
            LocalPackageName.resolve(resolver, Uri.parse("content://downloads/document/primary:Download/module.zip")),
        )
        assertNull(LocalPackageName.resolve(resolver, Uri.parse("content://downloads/document/msf:1000636821")))
        assertNull(LocalPackageName.resolve(resolver, Uri.parse("content://downloads/document/12345")))

        FakeDocumentProvider.handler = {
            MatrixCursor(arrayOf("other_column")).apply { addRow(arrayOf("ignored")) }
        }
        assertEquals(
            "fallback.zip",
            LocalPackageName.resolve(resolver, Uri.parse("content://downloads/document/fallback.zip")),
        )
        FakeDocumentProvider.handler = { MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME)) }
        assertNull(LocalPackageName.resolve(resolver, Uri.parse("content://downloads/document/msf:1000636821")))
    }

    @Test
    fun rawDocumentIdsAreNeverPresentedAsNames() {
        assertNull(LocalPackageName.normalizeProviderName("msf:1000636821"))
        assertNull(LocalPackageName.normalizeProviderName("  msf:1000636821  "))
        assertNull(LocalPackageName.normalizeProviderName("   "))
        assertEquals("bad name", LocalPackageName.normalizeProviderName("bad\nname"))
        assertEquals("Daily: backup.zip", LocalPackageName.normalizeProviderName("Daily: backup.zip"))
        assertNull(LocalPackageName.fallbackFileName(Uri.parse("content://downloads/document/msf:1000636821")))
        assertNull(LocalPackageName.fallbackFileName(Uri.parse("content://downloads/document/primary:1234")))
        assertEquals(
            "module.zip",
            LocalPackageName.fallbackFileName(Uri.parse("content://downloads/document/primary:Download/module.zip")),
        )
    }

    @Test
    fun queryFailureFallsBackAndCursorIsClosedOnEveryPath() {
        Robolectric.setupContentProvider(FakeDocumentProvider::class.java, "downloads")
        val resolver = context.contentResolver
        var closed = 0
        FakeDocumentProvider.handler = {
            object : CursorWrapper(providerName("ok.zip")) {
                override fun close() {
                    closed += 1
                    super.close()
                }
            }
        }
        assertEquals("ok.zip", LocalPackageName.resolve(resolver, Uri.parse("content://downloads/document/one")))
        assertEquals(1, closed)

        FakeDocumentProvider.handler = {
            object : CursorWrapper(providerName("")) {
                override fun close() {
                    closed += 1
                    super.close()
                }
            }
        }
        assertEquals(
            "tail.zip",
            LocalPackageName.resolve(resolver, Uri.parse("content://downloads/document/tail.zip")),
        )
        assertEquals(2, closed)

        FakeDocumentProvider.handler = {
            object : CursorWrapper(providerName("throws")) {
                override fun getString(columnIndex: Int): String = throw IllegalStateException("query row failure")
                override fun close() {
                    closed += 1
                    super.close()
                }
            }
        }
        assertEquals(
            "tail.zip",
            LocalPackageName.resolve(resolver, Uri.parse("content://downloads/document/tail.zip")),
        )
        assertEquals(3, closed)

        FakeDocumentProvider.handler = { throw SecurityException("provider denied") }
        assertEquals(
            "tail.zip",
            LocalPackageName.resolve(resolver, Uri.parse("content://downloads/document/tail.zip")),
        )
    }

    @Test
    fun cancellationIsPreserved() {
        Robolectric.setupContentProvider(FakeDocumentProvider::class.java, "downloads")
        FakeDocumentProvider.handler = { throw CancellationException("cancelled") }
        assertThrows(CancellationException::class.java) {
            LocalPackageName.resolve(context.contentResolver, Uri.parse("content://downloads/document/one"))
        }
    }

    @Test
    fun inaccessibleStreamFailureClosesStreamAndIsReported() {
        var closed = false
        val failing = object : InputStream() {
            override fun read(): Int = throw IOException("stream inaccessible")
            override fun close() {
                closed = true
            }
        }
        val dir = java.nio.file.Files.createTempDirectory("local-package-review").toFile()
        try {
            assertThrows(IOException::class.java) {
                failing.use { input ->
                    com.srm.manager.data.prepareLocalPackageReview(input, dir, "Selected package 2", emptyList())
                }
            }
            assertTrue(closed)
        } finally {
            dir.deleteRecursively()
        }
    }
}
