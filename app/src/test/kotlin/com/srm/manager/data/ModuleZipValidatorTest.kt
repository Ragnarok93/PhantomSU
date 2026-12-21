package com.srm.manager.data

import java.io.ByteArrayOutputStream
import java.util.zip.CRC32
import org.apache.commons.compress.archivers.zip.ZipArchiveEntry
import org.apache.commons.compress.archivers.zip.ZipArchiveOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ModuleZipValidatorTest {
    private fun zip(vararg entries: Pair<String, String>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipArchiveOutputStream(out).use { archive ->
            for ((name, body) in entries) {
                archive.putArchiveEntry(ZipArchiveEntry(name))
                archive.write(body.toByteArray())
                archive.closeArchiveEntry()
            }
            archive.finish()
        }
        return out.toByteArray()
    }

    private fun plainZip(name: String, body: String): ByteArray {
        val out = ByteArrayOutputStream()
        java.util.zip.ZipOutputStream(out).use { archive ->
            archive.putNextEntry(java.util.zip.ZipEntry(name))
            archive.write(body.toByteArray())
            archive.closeEntry()
        }
        return out.toByteArray()
    }

    /** A minimal stored ZIP with one Unix symlink entry (S_IFLNK 0120777). */
    private fun symlinkZip(): ByteArray {
        val name = "link".toByteArray()
        val data = "target".toByteArray()
        val crc = CRC32().apply { update(data) }.value.toInt()
        val out = ByteArrayOutputStream()
        fun u16(v: Int) { out.write(v and 0xff); out.write((v ushr 8) and 0xff) }
        fun u32(v: Long) { for (i in 0 until 4) out.write(((v ushr (8 * i)) and 0xff).toInt()) }
        u32(0x04034b50); u16(20); u16(0); u16(0); u16(0); u16(0)
        u32(crc.toLong() and 0xffffffffL); u32(data.size.toLong()); u32(data.size.toLong())
        u16(name.size); u16(0); out.write(name); out.write(data)
        val centralStart = out.size()
        u32(0x02014b50); u16((3 shl 8) or 30); u16(20); u16(0); u16(0); u16(0); u16(0)
        u32(crc.toLong() and 0xffffffffL); u32(data.size.toLong()); u32(data.size.toLong())
        u16(name.size); u16(0); u16(0); u16(0); u16(0)
        u32(0xA1FFL shl 16); u32(0); out.write(name)
        val centralSize = out.size() - centralStart
        u32(0x06054b50); u16(0); u16(0); u16(1); u16(1)
        u32(centralSize.toLong()); u32(centralStart.toLong()); u16(0)
        return out.toByteArray()
    }

    @Test
    fun validModuleZipPasses() {
        val bytes = zip("module.prop" to "id=fixture\n", "system/bin/tool.sh" to "#!/bin/sh\n")
        assertNull(ModuleZipValidator.validate(bytes.inputStream()))
    }

    @Test
    fun rejectsTraversalAbsoluteAndBackslashPaths() {
        assertTrue(ModuleZipValidator.validate(zip("../evil.sh" to "x").inputStream()) is ZipValidationProblem.PathTraversal)
        assertTrue(ModuleZipValidator.validate(zip("/system/bin/x" to "x").inputStream()) is ZipValidationProblem.AbsolutePath)
        assertTrue(
            ModuleZipValidator.validate(plainZip("system\\bin\\x", "x").inputStream()) is ZipValidationProblem.BackslashPath,
        )
    }

    @Test
    fun rejectsDuplicateEntriesAndSymbolicLinks() {
        assertEquals(
            ZipValidationProblem.DuplicateEntry("module.prop"),
            ModuleZipValidator.validate(zip("module.prop" to "a", "module.prop" to "b").inputStream()),
        )
        assertEquals(
            ZipValidationProblem.SymbolicLink("link"),
            ModuleZipValidator.validate(symlinkZip().inputStream()),
        )
    }

    @Test
    fun rejectsEmptyAndMalformedArchives() {
        assertEquals(ZipValidationProblem.Empty, ModuleZipValidator.validate(zip().inputStream()))
        assertEquals(ZipValidationProblem.InvalidZip, ModuleZipValidator.validate("not a zip".byteInputStream()))
    }
}
