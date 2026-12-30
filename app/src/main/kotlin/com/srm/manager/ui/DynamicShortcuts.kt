package com.srm.manager.ui

import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.BitmapFactory
import android.graphics.drawable.Icon
import android.util.Base64
import com.ghostlock.app.R
import com.ghostlock.app.ui.MainActivity
import com.srm.manager.data.ModuleInfo
import com.srm.manager.data.ShortcutContract
import com.srm.manager.data.ShortcutKind
import com.srm.manager.data.ShortcutRequest
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.yield

internal const val DYNAMIC_SHORTCUT_PREFIX = "phantomsu-webui-"
internal const val STATIC_SHORTCUT_COUNT = 3

internal data class DynamicShortcutEntry(
    val shortcutId: String,
    val moduleId: String,
    val actorUid: Int?,
)

internal data class DynamicShortcutPlan(
    val publish: List<DynamicShortcutEntry>,
    val retire: List<String>,
)

/**
 * Plans the managed dynamic WebUI shortcuts. Only enabled, non-removed modules
 * with a WebUI are eligible. The launcher's capacity reserves room for the
 * three static shortcuts; stale managed IDs are retired while user pins are
 * never part of this list.
 */
internal fun planDynamicShortcuts(
    modules: List<ModuleInfo>,
    actorUid: Int?,
    maxShortcutCount: Int,
    existingManagedIds: List<String>,
    inventoryAvailable: Boolean,
): DynamicShortcutPlan {
    if (!inventoryAvailable) return DynamicShortcutPlan(emptyList(), emptyList())
    val capacity = (maxShortcutCount - STATIC_SHORTCUT_COUNT).coerceAtLeast(0)
    val eligible = modules.asSequence()
        .filter { it.enabled && !it.removePending && it.hasWebroot }
        .map { module ->
            DynamicShortcutEntry(
                shortcutId = ShortcutContract.shortcutId(
                    ShortcutRequest(ShortcutKind.WEBUI, module.id, actorUid),
                ),
                moduleId = module.id,
                actorUid = actorUid,
            )
        }
        .distinctBy { it.shortcutId }
        .take(capacity)
        .toList()
    val desired = eligible.map { it.shortcutId }.toSet()
    val managedExisting = existingManagedIds.filter { it.startsWith(DYNAMIC_SHORTCUT_PREFIX) }
    val retire = managedExisting.filter { it !in desired }.distinct()
    return DynamicShortcutPlan(eligible, retire)
}

/** Accepts only the newest icon-load generation, so stale callbacks cannot publish. */
internal object DynamicShortcutIconGate {
    private val generation = AtomicInteger(0)

    fun begin(): Int = generation.incrementAndGet()

    fun accepts(token: Int): Boolean = generation.get() == token
}

internal fun decodeDynamicShortcutIcon(raw: String?): android.graphics.Bitmap? {
    if (raw.isNullOrBlank() || raw.length > 800_000) return null
    return runCatching {
        val bytes = Base64.decode(raw, Base64.DEFAULT)
        if (bytes.isEmpty() || bytes.size > 512 * 1024) return@runCatching null
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
    }.getOrNull()
}

internal class AndroidDynamicShortcutPublisher(private val context: Context) {
    fun publish(plan: DynamicShortcutPlan, icons: Map<String, String?>) {
        val manager = context.getSystemService(ShortcutManager::class.java) ?: return
        runCatching {
            if (plan.retire.isNotEmpty()) manager.removeDynamicShortcuts(plan.retire)
            val infos = plan.publish.map { entry ->
                val launch = Intent(context, MainActivity::class.java).apply {
                    action = ShortcutContract.ACTION_OPEN_SHORTCUT
                    putExtra(ShortcutContract.EXTRA_KIND, ShortcutKind.WEBUI.extraValue)
                    putExtra(ShortcutContract.EXTRA_MODULE_ID, entry.moduleId)
                    entry.actorUid?.let { putExtra(ShortcutContract.EXTRA_ACTOR_UID, it) }
                    addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                }
                val label = entry.moduleId.take(ShortcutContract.MAX_NAME_LENGTH)
                val custom = decodeDynamicShortcutIcon(icons[entry.moduleId])
                val icon = if (custom != null) {
                    Icon.createWithBitmap(custom)
                } else {
                    Icon.createWithResource(context, R.mipmap.ic_launcher)
                }
                ShortcutInfo.Builder(context, entry.shortcutId)
                    .setShortLabel(label)
                    .setLongLabel(label)
                    .setIcon(icon)
                    .setIntent(launch)
                    .build()
            }
            if (infos.isNotEmpty()) manager.setDynamicShortcuts(infos)
        }
    }
}

/**
 * Refreshes the dynamic WebUI shortcuts from an available module inventory.
 * Unavailable inventory is a no-op, not a reason to retire entries. Icons are
 * loaded through the existing module metadata path and fall back to the app icon.
 */
internal suspend fun refreshDynamicShortcuts(
    context: Context,
    modules: List<ModuleInfo>,
    actorUid: Int?,
    inventoryAvailable: Boolean,
    loadIcon: suspend (String) -> String?,
) {
    val manager = context.getSystemService(ShortcutManager::class.java) ?: return
    val existing = runCatching {
        manager.dynamicShortcuts.map { it.id }
            .filter { it.startsWith(DYNAMIC_SHORTCUT_PREFIX) }
    }.getOrDefault(emptyList())
    val plan = planDynamicShortcuts(
        modules = modules,
        actorUid = actorUid,
        maxShortcutCount = manager.maxShortcutCountPerActivity,
        existingManagedIds = existing,
        inventoryAvailable = inventoryAvailable,
    )
    if (plan.publish.isEmpty() && plan.retire.isEmpty()) return
    val token = DynamicShortcutIconGate.begin()
    val icons = mutableMapOf<String, String?>()
    for (entry in plan.publish) {
        currentCoroutineContext().ensureActive()
        yield()
        val icon = runCatching { loadIcon(entry.moduleId) }.getOrNull()
        if (!DynamicShortcutIconGate.accepts(token)) return
        icons[entry.moduleId] = icon
    }
    if (!DynamicShortcutIconGate.accepts(token)) return
    currentCoroutineContext().ensureActive()
    AndroidDynamicShortcutPublisher(context).publish(plan, icons)
}
