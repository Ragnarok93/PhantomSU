package com.srm.manager.ui

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import android.os.LocaleList
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import com.ghostlock.app.ui.ONBOARDING_PREFS

internal const val PRODUCTION_PACKAGE = "com.phantomsu.app"
internal const val ISOLATED_ACCEPTANCE_PACKAGE = "com.phantomsu.acceptance"

internal fun isolatedTargetContext(): Context {
    val context = InstrumentationRegistry.getInstrumentation().targetContext
    if (context.packageName != ISOLATED_ACCEPTANCE_PACKAGE) {
        throw AssertionError(
            "Onboarding instrumentation must run against the isolated package " +
                "$ISOLATED_ACCEPTANCE_PACKAGE (found ${context.packageName}). " +
                "Refusing to modify production app data.",
        )
    }
    return context
}

internal fun onboardingPreferences(context: Context): SharedPreferences =
    context.getSharedPreferences(ONBOARDING_PREFS, Context.MODE_PRIVATE)

internal fun clearIsolatedOnboardingState(context: Context) {
    for (name in listOf(ONBOARDING_PREFS, "phantomsu_manager_lock", "phantomsu_appearance")) {
        check(context.getSharedPreferences(name, Context.MODE_PRIVATE).edit().clear().commit()) {
            "Could not clear isolated test preference store $name"
        }
    }
}

/**
 * Applies the isolated package's own per-app locale through the platform
 * locale service, then waits for the package configuration to reflect it.
 * No production package preference is touched.
 */
internal fun setTestLanguage(context: Context, languageTag: String?) {
    if (Build.VERSION.SDK_INT < 33) return
    val instrumentation = InstrumentationRegistry.getInstrumentation()
    val tag = languageTag.orEmpty()
    val command = "cmd locale set-app-locales ${context.packageName} --locales $tag"
    ParcelFileDescriptor.AutoCloseInputStream(
        instrumentation.uiAutomation.executeShellCommand(command),
    ).use { it.readBytes() }
    val manager = context.applicationContext
        .getSystemService(android.app.LocaleManager::class.java) ?: return
    val expected = if (languageTag == null) {
        LocaleList.getEmptyLocaleList()
    } else {
        LocaleList.forLanguageTags(languageTag)
    }
    val deadline = SystemClock.uptimeMillis() + 3_000
    while (SystemClock.uptimeMillis() < deadline) {
        val current = manager.applicationLocales
        val matches = if (languageTag == null) {
            current.isEmpty
        } else {
            current[0]?.language == expected[0]?.language
        }
        val configMatches = if (languageTag == null) {
            true
        } else {
            context.resources.configuration.locales[0]?.language == languageTag
        }
        if (matches && configMatches) return
        SystemClock.sleep(50)
    }
    throw AssertionError(
        "App locale did not become $languageTag in the isolated package configuration.",
    )
}
