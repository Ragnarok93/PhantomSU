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

    /** "system", "light" or "dark". */
    var themeMode: String
        get() = preferences.getString("theme_mode", "system")?.takeIf { it in setOf("system", "light", "dark") } ?: "system"
        set(value) { preferences.edit().putString("theme_mode", value.takeIf { it in setOf("system", "light", "dark") } ?: "system").apply() }

    var bannersEnabled: Boolean
        get() = preferences.getBoolean("banners_enabled", true)
        set(value) { preferences.edit().putBoolean("banners_enabled", value).apply() }

    /** "system", "en" or "zh". */
    var language: String
        get() = preferences.getString("language", "system")?.takeIf { it in setOf("system", "en", "zh") } ?: "system"
        set(value) { preferences.edit().putString("language", value.takeIf { it in setOf("system", "en", "zh") } ?: "system").apply() }

    /** WebUI debug logging is opt-in and off by default. */
    var webUiDebugLogging: Boolean
        get() = preferences.getBoolean("webui_debug_logging", false)
        set(value) { preferences.edit().putBoolean("webui_debug_logging", value).apply() }
}
