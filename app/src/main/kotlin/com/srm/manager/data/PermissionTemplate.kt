package com.srm.manager.data

import com.typesafe.config.ConfigException
import com.typesafe.config.ConfigFactory
import com.typesafe.config.ConfigParseOptions
import com.typesafe.config.ConfigSyntax
import java.util.Locale

/**
 * Versioned application permission template. It is separate from device/kernel
 * configuration and is never applied without an explicit preview and confirm.
 */
internal data class PermissionTemplate(
    val id: String,
    val name: String,
    val version: Int = 1,
    val allowOnce: Boolean = false,
    val allowTimedSeconds: Int = 0,
    val allowPermanent: Boolean = false,
    val deny: Boolean = false,
    val umountModules: Boolean = false,
    /** Origin of this copy: local, imported or a read-only remote cache entry. */
    val source: String = "local",
    val sourceUrl: String = "",
    val lastRefreshedAt: String = "",
)

internal val SUPPORTED_TEMPLATE_FIELDS = listOf(
    "allowOnce" to "Allow one use",
    "allowTimedSeconds" to "Timed grant duration",
    "allowPermanent" to "Allow permanently",
    "deny" to "Deny requests",
    "umountModules" to "Hide module overlay",
)

internal fun supportedTemplateFieldSummary(): String =
    "Supported fields: ${SUPPORTED_TEMPLATE_FIELDS.joinToString(", ") { it.second }}. " +
        "Unsupported fields are rejected; none are silently applied."

/** Intended versus effective state for a reviewed template selection. */
internal data class TemplateComparison(
    val intendedSummary: String,
    val effectiveSummary: String,
    val changes: List<String>,
    val conflicts: List<String>,
    val equivalent: Boolean,
)

internal fun compareTemplateState(intended: PermissionTemplate?, effective: PermissionTemplate?): TemplateComparison {
    val changes = PermissionTemplateCodec.differences(effective, intended ?: effective ?: intended ?: return TemplateComparison(
        "No template", "No effective template", emptyList(), emptyList(), false,
    ))
    val conflicts = buildList {
        if (intended != null && effective != null && intended.id != effective.id) {
            add("Template id differs: intended ${intended.id}, effective ${effective.id}")
        }
        if (intended != null && effective != null && intended.source == "remote" && intended.version != effective.version) {
            add("Remote revision changed: cached v${intended.version}, effective v${effective.version}")
        }
    }
    return TemplateComparison(
        intendedSummary = intended?.let(::templateFieldSummary) ?: "No intended template",
        effectiveSummary = effective?.let(::templateFieldSummary) ?: "No effective template",
        changes = changes,
        conflicts = conflicts,
        equivalent = intended != null && effective != null && changes.isEmpty() && conflicts.isEmpty(),
    )
}

internal fun templateFieldSummary(template: PermissionTemplate): String = buildList {
    if (template.allowOnce) add("allowOnce=true")
    if (template.allowTimedSeconds > 0) add("allowTimedSeconds=${template.allowTimedSeconds}")
    if (template.allowPermanent) add("allowPermanent=true")
    if (template.deny) add("deny=true")
    if (template.umountModules) add("umountModules=true")
}.joinToString(" · ").ifBlank { "no rules" }

internal object PermissionTemplateCodec {
    const val SCHEMA = 1
    const val MAX_TEMPLATES = 100
    const val MAX_BYTES = 256 * 1024
    const val MAX_TIMED_SECONDS = 7 * 24 * 60 * 60
    private val ID = Regex("[A-Za-z0-9._-]{1,64}")

    fun validate(template: PermissionTemplate): String? {
        if (!ID.matches(template.id)) return "Template id must be 1-64 safe characters."
        if (template.name.isBlank() || template.name.length > 80) return "Template name must be 1-80 characters."
        if (template.version !in 1..10_000) return "Template version is out of range."
        if (template.allowTimedSeconds !in 0..MAX_TIMED_SECONDS) return "Template timed duration is out of range."
        if (!template.allowOnce && template.allowTimedSeconds == 0 && !template.allowPermanent &&
            !template.deny && !template.umountModules
        ) return "Template must define at least one rule."
        val allowsAccess = template.allowOnce || template.allowTimedSeconds > 0 || template.allowPermanent
        if (allowsAccess && template.deny) return "A template cannot allow and deny at the same time."
        if (template.source !in setOf("local", "imported", "remote")) return "Template source is not supported."
        if (template.sourceUrl.length > 512) return "Template source URL is too long."
        if (template.sourceUrl.isNotEmpty() && indexUrl(template.sourceUrl) == null) {
            return "Template source URL must be public HTTPS."
        }
        if (template.source == "remote" && template.sourceUrl.isEmpty()) return "Remote template needs a source URL."
        if (template.lastRefreshedAt.length > 64) return "Template refresh timestamp is too long."
        return null
    }

