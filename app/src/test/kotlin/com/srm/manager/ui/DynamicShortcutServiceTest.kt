package com.srm.manager.ui

import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ShortcutManager
import android.graphics.Bitmap
import android.util.Base64
import com.srm.manager.data.ModuleInfo
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class DynamicShortcutServiceTest {
    private val context get() = RuntimeEnvironment.getApplication()

    private class NoShortcutContext(base: Context) : ContextWrapper(base) {
        override fun getSystemService(name: String): Any? =
            if (name == Context.SHORTCUT_SERVICE) null else super.getSystemService(name)

        override fun getSystemServiceName(serviceClass: Class<*>): String? =
            if (serviceClass == ShortcutManager::class.java) null else super.getSystemServiceName(serviceClass)
    }

    private fun module(id: String, enabled: Boolean = true, webroot: Boolean = true) = ModuleInfo(
        id = id,
        state = if (enabled) "enabled" else "disabled",
        version = "1.0",
        hasWebroot = webroot,
    )

    @Test
    fun unavailableLauncherServiceIsANoOpAndDoesNotRetireEntries() = runBlocking {
        val unavailable = NoShortcutContext(context)
        val called = mutableListOf<String>()
        refreshDynamicShortcuts(
            context = unavailable,
            modules = listOf(module("a")),
            actorUid = 2000,
            inventoryAvailable = true,
            loadIcon = { id ->
                called += id
                null
            },
        )
        assertTrue(called.isEmpty())

        val plan = DynamicShortcutPlan(
            publish = listOf(DynamicShortcutEntry("phantomsu-webui-a", "a", 2000)),
            retire = listOf("phantomsu-webui-old"),
        )
        AndroidDynamicShortcutPublisher(unavailable).publish(plan, emptyMap())
        assertEquals(1, plan.publish.size)
    }

    @Test
    fun invalidAndOversizedIconsDecodeToNullAndTinyIconDecodes() {
        assertNull(decodeDynamicShortcutIcon(null))
        assertNull(decodeDynamicShortcutIcon(""))
        assertNull(decodeDynamicShortcutIcon("not-base64"))
        assertNull(decodeDynamicShortcutIcon("A".repeat(800_001)))

        val bitmap = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
        bitmap.setPixel(0, 0, android.graphics.Color.RED)
        val bytes = ByteArrayOutputStream().also {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
        }.toByteArray()
        val decoded = decodeDynamicShortcutIcon(Base64.encodeToString(bytes, Base64.NO_WRAP))
        assertNotNull(decoded)
        assertEquals(1, decoded!!.width)
        assertEquals(1, decoded.height)
    }

    @Test
    fun capacityBelowAndAtThreeSlotsPublishesNothingAndPreservesUserPins() {
        val modules = listOf(module("a"), module("b"), module("c"), module("d"))
        val existing = listOf("phantomsu-webui-old", "user-pin")
        for (capacity in listOf(0, 1, 2, 3)) {
            val plan = planDynamicShortcuts(
                modules = modules,
                actorUid = 2000,
                maxShortcutCount = capacity,
                existingManagedIds = existing,
                inventoryAvailable = true,
            )
            assertTrue("capacity $capacity must publish nothing", plan.publish.isEmpty())
            assertEquals(listOf("phantomsu-webui-old"), plan.retire)
            assertFalse(plan.retire.contains("user-pin"))
        }
    }

    @Test
    fun capacityAboveThreeSlotsPublishesOnlyRemainingSlots() {
        val modules = listOf(module("a"), module("b"), module("c"), module("d"), module("e"))
        val expected = mapOf(4 to 1, 5 to 2, 6 to 3, 10 to 5)
        for ((capacity, publishCount) in expected) {
            val plan = planDynamicShortcuts(
                modules = modules,
                actorUid = 2000,
                maxShortcutCount = capacity,
                existingManagedIds = listOf("phantomsu-webui-a", "user-pin"),
                inventoryAvailable = true,
            )
            assertEquals(publishCount, plan.publish.size)
            assertEquals(modules.take(publishCount).map { it.id }, plan.publish.map { it.moduleId })
            assertTrue(plan.retire.isEmpty())
        }
    }

    @Test
    fun retirementRemovesOnlyManagedEntriesAndKeepsUserPins() {
        val plan = planDynamicShortcuts(
            modules = listOf(module("enabled"), module("disabled", enabled = false)),
            actorUid = 2000,
            maxShortcutCount = 8,
            existingManagedIds = listOf(
                "phantomsu-webui-disabled",
                "phantomsu-webui-gone",
                "user-pin",
                "shortcut-user",
            ),
            inventoryAvailable = true,
        )
        assertEquals(listOf("enabled"), plan.publish.map { it.moduleId })
        assertEquals(listOf("phantomsu-webui-disabled", "phantomsu-webui-gone"), plan.retire)
        assertFalse(plan.retire.contains("user-pin"))
        assertFalse(plan.retire.contains("shortcut-user"))
    }
}
