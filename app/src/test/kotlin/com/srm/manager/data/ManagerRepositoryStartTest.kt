package com.srm.manager.data

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A stopped daemon must be started by the read path, not shown as a dead button.
 *
 * Measured on the S20+ after a reboot: every Manager command answered
 * `srm: cannot connect to srmd: Connection refused`, the page said "Root service
 * not running", and Retry re-sent the same ping, so nothing changed. srmd runs
 * as the shell uid, so the Shizuku shell can start it; these tests pin that the
 * repository issues the proven start line and re-reads the state after it.
 */
class ManagerRepositoryStartTest {

    private class FakeGateway(
        private val startSucceeds: Boolean,
    ) : SrmGateway {
        val commands = mutableListOf<String>()
        var started = false

        override val available: Boolean = true

        override suspend fun srm(session: Long?, vararg args: String): CommandResult {
            val op = args.firstOrNull().orEmpty()
            if (op == "ping") {
                return if (started) {
                    CommandResult(0, "pong uid=2000 sessions=0\n", "")
                } else {
                    CommandResult(1, "", "srm: cannot connect to srmd: Connection refused")
                }
            }
            return CommandResult(0, "OK\n", "")
        }

        override suspend fun shell(script: String, stdin: String?): CommandResult {
            commands += script
            return when {
                script.contains("./srmd --root-exec") -> {
                    started = startSucceeds
                    if (startSucceeds) {
                        CommandResult(0, "started pid=4242\n", "")
                    } else {
                        CommandResult(3, "", "srmd did not start\nbind: Address already in use")
                    }
                }
                script.contains("uname -r") -> CommandResult(0, "4.19.113-27095354\n", "")
                script.contains("/proc/modules") -> CommandResult(0, "", "")
                else -> CommandResult(0, "", "")
            }
        }
    }

    @Test
    fun stoppedServiceIsStartedAndThenReadable() = runBlocking {
        val gateway = FakeGateway(startSucceeds = true)
        val snapshot = ManagerRepository(gateway).refresh(startService = true)

        assertTrue("the repository must issue the start command", gateway.started)
        assertEquals(ServiceState.READY, snapshot.service)
        assertEquals("started pid=4242", snapshot.startNote)
        assertTrue(snapshot.serviceDetail.isEmpty())
    }

    @Test
    fun failedStartIsReportedAndStillDown() = runBlocking {
        val gateway = FakeGateway(startSucceeds = false)
        val snapshot = ManagerRepository(gateway).refresh(startService = true)

        assertEquals(ServiceState.DOWN, snapshot.service)
        assertTrue(snapshot.startNote.orEmpty().startsWith("Start failed: "))
        assertTrue(snapshot.serviceDetail.contains("srmd did not start"))
    }

    @Test
    fun harnessDeploymentFailureStopsBeforeServiceStart() = runBlocking {
        val gateway = FakeGateway(startSucceeds = true)
        val harness = object : HarnessInstaller {
            override suspend fun ensureDeployed(gateway: SrmGateway): CommandResult =
                CommandResult(1, "", "harness deploy failed: disk full")
        }
        val snapshot = ManagerRepository(gateway, harness = harness).refresh(startService = true)

        assertEquals(ServiceState.GATEWAY_UNAVAILABLE, snapshot.service)
        assertTrue(snapshot.serviceDetail.contains("disk full"))
        assertTrue(gateway.commands.none { it.contains("./srmd --root-exec") })
    }

    /** The start line is the one proven on the device, not a second code path. */
    @Test
    fun startCommandIsTheProvenColdStartLine() = runBlocking {
        val gateway = FakeGateway(startSucceeds = false)
        ManagerRepository(gateway).refresh(startService = true)
        val script = gateway.commands.first { it.contains("./srmd --root-exec") }

        assertTrue(script.contains("cd /data/local/tmp/srm"))
        assertTrue(script.contains("setsid /system/bin/env -i /system/bin/sh -c"))
        assertTrue(script.contains("--root-exec /data/local/tmp/gl/a55_root_client"))
        // App peers in older targetSdk domains (for example untrusted_app_27)
        // are denied the unix-socket connect; the device uses loopback TCP.
        assertTrue(script.contains("--tcp 0"))
        assertTrue(script.contains("--boot-hook /data/local/tmp/srm/boot_hook.sh"))
        assertTrue(script.contains("--boot-pfd /data/local/tmp/srm/pfd"))
        assertTrue("the start waits for a ping before it reports", script.contains("./srm ping"))
        assertTrue(script.contains("pgrep -x srmd"))
        assertFalse("no duplicate daemon is started", script.contains("pkill"))
    }
}
