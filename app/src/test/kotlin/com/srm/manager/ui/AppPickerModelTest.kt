package com.srm.manager.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppPickerModelTest {
    private val callerUid = 10130

    private fun raw(
        pkg: String,
        label: String? = pkg,
        uid: Int = 10400,
        enabled: Boolean = true,
        system: Boolean = false,
        uidPackages: List<String> = listOf(pkg),
    ) = RawInstalledPackage(pkg, label, uid, enabled, system, uidPackages)

    private fun ready(source: AppPackageSource, caller: Int = callerUid): AppDiscovery.Ready =
        discoverInstalledApps(source, caller) as AppDiscovery.Ready

    /**
     * Regression for the original picker: it filtered out every app whose UID
     * mapped to more than one package. Termux on the test device shares UID
     * 10414 with com.termux.gui, so it disappeared from the menu.
     */
    @Test
    fun sharedUidAppWithNoAuthorizationIsDiscoverableOnce() {
        val discovery = ready(AppPackageSource {
            listOf(
                raw("com.termux", "Termux", 10414, uidPackages = listOf("com.termux", "com.termux.gui")),
                raw("com.termux.gui", "Termux:GUI", 10414, uidPackages = listOf("com.termux", "com.termux.gui")),
                raw("org.example.notes", "Notes", 10321),
            )
        })
        val names = discovery.apps.map { it.packageName }
        assertEquals(listOf("org.example.notes", "com.termux", "com.termux.gui"), names)
        val termux = discovery.apps.single { it.packageName == "com.termux" }
        assertEquals("Termux", termux.displayName)
        assertEquals(10414, termux.uid)
        assertTrue(termux.sharesUid)
        assertEquals(listOf("com.termux", "com.termux.gui"), termux.sharedUidPackages)
        assertEquals("0:com.termux", termux.identity)
        assertEquals(discovery.apps.map { it.identity }.distinct(), discovery.apps.map { it.identity })
    }

    @Test
    fun pickerWorksWithZeroAuthorizationHistory() {
        // Discovery has no snapshot or policy input: no prior request or grant
        // can remove a candidate.
        val discovery = ready(AppPackageSource { listOf(raw("com.termux", "Termux", 10414)) })
        assertEquals(listOf("com.termux"), discovery.apps.map { it.packageName })
    }

    @Test
    fun searchMatchesLabelMixedCasePartialAndExactPackageOnce() {
        val apps = ready(AppPackageSource {
            listOf(
                raw("com.termux", "Termux", 10414),
                raw("org.example.other", "Termux Notes", 10415),
                raw("in.hridayan.ashell", "aShell You", 10019),
            )
        }).apps
        assertEquals(listOf("com.termux"), filterInstalledApps(apps, "termux", false)
            .filter { it.packageName == "com.termux" }.map { it.packageName })
        assertEquals(listOf("com.termux"), filterInstalledApps(apps, "  com.termux ", false).map { it.packageName })
        assertEquals(listOf("com.termux", "org.example.other"),
            filterInstalledApps(apps, "TERMUX", false).map { it.packageName })
        assertEquals(listOf("in.hridayan.ashell"), filterInstalledApps(apps, "SHELL", false).map { it.packageName })
        assertEquals(listOf("com.termux"), filterInstalledApps(apps, "10414", false).map { it.packageName })
        assertTrue(filterInstalledApps(apps, "missing", false).isEmpty())
    }

    @Test
    fun restrictiveSavedFilterIsVisibleAndResetRestoresList() {
        val apps = ready(AppPackageSource {
            listOf(
                raw("com.termux", "Termux", 10414),
                raw("in.hridayan.ashell", "aShell You", 10019),
                raw("com.android.settings", "Settings", 10200, system = true),
            )
        }).apps
        val saved = AppPickerFilter(query = "termux", showSystem = false)
        assertTrue(saved.active)
        assertEquals("termux", saved.query)
        assertFalse(saved.showSystem)
        assertEquals(listOf("com.termux"), filterInstalledApps(apps, saved.query, saved.showSystem).map { it.packageName })
        val reset = saved.reset()
        assertFalse(reset.active)
        assertEquals("", reset.query)
        assertFalse(reset.showSystem)
        assertEquals(listOf("in.hridayan.ashell", "com.termux"),
            filterInstalledApps(apps, reset.query, reset.showSystem).map { it.packageName })
        // System apps stay hidden until the user turns that filter on.
        val systemShown = AppPickerFilter(showSystem = true)
        assertTrue(systemShown.active)
        assertTrue(filterInstalledApps(apps, "", true).any { it.packageName == "com.android.settings" })
    }

    @Test
    fun duplicateLabelsMultipleActivitiesAndMissingMetadataStayDistinctAndSingle() {
        val discovery = ready(AppPackageSource {
            listOf(
                raw("org.one.maps", "Maps", 10301),
                raw("org.two.maps", "Maps", 10302),
                // Same package reported twice (for example several launcher activities).
                raw("org.one.maps", "Maps", 10301),
                raw("org.nolabel", null, 10303),
                raw("org.blank", "   ", 10304),
            )
        })
        val apps = discovery.apps
        assertEquals(listOf("org.one.maps", "org.two.maps", "org.blank", "org.nolabel"),
            apps.map { it.packageName })
        val maps = apps.filter { it.displayName == "Maps" }
        assertEquals(listOf("org.one.maps", "org.two.maps"), maps.map { it.packageName })
        assertEquals("org.nolabel", apps.single { it.packageName == "org.nolabel" }.displayName)
        assertEquals("org.blank", apps.single { it.packageName == "org.blank" }.displayName)
    }

    @Test
    fun disabledAndUnsupportedPackagesAreExcludedWithCounts() {
        val discovery = ready(AppPackageSource {
            listOf(
                raw("com.termux", "Termux", 10414),
                raw("com.disabled.app", "Disabled", 10305, enabled = false),
                raw("android", "Android System", 1000, system = true),
                raw("com.phantom.self", "PhantomSU", callerUid),
                raw("com.isolated", "Isolated", 99001),
            )
        })
        assertEquals(listOf("com.termux"), discovery.apps.map { it.packageName })
        assertEquals(1, discovery.excludedDisabled)
        assertEquals(2, discovery.excludedUnsupportedUid)
        assertEquals(1, discovery.excludedSelf)
    }

    @Test
    fun packageQueryFailureIsAnErrorAndRecoversOnRetry() {
        var calls = 0
        val source = AppPackageSource {
            calls++
            if (calls == 1) throw IllegalStateException("provider disconnected")
            listOf(raw("com.termux", "Termux", 10414))
        }
        val failed = discoverInstalledApps(source, callerUid)
        assertEquals(AppDiscovery.Failed, failed)
        assertTrue(failed is AppDiscovery.Failed)
        val retried = discoverInstalledApps(source, callerUid)
        assertTrue(retried is AppDiscovery.Ready)
        assertEquals(listOf("com.termux"), (retried as AppDiscovery.Ready).apps.map { it.packageName })
    }

    @Test
    fun refreshedPackageStateReplacesStaleEntries() {
        var installed = listOf(raw("com.termux", "Termux", 10414), raw("org.old.app", "Old", 10306))
        val source = AppPackageSource { installed }
        assertEquals(listOf("org.old.app", "com.termux"),
            ready(source).apps.map { it.packageName })
        // Uninstall old, reinstall Termux with a new UID.
        installed = listOf(raw("com.termux", "Termux", 10477))
        val refreshed = ready(source)
        assertEquals(listOf("com.termux"), refreshed.apps.map { it.packageName })
        assertEquals(10477, refreshed.apps.single().uid)
    }
}
