package com.srm.manager.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ServiceStateTest {

    @Test
    fun okReplyMeansReady() {
        val state = ServiceClassifier.classify(CommandResult(0, "OK pong uid=2000 sessions=0\n", ""))
        assertEquals(ServiceState.READY, state)
    }

    @Test
    fun cannotConnectMeansDown() {
        val state = ServiceClassifier.classify(CommandResult(1, "", "srm: cannot connect to srmd\n"))
        assertEquals(ServiceState.DOWN, state)
    }

    @Test
    fun missingBinaryMeansDown() {
        assertEquals(
            ServiceState.DOWN,
            ServiceClassifier.classify(CommandResult(127, "", "sh: /data/local/tmp/srm/srm: not found")),
        )
    }

    /** A refusal is the daemon answering: it must not be shown as "service down". */
    @Test
    fun daemonRefusalKeepsServiceReady() {
        val state = ServiceClassifier.classify(
            CommandResult(1, "ERR module actions need an authorized session (SRM_SESSION)\n", ""),
        )
        assertEquals(ServiceState.READY, state)
    }

    /** The CLI reports a refusal on stderr; it must not read as "service down". */
    @Test
    fun stderrRefusalKeepsServiceReady() {
        val state = ServiceClassifier.classify(CommandResult(1, "", "srm: ERR no such session"))
        assertEquals(ServiceState.READY, state)
    }

    /** The CLI strips the OK prefix and exits 0 on success. */
    @Test
    fun clientStyleSuccessIsReady() {
        val state = ServiceClassifier.classify(CommandResult(0, "count=1 m3probe:enabled:1.0 ", ""))
        assertEquals(ServiceState.READY, state)
    }

    @Test
    fun authFailureIsItsOwnState() {
        assertEquals(
            ServiceState.DENIED,
            ServiceClassifier.classify(CommandResult(1, "", "srm: authentication failed")),
        )
    }

    @Test
    fun directGatewayFailureIsItsOwnState() {
        assertEquals(
            ServiceState.GATEWAY_UNAVAILABLE,
            ServiceClassifier.classify(CommandResult(69, "", "PhantomSU direct root gateway is not installed")),
        )
    }

    @Test
    fun serviceDownSnapshotHasHeadline() {
        val snapshot = ManagerSnapshot(service = ServiceState.DOWN)
        assertTrue(snapshot.serviceDown)
        assertEquals("Root service not running", ServiceText.headline(snapshot.service))
        assertTrue(ServiceText.detail(ServiceState.DOWN, "").contains("srmd is not listening"))
    }

    @Test
    fun settingsRoundTrip() {
        val settings = ManagerSettings(useDirectGateway = false, autoCloseMinutes = 12, auditRetentionDays = 30)
        val decoded = SettingsCodec.decode(SettingsCodec.encode(settings))
        assertEquals(settings, decoded)
    }

    @Test
    fun settingsDefaultsAndClamps() {
        assertEquals(ManagerSettings(), SettingsCodec.decode(emptyMap()))
        val clamped = SettingsCodec.decode(
            mapOf(
                SettingsCodec.KEY_AUTO_CLOSE_MINUTES to "9999",
                SettingsCodec.KEY_AUDIT_RETENTION_DAYS to "0",
                SettingsCodec.KEY_USE_DIRECT_GATEWAY to "not-a-bool",
            ),
        )
        assertEquals(120, clamped.autoCloseMinutes)
        assertEquals(1, clamped.auditRetentionDays)
        assertEquals(ManagerSettings().useDirectGateway, clamped.useDirectGateway)
    }
}
