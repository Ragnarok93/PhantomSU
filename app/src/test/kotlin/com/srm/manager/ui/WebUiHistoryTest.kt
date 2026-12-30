package com.srm.manager.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WebUiHistoryTest {
    @Test
    fun backStepsThroughVisitedPagesThenClosesAtRoot() {
        val history = WebUiHistory("https://webui.local/")
        assertFalse(history.canGoBack)
        assertNull(history.back())

        history.visit("https://webui.local/settings")
        history.visit("https://webui.local/settings/advanced")
        assertTrue(history.canGoBack)
        assertEquals("https://webui.local/settings", history.back())
        assertEquals("https://webui.local/", history.back())
        assertFalse(history.canGoBack)
        assertNull(history.back())
    }

    @Test
    fun duplicateReloadAndBranchingKeepBrowserHistorySemantics() {
        val history = WebUiHistory("https://webui.local/")
        history.visit("https://webui.local/")
        history.visit("")
        assertFalse(history.canGoBack)

        history.visit("https://webui.local/a")
        history.visit("https://webui.local/b")
        history.visit("https://webui.local/a")
        assertTrue(history.canGoBack)
        assertEquals("https://webui.local/", history.back())
        assertFalse(history.canGoBack)

        history.visit("https://webui.local/c")
        assertEquals("https://webui.local/c", history.current)
        assertEquals("https://webui.local/", history.back())
    }
}
