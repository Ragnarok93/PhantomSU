package com.srm.manager.data

import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import org.apache.commons.compress.archivers.zip.ZipFile

/** Bounded preflight checks before a selected package is sent to the installer. */
internal object ModuleZipValidator {
    const val MAX_ENTRIES = 4096
    const val MAX_EXPANDED_BYTES = 512L * 1024 * 1024
    const val MAX_ENTRY_BYTES = 128L * 1024 * 1024
    const val MAX_ARCHIVE_BYTES = 128L * 1024 * 1024
    private const val MAX_RATIO = 1000L

    /** Returns an error message, or null when the archive passes the safety checks. */
    fun validate(input: InputStream, tempDir: File? = null): String? {
        val temp = try {
            File.createTempFile("phantomsu-zip-", ".zip", tempDir)
        } catch (_: IOException) {
            return "Could not create a temporary file for package validation."
        }
        try {
            val stream = if (input is BufferedInputStream) input else BufferedInputStream(input)
            stream.mark(4)
            val first = stream.read()
            val second = stream.read()
            stream.reset()
            if (first < 0) return "Archive is empty."
            if (first != 'P'.code || second != 'K'.code) return "Invalid ZIP archive."
            var archiveBytes = 0L
            FileOutputStream(temp).use { output ->
                val buffer = ByteArray(16 * 1024)
                while (true) {
                    val read = stream.read(buffer)
                    if (read < 0) break
                    archiveBytes += read
                    if (archiveBytes > MAX_ARCHIVE_BYTES) return "Archive exceeds 128 MiB."
                    output.write(buffer, 0, read)
                }
            }
            if (archiveBytes == 0L) return "Archive is empty."
            val zip = try {
                ZipFile.builder().setPath(temp.toPath()).get()
            } catch (_: IOException) {
                return "Invalid ZIP archive."
            } catch (_: RuntimeException) {
                return "Invalid ZIP archive."
            }
            zip.use { archive ->
                val entries = archive.entries
                val seen = HashSet<String>()
                var count = 0
                var total = 0L
                while (entries.hasMoreElements()) {
                    val entry = entries.nextElement()
                    count++
                    if (count > MAX_ENTRIES) return "Archive has too many entries."
                    val rawName = entry.name ?: return "Archive contains an unnamed entry."
                    val problem = entryNameProblem(rawName)
                    if (problem != null) return problem
                    if (entry.rawName?.any { it == '\\'.code.toByte() } == true) {
                        return "Archive contains a backslash path."
                    }
                    val normalized = rawName.trimEnd('/')
                    if (normalized.isEmpty()) return "Archive contains an empty entry name."
                    if (!seen.add(normalized)) return "Archive contains a duplicate entry: $normalized."
                    val externalMode = ((entry.externalAttributes ushr 16) and 0xFFFFL).toInt()
                    val mode = (entry.unixMode.takeIf { it != 0 } ?: externalMode) and 0xF000
                    if (!entry.isDirectory && mode == 0xA000) return "Archive contains a symbolic link: $normalized."
                    if (!entry.isDirectory && mode == 0x6000) return "Archive contains a device node: $normalized."
                    if (entry.isDirectory) continue
                    if (entry.size > MAX_ENTRY_BYTES) return "Archive entry is too large: $normalized."
                    val compressed = entry.compressedSize
                    if (entry.size > 256 * 1024 && compressed > 0 && entry.size / compressed > MAX_RATIO) {
                        return "Archive entry expands too much: $normalized."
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
                            if (entryBytes > MAX_ENTRY_BYTES) return "Archive entry is too large: $normalized."
                            if (total > MAX_EXPANDED_BYTES) return "Archive expands beyond 512 MiB."
                        }
                    }
                    if (entry.size >= 0 && entryBytes != entry.size) {
                        return "Archive entry size mismatch: $normalized."
                    }
                }
                if (count == 0) return "Archive is empty."
            }
        } catch (_: IOException) {
            return "Invalid ZIP archive."
        } catch (_: RuntimeException) {
            return "Invalid ZIP archive."
        } finally {
            temp.delete()
        }
        return null
    }

    private fun entryNameProblem(raw: String): String? {
        if (raw.isBlank()) return "Archive contains an empty entry name."
        if (raw.indexOf('\u0000') >= 0) return "Archive contains an invalid entry name."
        if ('\\' in raw) return "Archive contains a backslash path."
        if (raw.startsWith('/')) return "Archive contains an absolute path."
        if (raw.length >= 2 && raw[1] == ':') return "Archive contains an absolute path."
        val segments = raw.split('/')
        if (segments.any { it == ".." }) return "Archive contains a path traversal entry."
        return null
    }
}
