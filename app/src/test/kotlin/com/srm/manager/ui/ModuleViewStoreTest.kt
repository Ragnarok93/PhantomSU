package com.srm.manager.ui

import android.content.Context
import com.srm.manager.data.ModuleViewStore
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ModuleViewStoreTest {
    private val context get() = RuntimeEnvironment.getApplication()

    @Before
    fun clearPreferences() {
        context.getSharedPreferences("module_view", Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Test
    fun statusFilterPersistsInPrivateModuleViewPreferences() {
        val store = ModuleViewStore(context)
        assertEquals("ALL", store.statusFilter)
        store.statusFilter = ModuleStatusFilter.REMOVAL_PENDING.name
        assertEquals("REMOVAL_PENDING", store.statusFilter)
        assertEquals("REMOVAL_PENDING", ModuleViewStore(context).statusFilter)
        assertEquals(
            "REMOVAL_PENDING",
            context.getSharedPreferences("module_view", Context.MODE_PRIVATE).getString("status_filter", null),
        )
        store.statusFilter = ModuleStatusFilter.ALL.name
        assertEquals("ALL", ModuleViewStore(context).statusFilter)
    }

    @Test
    fun unknownStoredValueFallsBackToAllAtUiBoundary() {
        val store = ModuleViewStore(context)
        store.statusFilter = "BOGUS"
        assertEquals("BOGUS", store.statusFilter)
        assertEquals(ModuleStatusFilter.ALL, parseModuleStatusFilter(store.statusFilter))
        assertEquals(ModuleStatusFilter.ALL, parseModuleStatusFilter(null))
        assertEquals(ModuleStatusFilter.ALL, parseModuleStatusFilter(""))
        assertEquals(ModuleStatusFilter.ENABLED, parseModuleStatusFilter("ENABLED"))
        assertEquals(ModuleStatusFilter.DISABLED, parseModuleStatusFilter("DISABLED"))
        assertEquals(ModuleStatusFilter.REMOVAL_PENDING, parseModuleStatusFilter("REMOVAL_PENDING"))
    }
}
