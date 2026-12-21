package com.srm.manager.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.automirrored.outlined.Sort
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import com.srm.manager.data.ModuleDetail
import com.srm.manager.data.ModuleInfo
import com.srm.manager.data.formatByteSize

@Composable
internal fun ModuleBrowser(
    modules: List<ModuleInfo>,
    sessionId: Long,
    lookup: suspend (String) -> ModuleDetail?,
    card: @Composable (ModuleRow) -> Unit,
) {
    var query by rememberSaveable { mutableStateOf("") }
    var order by rememberSaveable { mutableStateOf(ModuleOrder.ORIGINAL) }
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
    val rows = remember(modules, metadata, query, order) {
        moduleRows(modules, metadata.orEmpty(), query, order)
    }
    OutlinedTextField(
        value = query,
        onValueChange = { query = it },
        modifier = Modifier.fillMaxWidth(),
        singleLine = true,
        leadingIcon = { Icon(Icons.Outlined.Search, null) },
        label = { Text("Search modules") },
        trailingIcon = if (query.isEmpty()) null else {
            { TextButton(onClick = { query = "" }) { Text("Clear") } }
        },
    )
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            if (metadata == null) "Reading details…" else "${rows.size} of ${modules.size}",
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Box {
            TextButton(onClick = { menuOpen = true }) {
                Icon(Icons.AutoMirrored.Outlined.Sort, "Sort modules")
                Text(order.label)
            }
            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                ModuleOrder.entries.forEach { option ->
                    DropdownMenuItem(
                        text = { Text(option.label) },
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
            summary.totalModules == 0 -> "No modules installed."
            summary.measuredModules == 0 ->
                "Measured total unavailable: 0 of ${summary.totalModules} modules report a size."
            summary.unknownModules == 0 ->
                "Total module storage: ${formatByteSize(summary.measuredBytes ?: 0L)} " +
                    "(${summary.measuredModules} of ${summary.totalModules} modules measured)."
            else ->
                "Measured storage: ${formatByteSize(summary.measuredBytes ?: 0L)} from " +
                    "${summary.measuredModules} of ${summary.totalModules} modules; " +
                    "${summary.unknownModules} unknown (not counted as zero)."
        }
        Text(
            text,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    if (metadata != null && rows.isEmpty()) Text("No matching modules")
    rows.forEach { row -> key(row.module.id) { card(row) } }
}
