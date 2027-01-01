package com.srm.manager.ui

import android.os.Looper
import com.srm.manager.ManagerController
import com.srm.manager.data.CommandResult
import com.srm.manager.data.ManagerRepository
import com.srm.manager.data.SrmGateway
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ManagerSessionExtendTest {
    private class FakeGateway(
        private val sessionMeta: String = "meta:1:left=900:reason=approved",
    ) : SrmGateway {
        override val available = true
        val extendCalls = mutableListOf<String>()

        override suspend fun srm(session: Long?, vararg args: String): CommandResult {
            return when (args.firstOrNull()) {
                "ping" -> CommandResult(0, "pong uid=2000 sessions=1", "")
                "sessions" -> CommandResult(
                    0,
                    "count=1 1:2000:com.phantomsu.app $sessionMeta ",
                    "",
                )
                "open" -> CommandResult(0, "OK session=1 uid=2000 pkg=com.phantomsu.app", "")
                "extend" -> {
                    extendCalls += args.joinToString(" ")
                    CommandResult(
                        0,
                        "OK session=1 remaining=900 reason=approved capped=0",
                        "",
                    )
                }
                "modules" -> CommandResult(0, "count=0", "")
                "pending" -> CommandResult(0, "count=0", "")
                "profile" -> CommandResult(0, "count=0", "")
                else -> CommandResult(0, "", "")
            }
        }

        override suspend fun shell(script: String, stdin: String?): CommandResult = when {
            script == "uname -r" -> CommandResult(0, "4.19.113-test", "")
            script.startsWith("sh /data/local/tmp/srm/gateway.sh session") ->
                CommandResult(0, "live=1 pid=123 client_uid=0 srm_uid=2000 reason=defex", "")
            script.contains("policy.conf") ->
                CommandResult(0, "uid 2000 pkg com.phantomsu.app allow\n", "")
            else -> CommandResult(0, "", "")
        }
    }

    @Test
    fun sessionsCarryExpiryAndExtendReachesBackend() {
        val gateway = FakeGateway()
        val controller = ManagerController(ManagerRepository(gateway))
        controller.refresh()
        shadowOf(Looper.getMainLooper()).idle()

        val snapshot = controller.state.value.snapshot
        assertEquals(1, snapshot.sessions.size)
        assertEquals(900L, snapshot.sessions[0].remainingSeconds)
        assertEquals("approved", snapshot.sessions[0].expiryReason)
        assertEquals(1L, controller.state.value.sessionId)

        controller.extendSession(1L, 900L)
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals(listOf("extend 1 900"), gateway.extendCalls)
        assertFalse(controller.state.value.busy)
        assertTrue(controller.state.value.message != null)
        controller.dispose()
    }

    @Test
    fun defaultSessionCarriesUnlimitedMetadata() {
        val gateway = FakeGateway("meta:1:left=0:reason=unlimited")
        val controller = ManagerController(ManagerRepository(gateway))
        controller.refresh()
        shadowOf(Looper.getMainLooper()).idle()

        val session = controller.state.value.snapshot.sessions.single()
        assertEquals(0L, session.remainingSeconds)
        assertEquals("unlimited", session.expiryReason)
        controller.dispose()
    }
}
