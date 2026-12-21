package com.srm.manager.data

import com.typesafe.config.ConfigException
import com.typesafe.config.ConfigFactory
import com.typesafe.config.ConfigParseOptions
import com.typesafe.config.ConfigSyntax
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.SocketTimeoutException
import java.net.URI
import java.util.Locale
import java.util.concurrent.CancellationException

private const val INDEX_BASE =
    "https://raw.githubusercontent.com/KernelSU-Next/KernelSU-Next-Modules-Repo/refs/heads/main/"
internal const val DEFAULT_INDEX = "${INDEX_BASE}modules.json"
internal const val NON_FREE_INDEX = "${INDEX_BASE}non_free_modules.json"
internal const val MAX_SOURCES = 12
internal const val MAX_BYTES = 1024 * 1024

internal fun supportsCatalog(model: String, kernel: String): Boolean =
    model == "SM-G986U1" && kernel == "4.19.113-27095354"

internal data class CatalogSource(val url: String, val enabled: Boolean = true) {
    val label: String get() = when (url) {
        DEFAULT_INDEX -> "KernelSU Next"
        NON_FREE_INDEX -> "KernelSU Next · Non-free"
        else -> URI(url).host + URI(url).rawPath
    }
}

internal val defaultSources = listOf(CatalogSource(DEFAULT_INDEX), CatalogSource(NON_FREE_INDEX, false))

internal data class CatalogModule(
    val name: String,
    val author: String,
    val description: String,
    val license: String,
    val project: String,
    val id: String = "",
    val version: String = "",
    val versionCode: Long = 0,
    val changelog: String = "",
    val stars: Int? = null,
    val updatedAt: String = "",
    val homepage: String? = null,
    val donation: String? = null,
    val downloadUrl: String? = null,
) {
    val moduleId: String get() = id.ifBlank { name }
    val hasReleaseMetadata: Boolean get() = version.isNotBlank() || versionCode > 0
}

internal enum class CatalogSort(val label: String) {
    NAME_ASC("Name A–Z"), NAME_DESC("Name Z–A"), STARS("Most stars"),
    VERSION("Newest version"), UPDATED("Recently updated"),
}

internal fun installedStatus(module: CatalogModule, installed: List<ModuleInfo>?): String? {
    if (installed == null) return null
    val current = installed.firstOrNull {
        it.id.equals(module.moduleId, ignoreCase = true) || it.id.equals(module.name, ignoreCase = true)
    } ?: return null
    if (!module.hasReleaseMetadata || current.version.isBlank()) return "Installed"
    return when {
        compareVersionNames(module.version, current.version) > 0 -> "Update available"
        compareVersionNames(module.version, current.version) < 0 -> "Installed version is newer"
        else -> "Installed"
    }
}

internal fun compareVersions(left: CatalogModule, right: CatalogModule): Int {
    if (left.versionCode != right.versionCode) return left.versionCode.compareTo(right.versionCode)
    return compareVersionNames(left.version, right.version)
}

internal fun compareVersionNames(left: String, right: String): Int {
    val a = left.trim().split(Regex("[^0-9A-Za-z]+")).filter { it.isNotEmpty() }
    val b = right.trim().split(Regex("[^0-9A-Za-z]+")).filter { it.isNotEmpty() }
    for (i in 0 until maxOf(a.size, b.size)) {
        val x = a.getOrNull(i) ?: "0"
        val y = b.getOrNull(i) ?: "0"
        val xn = x.toLongOrNull()
        val yn = y.toLongOrNull()
        val cmp = if (xn != null && yn != null) xn.compareTo(yn) else x.compareTo(y, ignoreCase = true)
        if (cmp != 0) return cmp
    }
    return 0
}

internal data class CatalogResult(
    val source: CatalogSource,
    val modules: List<CatalogModule> = emptyList(),
    val error: String? = null,
    val cached: Boolean = false,
    val syncedAt: Long? = null,
)

internal data class CatalogRow(val module: CatalogModule, val source: CatalogSource)

internal fun indexUrl(input: String): String? {
    val trimmed = input.trim()
    if (trimmed.length !in 1..2048 || trimmed.any { it <= ' ' || it == '\\' }) return null
    val uri = try {
        URI(trimmed).normalize()
    } catch (_: java.net.URISyntaxException) {
        return null
    }
    val host = uri.host?.lowercase(Locale.ROOT) ?: return null
    if (!uri.scheme.equals("https", true) || uri.rawUserInfo != null ||
        uri.rawFragment != null || uri.port !in listOf(-1, 443) ||
        '.' !in host || host.endsWith(".local") || host.endsWith(".localhost") ||
        host.last().isDigit() || ':' in host || host.endsWith('.')
    ) return null
    val path = uri.rawPath.ifEmpty { "/" }
    return "https://$host$path" + (uri.rawQuery?.let { "?$it" } ?: "")
}

