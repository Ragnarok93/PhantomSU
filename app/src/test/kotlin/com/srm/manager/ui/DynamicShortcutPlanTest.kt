package com.srm.manager.ui

import com.srm.manager.data.ModuleInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DynamicShortcutPlanTest {
    private fun module(
        id: String,
        enabled: Boolean = true,
        webroot: Boolean = true,
        pendingRemoval: Boolean = false,
    ) = ModuleInfo(
        id = id,
        state = when {
            pendingRemoval -> "remove-pending"
            enabled -> "enabled"
            else -> "disabled"
        },
        version = "1.0",
        hasWebroot = webroot,
    )

    @Test
    fun onlyEligibleEnabledModulesWithWebuiArePublished() {
        val plan = planDynamicShortcuts(
            modules = listOf(
                module("good"),
                module("disabled", enabled = false),
                module("removed", pendingRemoval = true),
                module("no-webui", webroot = false),
            ),
            actorUid = 2000,
            maxShortcutCount = 10,
            existingManagedIds = emptyList(),
            inventoryAvailable = true,
        )
        assertEquals(listOf("good"), plan.publish.map { it.moduleId })
        assertEquals("phantomsu-webui-good", plan.publish.single().shortcutId)
        assertTrue(plan.retire.isEmpty())
    }

    @Test
    fun launcherCapacityReservesStaticShortcutsAndRetiresStaleManagedEntries() {
        val plan = planDynamicShortcuts(
            modules = listOf(module("a"), module("b"), module("c")),
            actorUid = null,
            maxShortcutCount = 5,
            existingManagedIds = listOf(
                "phantomsu-webui-old",
                "user-pin",
                "phantomsu-action-a",
            ),
            inventoryAvailable = true,
        )
        assertEquals(listOf("a", "b"), plan.publish.map { it.moduleId })
        assertEquals(listOf("phantomsu-webui-old"), plan.retire)
        assertFalse(plan.retire.any { it == "user-pin" || it == "phantomsu-action-a" })
    }

    @Test
    fun unavailableInventoryIsANoOpAndDoesNotRetireEntries() {
        val plan = planDynamicShortcuts(
            modules = emptyList(),
            actorUid = 2000,
            maxShortcutCount = 5,
            existingManagedIds = listOf("phantomsu-webui-good"),
            inventoryAvailable = false,
        )
        assertTrue(plan.publish.isEmpty())
        assertTrue(plan.retire.isEmpty())
    }

    @Test
    fun staleIconGenerationCannotPublishOverNewerGeneration() {
        val older = DynamicShortcutIconGate.begin()
        val newer = DynamicShortcutIconGate.begin()
        assertFalse(DynamicShortcutIconGate.accepts(older))
        assertTrue(DynamicShortcutIconGate.accepts(newer))
    }
}
