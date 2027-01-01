package com.srm.manager.data

import com.typesafe.config.ConfigException
import com.typesafe.config.ConfigFactory
import com.typesafe.config.ConfigParseOptions
import com.typesafe.config.ConfigRenderOptions
import com.typesafe.config.ConfigSyntax
import com.typesafe.config.ConfigValueFactory
import com.ghostlock.app.data.AppearancePreferences
import java.security.MessageDigest
import java.util.Locale

internal data class BackupAuthorization(
    val uid: Int,
    val pkg: String,
    val allow: Boolean,
    val once: Boolean = false,
    val expiresAt: Long = 0,
)

internal data class BackupModule(
    val id: String,
    val enabled: Boolean,
    val removePending: Boolean,
    val version: String,
)

/**
 * Versioned, integrity-checked backup. It carries only supported settings,
 * repository sources, appearance, templates, authorization records and module
 * inventory. It never contains credentials, tokens, sessions or runtime secrets.
 */
internal data class BackupDocument(
    val schema: Int = SCHEMA,
    val appIdentity: String = APP_ID,
    val createdAt: String = "",
    val settings: Map<String, String> = emptyMap(),
    val appearance: Map<String, String> = emptyMap(),
    val sources: List<String> = emptyList(),
    val sourceConfig: String = "",
    val templates: List<PermissionTemplate> = emptyList(),
    val authorizations: List<BackupAuthorization> = emptyList(),
    val modules: List<BackupModule> = emptyList(),
) {
    enum class Section { SETTINGS, APPEARANCE, SOURCES, TEMPLATES, AUTHORIZATIONS, MODULES }

    companion object {
        const val SCHEMA = 1
        const val APP_ID = "com.phantomsu.app"
        const val MAX_BYTES = 512 * 1024
        const val MAX_SOURCES = 24
        const val MAX_AUTH = 5000
        const val MAX_MODULES = 500
        private val APPEARANCE_KEYS = setOf(
            "dynamic_colors", "black_background", "theme_mode", "language", "banners_enabled", "webui_debug_logging",
            "navigation_style",
        )
        private val SECRET_HINT = Regex("token|secret|password|passwd|credential|session|keystore|private", RegexOption.IGNORE_CASE)
        private val PACKAGE = Regex("[A-Za-z0-9_]+(\\.[A-Za-z0-9_]+)+")
    }

    fun validate(): String? {
        if (schema != SCHEMA) return "Unsupported backup schema."
        if (appIdentity != APP_ID) return "Backup belongs to another application."
        if (createdAt.length > 64) return "Invalid backup timestamp."
        val allowedSettings = setOf(
            SettingsCodec.KEY_USE_DIRECT_GATEWAY,
            SettingsCodec.KEY_AUTO_CLOSE_MINUTES,
            SettingsCodec.KEY_AUDIT_RETENTION_DAYS,
        )
        if (settings.keys.any { it !in allowedSettings }) return "Backup contains an unsupported setting."
        if (settings.size > 16 || settings.values.any { it.length > 256 }) return "Backup settings are too large."
        if (!SettingsCodec.backupValuesValid(settings)) return "Invalid backup value."
        if (appearance.keys.any { it !in APPEARANCE_KEYS }) return "Backup contains an unsupported appearance key."
        if (appearance.size > 16 || appearance.values.any { it.length > 128 }) return "Backup appearance data is too large."
        if (!AppearancePreferences.backupValuesValid(appearance)) return "Invalid backup value."
        if ((settings + appearance).keys.any { SECRET_HINT.containsMatchIn(it) }) return "Backup must not contain credentials."
        if (sources.size > MAX_SOURCES || sources.any { indexUrl(it) == null }) return "Backup contains an invalid repository source."
        if (sources.map { it.lowercase(Locale.ROOT) }.distinct().size != sources.size) return "Backup has duplicate repository sources."
        if (sourceConfig.length > 8192) return "Backup repository configuration is too large."
        if (sourceConfig.isNotEmpty()) {
            val lines = sourceConfig.lineSequence().filter { it.isNotBlank() }.toList()
            if (lines.size > MAX_SOURCES + 2) return "Backup contains too many repository sources."
            if (lines.any { it.length < 2 || (it.first() != '+' && it.first() != '-') || indexUrl(it.drop(1)) == null }) {
                return "Backup contains an invalid repository configuration."
            }
            val urls = lines.map { it.drop(1).lowercase(Locale.ROOT) }
            if (urls.distinct().size != urls.size) return "Backup has duplicate repository sources."
        }
        if (templates.size > PermissionTemplateCodec.MAX_TEMPLATES) return "Backup contains too many templates."
        for (template in templates) PermissionTemplateCodec.validate(template)?.let { return it }
        if (templates.map { it.id.lowercase(Locale.ROOT) }.distinct().size != templates.size) return "Backup has duplicate template ids."
        if (authorizations.size > MAX_AUTH) return "Backup contains too many authorization records."
        if (authorizations.any { it.uid < 0 || !PACKAGE.matches(it.pkg) || it.expiresAt < 0 }) {
            return "Backup contains an invalid authorization record."
        }
        if (modules.size > MAX_MODULES) return "Backup contains too many module records."
        if (modules.any { it.id.isBlank() || it.id.length > 64 || it.version.length > 64 }) {
            return "Backup contains an invalid module record."
        }
        if (modules.map { it.id.lowercase(Locale.ROOT) }.distinct().size != modules.size) return "Backup has duplicate module ids."
        return null
    }

    fun previewDiff(current: BackupDocument): List<String> {
        val changes = mutableListOf<String>()
        if (settings != current.settings) changes += "Settings differ (${current.settings.size} -> ${settings.size} keys)"
        if (appearance != current.appearance) changes += "Appearance differs (${current.appearance.size} -> ${appearance.size} keys)"
        if (sources != current.sources || sourceConfig != current.sourceConfig) {
            changes += "Repository sources differ (${current.sources.size} -> ${sources.size})"
        }
        if (templates != current.templates) changes += "Permission templates differ (${current.templates.size} -> ${templates.size})"
        // Authorization records and module inventory are never restored, so
        // they must not appear as review differences the user cannot select.
        return changes
    }

    /** Sections present in this backup that restore never applies. */
    fun excludedRestoreSections(): List<Section> = buildList {
        if (authorizations.isNotEmpty()) add(Section.AUTHORIZATIONS)
        if (modules.isNotEmpty()) add(Section.MODULES)
    }

    /** Returns a document with only the selected sections taken from [incoming]. */
    fun selectFrom(current: BackupDocument, incoming: BackupDocument, sections: Set<Section>): BackupDocument =
        current.copy(
            schema = incoming.schema,
            appIdentity = incoming.appIdentity,
            createdAt = incoming.createdAt,
            settings = if (Section.SETTINGS in sections) incoming.settings else current.settings,
            appearance = if (Section.APPEARANCE in sections) incoming.appearance else current.appearance,
            sources = if (Section.SOURCES in sections) incoming.sources else current.sources,
            sourceConfig = if (Section.SOURCES in sections) incoming.sourceConfig else current.sourceConfig,
            templates = if (Section.TEMPLATES in sections) incoming.templates else current.templates,
            authorizations = if (Section.AUTHORIZATIONS in sections) incoming.authorizations else current.authorizations,
            modules = if (Section.MODULES in sections) incoming.modules else current.modules,
        )
}

