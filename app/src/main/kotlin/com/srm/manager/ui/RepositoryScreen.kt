package com.srm.manager.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Clear
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ghostlock.app.ui.PhantomGroup
import com.srm.manager.data.CatalogResult
import com.srm.manager.data.CatalogRow
import com.srm.manager.data.CatalogSort
import com.srm.manager.data.CatalogSource
import com.srm.manager.data.CatalogStore
import com.srm.manager.data.MAX_SOURCES
import com.srm.manager.data.catalogRows
import com.srm.manager.data.defaultSources
import com.srm.manager.data.indexUrl
import kotlinx.coroutines.launch

@Composable
internal fun RepositoryScreen(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val store = remember(context) { CatalogStore(context) }
    var sources by remember(store) { mutableStateOf(store.sources) }
    var sort by remember(store) { mutableStateOf(store.sort) }
    var managing by rememberSaveable { mutableStateOf(false) }
    var revision by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    val tabs = rememberSaveableStateHolder()
    val enabled = sources.filter { it.enabled }
    // Keep independent results visible while a different repository is slow or offline.
    val results = enabled.mapNotNull { source ->
        key(source.url, revision) {
            produceState<CatalogResult?>(null) { value = store.refresh(source) }.value
        }
    }
    val pending = results.size < enabled.size
    Column(modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SingleChoiceSegmentedButtonRow(Modifier.weight(1f)) {
                listOf("Catalog", "Sources").forEachIndexed { index, label ->
                    SegmentedButton(
                        selected = managing == (index == 1),
                        onClick = { managing = index == 1 },
                        shape = SegmentedButtonDefaults.itemShape(index, 2),
                    ) { Text(label) }
                }
            }
            IconButton(
                onClick = { revision++ },
                enabled = !pending && sources.any { it.enabled },
            ) { Icon(Icons.Outlined.Refresh, "Refresh repositories") }
        }
        if (pending) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        tabs.SaveableStateProvider(managing) {
            if (managing) {
                SourceList(sources, results, Modifier.weight(1f)) { changed ->
                    val removed = sources.filter { old -> changed.none { it.url == old.url } }
                    store.sources = changed
                    sources = changed
                    scope.launch { removed.forEach { store.forget(it) } }
                }
            } else {
                CatalogList(
                    enabled, results, pending, sort, Modifier.weight(1f),
                    onSort = {
                        val next = CatalogSort.entries[(sort.ordinal + 1) % CatalogSort.entries.size]
                        sort = next
                        store.sort = next
                    },
                    onManage = { managing = true },
                )
            }
        }
    }
}

