package com.ghostlock.app.ui

import android.content.SharedPreferences
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.ghostlock.app.R

/** The legacy seen flag acknowledges version one. Increase this when the warning changes materially. */
internal const val ONBOARDING_VERSION = 1
internal const val ONBOARDING_PREFS = "phantomsu_onboarding"
internal const val ONBOARDING_SEEN_KEY = "seen"
internal const val ONBOARDING_VERSION_KEY = "ack_version"

internal fun onboardingAcknowledgedVersion(seen: Boolean, storedVersion: Int): Int =
    maxOf(if (storedVersion > 0) storedVersion else 0, if (seen) 1 else 0)

internal fun shouldShowOnboarding(
    seen: Boolean,
    storedVersion: Int,
    requiredVersion: Int = ONBOARDING_VERSION,
): Boolean = onboardingAcknowledgedVersion(seen, storedVersion) < requiredVersion

/**
 * Reads the onboarding preferences defensively. Wrong stored types or
 * out-of-range values are corrupt state and require the warning again.
 */
internal fun readOnboardingPreferenceState(preferences: SharedPreferences): Pair<Boolean, Int> = try {
    val seen = preferences.getBoolean(ONBOARDING_SEEN_KEY, false)
    val version = preferences.getInt(ONBOARDING_VERSION_KEY, 0)
    seen to version
} catch (_: ClassCastException) {
    false to 0
}

internal fun shouldShowOnboarding(
    preferences: SharedPreferences,
    requiredVersion: Int = ONBOARDING_VERSION,
): Boolean {
    val (seen, version) = readOnboardingPreferenceState(preferences)
    return shouldShowOnboarding(seen, version, requiredVersion)
}

/** First-launch warning. Back dismiss is ignored so the notice cannot be bypassed accidentally. */
@Composable
internal fun OnboardingDialog(onAccept: () -> Unit) {
    AlertDialog(
        onDismissRequest = {},
        title = { Text(stringResource(R.string.mgr_host_onboarding_title)) },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(stringResource(R.string.mgr_host_onboarding_supported))
                Text(stringResource(R.string.mgr_host_onboarding_dependencies))
                Text(stringResource(R.string.mgr_host_onboarding_sessions))
                Text(stringResource(R.string.mgr_host_onboarding_security))
                Text(stringResource(R.string.mgr_host_onboarding_data_loss))
                Text(stringResource(R.string.mgr_host_onboarding_scope))
                Text(stringResource(R.string.mgr_host_onboarding_diagnostics))
                Text(stringResource(R.string.mgr_host_onboarding_confirm))
            }
        },
        confirmButton = {
            Button(onClick = onAccept) {
                Text(stringResource(R.string.mgr_host_onboarding_accept))
            }
        },
    )
}
