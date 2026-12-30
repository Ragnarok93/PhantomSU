package com.srm.manager.ui

import android.content.Context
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
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ghostlock.app.R
import com.ghostlock.app.ui.PhantomGroup
import com.srm.manager.ManagerController
import com.srm.manager.UiMessage
import com.srm.manager.data.CatalogResult
import com.srm.manager.data.CatalogRow
import com.srm.manager.data.CatalogSort
import com.srm.manager.data.CatalogSource
import com.srm.manager.data.CatalogStore
import com.srm.manager.data.DEFAULT_INDEX
import com.srm.manager.data.DownloadProgress
import com.srm.manager.data.MAX_SOURCES
import com.srm.manager.data.ModuleInfo
import com.srm.manager.data.NON_FREE_INDEX
import com.srm.manager.data.PackageProvenance
import com.srm.manager.data.PackageProvenanceKind
import com.srm.manager.data.PackageReview
import com.srm.manager.data.RepositoryDownloader
import com.srm.manager.data.reviewModulePackage
import com.srm.manager.data.catalogRows
import com.srm.manager.data.defaultSources
import com.srm.manager.data.encodeSources
import com.srm.manager.data.formatByteSize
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
private fun catalogSourceLabel(source: CatalogSource): String = when (source.url) {
    DEFAULT_INDEX -> stringResource(R.string.mgr_repo_builtin_default)
    NON_FREE_INDEX -> stringResource(R.string.mgr_repo_builtin_nonfree)
    else -> source.label
}

private fun catalogSourceLabel(context: Context, source: CatalogSource): String = when (source.url) {
    DEFAULT_INDEX -> context.getString(R.string.mgr_repo_builtin_default)
    NON_FREE_INDEX -> context.getString(R.string.mgr_repo_builtin_nonfree)
    else -> source.label
}

@Composable
private fun catalogSortLabel(sort: CatalogSort): String = stringResource(
    when (sort) {
        CatalogSort.NAME_ASC -> R.string.mgr_repo_sort_name_asc
        CatalogSort.NAME_DESC -> R.string.mgr_repo_sort_name_desc
        CatalogSort.STARS -> R.string.mgr_repo_sort_stars
        CatalogSort.VERSION -> R.string.mgr_repo_sort_version
        CatalogSort.UPDATED -> R.string.mgr_repo_sort_updated
    },
)

@Composable
private fun catalogStatusLabel(status: String): String = when (status) {
    "Installed" -> stringResource(R.string.mgr_repo_status_installed)
    "Update available" -> stringResource(R.string.mgr_repo_status_update)
    "Installed version is newer" -> stringResource(R.string.mgr_repo_status_newer)
    else -> status
}

private fun localizedCatalogError(context: Context, message: String): String {
    val text = message.trim()
    val exact = when (text) {
        "Request timed out." -> R.string.mgr_repo_err_timeout
        "Could not reach repository." -> R.string.mgr_repo_err_unreachable
        "Invalid index." -> R.string.mgr_repo_err_invalid_index
        "Index exceeds 1 MiB." -> R.string.mgr_repo_err_index_large
        "Invalid repository URL." -> R.string.mgr_repo_err_invalid_url
        "Invalid catalog JSON." -> R.string.mgr_repo_err_json
        "Expected a JSON array." -> R.string.mgr_repo_err_array
        "Incomplete index." -> R.string.mgr_repo_err_incomplete
        "Index exceeds 2,000 entries." -> R.string.mgr_repo_err_entries
        "No entries with a name and HTTPS repoUrl." -> R.string.mgr_repo_err_no_entries
        "Downloaded ZIP is empty." -> R.string.mgr_repo_err_zip_empty
        "Could not create the download directory." -> R.string.mgr_repo_err_download_dir
        "Download cache path is not a directory." -> R.string.mgr_repo_err_download_cache
        "GitHub release response is too large." -> R.string.mgr_repo_err_github_large
        "Download redirect has no location." -> R.string.mgr_repo_err_redirect_location
        "Download redirected to an invalid URL." -> R.string.mgr_repo_err_redirect_invalid
        "Too many download redirects." -> R.string.mgr_repo_err_redirect_many
        else -> null
    }
    if (exact != null) return context.getString(exact)
    Regex("^HTTP (\\d+)\\. Use a direct JSON URL\\.$").matchEntire(text)?.let {
        return context.getString(R.string.mgr_repo_err_http, it.groupValues[1].toInt())
    }
    Regex("^Download failed: HTTP (\\d+)\\.$").matchEntire(text)?.let {
        return context.getString(R.string.mgr_repo_err_download_http, it.groupValues[1].toInt())
    }
    Regex("^GitHub release lookup failed \\(HTTP (\\d+)\\)\\.$").matchEntire(text)?.let {
        return context.getString(R.string.mgr_repo_err_github_http, it.groupValues[1].toInt())
    }
    Regex("^Module ZIP exceeds the (.+) limit\\.$").matchEntire(text)?.let {
        return context.getString(R.string.mgr_repo_err_zip_large, it.groupValues[1])
    }
    return text
}

