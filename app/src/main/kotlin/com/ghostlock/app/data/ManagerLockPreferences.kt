package com.ghostlock.app.data

import android.content.Context

/** Local lock preferences for Manager access. No credential material is stored here. */
internal class ManagerLockPreferences(context: Context) {
    private val preferences = context.applicationContext
        .getSharedPreferences("phantomsu_manager_lock", Context.MODE_PRIVATE)

    var enabled: Boolean
        get() = preferences.getBoolean("enabled", false)
        set(value) { preferences.edit().putBoolean("enabled", value).apply() }

    /** Immediate (0), one minute (60) or five minutes (300). */
    var relockSeconds: Int
        get() = preferences.getInt("relock_seconds", 0).takeIf { it in setOf(0, 60, 300) } ?: 0
        set(value) { preferences.edit().putInt("relock_seconds", value.takeIf { it in setOf(0, 60, 300) } ?: 0).apply() }
}
