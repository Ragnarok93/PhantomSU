package com.srm.manager.ui

import android.webkit.WebView
import com.srm.manager.ManagerController
import com.srm.manager.data.CommandResult
import com.srm.manager.data.ManagerRepository
import com.srm.manager.data.SrmGateway
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ModuleWebUiBridgeTest {
    private class RecordingGateway : SrmGateway {
        override val available = true
        var calls = 0

        override suspend fun srm(session: Long?, vararg args: String): CommandResult {
            calls++
            return CommandResult(0, "", "")
        }

        override suspend fun shell(script: String, stdin: String?): CommandResult =
            CommandResult(0, "", "")
    }

    @Test
    fun remotePageCannotReachRootBridge() {
        val context = RuntimeEnvironment.getApplication()
        val gateway = RecordingGateway()
        val controller = ManagerController(ManagerRepository(gateway))
        val webView = WebView(context)
        webView.loadUrl("https://evil.example/")
        val bridge = ModuleWebUiBridge(context, webView, controller, "zygisksu", null)

        assertEquals("", bridge.exec("id"))
        bridge.exec("id", "cb")
        bridge.spawn("id", "[]", null, "cb")
        assertEquals("{}", bridge.moduleInfo())
        assertEquals("[]", bridge.listPackages("all"))
        assertEquals(0, gateway.calls)
        controller.dispose()
    }

    @Test
    fun sessionFailureIsMappedToActionableMessage() {
        val localized = "Refresh SRM and open a manager session to manage packages."
        val mapped = mapWebUiCommandResult(
            CommandResult(1, "", ManagerController.SESSION_REQUIRED_ERROR),
            localized,
        )
        assertEquals(localized, mapped.stderr)
        assertEquals(1, mapped.exit)
        val other = mapWebUiCommandResult(CommandResult(1, "", "permission denied"), localized)
        assertEquals("permission denied", other.stderr)
    }

    @Test
    fun localPageCanUseBridge() {
        val context = RuntimeEnvironment.getApplication()
        val gateway = RecordingGateway()
        val controller = ManagerController(ManagerRepository(gateway))
        val webView = WebView(context)
        webView.loadUrl("https://phantomsu.local/")
        val bridge = ModuleWebUiBridge(context, webView, controller, "zygisksu", null)

        val info = bridge.moduleInfo()
        assertTrue(info.contains("\"id\":\"zygisksu\""))
        assertTrue(info.contains("\"name\":\"zygisksu\""))
        controller.dispose()
    }
}