@Composable
internal fun RepositoryScreen(controller: ManagerController, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val resources = LocalResources.current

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
    var installProgress by remember { mutableStateOf<DownloadProgress?>(null) }
    var installJob by remember { mutableStateOf<Job?>(null) }
    var pendingReview by remember { mutableStateOf<CatalogPendingPackage?>(null) }
    var installNotice by remember { mutableStateOf<String?>(null) }
    var installNoticeUi by remember { mutableStateOf<UiMessage?>(null) }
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
            sourceNotice = resources.getString(R.string.mgr_repo_export_cancelled)
            sourceNoticeError = false
        } else if (text != null) {
            val error = runCatching {
                val output = context.contentResolver.openOutputStream(uri, "wt")
                    ?: error(resources.getString(R.string.mgr_repo_open_file_failed))
                output.use { stream ->
                    stream.write(text.toByteArray(Charsets.UTF_8))
                    stream.flush()
                }
            }.exceptionOrNull()
            sourceNotice = if (error == null) resources.getString(R.string.mgr_repo_exported)
                else resources.getString(
                    R.string.mgr_repo_export_failed,
                    error.message ?: resources.getString(R.string.mgr_repo_write_failed),
                )
            sourceNoticeError = error != null
        }
    }
    val sourceImporter = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) {
            sourceNotice = resources.getString(R.string.mgr_repo_import_cancelled)
            sourceNoticeError = false
        } else {
            runCatching {
                val stream = context.contentResolver.openInputStream(uri)
                    ?: error(resources.getString(R.string.mgr_repo_open_config_failed))
                stream.use { input ->
                    val out = ByteArrayOutputStream()
                    val buffer = ByteArray(4096)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        require(out.size() + count <= 16 * 1024) {
                            resources.getString(R.string.mgr_repo_config_too_large)
                        }
                        out.write(buffer, 0, count)
                    }
                    importSourceConfig(out.toString("UTF-8"))
                }
            }.onSuccess { parsed ->
                pendingImport = parsed
                sourceNotice = null
            }.onFailure { failure ->
                sourceNotice = resources.getString(
                    R.string.mgr_repo_import_failed,
                    failure.message ?: resources.getString(R.string.mgr_repo_invalid_config),
                )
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
        installNoticeUi = null
        installFailed = false
        val current = controller.state.value
        if (current.busy) {
            installNotice = resources.getString(R.string.mgr_repo_busy)
            installFailed = true
            return
        }
        if (current.snapshot.serviceDown || current.sessionId == null || current.snapshot.moduleError != null) {
            installNotice = resources.getString(R.string.mgr_repo_connect_session)
            installFailed = true
            return
        }
        if (!module.hasDownloadSource()) {
            installNotice = resources.getString(R.string.mgr_repo_no_zip_available, module.name)
            installFailed = true
            return
        }
        installingKey = key
        installProgress = null
        installStage = resources.getString(R.string.mgr_repo_resolving)
        installJob = scope.launch {
            var file: File? = null
            var retained = false
            try {
                file = withContext(Dispatchers.IO) {
                    downloader.download(module, File(appContext.cacheDir, "repository-install")) { progress ->
                        installProgress = progress
                    }
                }
                installStage = resources.getString(R.string.mgr_repo_reviewing)
                val target = file
                val review = withContext(Dispatchers.IO) {
                    reviewModulePackage(
                        file = target,
                        provenance = PackageProvenance(
                            kind = PackageProvenanceKind.CATALOG,
                            label = catalogSourceLabel(context, row.source),
                            sourceUrl = module.project.takeIf { it.isNotBlank() },
                            expectedModuleId = module.moduleId,
                        ),
                        installed = controller.state.value.snapshot.modules,
                    )
                }
                pendingReview = CatalogPendingPackage(row, target, review)
                installStage = resources.getString(R.string.mgr_repo_review_required)
                retained = true
            } catch (cancelled: CancellationException) {
                if (!retained) file?.delete()
                throw cancelled
            } catch (failure: Exception) {
                runCatching { file?.delete() }
                installNotice = resources.getString(
                    R.string.mgr_repo_module_failed,
                    module.name,
                    failure.message?.let { localizedCatalogError(context, it) }
                        ?: resources.getString(R.string.mgr_repo_download_failed),
                )
                installFailed = true
                installingKey = null
                installStage = ""
                installProgress = null
            } finally {
                if (!retained) {
                    installingKey = null
                    installStage = ""
                    installProgress = null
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
            installProgress = null
            installNotice = resources.getString(R.string.mgr_repo_install_cancelled)
            installFailed = false
            return
        }
        installJob?.cancel()
        installProgress = null
        if (controller.state.value.busy) controller.cancelOperation()
    }

    fun confirmCatalogInstall() {
        val pending = pendingReview ?: return
        pendingReview = null
        installStage = resources.getString(R.string.mgr_repo_installing)
        installProgress = null
        controller.installRepositoryModule(
            openStream = { pending.file.inputStream() },
            cleanup = { pending.file.delete() },
            label = pending.row.module.name.ifBlank { pending.row.module.moduleId },
            onFinished = { ok, detail ->
                installingKey = null
                installStage = ""
                installNotice = null
                installNoticeUi = detail
                installFailed = !ok
                if (ok) revision++
            },
        )
    }

    Column(modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SingleChoiceSegmentedButtonRow(Modifier.weight(1f)) {
                val tabLabels = listOf(
                    stringResource(R.string.mgr_repo_tab_catalog),
                    stringResource(R.string.mgr_repo_tab_sources),
                )
                tabLabels.forEachIndexed { index, label ->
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
            ) { Icon(Icons.Outlined.Refresh, stringResource(R.string.mgr_repo_refresh)) }
        }
        if (pending || managerState.busy) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }
        if (installingKey != null && pendingReview == null) {
            val currentProgress = installProgress
            val fraction = currentProgress?.fraction
            if (fraction != null) {
                LinearProgressIndicator(
                    progress = { fraction },
                    modifier = Modifier.fillMaxWidth(),
                )
            } else {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
            currentProgress?.let { p ->
                Text(
                    if (p.total > 0L) {
                        stringResource(
                            R.string.mgr_repo_download_progress,
                            formatByteSize(p.written),
                            formatByteSize(p.total),
                        )
                    } else {
                        stringResource(R.string.mgr_repo_download_progress_unknown, formatByteSize(p.written))
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            OutlinedButton(
                onClick = { cancelCatalogInstall() },
                modifier = Modifier.fillMaxWidth(),
            ) { Text(stringResource(R.string.mgr_repo_cancel_installation)) }
        }
        managerState.message?.let { message ->
            if (installNotice == null && installNoticeUi == null) {
                NoticeCard(uiMessageText(message), error = uiMessageIsError(message)) {
                    controller.consumeMessage()
                }
            }
        }
        if (!managerState.busy && (managerState.snapshot.serviceDown || managerState.sessionId == null)) {
            NoticeCard(
                stringResource(R.string.mgr_repo_session_needed),
                error = true,
                actionLabel = stringResource(R.string.mgr_repo_reconnect),
                onAction = { controller.refresh() },
            )
        }
        installNotice?.let { notice ->
            NoticeCard(notice, error = installFailed) { installNotice = null }
        }
        installNoticeUi?.let { notice ->
            NoticeCard(uiMessageText(notice), error = installFailed) { installNoticeUi = null }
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
    val riskProtection by controller.riskProtection.collectAsState()
    pendingReview?.let { pending ->
        PackageReviewDialog(
            review = pending.review,
            busy = managerState.busy,
            riskProtection = riskProtection,
            onCancel = { cancelCatalogInstall() },
            onConfirm = { confirmCatalogInstall() },
        )
    }
    pendingImport?.let { imported ->
        val enabledLabel = stringResource(R.string.mgr_repo_source_state_enabled)
        val disabledLabel = stringResource(R.string.mgr_repo_source_state_disabled)
        val sourceLines = imported.joinToString("\n") {
            (if (it.enabled) enabledLabel else disabledLabel) + " · " + it.url
        }
        AlertDialog(
            onDismissRequest = { pendingImport = null },
            title = { Text(stringResource(R.string.mgr_repo_import_title)) },
            text = {
                Text(
                    pluralStringResource(
                        R.plurals.mgr_repo_import_body,
                        imported.size,
                        imported.size,
                        sourceLines,
                    ),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    applySources(imported)
                    pendingImport = null
                    sourceNotice = resources.getString(R.string.mgr_repo_imported)
                    sourceNoticeError = false
                }) { Text(stringResource(R.string.mgr_repo_import_action)) }
            },
            dismissButton = {
                TextButton(onClick = { pendingImport = null }) {
                    Text(stringResource(R.string.mgr_common_cancel))
                }
            },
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
    val context = LocalContext.current
    val resources = LocalResources.current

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
            label = { Text(stringResource(R.string.mgr_repo_search_catalog)) },
            leadingIcon = { Icon(Icons.Outlined.Search, null) },
            trailingIcon = {
                if (query.isNotEmpty()) IconButton(onClick = {
                    query = ""
                    store.query = ""
                }) {
                    Icon(Icons.Outlined.Clear, stringResource(R.string.mgr_repo_clear_search))
                }
            },
        )
        if (enabled.size > 1) {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = active == null, onClick = {
                    selected = null
                    store.selectedSource = null
                }, label = { Text(stringResource(R.string.mgr_repo_all)) })
                enabled.forEach { source ->
                    FilterChip(
                        selected = source.url == active,
                        onClick = {
                            selected = source.url
                            store.selectedSource = source.url
                        },
                        label = { Text(catalogSourceLabel(source), Modifier.widthIn(max = 220.dp), maxLines = 1,
                            overflow = TextOverflow.Ellipsis) },
                    )
                }
            }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                pluralStringResource(R.plurals.mgr_repo_module_count, rows.size, rows.size),
                Modifier.weight(1f),
                style = MaterialTheme.typography.titleMedium,
            )
            TextButton(onClick = onSort) { Text(catalogSortLabel(sort)) }
        }
        if (latestSync != null || usingCache) {
            Text(
                buildString {
                    if (usingCache) append(stringResource(R.string.mgr_repo_offline_cache))
                    if (latestSync != null) {
                        append(
                            stringResource(
                                R.string.mgr_repo_last_sync,
                                DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
                                    .format(Date(latestSync)),
                            ),
                        )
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
                    val failureText = stringResource(
                        R.string.mgr_repo_failure,
                        catalogSourceLabel(failure.source),
                        localizedCatalogError(context, failure.error.orEmpty()),
                    ) + if (failure.cached) " " + stringResource(R.string.mgr_repo_showing_cached) else ""
                    Text(
                        failureText,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                if (!pending && rows.isEmpty()) item {
                    Text(when {
                        enabled.isEmpty() -> stringResource(R.string.mgr_repo_no_repos)
                        errors.any { !it.cached } -> stringResource(R.string.mgr_repo_no_results)
                        query.isNotBlank() -> stringResource(R.string.mgr_repo_no_matching)
                        else -> stringResource(R.string.mgr_repo_no_visible)
                    })
                    if (enabled.isEmpty() || errors.isNotEmpty()) {
                        TextButton(onClick = onManage) { Text(stringResource(R.string.mgr_repo_manage)) }
                    }
                }
                items(rows, key = { "${it.module.name.length}:${it.module.name}${it.module.project}" }) { row ->
                    val installing = installingKey == rowKey(row)
                    val canInstall = row.module.hasDownloadSource()
                    val rawStatus = installedStatus(row.module, installed)
                    val statusText = rawStatus?.let { catalogStatusLabel(it) }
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
                                    Text(stringResource(R.string.mgr_repo_stars_compact, stars),
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                            val byline = listOf(row.module.author, row.module.license).filter { it.isNotBlank() }
                            if (byline.isNotEmpty()) Text(byline.joinToString(" · "),
                                color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge)
                            if (row.module.description.isNotBlank()) Text(row.module.description,
                                style = MaterialTheme.typography.bodyMedium, maxLines = 3, overflow = TextOverflow.Ellipsis)
                            if (statusText != null || row.module.updatedAt.isNotBlank()) {
                                Text(
                                    listOfNotNull(
                                        statusText,
                                        row.module.updatedAt.takeIf { it.isNotBlank() }?.let {
                                            stringResource(R.string.mgr_repo_updated_at, it)
                                        },
                                    ).joinToString(" · "),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (rawStatus == "Update available") MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(catalogSourceLabel(row.source), Modifier.weight(1f),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1,
                                    overflow = TextOverflow.Ellipsis)
                                Button(
                                    onClick = { onInstall(row) },
                                    enabled = canInstall && !busy && installingKey == null,
                                ) {
                                    if (installing) {
                                        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                                        Spacer(Modifier.width(8.dp))
                                        Text(installStage.ifBlank { stringResource(R.string.mgr_repo_installing) })
                                    } else {
                                        Text(stringResource(R.string.mgr_repo_install))
                                    }
                                }
                            }
                            if (!canInstall) {
                                Text(stringResource(R.string.mgr_repo_no_download),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            } else if (installing) {
                                Text(installStage.ifBlank { stringResource(R.string.mgr_repo_installing) },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.primary)
                            }
                        }
                    }
                }
            }
        }
    }
    inspecting?.let { row ->
        val rawStatus = installedStatus(row.module, installed)
        AlertDialog(
            onDismissRequest = { inspecting = null },
            title = { Text(row.module.name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
            text = {
                SelectionContainer {
                    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(row.module.description.ifBlank { stringResource(R.string.mgr_repo_no_description) })
                        Text(
                            stringResource(
                                R.string.mgr_repo_author,
                                row.module.author.ifBlank { stringResource(R.string.mgr_repo_unknown) },
                            ),
                        )
                        Text(
                            stringResource(
                                R.string.mgr_repo_license,
                                row.module.license.ifBlank { stringResource(R.string.mgr_repo_unspecified) },
                            ),
                        )
                        val versionValue = if (row.module.hasReleaseMetadata) {
                            buildString {
                                append(
                                    row.module.version.ifBlank {
                                        stringResource(R.string.mgr_repo_version_code, row.module.versionCode)
                                    },
                                )
                                if (row.module.versionCode > 0 && row.module.version.isNotBlank()) {
                                    append(stringResource(R.string.mgr_repo_version_code_suffix, row.module.versionCode))
                                }
                            }
                        } else {
                            stringResource(R.string.mgr_repo_not_provided)
                        }
                        Text(stringResource(R.string.mgr_repo_version_line, versionValue))
                        Text(
                            stringResource(
                                R.string.mgr_repo_stars,
                                row.module.stars?.toString() ?: stringResource(R.string.mgr_repo_not_provided),
                            ),
                        )
                        Text(
                            if (row.module.changelog.isBlank()) {
                                stringResource(R.string.mgr_repo_changelog_missing)
                            } else {
                                stringResource(R.string.mgr_repo_changelog, row.module.changelog)
                            },
                        )
                        rawStatus?.let { status ->
                            Text(stringResource(R.string.mgr_repo_detail_status, catalogStatusLabel(status)))
                        }
                        if (row.module.updatedAt.isNotBlank()) {
                            Text(stringResource(R.string.mgr_repo_detail_updated, row.module.updatedAt))
                        }
                        Text(stringResource(R.string.mgr_repo_detail_source, catalogSourceLabel(row.source)))
                        Button(
                            onClick = {
                                inspecting = null
                                onInstall(row)
                            },
                            enabled = row.module.hasDownloadSource() && !busy && installingKey == null,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(if (installingKey == rowKey(row)) {
                                installStage.ifBlank { stringResource(R.string.mgr_repo_installing) }
                            } else {
                                stringResource(R.string.mgr_repo_install_module)
                            })
                        }
                        if (!row.module.hasDownloadSource()) {
                            Text(stringResource(R.string.mgr_repo_no_download),
                                color = MaterialTheme.colorScheme.error)
                        }
                        PromptLink(
                            stringResource(R.string.mgr_repo_project_page),
                            row.module.project,
                        ) { uriHandler.openUri(it) }
                        row.module.homepage?.let { url ->
                            PromptLink(stringResource(R.string.mgr_repo_homepage), url) { uriHandler.openUri(it) }
                        }
                        row.module.donation?.let { url ->
                            PromptLink(stringResource(R.string.mgr_repo_donation), url) { uriHandler.openUri(it) }
                        }
                        row.module.downloadUrl?.let { url ->
                            PromptLink(stringResource(R.string.mgr_repo_open_download), url) { uriHandler.openUri(it) }
                        }
                        Text(stringResource(R.string.mgr_repo_install_disclosure),
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { inspecting = null }) { Text(stringResource(R.string.mgr_common_close)) }
            },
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
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.mgr_repo_dismiss)) }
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
            title = { Text(stringResource(R.string.mgr_repo_open_link_title)) },
            text = { Text(stringResource(R.string.mgr_repo_open_link_body, label, url)) },
            confirmButton = {
                TextButton(onClick = {
                    pending = false
                    onOpen(url)
                }) { Text(stringResource(R.string.mgr_repo_open)) }
            },
            dismissButton = {
                TextButton(onClick = { pending = false }) {
                    Text(stringResource(R.string.mgr_common_cancel))
                }
            },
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
    val context = LocalContext.current
    val resources = LocalResources.current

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
                Text(stringResource(R.string.mgr_repo_add_repository))
            }
        }
        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onImport, modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.mgr_repo_import_config))
                }
                OutlinedButton(onClick = onExport, modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.mgr_repo_export_config))
                }
            }
        }
        itemsIndexed(sources, key = { _, source -> source.url }) { index, source ->
            val result = results.find { it.source == source }
            val custom = defaultSources.none { it.url == source.url }
            PhantomGroup(null) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(catalogSourceLabel(source), Modifier.weight(1f), maxLines = 2,
                        overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
                    Switch(
                        checked = source.enabled,
                        onCheckedChange = { enabled ->
                            onChange(sources.map { if (it == source) it.copy(enabled = enabled) else it })
                        },
                        modifier = Modifier.semantics {
                            contentDescription = resources.getString(
                                R.string.mgr_repo_enable_source,
                                catalogSourceLabel(context, source),
                            )
                        },
                    )
                }
                Text(source.url.substringBefore('?'), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 3, overflow = TextOverflow.Ellipsis)
                val moduleCount = result?.modules?.size ?: 0
                val moduleCountText = pluralStringResource(R.plurals.mgr_repo_module_count, moduleCount, moduleCount)
                Text(
                    when {
                        !source.enabled -> stringResource(R.string.mgr_repo_source_disabled)
                        result == null -> stringResource(R.string.mgr_repo_refreshing)
                        result.cached -> pluralStringResource(
                            R.plurals.mgr_repo_cached_result,
                            result.modules.size,
                            localizedCatalogError(context, result.error.orEmpty()),
                            result.modules.size,
                        )
                        else -> result.error?.let { localizedCatalogError(context, it) } ?: moduleCountText
                    },
                    color = if (result?.error == null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                )
                Text(if (custom) stringResource(R.string.mgr_repo_custom_source)
                    else stringResource(R.string.mgr_repo_builtin_source),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                testResults[source.url]?.let { test ->
                    val testCount = test.modules.size
                    val testCountText = pluralStringResource(R.plurals.mgr_repo_module_count, testCount, testCount)
                    val testError = localizedCatalogError(context, test.error.orEmpty())
                    val testText = if (test.error == null) {
                        stringResource(R.string.mgr_repo_test_passed, testCountText)
                    } else if (test.cached) {
                        stringResource(R.string.mgr_repo_test_failed_cached, testError)
                    } else {
                        stringResource(R.string.mgr_repo_test_failed, testError)
                    }
                    Text(
                        testText,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (test.error == null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                    )
                }
                Row(Modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(
                        enabled = source.enabled && testingUrl == null,
                        onClick = { onTest(source) },
                    ) { Text(if (testingUrl == source.url) stringResource(R.string.mgr_repo_testing)
                        else stringResource(R.string.mgr_repo_test)) }
                    TextButton(enabled = index > 0, onClick = { onMove(index, index - 1) }) {
                        Text(stringResource(R.string.mgr_repo_up))
                    }
                    TextButton(enabled = index < sources.lastIndex, onClick = { onMove(index, index + 1) }) {
                        Text(stringResource(R.string.mgr_repo_down))
                    }
                    if (custom) {
                        TextButton(onClick = { editing = source.url }) {
                            Text(stringResource(R.string.mgr_repo_edit))
                        }
                        TextButton(onClick = { removing = source }) {
                            Text(stringResource(R.string.mgr_repo_remove))
                        }
                    }
                }
            }
        }
        item {
            TextButton(onClick = { resetting = true }, enabled = sources != defaultSources) {
                Text(stringResource(R.string.mgr_repo_restore_defaults))
            }
        }
    }
    editing?.let { original ->
        var draft by remember(original) { mutableStateOf(original) }
        val normalized = indexUrl(draft)
        val duplicate = sources.any { it.url == normalized && it.url != original }
        val error = when {
            draft.isBlank() -> null
            normalized == null -> stringResource(R.string.mgr_repo_url_invalid)
            duplicate -> stringResource(R.string.mgr_repo_url_duplicate)
            else -> null
        }
        AlertDialog(
            onDismissRequest = { editing = null },
            title = {
                Text(
                    stringResource(
                        if (original.isEmpty()) R.string.mgr_repo_add_repository else R.string.mgr_repo_edit_title,
                    ),
                )
            },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(stringResource(R.string.mgr_repo_edit_hint))
                    OutlinedTextField(
                        value = draft, onValueChange = { draft = it.take(2049) },
                        label = { Text(stringResource(R.string.mgr_repo_url_label)) },
                        placeholder = { Text(stringResource(R.string.mgr_repo_url_placeholder)) },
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
                ) { Text(stringResource(if (original.isEmpty()) R.string.mgr_repo_add else R.string.mgr_repo_save)) }
            },
            dismissButton = {
                TextButton(onClick = { editing = null }) {
                    Text(stringResource(R.string.mgr_common_cancel))
                }
            },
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
            title = {
                Text(
                    stringResource(
                        if (target == null) R.string.mgr_repo_restore_defaults_title else R.string.mgr_repo_remove_title,
                    ),
                )
            },
            text = {
                Text(
                    if (target == null) {
                        stringResource(R.string.mgr_repo_restore_defaults_body)
                    } else {
                        stringResource(R.string.mgr_repo_remove_body, catalogSourceLabel(target))
                    },
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    onChange(if (target == null) defaultSources else sources - target)
                    close()
                }) {
                    Text(
                        stringResource(
                            if (target == null) R.string.mgr_repo_restore else R.string.mgr_repo_remove,
                        ),
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = close) { Text(stringResource(R.string.mgr_common_cancel)) }
            },
        )
    }
}