internal fun encodeSources(sources: List<CatalogSource>): String = sources.joinToString("\n") {
    (if (it.enabled) "+" else "-") + it.url
}

internal fun decodeSources(raw: String?): List<CatalogSource> {
    if (raw == null) return defaultSources
    val saved = raw.lineSequence().mapNotNull { line ->
        if (!line.startsWith('+') && !line.startsWith('-')) return@mapNotNull null
        indexUrl(line.drop(1))?.let { CatalogSource(it, line.first() == '+') }
    }.distinctBy { it.url }.toList()
    val ordered = saved.distinctBy { it.url }.take(MAX_SOURCES)
    val missingDefaults = defaultSources.filter { preset -> ordered.none { it.url == preset.url } }
    return ordered + missingDefaults
}

/**
 * Parses a repository configuration file for import. Unlike [decodeSources], an
 * empty or malformed file is rejected instead of silently restoring defaults.
 */
internal fun importSourceConfig(raw: String): List<CatalogSource> {
    require(raw.length <= 16 * 1024) { "Repository configuration exceeds 16 KiB." }
    val lines = raw.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
    require(lines.isNotEmpty()) { "Repository configuration is empty." }
    require(lines.size <= MAX_SOURCES + 2) { "Repository configuration has too many sources." }
    val sources = lines.map { line ->
        require(line.length >= 2 && (line.first() == '+' || line.first() == '-')) {
            "Each line must start with + or -."
        }
        val url = indexUrl(line.drop(1)) ?: throw IllegalArgumentException("Invalid repository URL in configuration.")
        CatalogSource(url, enabled = line.first() == '+')
    }
    require(sources.map { it.url }.distinct().size == sources.size) { "Repository configuration has duplicate sources." }
    return decodeSources(lines.joinToString("\n"))
}

internal fun readIndex(input: InputStream): String {
    val output = ByteArrayOutputStream()
    val buffer = ByteArray(8192)
    while (true) {
        val count = input.read(buffer)
        if (count == -1) break
        require(output.size() + count <= MAX_BYTES) { "Index exceeds 1 MiB." }
        output.write(buffer, 0, count)
    }
    return output.toString("UTF-8")
}

// Bound nesting before the JSON parser recursively visits any untrusted fields.
private fun checkDepth(json: String) {
    var depth = 0
    var quoted = false
    var escaped = false
    for ((index, c) in json.withIndex()) {
        when {
            escaped -> escaped = false
            quoted && c == '\\' -> escaped = true
            c == '"' -> quoted = !quoted
            quoted -> Unit
            c == '[' || c == '{' -> require(++depth <= 16) { "Index is too deeply nested." }
            c == ']' || c == '}' -> {
                depth--
                require(depth > 0 || (depth == 0 && index == json.lastIndex)) { "Invalid JSON." }
            }
        }
    }
    require(depth == 0 && !quoted) { "Incomplete index." }
}

internal fun parseIndex(raw: String): List<CatalogModule> {
    val json = raw.removePrefix("\uFEFF").trim()
    require(json.startsWith('[') && json.endsWith(']')) { "Expected a JSON array." }
    checkDepth(json)
    val entries = try {
        val options = ConfigParseOptions.defaults().setSyntax(ConfigSyntax.JSON)
        val root = ConfigFactory.parseString("{\"entries\":$json}", options)
        require(root.root().size == 1) { "Invalid index." }
        root.getList("entries")
    } catch (_: ConfigException) {
        throw IllegalArgumentException("Invalid catalog JSON.")
    }
    require(entries.size <= 2000) { "Index exceeds 2,000 entries." }
    var recognized = false
    val modules = entries.mapNotNull { entry ->
        val fields = entry.unwrapped() as? Map<*, *> ?: return@mapNotNull null
        fun field(key: String, limit: Int = 160) =
            (fields[key] as? String).orEmpty().trim().take(limit)
        val name = field("name")
        val project = indexUrl(fields["repoUrl"] as? String ?: "") ?: return@mapNotNull null
        if (name.isBlank()) return@mapNotNull null
        recognized = true
        if (fields.containsKey("visibility") && fields["visibility"].toString() != "1") return@mapNotNull null
        val versionCode = fields["versionCode"]?.toString()?.trim()?.toLongOrNull()?.coerceAtLeast(0) ?: 0L
        val stars = fields["stars"]?.toString()?.trim()?.toIntOrNull()?.takeIf { it >= 0 }
        val homepage = (fields["homepage"] ?: fields["homePage"])?.asLink()
        val donation = (fields["donate"] ?: fields["donation"] ?: fields["donationUrl"])?.asLink()
        val download = (fields["downloadUrl"] ?: fields["zipUrl"] ?: fields["download"])?.asLink()
        val updatedAt = (fields["updatedAt"] ?: fields["lastUpdated"] ?: fields["updated_at"])
            ?.toString()?.trim()?.take(64).orEmpty()
        CatalogModule(
            name = name,
            author = field("author"),
            description = field("description", 4096),
            license = field("license"),
            project = project,
            id = field("id", 64),
            version = field("version", 64),
            versionCode = versionCode,
            changelog = field("changelog", 4096),
            stars = stars,
            updatedAt = updatedAt,
            homepage = homepage,
            donation = donation,
            downloadUrl = download,
        )
    }
    require(recognized || entries.isEmpty()) { "No entries with a name and HTTPS repoUrl." }
    val deduped = modules.distinctBy { it.moduleId.lowercase(Locale.ROOT) }
    val ids = HashSet<String>()
    return deduped.filter { ids.add(it.moduleId.lowercase(Locale.ROOT)) }
}

