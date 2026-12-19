package com.ghostlock.app.data

import android.content.Context

/** Local display choices are independent of the privileged session. */
internal class AppearancePreferences(context: Context) {
    private val preferences = context.applicationContext
        .getSharedPreferences("phantomsu_appearance", Context.MODE_PRIVATE)

    var dynamicColors: Boolean
        get() = preferences.getBoolean("dynamic_colors", false)
        set(value) { preferences.edit().putBoolean("dynamic_colors", value).apply() }

    var blackBackground: Boolean
        get() = preferences.getBoolean("black_background", false)
        set(value) { preferences.edit().putBoolean("black_background", value).apply() }
}