    fun encode(templates: List<PermissionTemplate>): String {
        require(templates.size <= MAX_TEMPLATES) { "Too many templates." }
        templates.forEach { validate(it)?.let { message -> throw IllegalArgumentException(message) } }
        require(templates.map { it.id }.distinct().size == templates.size) { "Duplicate template id." }
        return buildString {
            append("{\"schema\":").append(SCHEMA).append(",\"templates\":[")
            templates.forEachIndexed { index, t ->
                if (index > 0) append(',')
                append("{\"id\":").append(quote(t.id))
                append(",\"name\":").append(quote(t.name))
                append(",\"version\":").append(t.version)
                append(",\"allowOnce\":").append(t.allowOnce)
                append(",\"allowTimedSeconds\":").append(t.allowTimedSeconds)
                append(",\"allowPermanent\":").append(t.allowPermanent)
                append(",\"deny\":").append(t.deny)
                append(",\"umountModules\":").append(t.umountModules)
                append(",\"source\":").append(quote(t.source))
                append(",\"sourceUrl\":").append(quote(t.sourceUrl))
                append(",\"lastRefreshedAt\":").append(quote(t.lastRefreshedAt))
                append('}')
            }
            append("]}")
        }
    }

    fun decode(raw: String): List<PermissionTemplate> {
        require(raw.length <= MAX_BYTES) { "Template file exceeds 256 KiB." }
        val root = try {
            ConfigFactory.parseString(
                raw,
                ConfigParseOptions.defaults().setSyntax(ConfigSyntax.JSON),
            ).resolve()
        } catch (_: ConfigException) {
            throw IllegalArgumentException("Invalid template JSON.")
        }
        require(root.root().size <= 2 && root.hasPath("templates")) { "Invalid template file." }
        require(root.getInt("schema") == SCHEMA) { "Unsupported template schema." }
        val entries = root.getList("templates")
        require(entries.size <= MAX_TEMPLATES) { "Too many templates." }
        val allowed = setOf(
            "id", "name", "version", "allowOnce", "allowTimedSeconds", "allowPermanent", "deny", "umountModules",
            "source", "sourceUrl", "lastRefreshedAt",
        )
        val seen = HashSet<String>()
        return entries.map { value ->
            val map = value.unwrapped() as? Map<*, *> ?: throw IllegalArgumentException("Invalid template entry.")
            require(map.keys.all { it is String && it in allowed }) { "Unknown template field." }
            fun bool(key: String): Boolean = when (val v = map[key]) {
                null -> false
                is Boolean -> v
                else -> throw IllegalArgumentException("Invalid $key value.")
            }
            fun string(key: String): String? = map[key]?.let {
                it as? String ?: throw IllegalArgumentException("Invalid $key value.")
            }
            val version = (map["version"] as? Number)?.toInt() ?: 1
            val timed = (map["allowTimedSeconds"] as? Number)?.toInt() ?: 0
            val template = PermissionTemplate(
                id = string("id") ?: "",
                name = string("name") ?: "",
                version = version,
                allowOnce = bool("allowOnce"),
                allowTimedSeconds = timed,
                allowPermanent = bool("allowPermanent"),
                deny = bool("deny"),
                umountModules = bool("umountModules"),
                source = string("source") ?: "local",
                sourceUrl = string("sourceUrl") ?: "",
                lastRefreshedAt = string("lastRefreshedAt") ?: "",
            )
            validate(template)?.let { throw IllegalArgumentException(it) }
            require(seen.add(template.id.lowercase(Locale.ROOT))) { "Duplicate template id." }
            template
        }
    }

    fun duplicate(template: PermissionTemplate, existingIds: Set<String> = emptySet()): PermissionTemplate {
        val base = template.id.take(56)
        var candidate = "$base-copy"
        var n = 2
        while (candidate.lowercase(Locale.ROOT) in existingIds.map { it.lowercase(Locale.ROOT) }) {
            candidate = "$base-copy-$n"
            n++
        }
        return template.copy(id = candidate, name = (template.name + " copy").take(80))
    }

    /** Explains every difference before a template is applied; empty means no change. */
    fun differences(current: PermissionTemplate?, target: PermissionTemplate): List<String> {
        val changes = mutableListOf<String>()
        fun check(label: String, old: Boolean, new: Boolean) {
            if (old != new) changes += "$label: ${if (old) "allow" else "off"} -> ${if (new) "allow" else "off"}"
        }
        check("One use", current?.allowOnce ?: false, target.allowOnce)
        check("Permanent grant", current?.allowPermanent ?: false, target.allowPermanent)
        check("Deny", current?.deny ?: false, target.deny)
        check("Hide module overlay", current?.umountModules ?: false, target.umountModules)
        val oldTimed = current?.allowTimedSeconds ?: 0
        if (oldTimed != target.allowTimedSeconds) {
            changes += "Timed grant: ${oldTimed}s -> ${target.allowTimedSeconds}s"
        }
        return changes
    }

    private fun quote(value: String): String = buildString {
        append('"')
        for (c in value) {
            when (c) {
                '"' -> append("\\\"")
                '\\' -> append("\\\\")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> if (c.code < 0x20) append("\\u%04x".format(c.code)) else append(c)
            }
        }
        append('"')
    }
}
