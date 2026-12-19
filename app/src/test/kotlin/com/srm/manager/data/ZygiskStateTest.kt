package com.srm.manager.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ZygiskStateTest {
    private fun modules(vararg specs: String): List<ModuleInfo> =
        SrmFormat.parseModules("count=${specs.size} ${specs.joinToString(" ")}")

    private val effectiveSelinux = SelinuxState(
        available = true,
        mode = "Enforcing",
        value = "1",
        effective = "permissive",
        probeErrno = 22,
    )

    private val enforcingSelinux = SelinuxState(
        available = true,
        mode = "Enforcing",
        value = "1",
        effective = "enforcing",
        probeErrno = 13,
    )

    @Test
    fun providerFlagsSelectLateLoadAndSkipLegacy() {
        val late = SrmFormat.parseModules("count=1 zygisksu:enabled:v2.7%20(439):webroot:zygisk")!!.single()
        assertTrue(late.isZygisk)
        assertFalse(late.isZygiskLegacyProvider)
        val legacy = SrmFormat.parseModules("count=1 rezygisk:enabled:v1.0:zygisk-legacy")!!.single()
        assertFalse(legacy.isZygisk)
        assertTrue(legacy.isZygiskLegacyProvider)

        val state = ZygiskState.from(
            modules("zygisksu:enabled:v2.7:zygisk", "rezygisk:enabled:v1.0:zygisk-legacy"),
            JailbreakState(),
            effectiveSelinux,
        )
        assertEquals(ZygiskPhase.READY, state.phase)
        assertEquals("zygisksu", state.providerId)
        assertEquals("v2.7", state.providerVersion)
        assertEquals(listOf("rezygisk"), state.legacyProviders)
        assertTrue(state.canInject)
        assertTrue(state.selinuxEffectivePermissive)
    }

    @Test
    fun missingProviderAndLegacyOnlyAreNotInjectable() {
        val none = ZygiskState.from(emptyList(), JailbreakState(), effectiveSelinux)
        assertEquals(ZygiskPhase.UNSUPPORTED, none.phase)
        assertFalse(none.canInject)

        val legacyOnly = ZygiskState.from(
            modules("rezygisk:enabled:v1:zygisk-legacy"),
            JailbreakState(),
            effectiveSelinux,
        )
        assertEquals(ZygiskPhase.LEGACY_ONLY, legacyOnly.phase)
        assertFalse(legacyOnly.canInject)
        assertTrue(legacyOnly.detail.contains("no late-load.sh"))
    }

    @Test
    fun conflictAndDisabledProvidersBlockInjection() {
        val conflict = ZygiskState.from(
            modules("zygisksu:enabled:v2.7:zygisk", "otherzygisk:enabled:v1:zygisk"),
            JailbreakState(),
            effectiveSelinux,
        )
        assertEquals(ZygiskPhase.CONFLICT, conflict.phase)
        assertTrue(conflict.conflict)
        assertFalse(conflict.canInject)

        val daemonConflict = ZygiskState.from(
            modules("zygisksu:enabled:v2.7:zygisk"),
            JailbreakState(available = true, zygiskConflict = true, zygiskProviders = "2"),
            effectiveSelinux,
        )
        assertEquals(ZygiskPhase.CONFLICT, daemonConflict.phase)
        assertFalse(daemonConflict.canInject)

        val disabled = ZygiskState.from(
            modules("zygisksu:disabled:v2.7:zygisk"),
            JailbreakState(),
            effectiveSelinux,
        )
        assertEquals(ZygiskPhase.DISABLED, disabled.phase)
        assertFalse(disabled.canInject)
    }

    @Test
    fun selinuxEffectivePermissionGatesReadiness() {
        val installed = modules("zygisksu:enabled:v2.7:zygisk")
        val blocked = ZygiskState.from(installed, JailbreakState(), enforcingSelinux)
        assertEquals(ZygiskPhase.NEEDS_PERMISSIVE, blocked.phase)
        assertFalse(blocked.selinuxEffectivePermissive)
        // The injection action first loads the effective-permissive policy, then injects.
        assertTrue(blocked.canInject)

        val unavailable = ZygiskState.from(installed, JailbreakState(), SelinuxState())
        assertEquals(ZygiskPhase.NEEDS_PERMISSIVE, unavailable.phase)
        assertFalse(unavailable.selinuxEffectivePermissive)

        val globalPermissive = SelinuxState(
            available = true, mode = "Permissive", value = "0", effective = "", probeErrno = 0,
        )
        assertTrue(globalPermissive.effectivePermissive)
    }

    @Test
    fun providerProbeMarksInjectionActiveAndMergesDaemonStatus() {
        val installed = modules("zygisksu:enabled:v2.7:zygisk")
        val status = ZygiskStatus(
            available = true,
            monitorSocket = "alive",
            monitorStatus = "tracing",
            zygote64Status = "injected",
            daemon64Status = "running",
            initAgent = "0",
            modulesCount = "1",
            rootImplementation = "KernelSU",
            modules = """[{"name":"zygisk-assistant","target":"zygote","type":"zygisk"}]""",
        )
        val active = ZygiskState.from(installed, JailbreakState(), effectiveSelinux, status)
        assertEquals(ZygiskPhase.ACTIVE, active.phase)
        assertTrue(active.injected)
        assertTrue(active.running)
        assertTrue(active.canInject)
        assertEquals(1, active.status.loadedModuleCount)
        assertEquals(listOf("zygisk-assistant"), active.status.moduleNames)
        assertEquals("KernelSU", active.status.rootImplementation)

        // A newer srmd jailbreak status can fill fields when the provider probe is blank.
        val fromDaemon = ZygiskState.from(
            installed,
            JailbreakState(
                available = true,
                zygiskProvider = "zygisksu",
                monitorStatus = "tracing",
                zygote64Status = "injected",
                daemon64Status = "running",
                rootImplementation = "KernelSU",
                modulesCount = "1",
            ),
            effectiveSelinux,
        )
        assertEquals(ZygiskPhase.ACTIVE, fromDaemon.phase)
        assertTrue(fromDaemon.injected)
        assertEquals("KernelSU", fromDaemon.status.rootImplementation)
    }
}
