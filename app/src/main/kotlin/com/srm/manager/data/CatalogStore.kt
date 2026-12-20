package com.srm.manager.data

import android.content.Context
import android.util.AtomicFile
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.URI
import java.security.MessageDigest
import javax.net.ssl.HttpsURLConnection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/** Catalogs are plain metadata in application storage. No module or service APIs are used. */
internal class CatalogStore(context: Context) {
    private val app = context.applicationContext
    private val preferences = app.getSharedPreferences("module_catalog", Context.MODE_PRIVATE)
    private val readers = Semaphore(3)

    var sources: List<CatalogSource>
        get() = decodeSources(preferences.getString("sources", null))
        set(value) { preferences.edit().putString("sources", encodeSources(value)).apply() }

    var descending: Boolean
        get() = preferences.getBoolean("descending", false)
        set(value) { preferences.edit().putBoolean("descending", value).apply() }

    var sort: CatalogSort
        get() = runCatching {
            CatalogSort.valueOf(preferences.getString("sort_mode", null) ?: CatalogSort.NAME_ASC.name)
        }.getOrDefault(CatalogSort.NAME_ASC)
        set(value) { preferences.edit().putString("sort_mode", value.name).apply() }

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
            )
        }
    }

    private fun fetch(address: String): String {
        val url = URI(requireNotNull(indexUrl(address)) { "Invalid repository URL." }).toURL()
        require(InetAddress.getAllByName(url.host).none {
            it.isAnyLocalAddress || it.isLoopbackAddress || it.isLinkLocalAddress ||
                it.isSiteLocalAddress || it.isMulticastAddress ||
                (it.address.size == 16 && (it.address[0].toInt() and 0xfe) == 0xfc)
        }) { "Use a public HTTPS host." }
        val connection = url.openConnection() as HttpsURLConnection
        try {
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 10_000
            connection.readTimeout = 12_000
            connection.useCaches = false
            connection.setRequestProperty("Accept", "application/json, text/plain")
            val status = connection.responseCode
            require(status == 200) { "HTTP $status. Use a direct JSON URL." }
            require(connection.contentLengthLong <= MAX_BYTES) { "Index exceeds 1 MiB." }
            return connection.inputStream.use { readIndex(it) }
        } finally {
            connection.disconnect()
        }
    }
}
