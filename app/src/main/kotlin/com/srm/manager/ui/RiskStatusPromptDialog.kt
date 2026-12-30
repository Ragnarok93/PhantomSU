package com.srm.manager.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.ghostlock.app.R
import com.srm.manager.data.RiskPromptPhase
import com.srm.manager.data.RiskPromptUiState
import java.util.Locale

internal fun formatRiskRemaining(remainingMs: Long): String {
    // Round down so the text never claims more time than the authoritative deadline allows.
    val seconds = remainingMs.coerceAtLeast(0L) / 1000L
    return String.format(Locale.ROOT, "%d:%02d", seconds / 60L, seconds % 60L)
}

@Composable
private fun promptTitle(phase: RiskPromptPhase): String = stringResource(
    when (phase) {
        RiskPromptPhase.SCANNING -> R.string.mgr_risk_prompt_scanning_title
        RiskPromptPhase.WAITING_CONFIRMATION -> R.string.mgr_risk_prompt_waiting_title
        RiskPromptPhase.BLOCKED -> R.string.mgr_risk_prompt_blocked_title
        RiskPromptPhase.EXPIRED -> R.string.mgr_risk_prompt_expired_title
        RiskPromptPhase.CANCELLED -> R.string.mgr_risk_prompt_cancelled_title
        RiskPromptPhase.FAILED -> R.string.mgr_risk_prompt_failed_title
        RiskPromptPhase.COMPLETE -> R.string.mgr_risk_prompt_complete_title
        RiskPromptPhase.COMPLETE_CONFIRMED -> R.string.mgr_risk_prompt_confirmed_title
    },
)

/**
 * Manager-only preview of the proposed live risk prompt. Production does not
 * call this until the cross-layer contract is approved. No control approves an
 * install: physical confirmation stays on Volume Down inside the backend gate.
 */
@Composable
internal fun RiskStatusPromptDialog(
    state: RiskPromptUiState,
    onDismiss: () -> Unit = {},
) {
    when (state) {
        RiskPromptUiState.Idle -> return
        RiskPromptUiState.Unknown -> {
            val unknownText = stringResource(R.string.mgr_risk_prompt_unknown_text)
            AlertDialog(
                onDismissRequest = onDismiss,
                title = {
                    Text(
                        stringResource(R.string.mgr_risk_prompt_unknown_title),
                        modifier = Modifier.semantics { heading() },
                    )
                },
                text = {
                    Column(
                        Modifier.verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            unknownText,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.semantics {
                                error(unknownText)
                                liveRegion = LiveRegionMode.Polite
                            },
                        )
                    }
                },
                confirmButton = {},
                dismissButton = {
                    TextButton(onClick = onDismiss) {
                        Text(stringResource(R.string.mgr_common_close))
                    }
                },
            )
        }
        is RiskPromptUiState.Pending -> AlertDialog(
            onDismissRequest = {},
            title = {
                Text(
                    promptTitle(state.phase),
                    modifier = Modifier.semantics { heading() },
                )
            },
            text = {
                Column(
                    Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        stringResource(R.string.mgr_risk_prompt_item, state.item),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    state.severity?.takeIf { it.isNotBlank() }?.let { severity ->
                        Text(
                            stringResource(R.string.mgr_risk_prompt_severity, severity),
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    Text(
                        stringResource(
                            R.string.mgr_risk_prompt_reason,
                            state.reason?.takeIf { it.isNotBlank() }
                                ?: stringResource(R.string.mgr_common_unknown),
                        ),
                        style = MaterialTheme.typography.bodySmall,
                    )
                    if (state.phase == RiskPromptPhase.WAITING_CONFIRMATION) {
                        val remaining = formatRiskRemaining(state.remainingMs)
                        Text(
                            stringResource(R.string.mgr_risk_prompt_remaining, remaining),
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        )
                        Text(
                            stringResource(R.string.mgr_risk_prompt_help),
                            style = MaterialTheme.typography.bodySmall,
                        )
                    } else {
                        Text(
                            stringResource(R.string.mgr_risk_prompt_scanning_text),
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            },
            confirmButton = {},
            dismissButton = {},
        )
        is RiskPromptUiState.WindowClosed -> {
            val title = stringResource(
                if (state.confirmedOnTime) R.string.mgr_risk_prompt_window_confirmed_title
                else R.string.mgr_risk_prompt_window_closed_title,
            )
            val message = stringResource(
                if (state.confirmedOnTime) R.string.mgr_risk_prompt_window_confirmed_text
                else R.string.mgr_risk_prompt_window_closed_text,
            )
            AlertDialog(
                onDismissRequest = onDismiss,
                title = {
                    Text(title, modifier = Modifier.semantics { heading() })
                },
                text = {
                    Column(
                        Modifier.verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            stringResource(R.string.mgr_risk_prompt_item, state.item),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        state.severity?.takeIf { it.isNotBlank() }?.let { severity ->
                            Text(
                                stringResource(R.string.mgr_risk_prompt_severity, severity),
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        state.reason?.takeIf { it.isNotBlank() }?.let { reason ->
                            Text(
                                stringResource(R.string.mgr_risk_prompt_reason, reason),
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        Text(
                            message,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.semantics {
                                if (!state.confirmedOnTime) error(message)
                                liveRegion = LiveRegionMode.Polite
                            },
                        )
                    }
                },
                confirmButton = {},
                dismissButton = {
                    TextButton(onClick = onDismiss) {
                        Text(stringResource(R.string.mgr_common_close))
                    }
                },
            )
        }
        is RiskPromptUiState.Outcome -> AlertDialog(
            onDismissRequest = onDismiss,
            title = {
                Text(
                    promptTitle(state.phase),
                    modifier = Modifier.semantics { heading() },
                )
            },
            text = {
                Column(
                    Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        stringResource(R.string.mgr_risk_prompt_item, state.item),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    state.severity?.takeIf { it.isNotBlank() }?.let { severity ->
                        Text(
                            stringResource(R.string.mgr_risk_prompt_severity, severity),
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    val showReason = !state.reason.isNullOrBlank() ||
                        state.phase in setOf(
                            RiskPromptPhase.BLOCKED,
                            RiskPromptPhase.EXPIRED,
                            RiskPromptPhase.FAILED,
                            RiskPromptPhase.CANCELLED,
                        )
                    if (showReason) {
                        Text(
                            stringResource(
                                R.string.mgr_risk_prompt_reason,
                                state.reason?.takeIf { it.isNotBlank() }
                                    ?: stringResource(R.string.mgr_common_unknown),
                            ),
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    when (state.phase) {
                        RiskPromptPhase.BLOCKED -> {
                            val message = stringResource(R.string.mgr_risk_prompt_blocked_text)
                            Text(
                                message,
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.semantics {
                                    error(message)
                                    liveRegion = LiveRegionMode.Polite
                                },
                            )
                        }
                        RiskPromptPhase.EXPIRED -> {
                            val message = stringResource(R.string.mgr_risk_prompt_expired_text)
                            Text(
                                message,
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.semantics {
                                    error(message)
                                    liveRegion = LiveRegionMode.Polite
                                },
                            )
                        }
                        else -> Unit
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.mgr_common_close))
                }
            },
        )
    }
}
