package com.srm.manager.data

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.Base64
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** P1: bounded-memory upload, limits, empty packages and cancellation cleanup. */
class ModuleInstallStreamTest {

    private class FakeGateway(
        var blockUploads: CompletableDeferred<Unit>? = null,
    ) : SrmGateway {
        override val available = true
        val uploads = mutableMapOf<String, ByteArrayOutputStream>()
        val encoded = mutableMapOf<String, StringBuilder>()
        var installs = 0
        var cleaned = 0
        val uploadStarted = CompletableDeferred<Unit>()

        override suspend fun srm(session: Long?, vararg args: String): CommandResult =
            CommandResult(0, "", "")

        override suspend fun shell(script: String, stdin: String?): CommandResult {
            if (script.startsWith("umask 022; rm -rf -- ")) {
                val work = Regex("""mkdir -m 755 '([^']+)'""").find(script)?.groupValues?.get(1)
                    ?: return CommandResult(2, "", "bad init")
                uploads[work] = ByteArrayOutputStream()
                encoded[work] = StringBuilder()
                return CommandResult(0, "", "")
            }
            if (script.startsWith("base64 -d ")) {
                uploadStarted.complete(Unit)
                blockUploads?.await()
                val work = Regex("""'(/data/local/tmp/srm/import\.[a-f0-9]+)'/package\.zip""")
                    .find(script)?.groupValues?.get(1) ?: return CommandResult(2, "", "bad upload")
                encoded.getValue(work).append(stdin.orEmpty())
                return CommandResult(0, "", "")
            }
            if (script.contains(" install ") && script.startsWith("chmod 644 ")) {
                val work = Regex("""'(/data/local/tmp/srm/import\.[a-f0-9]+)'/package\.zip""")
                    .find(script)?.groupValues?.get(1) ?: return CommandResult(2, "", "bad install")
                uploads[work]?.write(Base64.getDecoder().decode(encoded.getValue(work).toString()))
                installs++
                return CommandResult(0, "installed fixture\n", "")
            }
            if (script.startsWith("rm -rf -- '")) {
                cleaned++
                return CommandResult(0, "", "")
            }
            return CommandResult(0, "", "")
        }
    }

    private class ShortReader(private val data: ByteArray) : InputStream() {
        private var index = 0
        override fun read(): Int = if (index < data.size) data[index++].toInt() and 0xff else -1
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (index >= data.size) return -1
            val count = minOf(len, 1, data.size - index)
            System.arraycopy(data, index, b, off, count)
            index += count
            return count
        }
        override fun available(): Int = 0
    }

    @Test
    fun defaultLimitMatchesNative128MiBMiB() {
        assertEquals(128L * 1024 * 1024, MAX_MODULE_ZIP_BYTES)
        assertEquals(0, ZIP_UPLOAD_CHUNK_BYTES % 3)
    }

    @Test
    fun emptyPackageIsRejectedAndCleanedUp() = runBlocking {
        val gateway = FakeGateway()
        val result = ManagerRepository(gateway).installModuleZip(
            session = 7,
            input = "".byteInputStream(),
        )
        assertTrue(result.exit != 0)
        assertTrue(result.stderr.contains("empty"))
        assertEquals(0, gateway.installs)
        assertEquals(1, gateway.cleaned)
    }

    @Test
    fun shortReadsAndUnknownLengthUploadExactBytes() = runBlocking {
        val gateway = FakeGateway()
        val data = ByteArray(26) { it.toByte() }
        val result = ManagerRepository(gateway).installModuleZip(
            session = 42,
            input = ShortReader(data),
            chunkBytes = 6,
        )
        assertEquals(0, result.exit)
        assertEquals(1, gateway.installs)
        val uploaded = gateway.uploads.values.single().toByteArray()
        assertArrayEquals(data, uploaded)
        assertEquals(1, gateway.cleaned)
    }

    @Test
    fun exactLimitIsAcceptedAndOneByteOverIsRejected() = runBlocking {
        val gateway = FakeGateway()
        val exact = ByteArray(8) { 0x41 }
        val ok = ManagerRepository(gateway).installModuleZip(
            session = 7,
            input = exact.inputStream(),
            maxBytes = 8,
            chunkBytes = 6,
        )
        assertEquals(0, ok.exit)
        assertArrayEquals(exact, gateway.uploads.values.single().toByteArray())

        val over = ManagerRepository(gateway).installModuleZip(
            session = 7,
            input = ByteArray(9) { 0x42 }.inputStream(),
            maxBytes = 8,
            chunkBytes = 6,
        )
        assertTrue(over.exit != 0)
        assertTrue(over.stderr.contains("exceeds"))
        assertEquals(1, gateway.installs)
        assertEquals(2, gateway.cleaned)
    }

    @Test
    fun cancellationRemovesStagingDirectory() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        val gateway = FakeGateway(blockUploads = gate)
        val job = async(Dispatchers.Default) {
            ManagerRepository(gateway).installModuleZip(
                session = 7,
                input = ByteArray(6) { 1 }.inputStream(),
                chunkBytes = 6,
            )
        }
        gateway.uploadStarted.await()
        job.cancelAndJoin()
        gate.complete(Unit)
        assertTrue("cleanup ran after cancellation", gateway.cleaned >= 1)
        assertEquals(0, gateway.installs)
    }
}
