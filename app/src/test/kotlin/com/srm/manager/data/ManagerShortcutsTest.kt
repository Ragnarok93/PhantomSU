package com.srm.manager.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ManagerShortcutsTest {
    private val module = ModuleInfo(
        id = "m3probe",
        state = "enabled",
        version = "1.2.3",
        hasAction = true,
        hasWebroot = true,
    )
    private val snapshot = ManagerSnapshot(
        service = ServiceState.READY,
        modules = listOf(module),
        sessionLive = true,
        actorUid = 2000,
    )

    @Test
    fun contractParsesOnlyValidShortcutIdentityAndValidatesNames() {
        val parsed = ShortcutContract.parse("webui", "m3probe", 2000)
        assertEquals(ShortcutRequest(ShortcutKind.WEBUI, "m3probe", 2000), parsed)
        assertNull(ShortcutContract.parse("unknown", "m3probe", 2000))
        assertNull(ShortcutContract.parse("action", "../etc/passwd", null))
        assertNull(ShortcutContract.parse("action", "", null))
        assertNull(ShortcutContract.parse("action", "bad id", null))
        assertNull(ShortcutContract.parse("action", "a".repeat(129), null))
        assertEquals(ShortcutKind.WEBUI, ShortcutKind.fromExtra("webui"))
        assertEquals(ShortcutKind.ACTION, ShortcutKind.fromExtra("ACTION"))
        assertNull(ShortcutKind.fromExtra(null))
        val id = ShortcutContract.shortcutId(ShortcutRequest(ShortcutKind.WEBUI, "M3Probe"))
        assertEquals("phantomsu-webui-m3probe", id)
        assertNull(ShortcutContract.validateName("  Daily check  "))
        assertTrue(ShortcutContract.validateName("   ")!!.contains("name"))
        assertTrue(ShortcutContract.validateName("a\nb") != null)
        assertTrue(ShortcutContract.validateName("x".repeat(41)) != null)
    }

    @Test
    fun readyShortcutRechecksAvailabilityAndIdentity() {
        val request = ShortcutRequest(ShortcutKind.WEBUI, "m3probe", 2000)
        assertTrue(evaluateShortcut(request, snapshot, sessionId = 9) is ShortcutAvailability.Ready)
        assertTrue(evaluateShortcut(request.copy(actorUid = 2001), snapshot, 9) is ShortcutAvailability.Unavailable)
        assertTrue(
            evaluateShortcut(request.copy(kind = ShortcutKind.ACTION), snapshot, 9) is ShortcutAvailability.Ready,
        )
        assertTrue(
            evaluateShortcut(request, snapshot.copy(actorUid = 9999), 9) is ShortcutAvailability.Unavailable,
        )
    }

    @Test
    fun staleModulesAndExpiredSessionAreRejected() {
        val request = ShortcutRequest(ShortcutKind.WEBUI, "m3probe", 2000)
        fun reason(snapshot: ManagerSnapshot, sessionId: Long? = 9, req: ShortcutRequest = request): String =
            (evaluateShortcut(req, snapshot, sessionId) as ShortcutAvailability.Unavailable).reason

        assertTrue(reason(snapshot.copy(modules = emptyList())).contains("no longer installed"))
        assertTrue(reason(snapshot.copy(modules = listOf(module.copy(state = "disabled")))).contains("disabled"))
        assertTrue(reason(snapshot.copy(modules = listOf(module.copy(state = "remove-pending")))).contains("pending removal"))
        assertTrue(reason(snapshot.copy(modules = listOf(module.copy(hasWebroot = false)))).contains("no longer provides a WebUI"))
        assertTrue(
            reason(snapshot.copy(modules = listOf(module.copy(hasAction = false))), req = request.copy(kind = ShortcutKind.ACTION))
                .contains("no longer provides an action"),
        )
        assertTrue(reason(snapshot, sessionId = null).contains("session has expired"))
        assertTrue(reason(snapshot.copy(sessionLive = false)).contains("session has expired"))
        assertTrue(reason(snapshot.copy(service = ServiceState.DOWN)).contains("root service is unavailable"))
        assertTrue(reason(snapshot.copy(moduleError = "read failed")).contains("inventory is unavailable"))
        assertTrue(reason(snapshot, req = request.copy(moduleId = "../bad")).contains("invalid module identity"))
    }

    @Test
    fun launchNeverExecutesAndConfirmRequiresLiveReview() {
        val request = ShortcutRequest(ShortcutKind.ACTION, "m3probe", 2000)
        assertEquals(ShortcutEffect.NONE, shortcutEffectOnLaunch(request, snapshot, 9))
        assertEquals(ShortcutEffect.NONE, shortcutEffectOnLaunch(null, snapshot, 9))
        val confirm = confirmShortcutRequest(request, snapshot, 9)
        assertEquals(ShortcutConfirmResult.Execute(ShortcutKind.ACTION, "m3probe"), confirm)
        assertTrue(confirmShortcutRequest(null, snapshot, 9) is ShortcutConfirmResult.Refuse)
        val stale = confirmShortcutRequest(
            request,
            snapshot.copy(modules = listOf(module.copy(hasAction = false))),
            9,
        )
        assertTrue(stale is ShortcutConfirmResult.Refuse)
        val expired = confirmShortcutRequest(request, snapshot.copy(sessionLive = false), 9)
        assertTrue(expired is ShortcutConfirmResult.Refuse)
    }

    @Test
    fun pinCoordinatorCoversUnsupportedCancelledAndOptionalIcon() {
        var status = PinRequestStatus.REQUESTED
        var received: ShortcutPinSpec? = null
        var pending: ((Boolean) -> Unit)? = null
        val fake = object : ShortcutPublisher {
            override fun requestPin(spec: ShortcutPinSpec, onResult: (Boolean) -> Unit): PinRequestStatus {
                received = spec
                pending = onResult
                return status
            }
        }
        val coordinator = ShortcutPinCoordinator(fake)
        val request = ShortcutRequest(ShortcutKind.ACTION, "m3probe", 2000)
        var results = mutableListOf<Boolean>()
        assertEquals(
            PinRequestStatus.REQUESTED,
            coordinator.pin(ShortcutPinSpec(request, "  Daily check  ", includeIcon = false), results::add),
        )
        assertEquals("Daily check", received?.name)
        assertFalse(received?.includeIcon == true)
        pending?.invoke(false)
        assertEquals(listOf(false), results)

        results = mutableListOf()
        status = PinRequestStatus.UNSUPPORTED
        assertEquals(
            PinRequestStatus.UNSUPPORTED,
            coordinator.pin(ShortcutPinSpec(request, "Daily", includeIcon = true), results::add),
        )
        assertTrue(received?.includeIcon == true)
        assertTrue(results.isEmpty())

        results = mutableListOf()
        status = PinRequestStatus.FAILED
        assertEquals(PinRequestStatus.FAILED, coordinator.pin(ShortcutPinSpec(request, "Daily"), results::add))
        assertEquals(PinRequestStatus.FAILED, coordinator.pin(ShortcutPinSpec(request, " "), results::add))
        assertEquals(listOf(false), results.take(1))
    }

    @Test
    fun pinCallbacksDeliverOnlyOnceAndHandleCancellation() {
        val callbacks = ShortcutPinCallbacks()
        val first = mutableListOf<Boolean>()
        val unregister = callbacks.register("id") { first += it }
        assertTrue(callbacks.deliver("id", false))
        assertFalse(callbacks.deliver("id", true))
        assertEquals(listOf(false), first)
        unregister()
        assertFalse(callbacks.deliver("missing", true))
        val second = mutableListOf<Boolean>()
        val unregisterSecond = callbacks.register("id2") { second += it }
        unregisterSecond()
        assertFalse(callbacks.deliver("id2", true))
        assertTrue(second.isEmpty())
    }
}
