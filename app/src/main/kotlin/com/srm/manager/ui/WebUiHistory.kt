package com.srm.manager.ui

/**
 * Local WebUI navigation history. A new page after stepping back replaces the
 * forward entries, matching normal browser history and keeping Back predictable.
 */
internal class WebUiHistory(startUrl: String) {
    private val entries = mutableListOf(startUrl)

    val current: String get() = entries.last()
    val canGoBack: Boolean get() = entries.size > 1

    fun visit(url: String) {
        if (url.isBlank() || url == entries.last()) return
        val existing = entries.indexOfLast { it == url }
        if (existing >= 0) {
            while (entries.size > existing + 1) entries.removeAt(entries.lastIndex)
        } else {
            entries.add(url)
        }
    }

    /** Returns the previous page after stepping back, or null at the first page. */
    fun back(): String? {
        if (!canGoBack) return null
        entries.removeAt(entries.lastIndex)
        return entries.last()
    }
}
