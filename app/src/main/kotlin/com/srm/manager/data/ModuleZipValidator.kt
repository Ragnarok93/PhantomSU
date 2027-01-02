package com.srm.manager.data

import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import org.apache.commons.compress.archivers.zip.ZipFile

/** Stable validation outcomes mapped to localized resources at the UI boundary. */
sealed interface ZipValidationProblem {
    data object TempFileFailed : ZipValidationProblem
    data object Empty : ZipValidationProblem
    data object InvalidZip : ZipValidationProblem
    data object TooLarge : ZipValidationProblem
    data object TooManyEntries : ZipValidationProblem
    data object UnnamedEntry : ZipValidationProblem
    data object EmptyEntryName : ZipValidationProblem
    data object InvalidEntryName : ZipValidationProblem
    data object BackslashPath : ZipValidationProblem
    data object AbsolutePath : ZipValidationProblem
    data object PathTraversal : ZipValidationProblem
    data class DuplicateEntry(val name: String) : ZipValidationProblem
    data class SymbolicLink(val name: String) : ZipValidationProblem
    data class DeviceNode(val name: String) : ZipValidationProblem
    data class EntryTooLarge(val name: String) : ZipValidationProblem
    data class EntryExpansion(val name: String) : ZipValidationProblem
    data object ExpandedTooLarge : ZipValidationProblem
    data class EntrySizeMismatch(val name: String) : ZipValidationProblem
}

internal data class PackageInspection(
    val problem: ZipValidationProblem?,
    val moduleId: String? = null,
    val version: String? = null,
    val versionCode: Int? = null,
)

/** Bounded preflight checks before a selected package is sent to the installer. */
internal object ModuleZipValidator {
    const val MAX_ENTRIES = 4096
    const val MAX_EXPANDED_BYTES = 512L * 1024 * 1024
    const val MAX_ENTRY_BYTES = 128L * 1024 * 1024
    const val MAX_ARCHIVE_BYTES = 128L * 1024 * 1024
    private const val MAX_RATIO = 1000L
    private const val MAX_PROP_BYTES = 64 * 1024
    private val moduleIdPattern = Regex("^[A-Za-z0-9][A-Za-z0-9._-]*$")

    /** Returns a structured problem, or null when the archive passes the safety checks. */
    fun validate(input: InputStream, tempDir: File? = null): ZipValidationProblem? =
        inspect(input, tempDir).problem

