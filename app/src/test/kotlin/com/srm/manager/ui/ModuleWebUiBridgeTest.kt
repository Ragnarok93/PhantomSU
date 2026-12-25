package com.srm.manager.ui

import android.util.Base64
import android.webkit.WebView
import com.srm.manager.ManagerController
import com.srm.manager.data.CommandResult
import com.srm.manager.data.ManagerRepository
import com.srm.manager.data.SrmGateway
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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
        assertNull(bridge.fileOutputStream())
        assertFalse(bridge.createShortcut())
        assertEquals(0, gateway.calls)
        controller.dispose()
    }

    @Test
    fun fileStreamsBufferFlushAppendAndClose() {
        val writes = mutableListOf<Triple<String, String, Boolean>>()
        val streams = WebUiFileStreams { path, base64, append ->
            writes.add(Triple(path, base64, append))
            true
        }
        val id = streams.open("/data/test.bin", false)
        assertEquals("1", id)
        assertEquals("", streams.open("", false))
        assertTrue(streams.writeByte(id, 'A'.code))
        assertTrue(streams.write(id, Base64.encodeToString("BC".toByteArray(), Base64.NO_WRAP)))
        assertTrue(writes.isEmpty())
        assertTrue(streams.flush(id))
        assertEquals(
            Triple("/data/test.bin", Base64.encodeToString("ABC".toByteArray(), Base64.NO_WRAP), false),
            writes[0],
        )
        assertTrue(streams.writeByte(id, 'D'.code))
        assertTrue(streams.close(id))
        assertEquals(2, writes.size)
        assertEquals(Triple("/data/test.bin", Base64.encodeToString("D".toByteArray(), Base64.NO_WRAP), true), writes[1])
        assertFalse(streams.writeByte(id, 65))
        assertFalse(streams.flush("999"))
        assertFalse(streams.write(id, "not base64!"))

        val appendId = streams.open("/data/append.bin", true)
        assertTrue(streams.writeByte(appendId, 1))
        assertTrue(streams.flush(appendId))
        assertTrue(writes.last().third)

        val pendingId = streams.open("/data/pending.bin", false)
        assertTrue(streams.writeByte(pendingId, 2))
        streams.closeAll()
        assertEquals("/data/pending.bin", writes.last().first)
        assertFalse(streams.flush(pendingId))
    }

    @Test
    fun shortcutLabelIsBoundedAndControlFree() {
        assertEquals("My Module", shortcutLabel("  My\u0007   Module  ", "demo"))
        assertEquals("demo", shortcutLabel("   ", "demo"))
        assertEquals(40, shortcutLabel("x".repeat(80), "demo").length)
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
