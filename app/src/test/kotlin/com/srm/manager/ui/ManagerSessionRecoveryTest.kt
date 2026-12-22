package com.srm.manager.ui

import android.os.Looper
import com.srm.manager.ManagerController
import com.srm.manager.UiMessage
import com.srm.manager.data.CommandResult
import com.srm.manager.data.ManagerRepository
import com.srm.manager.data.SrmGateway
import java.util.Base64
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Covers the stale-session case seen on device: srmd reaps the manager session
 * after its idle TTL while the app still holds its id, then refuses module-*
 * requests with `ERR module actions need an authorized session (SRM_SESSION)`.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ManagerSessionRecoveryTest {
    private class FakeGateway : SrmGateway {
        override val available = true
        var rootLive = true
        private var nextSession = 1L
        val liveSessions = mutableListOf<Long>()
        val opened = mutableListOf<Long>()
        val webrootSessions = mutableListOf<Long?>()
        val infoSessions = mutableListOf<Long?>()
        val enableSessions = mutableListOf<Long?>()
        val execCalls = mutableListOf<String>()

        fun expireAll() {
            liveSessions.clear()
        }

        private val denied = CommandResult(
            1,
            "",
            "srm: ERR module actions need an authorized session (SRM_SESSION)\n",
        )

        private fun live(session: Long?): Boolean = session != null && session in liveSessions

        override suspend fun srm(session: Long?, vararg args: String): CommandResult =
            when (args.firstOrNull()) {
                "ping" -> CommandResult(0, "pong uid=2000 sessions=${liveSessions.size}", "")
                "sessions" -> {
                    val rows = liveSessions.joinToString(" ") { "$it:2000:com.phantomsu.app" }
                    CommandResult(0, "count=${liveSessions.size} $rows".trim(), "")
                }
                "open" -> {
                    val id = nextSession++
                    liveSessions += id
                    opened += id
                    CommandResult(0, "OK session=$id uid=2000 pkg=com.phantomsu.app", "")
                }
                "modules" -> {
                    if (!live(session)) denied
                    else CommandResult(0, "count=1 zygisksu:enabled:1.5.3:webroot:zygisk", "")
                }
                "moduleinfo" -> {
                    infoSessions += session
                    if (!live(session)) denied
                    else CommandResult(
                        0,
                        "OK id=zygisksu state=enabled version=1.5.3 versionCode=880 " +
                            "name=Zygisk%20Next author=LSPosed description=desc " +
                            "dir=%2Fdata%2Flocal%2Ftmp%2Fsrm%2Fdb%2Fmodules%2Fzygisksu " +
                            "metamodule=0 action=0 web=1",
                        "",
                    )
                }
                "webroot" -> {
                    webrootSessions += session
                    if (!live(session)) denied
                    else CommandResult(
                        0,
                        Base64.getEncoder().encodeToString("<html>zygisk</html>".toByteArray()) + "\n",
                        "",
                    )
                }
                "enable", "disable" -> {
                    enableSessions += session
                    if (!live(session)) denied else CommandResult(0, "OK", "")
                }
                "grant", "deny", "revoke", "approve", "reject" -> CommandResult(0, "OK", "")
                "pending" -> CommandResult(0, "count=0", "")
                "probe" -> CommandResult(0, "mounted=0 skipped=0 ok=1 why=ok", "")
                "diag" -> CommandResult(
                    0,
                    "db=/data/local/tmp/srm/db euid=2000 sessions=${liveSessions.size} ttl=300 token=present",
                    "",
                )
                "selinux" -> CommandResult(0, "OK mode=Enforcing value=1 effective=enforcing", "")
                else -> CommandResult(0, "", "")
            }

        override suspend fun srmAs(pkg: String, session: Long?, vararg args: String): CommandResult {
            execCalls += "$pkg|${args.joinToString(" ")}"
            return if (liveSessions.isEmpty()) denied else CommandResult(0, "ok", "")
        }

        override suspend fun shell(script: String, stdin: String?): CommandResult = when {
            script == "uname -r" -> CommandResult(0, "4.19.113-test", "")
            script.startsWith("sh /data/local/tmp/srm/gateway.sh session") -> CommandResult(
                0,
                if (rootLive) "live=1 pid=123 client_uid=0 srm_uid=2000 reason=defex"
                else "live=0 srm_uid=2000 reason=no-session",
                "",
            )
            script.contains("policy.conf") ->
                CommandResult(0, "uid 2000 pkg com.phantomsu.app allow\n", "")
            else -> CommandResult(0, "", "")
        }
    }

    private fun refreshedController(gateway: FakeGateway): ManagerController {
        val controller = ManagerController(ManagerRepository(gateway))
        controller.refresh()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(1L, controller.state.value.sessionId)
        return controller
    }

    @Test
    fun openModuleWebUiRenewsExpiredSessionAndRetries() {
        val gateway = FakeGateway()
        val controller = refreshedController(gateway)

        gateway.expireAll()
        controller.openModuleWebUI("zygisksu")
        shadowOf(Looper.getMainLooper()).idle()

        val state = controller.state.value
        assertEquals("zygisksu", state.webUiModule)
        assertEquals("<html>zygisk</html>", state.webUiHtml)
        assertNull(state.webUiError)
        assertEquals(2L, state.sessionId)
        assertEquals(listOf(1L, 2L), gateway.webrootSessions)
        assertEquals(listOf(1L, 2L), gateway.opened)
        controller.dispose()
    }

    @Test
    fun unrecoverableStaleSessionShowsSessionRequiredInsteadOfRawError() {
        val gateway = FakeGateway()
        val controller = refreshedController(gateway)

        gateway.rootLive = false
        gateway.expireAll()
        controller.openModuleWebUI("zygisksu")
        shadowOf(Looper.getMainLooper()).idle()

        val state = controller.state.value
        assertNull(state.webUiModule)
        assertNull(state.sessionId)
        assertEquals(UiMessage.SessionRequired, state.message)
        controller.dispose()
    }

    @Test
    fun moduleWebUiExecRenewsExpiredSessionAndRetries() {
        val gateway = FakeGateway()
        val controller = refreshedController(gateway)
        controller.openModuleWebUI("zygisksu")
        shadowOf(Looper.getMainLooper()).idle()

        gateway.expireAll()
        val result = runBlocking { controller.execModuleWebUi("zygisksu", "id", null) }

        assertEquals(0, result.exit)
        assertEquals("ok", result.stdout)
        assertEquals(2, gateway.execCalls.size)
        assertEquals(2L, controller.state.value.sessionId)
        controller.dispose()
    }

    @Test
    fun unrecoverableWebUiSessionReturnsStableMarkerNotRawDaemonError() {
        val gateway = FakeGateway()
        val controller = refreshedController(gateway)
        controller.openModuleWebUI("zygisksu")
        shadowOf(Looper.getMainLooper()).idle()

        gateway.rootLive = false
        gateway.expireAll()
        val result = runBlocking { controller.execModuleWebUi("zygisksu", "id", null) }
        val asset = runBlocking { controller.fetchModuleWebrootAsset("zygisksu", "assets/app.js") }

        assertEquals(1, result.exit)
        assertEquals(ManagerController.SESSION_REQUIRED_ERROR, result.stderr)
        assertTrue(!asset.ok)
        assertEquals(ManagerController.SESSION_REQUIRED_ERROR, asset.error)
        controller.dispose()
    }

    @Test
    fun moduleDetailRenewsExpiredSession() {
        val gateway = FakeGateway()
        val controller = refreshedController(gateway)

        gateway.expireAll()
        val detail = runBlocking { controller.moduleDetail("zygisksu") }

        assertNotNull(detail)
        assertEquals("Zygisk Next", detail!!.name)
        assertEquals(listOf(1L, 2L), gateway.infoSessions)
        assertEquals(2L, controller.state.value.sessionId)
        controller.dispose()
    }

    @Test
    fun moduleToggleRenewsExpiredSession() {
        val gateway = FakeGateway()
        val controller = refreshedController(gateway)

        gateway.expireAll()
        controller.setModuleEnabled("zygisksu", false)
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals(listOf(1L, 2L), gateway.enableSessions)
        assertEquals(2L, controller.state.value.sessionId)
        assertTrue(controller.state.value.message !is UiMessage.SessionRequired)
        controller.dispose()
    }

    @Test
    fun webrootAssetRenewsExpiredSession() {
        val gateway = FakeGateway()
        val controller = refreshedController(gateway)

        gateway.expireAll()
        val asset = runBlocking { controller.fetchModuleWebrootAsset("zygisksu", "assets/app.js") }

        assertTrue(asset.ok)
        assertEquals("<html>zygisk</html>", String(asset.bytes!!))
        assertEquals(listOf(1L, 2L), gateway.webrootSessions)
        controller.dispose()
    }
}
