package com.srm.manager.ui

import android.content.ContentResolver
import android.net.Uri
import android.provider.OpenableColumns
import java.util.concurrent.CancellationException

/**
 * Resolves a presentation-only name for a selected document. The name never
 * influences the URI, validation, cache path, file type or trust decision.
 */
internal object LocalPackageName {
    private val opaqueDocumentId = Regex("^[A-Za-z][A-Za-z0-9+.-]*:[0-9]+$")
    private val numericOnly = Regex("^[0-9]+$")
    private val controlCharacter = Regex("[\\u0000-\\u001F\\u007F]")

    fun normalizeProviderName(raw: String?): String? {
        val cleaned = raw
            ?.replace(controlCharacter, " ")
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: return null
        if (opaqueDocumentId.matches(cleaned)) return null
        return cleaned
    }

    /** Accepts only a recognizable file name tail, never an opaque document id. */
    fun fallbackFileName(uri: Uri): String? {
        val segment = uri.lastPathSegment
            ?.substringAfterLast('/')
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: return null
        if (opaqueDocumentId.matches(segment)) return null
        val candidate = segment.substringAfterLast(':').trim()
        if (candidate.isEmpty() || opaqueDocumentId.matches(candidate) || numericOnly.matches(candidate)) {
            return null
        }
        if (candidate.any { it.isISOControl() || it == '/' || it == '\\' || it == ':' }) return null
        return candidate
    }

    /**
     * Queries DISPLAY_NAME on the calling IO dispatcher and always closes the
     * cursor. Missing metadata or a query failure falls back safely; caller
     * cancellation is preserved.
     */
    fun resolve(resolver: ContentResolver, uri: Uri): String? {
        var providerName: String? = null
        try {
            resolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME),
                null,
                null,
                null,
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (index >= 0 && !cursor.isNull(index)) {
                        providerName = cursor.getString(index)
                    }
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            providerName = null
        }
        return normalizeProviderName(providerName) ?: fallbackFileName(uri)
    }
}