internal object BackupCodec {
    fun encode(document: BackupDocument): String {
        document.validate()?.let { throw IllegalArgumentException(it) }
        val payload = canonical(document)
        val payloadJson = render(payload)
        val outer = LinkedHashMap<String, Any?>(payload)
        outer["integrity"] = sha256(payloadJson)
        return render(outer)
    }

    fun decode(raw: String): BackupDocument {
        require(raw.length <= BackupDocument.MAX_BYTES) { "Backup file exceeds 512 KiB." }
        val root = try {
            ConfigFactory.parseString(raw, ConfigParseOptions.defaults().setSyntax(ConfigSyntax.JSON))
                .resolve().root().unwrapped() as? Map<*, *>
        } catch (_: ConfigException) {
            null
        } ?: throw IllegalArgumentException("Invalid backup JSON.")
        val integrity = root["integrity"] as? String ?: throw IllegalArgumentException("Backup integrity field is missing.")
        val map = root.mapKeys { it.key.toString() }.filterKeys { it != "integrity" }
        val document = parsePayload(map)
        val expected = sha256(render(canonical(document)))
        require(integrity.equals(expected, ignoreCase = true)) { "Backup integrity check failed." }
        document.validate()?.let { throw IllegalArgumentException(it) }
        return document
    }

    private fun parsePayload(root: Map<String, Any?>): BackupDocument {
        val schema = (root["schema"] as? Number)?.toInt() ?: 0
        val app = root["app_id"] as? String ?: ""
        val created = root["created_at"] as? String ?: ""
        val settings = stringMap(root["settings"])
        val appearance = stringMap(root["appearance"])
        val sources = (root["sources"] as? List<*>)?.mapNotNull { it as? String }
            ?: if (root["sources"] == null) emptyList() else throw IllegalArgumentException("Invalid backup sources.")
        val sourceConfig = when (val raw = root["source_config"]) {
            null -> ""
            is String -> raw
            else -> throw IllegalArgumentException("Invalid backup repository configuration.")
        }
        val templates = (root["templates"] as? List<*>)?.mapNotNull { item ->
            val map = item as? Map<*, *> ?: return@mapNotNull null
            PermissionTemplate(
                id = map["id"] as? String ?: "",
                name = map["name"] as? String ?: "",
                version = (map["version"] as? Number)?.toInt() ?: 1,
                allowOnce = map["allowOnce"] as? Boolean ?: false,
                allowTimedSeconds = (map["allowTimedSeconds"] as? Number)?.toInt() ?: 0,
                allowPermanent = map["allowPermanent"] as? Boolean ?: false,
                deny = map["deny"] as? Boolean ?: false,
                umountModules = map["umountModules"] as? Boolean ?: false,
                source = map["source"] as? String ?: "local",
                sourceUrl = map["sourceUrl"] as? String ?: "",
                lastRefreshedAt = map["lastRefreshedAt"] as? String ?: "",
            )
        } ?: if (root["templates"] == null) emptyList() else throw IllegalArgumentException("Invalid backup templates.")
        val auth = (root["authorizations"] as? List<*>)?.mapNotNull { item ->
            val map = item as? Map<*, *> ?: return@mapNotNull null
            BackupAuthorization(
                uid = (map["uid"] as? Number)?.toInt() ?: -1,
                pkg = map["pkg"] as? String ?: "",
                allow = map["allow"] as? Boolean ?: false,
                once = map["once"] as? Boolean ?: false,
                expiresAt = (map["expiresAt"] as? Number)?.toLong() ?: 0L,
            )
        } ?: if (root["authorizations"] == null) emptyList() else throw IllegalArgumentException("Invalid backup authorizations.")
        val modules = (root["modules"] as? List<*>)?.mapNotNull { item ->
            val map = item as? Map<*, *> ?: return@mapNotNull null
            BackupModule(
                id = map["id"] as? String ?: "",
                enabled = map["enabled"] as? Boolean ?: false,
                removePending = map["removePending"] as? Boolean ?: false,
                version = map["version"] as? String ?: "",
            )
        } ?: if (root["modules"] == null) emptyList() else throw IllegalArgumentException("Invalid backup modules.")
        return BackupDocument(schema, app, created, settings, appearance, sources, sourceConfig, templates, auth, modules)
    }