    /** Validates the archive and reads only the module identity from module.prop. */
    fun inspect(input: InputStream, tempDir: File? = null): PackageInspection {
        val temp = try {
            File.createTempFile("phantomsu-zip-", ".zip", tempDir)
        } catch (_: IOException) {
            return PackageInspection(ZipValidationProblem.TempFileFailed)
        }
        try {
            val stream = if (input is BufferedInputStream) input else BufferedInputStream(input)
            stream.mark(4)
            val first = stream.read()
            val second = stream.read()
            stream.reset()
            if (first < 0) return PackageInspection(ZipValidationProblem.Empty)
            if (first != 'P'.code || second != 'K'.code) return PackageInspection(ZipValidationProblem.InvalidZip)
            var archiveBytes = 0L
            FileOutputStream(temp).use { output ->
                val buffer = ByteArray(16 * 1024)
                while (true) {
                    val read = stream.read(buffer)
                    if (read < 0) break
                    archiveBytes += read
                    if (archiveBytes > MAX_ARCHIVE_BYTES) return PackageInspection(ZipValidationProblem.TooLarge)
                    output.write(buffer, 0, read)
                }
            }
            if (archiveBytes == 0L) return PackageInspection(ZipValidationProblem.Empty)
            val zip = try {
                ZipFile.builder().setPath(temp.toPath()).get()
            } catch (_: IOException) {
                return PackageInspection(ZipValidationProblem.InvalidZip)
            } catch (_: RuntimeException) {
                return PackageInspection(ZipValidationProblem.InvalidZip)
            }
            zip.use { archive ->
                val entries = archive.entries
                val seen = HashSet<String>()
                var count = 0
                var total = 0L
                while (entries.hasMoreElements()) {
                    val entry = entries.nextElement()
                    count++
                    if (count > MAX_ENTRIES) return PackageInspection(ZipValidationProblem.TooManyEntries)
                    val rawName = entry.name ?: return PackageInspection(ZipValidationProblem.UnnamedEntry)
                    val problem = entryNameProblem(rawName)
                    if (problem != null) return PackageInspection(problem)
                    if (entry.rawName?.any { it == '\\'.code.toByte() } == true) {
                        return PackageInspection(ZipValidationProblem.BackslashPath)
                    }
                    val normalized = rawName.trimEnd('/')
                    if (normalized.isEmpty()) return PackageInspection(ZipValidationProblem.EmptyEntryName)
                    if (!seen.add(normalized)) return PackageInspection(ZipValidationProblem.DuplicateEntry(normalized))
                    val externalMode = ((entry.externalAttributes ushr 16) and 0xFFFFL).toInt()
                    val mode = (entry.unixMode.takeIf { it != 0 } ?: externalMode) and 0xF000
                    if (!entry.isDirectory && mode == 0xA000) {
                        return PackageInspection(ZipValidationProblem.SymbolicLink(normalized))
                    }
                    if (!entry.isDirectory && mode == 0x6000) {
                        return PackageInspection(ZipValidationProblem.DeviceNode(normalized))
                    }
                    if (entry.isDirectory) continue
                    if (entry.size > MAX_ENTRY_BYTES) return PackageInspection(ZipValidationProblem.EntryTooLarge(normalized))
                    val compressed = entry.compressedSize
                    if (entry.size > 256 * 1024 && compressed > 0 && entry.size / compressed > MAX_RATIO) {
                        return PackageInspection(ZipValidationProblem.EntryExpansion(normalized))
                    }
                    val entryStream = archive.getInputStream(entry)
                    val buffer = ByteArray(16 * 1024)
                    var entryBytes = 0L
                    entryStream.use { source ->
                        while (true) {
                            val read = source.read(buffer)
                            if (read < 0) break
                            entryBytes += read
                            total += read
                            if (entryBytes > MAX_ENTRY_BYTES) return PackageInspection(ZipValidationProblem.EntryTooLarge(normalized))
                            if (total > MAX_EXPANDED_BYTES) return PackageInspection(ZipValidationProblem.ExpandedTooLarge)
                        }
                    }
                    if (entry.size >= 0 && entryBytes != entry.size) {
                        return PackageInspection(ZipValidationProblem.EntrySizeMismatch(normalized))
                    }
                }
                if (count == 0) return PackageInspection(ZipValidationProblem.Empty)
                return readIdentity(archive)
            }
        } catch (_: IOException) {
            return PackageInspection(ZipValidationProblem.InvalidZip)
        } catch (_: RuntimeException) {
            return PackageInspection(ZipValidationProblem.InvalidZip)
        } finally {
            temp.delete()
        }
    }

    private fun readIdentity(archive: ZipFile): PackageInspection {
        val entry = archive.getEntry("module.prop") ?: return PackageInspection(null)
        if (entry.isDirectory || entry.size > MAX_PROP_BYTES) return PackageInspection(null)
        val text = archive.getInputStream(entry).use { input ->
            val out = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(4096)
            var total = 0
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                total += read
                if (total > MAX_PROP_BYTES) return PackageInspection(null)
                out.write(buffer, 0, read)
            }
            out.toByteArray().toString(Charsets.UTF_8)
        }
        val props = linkedMapOf<String, String>()
        text.lineSequence().forEach { raw ->
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("#")) return@forEach
            val separator = line.indexOf('=')
            if (separator <= 0) return@forEach
            val key = line.substring(0, separator).trim()
            if (key.isNotEmpty()) props[key] = line.substring(separator + 1).trim()
        }
        val id = props["id"]?.takeIf { it.length <= 128 && moduleIdPattern.matches(it) }
        val version = props["version"]?.takeIf { it.isNotBlank() && it.length <= 256 }
        val code = props["versionCode"]?.toIntOrNull()?.takeIf { it >= 0 }
        return PackageInspection(null, id, version, code)
    }

    private fun entryNameProblem(raw: String): ZipValidationProblem? {
        if (raw.isBlank()) return ZipValidationProblem.EmptyEntryName
        if (raw.indexOf('\u0000') >= 0) return ZipValidationProblem.InvalidEntryName
        if ('\\' in raw) return ZipValidationProblem.BackslashPath
        if (raw.startsWith('/')) return ZipValidationProblem.AbsolutePath
        if (raw.length >= 2 && raw[1] == ':') return ZipValidationProblem.AbsolutePath
        val segments = raw.split('/')
        if (segments.any { it == ".." }) return ZipValidationProblem.PathTraversal
        return null
    }
}
