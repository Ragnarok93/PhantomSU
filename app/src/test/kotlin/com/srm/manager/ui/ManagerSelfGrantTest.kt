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
class ManagerSelfGrantTest {
    private class FakeGateway : SrmGateway {
        override val available = true
        val policyDecisions = mutableListOf<String>()
        val srmCalls = mutableListOf<String>()
        var opened = false

        override suspend fun srm(session: Long?, vararg args: String): CommandResult {
            srmCalls += args.joinToString(" ")
            return when (args.firstOrNull()) {
                "ping" -> CommandResult(0, "pong uid=2000 sessions=0", "")
                "sessions" -> if (opened) {
                    CommandResult(0, "count=1 1:2000:com.phantomsu.app", "")
                } else {
                    CommandResult(0, "count=0", "")
                }
                "open" -> {
                    opened = true
                    CommandResult(0, "OK session=1 uid=2000 pkg=com.phantomsu.app", "")
                }
                "grant", "deny", "revoke", "approve", "reject" -> {
                    policyDecisions += args.joinToString(" ")
                    CommandResult(0, "OK", "")
                }
                "pending" -> CommandResult(0, "count=0", "")
                else -> CommandResult(0, "", "")
            }
        }

        override suspend fun shell(script: String, stdin: String?): CommandResult = when {
            script == "uname -r" -> CommandResult(0, "4.19.113-test", "")
            script.startsWith("sh /data/local/tmp/srm/gateway.sh session") ->
                CommandResult(0, "live=1 pid=123 client_uid=0 srm_uid=2000 reason=defex", "")
            script.contains("cat /data/local/tmp/srm/db/policy.conf") ->
                CommandResult(0, "uid 2000 pkg com.phantomsu.app allow\n", "")
            else -> CommandResult(0, "", "")
        }
    }

    @Test
    fun providerReconnectRefreshDoesNotRewriteExistingSelfGrant() {
        val gateway = FakeGateway()
        val controller = ManagerController(ManagerRepository(gateway))
        controller.refresh()
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue("refresh opens a session", gateway.opened)
        assertFalse("refresh must not write a policy grant", gateway.policyDecisions.any { it.startsWith("grant") })
        assertTrue(gateway.srmCalls.any { it.startsWith("open ") })
        controller.dispose()
    }
}
