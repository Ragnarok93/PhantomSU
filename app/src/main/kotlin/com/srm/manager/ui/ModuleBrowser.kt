package com.srm.manager.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.automirrored.outlined.Sort
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.ghostlock.app.R
import kotlinx.coroutines.CancellationException
import com.srm.manager.data.ModuleDetail
import com.srm.manager.data.ModuleInfo
import com.srm.manager.data.ModuleViewStore
import com.srm.manager.data.formatByteSize

@Composable
internal fun ModuleBrowser(
    modules: List<ModuleInfo>,
    sessionId: Long,
    lookup: suspend (String) -> ModuleDetail?,
    card: @Composable (ModuleRow) -> Unit,
) {
    val context = LocalContext.current
    val store = remember(context) { ModuleViewStore(context) }
    var query by rememberSaveable { mutableStateOf("") }
    var order by rememberSaveable { mutableStateOf(ModuleOrder.ORIGINAL) }
    var statusFilter by rememberSaveable {
        mutableStateOf(parseModuleStatusFilter(store.statusFilter))
    }
    var menuOpen by remember { mutableStateOf(false) }

    // Keep lookups independent of the visible rows. Reordering or typing must
    // never start another request or transfer a card's metadata to a neighbor.
    val metadata = key(sessionId, modules) {
        val result by produceState<Map<String, ModuleDetail>?>(initialValue = null) {
            value = buildMap {
                for (module in modules) {
                    val detail = try {
                        lookup(module.id)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        // Keep the inventory row usable when optional metadata cannot be read.
                        null
                    }
                    if (detail != null && detail.id == module.id) put(module.id, detail)
                }
            }
        }
        result
    }
    val rows = remember(modules, metadata, query, order, statusFilter) {
        moduleRows(modules, metadata.orEmpty(), query, order, statusFilter)
    }
    OutlinedTextField(
        value = query,
        onValueChange = { query = it },
        modifier = Modifier.fillMaxWidth(),
        singleLine = true,
        leadingIcon = { Icon(Icons.Outlined.Search, null) },
        label = { Text(stringResource(R.string.mgr_browser_search)) },
        trailingIcon = if (query.isEmpty()) null else {
            { TextButton(onClick = { query = "" }) { Text(stringResource(R.string.mgr_action_clear)) } }
        },
    )
    Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        ModuleStatusFilter.entries.forEach { option ->
            FilterChip(
                selected = statusFilter == option,
                onClick = {
                    statusFilter = option
                    store.statusFilter = option.name
                },
                label = { Text(moduleStatusFilterLabel(option)) },
            )
        }
    }
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            if (metadata == null) {
                stringResource(R.string.mgr_browser_reading_details)
            } else {
                stringResource(R.string.mgr_browser_count, rows.size, modules.size)
            },
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Box {
            TextButton(onClick = { menuOpen = true }) {
                Icon(Icons.AutoMirrored.Outlined.Sort, stringResource(R.string.mgr_browser_sort_desc))
                Text(moduleOrderLabel(order))
            }
            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                ModuleOrder.entries.forEach { option ->
                    DropdownMenuItem(
                        text = { Text(moduleOrderLabel(option)) },
                        onClick = {
                            order = option
                            menuOpen = false
                        },
                    )
                }
            }
        }
    }
    if (metadata != null) {
        val summary = moduleInventorySummary(modules, metadata)
        val text = when {
            summary.totalModules == 0 -> stringResource(R.string.mgr_browser_no_modules)
            summary.measuredModules == 0 ->
                pluralStringResource(
                    R.plurals.mgr_browser_measured_unavailable,
                    summary.totalModules,
                    summary.totalModules,
                )
            summary.unknownModules == 0 ->
                pluralStringResource(
                    R.plurals.mgr_browser_total_storage,
                    summary.totalModules,
                    formatByteSize(summary.measuredBytes ?: 0L),
                    summary.measuredModules,
                    summary.totalModules,
                )
            else ->
                pluralStringResource(
                    R.plurals.mgr_browser_measured_storage,
                    summary.totalModules,
                    formatByteSize(summary.measuredBytes ?: 0L),
                    summary.measuredModules,
                    summary.totalModules,
                    summary.unknownModules,
                )
        }
        Text(
            text,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    if (metadata != null && rows.isEmpty()) Text(stringResource(R.string.mgr_browser_no_matching))
    rows.forEach { row -> key(row.module.id) { card(row) } }
}

internal fun parseModuleStatusFilter(raw: String?): ModuleStatusFilter =
    runCatching { ModuleStatusFilter.valueOf(raw.orEmpty()) }
        .getOrDefault(ModuleStatusFilter.ALL)

@Composable
private fun moduleStatusFilterLabel(filter: ModuleStatusFilter): String = stringResource(
    when (filter) {
        ModuleStatusFilter.ALL -> R.string.mgr_browser_filter_all
        ModuleStatusFilter.ENABLED -> R.string.mgr_browser_filter_enabled
        ModuleStatusFilter.DISABLED -> R.string.mgr_browser_filter_disabled
        ModuleStatusFilter.REMOVAL_PENDING -> R.string.mgr_browser_filter_removal
    },
)
