package com.ghostlock.app.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Local display choices are independent of the privileged session. */
internal class AppearancePreferences(context: Context) {
    companion object {
        private val _revision = MutableStateFlow(0)
        internal val revision: StateFlow<Int> = _revision

        internal fun notifyChanged() {
            _revision.value += 1
        }

        private val BOOLEAN_KEYS = setOf(
            "dynamic_colors", "black_background", "banners_enabled", "webui_debug_logging",
        )
        private val THEME_MODES = setOf("system", "light", "dark")
        private val LANGUAGES = setOf("system", "en", "zh")
        private val NAVIGATION_STYLES = setOf("floating", "standard")

        /** Every supplied key must be supported and carry a valid stored value. */
        fun backupValuesValid(values: Map<String, String>): Boolean = values.all { (key, value) ->
            when (key) {
                in BOOLEAN_KEYS -> value.toBooleanStrictOrNull() != null
                "theme_mode" -> value in THEME_MODES
                "language" -> value in LANGUAGES
                "navigation_style" -> value in NAVIGATION_STYLES
                else -> false
            }
        }
    }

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

    /** "floating" (default pill) or "standard" bottom navigation bar. */
    var navigationStyle: String
        get() = preferences.getString("navigation_style", "floating")
            ?.takeIf { it in setOf("floating", "standard") } ?: "floating"
        set(value) { preferences.edit().putString("navigation_style", value.takeIf { it in setOf("floating", "standard") } ?: "floating").apply() }

    /** Non-sensitive display values used by settings backup and restore. */
    fun backupValues(): Map<String, String> = mapOf(
        "dynamic_colors" to dynamicColors.toString(),
        "black_background" to blackBackground.toString(),
        "theme_mode" to themeMode,
        "language" to language,
        "banners_enabled" to bannersEnabled.toString(),
        "webui_debug_logging" to webUiDebugLogging.toString(),
        "navigation_style" to navigationStyle,
    )

    /** Applies validated values atomically with a single commit. */
    fun restoreBackup(values: Map<String, String>): Boolean {
        if (!backupValuesValid(values)) return false
        val editor = preferences.edit()
        values["dynamic_colors"]?.toBooleanStrictOrNull()?.let { editor.putBoolean("dynamic_colors", it) }
        values["black_background"]?.toBooleanStrictOrNull()?.let { editor.putBoolean("black_background", it) }
        values["theme_mode"]?.takeIf { it in setOf("system", "light", "dark") }
            ?.let { editor.putString("theme_mode", it) }
        values["language"]?.takeIf { it in setOf("system", "en", "zh") }
            ?.let { editor.putString("language", it) }
        values["banners_enabled"]?.toBooleanStrictOrNull()?.let { editor.putBoolean("banners_enabled", it) }
        values["webui_debug_logging"]?.toBooleanStrictOrNull()?.let { editor.putBoolean("webui_debug_logging", it) }
        values["navigation_style"]?.takeIf { it in setOf("floating", "standard") }
            ?.let { editor.putString("navigation_style", it) }
        val saved = editor.commit()
        if (saved && values.isNotEmpty()) notifyChanged()
        return saved
    }
}