private fun Any?.asLink(): String? =
    (this as? String)?.let { indexUrl(it) }

/** Never replace a known-good index with an error page or a malformed response. */
internal fun loadCatalog(
    source: CatalogSource,
    request: () -> String,
    readCache: () -> String,
    writeCache: (String) -> Unit,
    now: () -> Long = { System.currentTimeMillis() },
    cacheTime: () -> Long? = { null },
): CatalogResult {
    val raw: String
    val modules: List<CatalogModule>
    try {
        raw = request()
        modules = parseIndex(raw)
    } catch (error: Exception) {
        if (error is CancellationException) throw error
        val cached = try {
            parseIndex(readCache())
        } catch (cacheError: Exception) {
            if (cacheError is CancellationException) throw cacheError
            null
        }
        val message = when (error) {
            is SocketTimeoutException -> "Request timed out."
            is IllegalArgumentException -> error.message ?: "Invalid index."
            else -> "Could not reach repository."
        }
        return CatalogResult(
            source, cached.orEmpty(), message, cached != null,
            syncedAt = if (cached != null) cacheTime() else null,
        )
    }
    try {
        writeCache(raw)
    } catch (_: IOException) {
        // Cache space is optional. Keep a valid live response.
    }
    return CatalogResult(source, modules, syncedAt = now())
}

internal fun catalogRows(
    results: List<CatalogResult>,
    selected: String?,
    query: String,
    descending: Boolean,
): List<CatalogRow> = catalogRows(
    results, selected, query,
    if (descending) CatalogSort.NAME_DESC else CatalogSort.NAME_ASC,
)

internal fun catalogRows(
    results: List<CatalogResult>,
    selected: String?,
    query: String,
    sort: CatalogSort,
): List<CatalogRow> {
    val needle = query.trim()
    val rows = results.asSequence()
        .filter { selected == null || it.source.url == selected }
        .flatMap { result -> result.modules.asSequence().map { CatalogRow(it, result.source) } }
        .distinctBy { it.module.moduleId.lowercase(Locale.ROOT) }
        .filter { (module, _) ->
            needle.isEmpty() || listOf(module.name, module.author, module.description, module.license, module.version)
                .any { it.contains(needle, ignoreCase = true) } ||
                (needle.toIntOrNull()?.let { module.stars == it || module.versionCode == it.toLong() } == true)
        }
    val byName = compareBy<CatalogRow, String>(String.CASE_INSENSITIVE_ORDER) { it.module.name }
        .thenBy { it.module.project }
    val sorted = when (sort) {
        CatalogSort.NAME_ASC -> rows.sortedWith(byName)
        CatalogSort.NAME_DESC -> rows.sortedWith(byName.reversed())
        CatalogSort.STARS -> rows.sortedWith(compareByDescending<CatalogRow> { it.module.stars ?: -1 }.then(byName))
        CatalogSort.VERSION -> rows.sortedWith(
            Comparator<CatalogRow> { a, b -> compareVersions(b.module, a.module) }.then(byName),
        )
        CatalogSort.UPDATED -> rows.sortedWith(
            compareByDescending<CatalogRow> { it.module.updatedAt }.then(byName),
        )
    }
    return sorted.toList()
}