@Composable
private fun CatalogList(
    enabled: List<CatalogSource>,
    results: List<CatalogResult>,
    pending: Boolean,
    sort: CatalogSort,
    modifier: Modifier,
    onSort: () -> Unit,
    onManage: () -> Unit,
) {
    val uriHandler = LocalUriHandler.current
    var query by rememberSaveable { mutableStateOf("") }
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    var inspecting by remember { mutableStateOf<CatalogRow?>(null) }
    val active = selected?.takeIf { url -> enabled.any { it.url == url } }
    val rows = remember(results, active, query, sort) {
        catalogRows(results, active, query, sort)
    }
    val errors = results.filter { it.error != null && (active == null || it.source.url == active) }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            label = { Text("Search catalog") },
            leadingIcon = { Icon(Icons.Outlined.Search, null) },
            trailingIcon = {
                if (query.isNotEmpty()) IconButton(onClick = { query = "" }) {
                    Icon(Icons.Outlined.Clear, "Clear search")
                }
            },
        )
        if (enabled.size > 1) {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = active == null, onClick = { selected = null }, label = { Text("All") })
                enabled.forEach { source ->
                    FilterChip(
                        selected = source.url == active,
                        onClick = { selected = source.url },
                        label = { Text(source.label, Modifier.widthIn(max = 220.dp), maxLines = 1,
                            overflow = TextOverflow.Ellipsis) },
                    )
                }
            }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(if (rows.size == 1) "1 module" else "${rows.size} modules", Modifier.weight(1f),
                style = MaterialTheme.typography.titleMedium)
            TextButton(onClick = onSort) { Text(sort.label) }
        }
        key(query, active, sort) {
            LazyColumn(
                Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(errors) { failure ->
                    Text("${failure.source.label} · ${failure.error}" +
                        if (failure.cached) " Showing cached results." else "",
                        color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
                }
                if (!pending && rows.isEmpty()) item {
                    Text(when {
                        enabled.isEmpty() -> "No repositories enabled."
                        errors.any { !it.cached } -> "No results available from the selected sources."
                        query.isNotBlank() -> "No matching modules."
                        else -> "No visible modules in this catalog."
                    })
                    if (enabled.isEmpty() || errors.isNotEmpty()) {
                        TextButton(onClick = onManage) { Text("Manage repositories") }
                    }
                }
                items(rows, key = { "${it.module.name.length}:${it.module.name}${it.module.project}" }) { row ->
                    Card(
                        onClick = { inspecting = row },
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    ) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(row.module.name, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                                if (row.module.hasReleaseMetadata) {
                                    Text(
                                        row.module.version.ifBlank { row.module.versionCode.toString() },
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                row.module.stars?.let { stars ->
                                    Spacer(Modifier.width(8.dp))
                                    Text("★ $stars", style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                            val byline = listOf(row.module.author, row.module.license).filter { it.isNotBlank() }
                            if (byline.isNotEmpty()) Text(byline.joinToString(" · "),
                                color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge)
                            if (row.module.description.isNotBlank()) Text(row.module.description,
                                style = MaterialTheme.typography.bodyMedium, maxLines = 3, overflow = TextOverflow.Ellipsis)
                            Text(row.source.label, style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1,
                                overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }
    inspecting?.let { row ->
        AlertDialog(
            onDismissRequest = { inspecting = null },
            title = { Text(row.module.name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
            text = {
                SelectionContainer {
                    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(row.module.description.ifBlank { "No description provided." })
                        Text("Author: ${row.module.author.ifBlank { "Unknown" }}")
                        Text("License: ${row.module.license.ifBlank { "Unspecified" }}")
                        Text(
                            "Version: " + if (row.module.hasReleaseMetadata) {
                                row.module.version.ifBlank { "code ${row.module.versionCode}" } +
                                    if (row.module.versionCode > 0 && row.module.version.isNotBlank()) " (${row.module.versionCode})" else ""
                            } else "Not provided by this source",
                        )
                        Text("Stars: ${row.module.stars?.toString() ?: "Not provided by this source"}")
                        Text(
                            if (row.module.changelog.isBlank()) "Changelog: not provided by this source"
                            else "Changelog:\n${row.module.changelog}",
                        )
                        Text("Source: ${row.source.label}")
                        PromptLink("Project page", row.module.project) { uriHandler.openUri(it) }
                        row.module.homepage?.let { url -> PromptLink("Homepage", url) { uriHandler.openUri(it) } }
                        row.module.donation?.let { url -> PromptLink("Donation page", url) { uriHandler.openUri(it) } }
                        row.module.downloadUrl?.let { url ->
                            PromptLink("Open download page (review package before install)", url) { uriHandler.openUri(it) }
                        }
                        Text("Catalog listing only. Compatibility with the S20+ has not been verified; update state needs an installed version comparison.",
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            },
            confirmButton = { TextButton(onClick = { inspecting = null }) { Text("Close") } },
        )
    }
}

@Composable
private fun PromptLink(label: String, url: String, onOpen: (String) -> Unit) {
    TextButton(onClick = { onOpen(url) }) { Text(label) }
}

@Composable
private fun SourceList(
    sources: List<CatalogSource>,
    results: List<CatalogResult>,
    modifier: Modifier,
    onChange: (List<CatalogSource>) -> Unit,
) {
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    var removing by remember { mutableStateOf<CatalogSource?>(null) }
    var resetting by remember { mutableStateOf(false) }
    LazyColumn(modifier.fillMaxWidth(), contentPadding = PaddingValues(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Button(onClick = { editing = "" }, enabled = sources.size < defaultSources.size + MAX_SOURCES,
                modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Outlined.Add, null)
                Text("Add repository")
            }
        }
        items(sources, key = { it.url }) { source ->
            val result = results.find { it.source == source }
            val custom = defaultSources.none { it.url == source.url }
            PhantomGroup(null) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(source.label, Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.titleMedium)
                    Switch(
                        checked = source.enabled,
                        onCheckedChange = { enabled ->
                            onChange(sources.map { if (it == source) it.copy(enabled = enabled) else it })
                        },
                        modifier = Modifier.semantics { contentDescription = "Enable ${source.label}" },
                    )
                }
                Text(source.url.substringBefore('?'), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 3, overflow = TextOverflow.Ellipsis)
                Text(
                    when {
                        !source.enabled -> "Disabled"
                        result == null -> "Refreshing…"
                        result.cached -> "${result.error} · ${result.modules.size} cached"
                        else -> result.error ?: "${result.modules.size} modules"
                    },
                    color = if (result?.error == null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                )
                if (custom) Row {
                    TextButton(onClick = { editing = source.url }) { Text("Edit") }
                    TextButton(onClick = { removing = source }) { Text("Remove") }
                }
            }
        }
        item {
            TextButton(onClick = { resetting = true }, enabled = sources != defaultSources) {
                Text("Restore default repositories")
            }
        }
    }
    editing?.let { original ->
        var draft by remember(original) { mutableStateOf(original) }
        val normalized = indexUrl(draft)
        val duplicate = sources.any { it.url == normalized && it.url != original }
        val error = when {
            draft.isBlank() -> null
            normalized == null -> "Enter a direct HTTPS URL on a public host."
            duplicate -> "This repository is already listed."
            else -> null
        }
        AlertDialog(
            onDismissRequest = { editing = null },
            title = { Text(if (original.isEmpty()) "Add repository" else "Edit repository") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Use a KernelSU Next JSON index. Enabled sources are contacted when you open the catalog.")
                    OutlinedTextField(
                        value = draft, onValueChange = { draft = it.take(2049) },
                        label = { Text("Repository URL") },
                        placeholder = { Text("https://example.org/modules.json") },
                        singleLine = true, isError = error != null, modifier = Modifier.fillMaxWidth(),
                    )
                    if (error != null) Text(error, color = MaterialTheme.colorScheme.error)
                }
            },
            confirmButton = {
                TextButton(
                    enabled = normalized != null && !duplicate && normalized != original,
                    onClick = {
                        if (normalized != null && !duplicate) {
                            onChange(if (original.isEmpty()) sources + CatalogSource(normalized)
                                else sources.map { if (it.url == original) it.copy(url = normalized) else it })
                            editing = null
                        }
                    },
                ) { Text(if (original.isEmpty()) "Add" else "Save") }
            },
            dismissButton = { TextButton(onClick = { editing = null }) { Text("Cancel") } },
        )
    }
    if (removing != null || resetting) {
        val target = removing
        val close = {
            removing = null
            resetting = false
        }
        AlertDialog(
            onDismissRequest = close,
            title = { Text(if (target == null) "Restore defaults?" else "Remove repository?") },
            text = {
                Text(if (target == null) "Remove custom sources and disable the non-free catalog?"
                    else "Remove ${target.label} and its cached index? Installed modules are unaffected.")
            },
            confirmButton = {
                TextButton(onClick = {
                    onChange(if (target == null) defaultSources else sources - target)
                    close()
                }) { Text(if (target == null) "Restore" else "Remove") }
            },
            dismissButton = { TextButton(onClick = close) { Text("Cancel") } },
        )
    }
}
