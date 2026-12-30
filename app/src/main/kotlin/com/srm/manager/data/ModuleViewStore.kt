package com.srm.manager.data

import android.content.Context
import androidx.core.content.edit

/**
 * Persists the Module inventory lifecycle filter in private preferences so
 * the choice survives page switches, activity recreation and app restarts.
 * Unknown or corrupt values fall back to "ALL" at the UI boundary.
 */
internal class ModuleViewStore(context: Context) {
    private val preferences = context.applicationContext
        .getSharedPreferences("module_view", Context.MODE_PRIVATE)

    var statusFilter: String
        get() = preferences.getString("status_filter", "ALL") ?: "ALL"
        set(value) { preferences.edit { putString("status_filter", value) } }
}
