package com.srm.manager.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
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
import com.srm.manager.ManagerController
import com.srm.manager.data.CatalogResult
import com.srm.manager.data.CatalogRow
import com.srm.manager.data.CatalogSort
import com.srm.manager.data.CatalogSource
import com.srm.manager.data.CatalogStore
import com.srm.manager.data.MAX_SOURCES
import com.srm.manager.data.ModuleInfo
import com.srm.manager.data.PackageProvenance
import com.srm.manager.data.PackageProvenanceKind
import com.srm.manager.data.PackageReview
import com.srm.manager.data.RepositoryDownloader
import com.srm.manager.data.reviewModulePackage
import com.srm.manager.data.catalogRows
import com.srm.manager.data.defaultSources
import com.srm.manager.data.encodeSources
import com.srm.manager.data.hasDownloadSource
import com.srm.manager.data.importSourceConfig
import com.srm.manager.data.indexUrl
import com.srm.manager.data.installedStatus
import java.io.ByteArrayOutputStream
import java.io.File
import java.text.DateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private data class CatalogPendingPackage(
    val row: CatalogRow,
    val file: File,
    val review: PackageReview,
)

@Composable
internal fun RepositoryScreen(controller: ManagerController, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val appContext = context.applicationContext
    val store = remember(context) { CatalogStore(context) }
    val downloader = remember(appContext) { RepositoryDownloader() }
    LaunchedEffect(controller) { controller.refresh() }
    val managerState by controller.state.collectAsState()
    var sources by remember(store) { mutableStateOf(store.sources) }
    var sort by remember(store) { mutableStateOf(store.sort) }
    var managing by rememberSaveable { mutableStateOf(false) }
    var revision by remember { mutableIntStateOf(0) }
    var installingKey by remember { mutableStateOf<String?>(null) }
    var installStage by remember { mutableStateOf("") }
    var installJob by remember { mutableStateOf<Job?>(null) }
    var pendingReview by remember { mutableStateOf<CatalogPendingPackage?>(null) }
    var installNotice by remember { mutableStateOf<String?>(null) }
    var installFailed by remember { mutableStateOf(false) }
    var testingUrl by remember { mutableStateOf<String?>(null) }
    var testResults by remember { mutableStateOf<Map<String, CatalogResult>>(emptyMap()) }
    var sourceNotice by remember { mutableStateOf<String?>(null) }
    var sourceNoticeError by remember { mutableStateOf(false) }
    var pendingExport by remember { mutableStateOf<String?>(null) }
    var pendingImport by remember { mutableStateOf<List<CatalogSource>?>(null) }
    val scope = rememberCoroutineScope()
    fun applySources(next: List<CatalogSource>) {
        val removed = sources.filter { old -> next.none { it.url == old.url } }
        store.sources = next
        sources = next
        scope.launch { removed.forEach { store.forget(it) } }
    }
    val sourceExporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        val text = pendingExport
        pendingExport = null
        if (uri == null) {
            sourceNotice = "Repository export cancelled."
            sourceNoticeError = false
        } else if (text != null) {
            val error = runCatching {
                val output = context.contentResolver.openOutputStream(uri, "wt")
                    ?: error("Could not open the selected file.")
                output.use { stream ->
                    stream.write(text.toByteArray(Charsets.UTF_8))
                    stream.flush()
                }
            }.exceptionOrNull()
            sourceNotice = if (error == null) "Repository configuration exported."
                else "Export failed: ${error.message ?: "write failed."}"
            sourceNoticeError = error != null
        }
    }
    val sourceImporter = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) {
            sourceNotice = "Repository import cancelled. No changes were made."
            sourceNoticeError = false
        } else {
            runCatching {
                val stream = context.contentResolver.openInputStream(uri)
                    ?: error("Could not open the selected configuration file.")
                stream.use { input ->
                    val out = ByteArrayOutputStream()
                    val buffer = ByteArray(4096)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        require(out.size() + count <= 16 * 1024) { "Repository configuration exceeds 16 KiB." }
                        out.write(buffer, 0, count)
                    }
                    importSourceConfig(out.toString("UTF-8"))
                }
            }.onSuccess { parsed ->
                pendingImport = parsed
                sourceNotice = null
            }.onFailure { failure ->
                sourceNotice = "Import failed: ${failure.message ?: "invalid configuration."}"
                sourceNoticeError = true
            }
        }
    }
    val tabs = rememberSaveableStateHolder()
    val enabled = sources.filter { it.enabled }
    // Keep independent results visible while a different repository is slow or offline.
    val results = enabled.mapNotNull { source ->
        key(source.url, revision) {
            produceState<CatalogResult?>(null) { value = store.refresh(source) }.value
        }
    }
    val pending = results.size < enabled.size

    fun install(row: CatalogRow) {
        if (installingKey != null) return
        val module = row.module
        val key = rowKey(row)
        installNotice = null
        installFailed = false
        val current = controller.state.value
        if (current.busy) {
            installNotice = "Another operation is running. Try again when it finishes."
            installFailed = true
            return
        }
        if (current.snapshot.serviceDown || current.sessionId == null || current.snapshot.moduleError != null) {
            installNotice = "Connect the manager session first, then try installing again."
            installFailed = true
            return
        }
        if (!module.hasDownloadSource()) {
            installNotice = "No ZIP download is available for ${module.name}."
            installFailed = true
            return
        }
        installingKey = key
        installStage = "Resolving download…"
        installJob = scope.launch {
            var file: File? = null
            var retained = false
            try {
                file = withContext(Dispatchers.IO) {
                    downloader.download(module, File(appContext.cacheDir, "repository-install"))
                }
                installStage = "Reviewing package…"
                val target = file
                val review = withContext(Dispatchers.IO) {
                    reviewModulePackage(
                        file = target,
                        provenance = PackageProvenance(
                            kind = PackageProvenanceKind.CATALOG,
                            label = row.source.label,
                            sourceUrl = module.project.takeIf { it.isNotBlank() },
                            expectedModuleId = module.moduleId,
                        ),
                        installed = controller.state.value.snapshot.modules,
                    )
                }
                pendingReview = CatalogPendingPackage(row, target, review)
                installStage = "Review required"
                retained = true
            } catch (cancelled: CancellationException) {
                if (!retained) file?.delete()
                throw cancelled
            } catch (failure: Exception) {
                runCatching { file?.delete() }
                installNotice = "${module.name}: ${failure.message ?: "Download failed."}"
                installFailed = true
                installingKey = null
                installStage = ""
            } finally {
                if (!retained) {
                    installingKey = null
                    installStage = ""
                }
            }
        }
    }

    fun cancelCatalogInstall() {
        val pending = pendingReview
        if (pending != null) {
            runCatching { pending.file.delete() }
            pendingReview = null
            installingKey = null
            installStage = ""
            installNotice = "Installation cancelled before changes were made."
            installFailed = false
            return
        }
        installJob?.cancel()
        if (controller.state.value.busy) controller.cancelOperation()
    }

    fun confirmCatalogInstall() {
        val pending = pendingReview ?: return
        pendingReview = null
        installStage = "Installing…"
        controller.installRepositoryModule(
            openStream = { pending.file.inputStream() },
            cleanup = { pending.file.delete() },
            label = pending.row.module.name.ifBlank { pending.row.module.moduleId },
            onFinished = { ok, detail ->
                installingKey = null
                installStage = ""
                installNotice = detail
                installFailed = !ok
                if (ok) revision++
            },
        )
    }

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
        if (pending || managerState.busy || (installingKey != null && pendingReview == null)) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }
        if (installingKey != null && pendingReview == null) {
            OutlinedButton(
                onClick = { cancelCatalogInstall() },
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Cancel installation") }
        }
        managerState.message?.let { message ->
            if (installNotice == null) {
                NoticeCard(message, error = message.contains("failed", true) || message.contains("could not", true)) {
                    controller.consumeMessage()
                }
            }
        }
        if (!managerState.busy && (managerState.snapshot.serviceDown || managerState.sessionId == null)) {
            NoticeCard(
                "Module installation needs a connected manager session.",
                error = true,
                actionLabel = "Reconnect",
                onAction = { controller.refresh() },
            )
        }
        installNotice?.let { notice ->
            NoticeCard(notice, error = installFailed) { installNotice = null }
        }
        tabs.SaveableStateProvider(managing) {
            if (managing) {
                SourceList(
                    sources, results, Modifier.weight(1f),
                    notice = sourceNotice,
                    noticeError = sourceNoticeError,
                    onDismissNotice = { sourceNotice = null },
                    onImport = { sourceImporter.launch(arrayOf("text/plain", "application/octet-stream", "*/*")) },
                    onExport = {
                        pendingExport = encodeSources(sources)
                        sourceExporter.launch("phantomsu-repositories.txt")
                    },
                    onMove = { from, to ->
                        if (to in sources.indices && from in sources.indices) {
                            val reordered = sources.toMutableList()
                            val item = reordered.removeAt(from)
                            reordered.add(to, item)
                            applySources(reordered)
                        }
                    },
                    testingUrl = testingUrl,
                    testResults = testResults,
                    onTest = { source ->
                        if (testingUrl == null) {
                            testingUrl = source.url
                            scope.launch {
                                try {
                                    val result = store.refresh(source)
                                    testResults = testResults + (source.url to result)
                                } finally {
                                    testingUrl = null
                                }
                            }
                        }
                    },
                ) { changed -> applySources(changed) }
            } else {
                val installed = if (managerState.sessionId != null &&
                    !managerState.snapshot.serviceDown && managerState.snapshot.moduleError == null
                ) managerState.snapshot.modules else null
                CatalogList(
                    enabled, results, pending, sort, Modifier.weight(1f),
                    store = store,
                    installed = installed,
                    busy = managerState.busy,
                    installingKey = installingKey,
                    installStage = installStage,
                    onSort = {
                        val next = CatalogSort.entries[(sort.ordinal + 1) % CatalogSort.entries.size]
                        sort = next
                        store.sort = next
                    },
                    onManage = { managing = true },
                    onInstall = { row -> install(row) },
                )
            }
        }
    }
    pendingReview?.let { pending ->
        PackageReviewDialog(
            review = pending.review,
            busy = managerState.busy,
            onCancel = { cancelCatalogInstall() },
            onConfirm = { confirmCatalogInstall() },
        )
    }
    pendingImport?.let { imported ->
        AlertDialog(
            onDismissRequest = { pendingImport = null },
            title = { Text("Import repository configuration?") },
            text = {
                Text(
                    "This replaces the current repository list with ${imported.size} source(s):\n" +
                        imported.joinToString("\n") { (if (it.enabled) "enabled" else "disabled") + " · " + it.url } +
                        "\n\nInstalled modules are unaffected. Cached indexes for removed sources are deleted.",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    applySources(imported)
                    pendingImport = null
                    sourceNotice = "Repository configuration imported."
                    sourceNoticeError = false
                }) { Text("Import") }
            },
            dismissButton = { TextButton(onClick = { pendingImport = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun CatalogList(
    enabled: List<CatalogSource>,
    results: List<CatalogResult>,
    pending: Boolean,
    sort: CatalogSort,
    modifier: Modifier,
    store: CatalogStore,
    installed: List<ModuleInfo>?,
    busy: Boolean,
    installingKey: String?,
    installStage: String,
    onSort: () -> Unit,
    onManage: () -> Unit,
    onInstall: (CatalogRow) -> Unit,
) {
    val uriHandler = LocalUriHandler.current
    var query by rememberSaveable { mutableStateOf(store.query) }
    var selected by rememberSaveable { mutableStateOf(store.selectedSource) }
    var inspecting by remember { mutableStateOf<CatalogRow?>(null) }
    val active = selected?.takeIf { url -> enabled.any { it.url == url } }
    val latestSync = results.mapNotNull { it.syncedAt }.maxOrNull()
    val usingCache = results.any { it.cached }
    val rows = remember(results, active, query, sort) {
        catalogRows(results, active, query, sort)
    }
    val errors = results.filter { it.error != null && (active == null || it.source.url == active) }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        OutlinedTextField(
            value = query,
            onValueChange = {
                query = it
                store.query = it
            },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            label = { Text("Search catalog") },
            leadingIcon = { Icon(Icons.Outlined.Search, null) },
            trailingIcon = {
                if (query.isNotEmpty()) IconButton(onClick = {
                    query = ""
                    store.query = ""
                }) {
                    Icon(Icons.Outlined.Clear, "Clear search")
                }
            },
        )
        if (enabled.size > 1) {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = active == null, onClick = {
                    selected = null
                    store.selectedSource = null
                }, label = { Text("All") })
                enabled.forEach { source ->
                    FilterChip(
                        selected = source.url == active,
                        onClick = {
                            selected = source.url
                            store.selectedSource = source.url
                        },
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
        if (latestSync != null || usingCache) {
            Text(
                buildString {
                    if (usingCache) append("Offline cache · ")
                    if (latestSync != null) {
                        append("Last successful sync: ")
                        append(DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(latestSync)))
                    }
                },
                style = MaterialTheme.typography.bodySmall,
                color = if (usingCache) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            )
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
                    val installing = installingKey == rowKey(row)
                    val canInstall = row.module.hasDownloadSource()
                    val status = installedStatus(row.module, installed)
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
                            if (status != null || row.module.updatedAt.isNotBlank()) {
                                Text(
                                    listOfNotNull(
                                        status,
                                        row.module.updatedAt.takeIf { it.isNotBlank() }?.let { "Updated $it" },
                                    ).joinToString(" · "),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (status == "Update available") MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(row.source.label, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1,
                                    overflow = TextOverflow.Ellipsis)
                                Button(
                                    onClick = { onInstall(row) },
                                    enabled = canInstall && !busy && installingKey == null,
                                ) {
                                    if (installing) {
                                        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                                        Spacer(Modifier.width(8.dp))
                                        Text(installStage.ifBlank { "Installing…" })
                                    } else {
                                        Text("Install")
                                    }
                                }
                            }
                            if (!canInstall) {
                                Text("No direct ZIP or GitHub release download is listed for this entry.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            } else if (installing) {
                                Text(installStage.ifBlank { "Installing…" }, style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.primary)
                            }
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
                        installedStatus(row.module, installed)?.let { status -> Text("Status: $status") }
                        if (row.module.updatedAt.isNotBlank()) Text("Updated: ${row.module.updatedAt}")
                        Text("Source: ${row.source.label}")
                        Button(
                            onClick = {
                                inspecting = null
                                onInstall(row)
                            },
                            enabled = row.module.hasDownloadSource() && !busy && installingKey == null,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(if (installingKey == rowKey(row)) {
                                installStage.ifBlank { "Installing…" }
                            } else {
                                "Install module"
                            })
                        }
                        if (!row.module.hasDownloadSource()) {
                            Text("No direct ZIP or GitHub release download is listed for this entry.",
                                color = MaterialTheme.colorScheme.error)
                        }
                        PromptLink("Project page", row.module.project) { uriHandler.openUri(it) }
                        row.module.homepage?.let { url -> PromptLink("Homepage", url) { uriHandler.openUri(it) } }
                        row.module.donation?.let { url -> PromptLink("Donation page", url) { uriHandler.openUri(it) } }
                        row.module.downloadUrl?.let { url ->
                            PromptLink("Open download page", url) { uriHandler.openUri(it) }
                        }
                        Text("Install downloads the ZIP over HTTPS, validates the archive locally, then hands it to the module installer. Compatibility with the S20+ has not been verified.",
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            },
            confirmButton = { TextButton(onClick = { inspecting = null }) { Text("Close") } },
        )
    }
}

private fun rowKey(row: CatalogRow): String =
    "${row.source.url}|${row.module.moduleId.lowercase(Locale.ROOT)}"

@Composable
private fun NoticeCard(
    text: String,
    error: Boolean = false,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    onDismiss: (() -> Unit)? = null,
) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = if (error) MaterialTheme.colorScheme.errorContainer
            else MaterialTheme.colorScheme.secondaryContainer,
        ),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(start = 12.dp, top = 6.dp, bottom = 6.dp, end = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text,
                Modifier.weight(1f),
                style = MaterialTheme.typography.bodyMedium,
                color = if (error) MaterialTheme.colorScheme.onErrorContainer
                else MaterialTheme.colorScheme.onSecondaryContainer,
            )
            if (actionLabel != null && onAction != null) {
                TextButton(onClick = onAction) { Text(actionLabel) }
            }
            if (onDismiss != null) {
                TextButton(onClick = onDismiss) { Text("Dismiss") }
            }
        }
    }
}

@Composable
private fun PromptLink(label: String, url: String, onOpen: (String) -> Unit) {
    var pending by remember(url) { mutableStateOf(false) }
    TextButton(onClick = { pending = true }) { Text(label) }
    if (pending) {
        AlertDialog(
            onDismissRequest = { pending = false },
            title = { Text("Open external link?") },
            text = { Text("$label\n$url\n\nThis opens another app or browser.") },
            confirmButton = {
                TextButton(onClick = {
                    pending = false
                    onOpen(url)
                }) { Text("Open") }
            },
            dismissButton = { TextButton(onClick = { pending = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun SourceList(
    sources: List<CatalogSource>,
    results: List<CatalogResult>,
    modifier: Modifier,
    notice: String?,
    noticeError: Boolean,
    onDismissNotice: () -> Unit,
    onImport: () -> Unit,
    onExport: () -> Unit,
    onMove: (Int, Int) -> Unit,
    testingUrl: String?,
    testResults: Map<String, CatalogResult>,
    onTest: (CatalogSource) -> Unit,
    onChange: (List<CatalogSource>) -> Unit,
) {
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    var removing by remember { mutableStateOf<CatalogSource?>(null) }
    var resetting by remember { mutableStateOf(false) }
    LazyColumn(modifier.fillMaxWidth(), contentPadding = PaddingValues(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        notice?.let { message ->
            item { NoticeCard(message, error = noticeError, onDismiss = onDismissNotice) }
        }
        item {
            Button(onClick = { editing = "" }, enabled = sources.size < defaultSources.size + MAX_SOURCES,
                modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Outlined.Add, null)
                Text("Add repository")
            }
        }
        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onImport, modifier = Modifier.weight(1f)) { Text("Import config") }
                OutlinedButton(onClick = onExport, modifier = Modifier.weight(1f)) { Text("Export config") }
            }
        }
        itemsIndexed(sources, key = { _, source -> source.url }) { index, source ->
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
                Text(if (custom) "Custom source" else "Built-in source",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                testResults[source.url]?.let { test ->
                    Text(
                        if (test.error == null) "Connection test passed: ${test.modules.size} modules"
                        else "Connection test failed: ${test.error}${if (test.cached) " (cached data available)" else ""}",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (test.error == null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                    )
                }
                Row(Modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(
                        enabled = source.enabled && testingUrl == null,
                        onClick = { onTest(source) },
                    ) { Text(if (testingUrl == source.url) "Testing…" else "Test") }
                    TextButton(enabled = index > 0, onClick = { onMove(index, index - 1) }) { Text("Up") }
                    TextButton(enabled = index < sources.lastIndex, onClick = { onMove(index, index + 1) }) { Text("Down") }
                    if (custom) {
                        TextButton(onClick = { editing = source.url }) { Text("Edit") }
                        TextButton(onClick = { removing = source }) { Text("Remove") }
                    }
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
