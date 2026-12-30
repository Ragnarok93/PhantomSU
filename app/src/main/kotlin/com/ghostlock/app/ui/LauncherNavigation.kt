package com.ghostlock.app.ui

/** Static launcher shortcuts only select a page; they never execute an action. */
internal fun staticShortcutPage(action: String?): PhantomPage? = when (action) {
    "ACTION_SUPERUSER" -> PhantomPage.Apps
    "ACTION_MODULES" -> PhantomPage.Modules
    "ACTION_SETTINGS" -> PhantomPage.Settings
    else -> null
}
