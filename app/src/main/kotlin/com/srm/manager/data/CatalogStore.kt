package com.srm.manager.data

import android.content.Context
import android.util.AtomicFile
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.URL
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/** Catalogs are plain metadata in application storage. No module or service APIs are used. */
private const val CATALOG_READ_TIMEOUT_MS = 12_000

internal class CatalogStore(context: Context) {
    private val app = context.applicationContext
    private val preferences = app.getSharedPreferences("module_catalog", Context.MODE_PRIVATE)
    private val readers = Semaphore(3)
    private val fetcher = CatalogFetcher()

    var sources: List<CatalogSource>
        get() = decodeSources(preferences.getString("sources", null))
        set(value) { preferences.edit().putString("sources", encodeSources(value)).apply() }

    /** Synchronous commit used by transactional settings restore. */
    fun commitSources(value: List<CatalogSource>): Boolean =
        preferences.edit().putString("sources", encodeSources(value)).commit()

    var descending: Boolean
        get() = preferences.getBoolean("descending", false)
        set(value) { preferences.edit().putBoolean("descending", value).apply() }

    var sort: CatalogSort
        get() = runCatching {
            CatalogSort.valueOf(preferences.getString("sort_mode", null) ?: CatalogSort.NAME_ASC.name)
        }.getOrDefault(CatalogSort.NAME_ASC)
        set(value) { preferences.edit().putString("sort_mode", value.name).apply() }

    var query: String
        get() = preferences.getString("filter_query", "") ?: ""
        set(value) { preferences.edit().putString("filter_query", value).apply() }

    var selectedSource: String?
        get() = preferences.getString("filter_source", null)
        set(value) { preferences.edit().putString("filter_source", value).apply() }

    private fun cache(source: CatalogSource): AtomicFile {
        val id = MessageDigest.getInstance("SHA-256").digest(source.url.toByteArray())
            .joinToString("") { "%02x".format(it) }
        return AtomicFile(File(app.cacheDir, "catalog/$id.json"))
    }

    suspend fun forget(source: CatalogSource) = withContext(Dispatchers.IO) {
        cache(source).delete()
    }

    suspend fun refresh(source: CatalogSource): CatalogResult = withContext(Dispatchers.IO) {
        require(source.enabled)
        readers.withPermit {
            val file = cache(source)
            loadCatalog(
                source,
                request = { fetch(source.url).also { ensureActive() } },
                readCache = {
                    ensureActive()
                    file.openRead().use { readIndex(it) }
                },
                writeCache = { raw ->
                    ensureActive()
                    val stream = file.startWrite()
                    try {
                        stream.write(raw.toByteArray())
                        file.finishWrite(stream)
                    } catch (error: IOException) {
                        file.failWrite(stream)
                        throw error
                    }
                },
                cacheTime = {
                    val modified = runCatching { file.baseFile.lastModified() }.getOrDefault(0L)
                    modified.takeIf { it > 0L }
                },
            )
        }
    }

    private fun fetch(address: String): String = fetcher.fetch(address)
}

/** Fetches an index from the same address that passed the public-host check. */
internal class CatalogFetcher(
    private val resolveHost: (String) -> List<InetAddress> = systemHostResolver,
    private val openResponse: (URL, InetAddress) -> DownloadResponse = { url, address ->
        openHttpsResponse(url, address, "application/json, text/plain", CATALOG_READ_TIMEOUT_MS)
    },
) {
    fun fetch(address: String): String {
        val normalized = requireNotNull(indexUrl(address)) { "Invalid repository URL." }
        val validated = resolvePublicDownload(normalized, resolveHost)
        val response = openResponse(URL(validated.url), validated.address)
        try {
            val status = response.status
            require(status == 200) { "HTTP $status. Use a direct JSON URL." }
            require(response.contentLength <= MAX_BYTES) { "Index exceeds 1 MiB." }
            return response.openBody().use { readIndex(it) }
        } finally {
            response.close()
        }
    }
}
