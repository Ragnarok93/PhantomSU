package com.ghostlock.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LauncherNavigationTest {
    @Test
    fun staticShortcutActionsMatchUpstreamAndSelectOnlyPages() {
        assertEquals(PhantomPage.Apps, staticShortcutPage("ACTION_SUPERUSER"))
        assertEquals(PhantomPage.Modules, staticShortcutPage("ACTION_MODULES"))
        assertEquals(PhantomPage.Settings, staticShortcutPage("ACTION_SETTINGS"))
        assertNull(staticShortcutPage("android.intent.action.MAIN"))
        assertNull(staticShortcutPage(null))
    }

    @Test
    fun navigationActionNeverSelectsAnExecutionRoute() {
        val pages = listOf("ACTION_SUPERUSER", "ACTION_MODULES", "ACTION_SETTINGS")
            .mapNotNull { staticShortcutPage(it) }
        assertEquals(listOf(PhantomPage.Apps, PhantomPage.Modules, PhantomPage.Settings), pages)
        assertEquals(3, pages.distinct().size)
    }
}
