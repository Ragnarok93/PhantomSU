package com.ghostlock.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.ghostlock.app.R

@Composable
internal fun PhantomProfileDialogs(state: GhostlockUiState, actions: GhostlockActions) {
    LaunchedEffect(state.dialogVisible, state.dialogType) {
        if (!state.dialogVisible && state.dialogType != DialogType.NONE) actions.onDialogDismissFinished()
    }
    if (state.dialogVisible && state.dialogType != DialogType.NONE) {
        val uriHandler = LocalUriHandler.current
        AlertDialog(
            onDismissRequest = actions::onDialogDismiss,
            title = { Text(if (state.dialogTitleRes != 0) stringResource(state.dialogTitleRes) else "") },
            text = {
                Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    when (state.dialogType) {
                        DialogType.LIST -> {
                            val choices = state.dialogItems.ifEmpty { state.dialogItemResIds.map { stringResource(it) } }
                            choices.forEachIndexed { index, choice ->
                                ProfileLink(
                                    title = if (index == state.dialogCurrentItemIndex)
                                        stringResource(R.string.export_current_marker, choice) else choice,
                                    onClick = { actions.onDialogItemSelected(index) },
                                )
                            }
                        }
                        DialogType.INPUT -> OutlinedTextField(
                            value = state.dialogInput,
                            onValueChange = actions::onDialogInputChange,
                            label = { Text(if (state.dialogMessageRes != 0) stringResource(state.dialogMessageRes) else state.dialogMessage) },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                        )
                        DialogType.CONFIRM, DialogType.NOTICE -> {
                            Text(if (state.dialogMessageRes != 0) stringResource(state.dialogMessageRes) else state.dialogMessage)
                            state.dialogDocUrl?.let { url ->
                                TextButton(onClick = { uriHandler.openUri(url) }) { Text(stringResource(R.string.dialog_open_guide)) }
                            }
                        }
                        DialogType.NONE -> Unit
                    }
                }
            },
            confirmButton = {
                when (state.dialogType) {
                    DialogType.INPUT -> TextButton(onClick = { actions.onDialogConfirm(state.dialogInput) }) {
                        Text(stringResource(state.dialogConfirmLabelRes))
                    }
                    DialogType.CONFIRM -> TextButton(onClick = { actions.onDialogConfirm("") }) {
                        Text(stringResource(R.string.w3_shizuku_hint_enable))
                    }
                    DialogType.LIST, DialogType.NOTICE, DialogType.NONE ->
                        TextButton(onClick = actions::onDialogDismiss) { Text(stringResource(R.string.dialog_dismiss)) }
                }
            },
            dismissButton = {
                if (state.dialogType == DialogType.INPUT || state.dialogType == DialogType.CONFIRM) {
                    TextButton(onClick = actions::onDialogDismiss) { Text(stringResource(R.string.cancel)) }
                }
            },
        )
    }
    if (state.overwriteDialogVisible) {
        AlertDialog(
            onDismissRequest = actions::onOverwriteDismiss,
            title = { Text(stringResource(R.string.overwrite_title)) },
            text = { Text(stringResource(R.string.overwrite_message, state.overwriteMessage)) },
            confirmButton = { TextButton(onClick = actions::onOverwriteConfirm) { Text(stringResource(R.string.overwrite_yes)) } },
            dismissButton = { TextButton(onClick = actions::onOverwriteDismiss) { Text(stringResource(R.string.cancel)) } },
        )
    }
    if (state.managerPickerVisible) {
        var showAll by remember { mutableStateOf(false) }
        val choices = state.managerCandidates.filter { it.hasKsud || showAll }
        AlertDialog(
            onDismissRequest = actions::onCloseManagerPicker,
            title = { Text(stringResource(R.string.manager_picker_title)) },
            text = {
                LazyColumn(Modifier.heightIn(max = 420.dp)) {
                    item {
                        ProfileLink(
                            title = stringResource(R.string.manager_summary_auto),
                            onClick = { actions.onManagerSelected(null) },
                            endActions = { RadioButton(selected = state.selectedManagerPackage == null, onClick = null) },
                        )
                    }
                    items(choices, key = { it.packageName }) { candidate ->
                        ProfileLink(
                            title = candidate.label,
                            summary = if (candidate.hasKsud) candidate.packageName else stringResource(R.string.manager_no_ksud),
                            onClick = { actions.onManagerSelected(candidate.packageName) },
                            endActions = { RadioButton(selected = state.selectedManagerPackage == candidate.packageName, onClick = null) },
                        )
                    }
                    if (state.managerCandidates.any { !it.hasKsud }) item {
                        TextButton(onClick = { showAll = !showAll }) {
                            Text(stringResource(if (showAll) R.string.manager_hide_all else R.string.manager_show_all))
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = actions::onCloseManagerPicker) { Text(stringResource(R.string.action_close)) } },
        )
    }
}
