package com.srm.manager.data

import android.content.Context
import com.typesafe.config.ConfigException
import com.typesafe.config.ConfigFactory
import com.typesafe.config.ConfigParseOptions
import com.typesafe.config.ConfigRenderOptions
import com.typesafe.config.ConfigSyntax
import com.typesafe.config.ConfigValueFactory

internal data class TemplateCache(
    val sourceUrl: String,
    val fetchedAt: String,
    val templates: List<PermissionTemplate>,
)

internal data class TemplateRefreshResult(
    val templates: List<PermissionTemplate>,
    val added: Int,
    val updated: Int,
    val unchanged: Int,
    val conflicts: List<String>,
)

/**
 * Applies a validated read-only template document to the local library without
 * silently overwriting a local template with the same id. Remote entries carry
 * their source URL and refresh timestamp; conflicts are returned for review.
 */
internal fun applyRemoteTemplates(
    local: List<PermissionTemplate>,
    raw: String,
    sourceUrl: String,
    refreshedAt: String,
): TemplateRefreshResult {
    val url = indexUrl(sourceUrl) ?: throw IllegalArgumentException("Template source URL must be public HTTPS.")
    require(refreshedAt.isNotBlank() && refreshedAt.length <= 64) { "Invalid refresh timestamp." }
    val remote = PermissionTemplateCodec.decode(raw).map { template ->
        template.copy(source = "remote", sourceUrl = url, lastRefreshedAt = refreshedAt)
    }
    val byId = local.associateBy { it.id }.toMutableMap()
    var added = 0
    var updated = 0
    var unchanged = 0
    val conflicts = mutableListOf<String>()
    for (incoming in remote) {
        val existing = byId[incoming.id]
        when {
            existing == null -> {
                byId[incoming.id] = incoming
                added++
            }
            existing == incoming -> unchanged++
            existing.source == "remote" && existing.sourceUrl == incoming.sourceUrl && incoming.version > existing.version -> {
                byId[incoming.id] = incoming
                updated++
            }
            existing.source == "remote" && existing.sourceUrl == incoming.sourceUrl && incoming.version <= existing.version -> unchanged++
            else -> conflicts += "Template ${incoming.id} conflicts with the local copy (v${existing.version} vs v${incoming.version}); local copy kept."
        }
    }
    return TemplateRefreshResult(
        templates = byId.values.sortedBy { it.name.lowercase() },
        added = added,
        updated = updated,
        unchanged = unchanged,
        conflicts = conflicts,
    )
}

internal object TemplateCacheCodec {
    private const val SCHEMA = 1
    private const val MAX_BYTES = 512 * 1024
    private val JSON = ConfigRenderOptions.concise().setJson(true)

    private fun mapOf(template: PermissionTemplate): Map<String, Any> = linkedMapOf(
        "id" to template.id,
        "name" to template.name,
        "version" to template.version,
        "allowOnce" to template.allowOnce,
        "allowTimedSeconds" to template.allowTimedSeconds,
        "allowPermanent" to template.allowPermanent,
        "deny" to template.deny,
        "umountModules" to template.umountModules,
        "source" to template.source,
        "sourceUrl" to template.sourceUrl,
        "lastRefreshedAt" to template.lastRefreshedAt,
    )

    fun encode(cache: TemplateCache): String {
        val url = indexUrl(cache.sourceUrl) ?: throw IllegalArgumentException("Template cache URL must be public HTTPS.")
        require(cache.templates.size <= PermissionTemplateCodec.MAX_TEMPLATES) { "Too many cached templates." }
        return ConfigValueFactory.fromMap(
            mapOf(
                "schema" to SCHEMA,
                "sourceUrl" to url,
                "fetchedAt" to cache.fetchedAt,
                "templates" to cache.templates.map(::mapOf),
            ),
        ).render(JSON)
    }

    fun decode(raw: String): TemplateCache {
        require(raw.length <= MAX_BYTES) { "Template cache is too large." }
        val root = try {
            ConfigFactory.parseString(raw, ConfigParseOptions.defaults().setSyntax(ConfigSyntax.JSON)).resolve()
        } catch (_: ConfigException) {
            throw IllegalArgumentException("Invalid template cache.")
        }
        require(root.getInt("schema") == SCHEMA) { "Unsupported template cache schema." }
        val url = indexUrl(root.getString("sourceUrl"))
            ?: throw IllegalArgumentException("Template cache URL must be public HTTPS.")
        val fetchedAt = root.getString("fetchedAt")
        require(fetchedAt.isNotBlank() && fetchedAt.length <= 64) { "Invalid template cache timestamp." }
        val templates = PermissionTemplateCodec.decode(
            "{\"schema\":1,\"templates\":${root.getList("templates").joinToString(",", "[", "]") { it.render(JSON) }}}",
        )
        return TemplateCache(url, fetchedAt, templates)
    }
}

internal class TemplateCacheStore(context: Context) {
    private val prefs = context.applicationContext
        .getSharedPreferences("phantomsu_template_cache", Context.MODE_PRIVATE)

    fun load(): TemplateCache? {
        val raw = prefs.getString("cache", null) ?: return null
        return runCatching { TemplateCacheCodec.decode(raw) }.getOrNull()
    }

    fun save(cache: TemplateCache): Boolean {
        val encoded = runCatching { TemplateCacheCodec.encode(cache) }.getOrNull() ?: return false
        return prefs.edit().putString("cache", encoded).commit()
    }

    fun clear(): Boolean = prefs.edit().remove("cache").commit()
}