    private fun stringMap(value: Any?): Map<String, String> {
        if (value == null) return emptyMap()
        val map = value as? Map<*, *> ?: throw IllegalArgumentException("Invalid backup map.")
        return map.entries.associate { (k, v) ->
            val key = k as? String ?: throw IllegalArgumentException("Invalid backup map.")
            key to (v as? String ?: throw IllegalArgumentException("Invalid backup value."))
        }
    }

    private fun canonical(document: BackupDocument): LinkedHashMap<String, Any?> = linkedMapOf(
        "schema" to document.schema,
        "app_id" to document.appIdentity,
        "created_at" to document.createdAt,
        "settings" to document.settings.toSortedMap(),
        "appearance" to document.appearance.toSortedMap(),
        "sources" to document.sources,
        "source_config" to document.sourceConfig,
        "templates" to document.templates.map {
            linkedMapOf(
                "id" to it.id, "name" to it.name, "version" to it.version,
                "allowOnce" to it.allowOnce, "allowTimedSeconds" to it.allowTimedSeconds,
                "allowPermanent" to it.allowPermanent, "deny" to it.deny,
                "umountModules" to it.umountModules,
                "source" to it.source, "sourceUrl" to it.sourceUrl,
                "lastRefreshedAt" to it.lastRefreshedAt,
            )
        },
        "authorizations" to document.authorizations.map {
            linkedMapOf("uid" to it.uid, "pkg" to it.pkg, "allow" to it.allow,
                "once" to it.once, "expiresAt" to it.expiresAt)
        },
        "modules" to document.modules.map {
            linkedMapOf("id" to it.id, "enabled" to it.enabled,
                "removePending" to it.removePending, "version" to it.version)
        },
    )

    private fun render(value: Any?): String =
        ConfigValueFactory.fromAnyRef(value).render(ConfigRenderOptions.concise().setJson(true))

    private fun sha256(value: String): String =
        MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it.toInt() and 0xff) }
}
