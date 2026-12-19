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
)

internal data class CatalogResult(
    val source: CatalogSource,
    val modules: List<CatalogModule> = emptyList(),
    val error: String? = null,
    val cached: Boolean = false,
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
    return defaultSources.map { preset -> saved.find { it.url == preset.url } ?: preset } +
        saved.filter { it.url != DEFAULT_INDEX && it.url != NON_FREE_INDEX }.take(MAX_SOURCES)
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
        CatalogModule(name, field("author"), field("description", 4096), field("license"), project)
    }
    require(recognized || entries.isEmpty()) { "No entries with a name and HTTPS repoUrl." }
    return modules.distinctBy { it.name to it.project }
}

/** Never replace a known-good index with an error page or a malformed response. */
internal fun loadCatalog(
    source: CatalogSource,
    request: () -> String,
    readCache: () -> String,
    writeCache: (String) -> Unit,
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
        return CatalogResult(source, cached.orEmpty(), message, cached != null)
    }
    try {
        writeCache(raw)
    } catch (_: IOException) {
        // Cache space is optional. Keep a valid live response.
    }
    return CatalogResult(source, modules)
}

internal fun catalogRows(
    results: List<CatalogResult>,
    selected: String?,
    query: String,
    descending: Boolean,
): List<CatalogRow> {
    val needle = query.trim()
    val rows = results.asSequence()
        .filter { selected == null || it.source.url == selected }
        .flatMap { result -> result.modules.asSequence().map { CatalogRow(it, result.source) } }
        .distinctBy { it.module.name to it.module.project }
        .filter { (module, _) ->
            needle.isEmpty() || listOf(module.name, module.author, module.description, module.license)
                .any { it.contains(needle, ignoreCase = true) }
        }
    val order = compareBy<CatalogRow, String>(String.CASE_INSENSITIVE_ORDER) { it.module.name }
        .thenBy { it.module.project }
    return rows.sortedWith(if (descending) order.reversed() else order).toList()
}
