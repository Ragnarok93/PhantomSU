package com.srm.manager.data

import android.content.Context

/** Minimum gap between automatic launch update checks. */
internal const val UPDATE_LAUNCH_INTERVAL_MS = 6L * 60L * 60L * 1000L

/** Pure launch gate used by tests and [UpdatePreferences]. */
internal fun shouldRunLaunchUpdateCheck(
    enabled: Boolean,
    lastAttemptMs: Long,
    nowMs: Long,
    intervalMs: Long = UPDATE_LAUNCH_INTERVAL_MS,
): Boolean {
    if (!enabled) return false
    if (lastAttemptMs <= 0L) return true
    if (nowMs < lastAttemptMs) return false
    return nowMs - lastAttemptMs >= intervalMs
}

internal class UpdatePreferences(context: Context) {
    private val prefs = context.applicationContext
        .getSharedPreferences("phantomsu_update", Context.MODE_PRIVATE)

    var checkOnLaunch: Boolean
        get() = prefs.getBoolean(KEY_CHECK_ON_LAUNCH, false)
        set(value) = prefs.edit().putBoolean(KEY_CHECK_ON_LAUNCH, value).apply()

    var includePrereleases: Boolean
        get() = prefs.getBoolean(KEY_INCLUDE_PRERELEASES, false)
        set(value) = prefs.edit().putBoolean(KEY_INCLUDE_PRERELEASES, value).apply()

    val lastSuccess: Long
        get() = prefs.getLong(KEY_LAST_SUCCESS, 0L)

    val lastAttempt: Long
        get() = prefs.getLong(KEY_LAST_ATTEMPT, 0L)

    fun recordAttempt(nowMs: Long = System.currentTimeMillis()) {
        prefs.edit().putLong(KEY_LAST_ATTEMPT, nowMs).apply()
    }

    fun recordSuccess(nowMs: Long = System.currentTimeMillis()) {
        prefs.edit().putLong(KEY_LAST_SUCCESS, nowMs).putLong(KEY_LAST_ATTEMPT, nowMs).apply()
    }

    private companion object {
        const val KEY_CHECK_ON_LAUNCH = "check_on_launch"
        const val KEY_INCLUDE_PRERELEASES = "include_prereleases"
        const val KEY_LAST_SUCCESS = "last_success"
        const val KEY_LAST_ATTEMPT = "last_attempt"
    }
}
