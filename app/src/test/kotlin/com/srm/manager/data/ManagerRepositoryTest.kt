package com.srm.manager.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ManagerRepositoryTest {
    @Test
    fun inventoryIsAvailableEvenWhenSrmIsDown() = runBlocking {
        val gateway = FakeGateway().apply {
            ping = CommandResult(1, "", "cannot connect")
            inventory = CommandResult(0, "zeta 512 0 - Live 0x0\nalpha 512 0 - Live 0x0\n", "")
        }

        val snapshot = ManagerRepository(gateway).refresh()

        assertEquals(ServiceState.DOWN, snapshot.service)
        assertEquals("4.19.113-test", snapshot.kernel.release)
        assertEquals(listOf("alpha", "zeta"), snapshot.kernel.modules)
    }

    @Test
    fun emptyInventoryAndUnreadableInventoryAreDistinct() = runBlocking {
        val gateway = FakeGateway()
        val repository = ManagerRepository(gateway)
        assertEquals(emptyList<String>(), repository.refresh().kernel.modules)

        gateway.inventory = CommandResult(1, "", "Permission denied")
        assertNull(repository.refresh().kernel.modules)
    }

    @Test
    fun expiredSessionCannotReadRegistryAndAnOwnedSessionCanBeAdopted() = runBlocking {
        val gateway = FakeGateway()
        val repository = ManagerRepository(gateway)
        gateway.sessions = CommandResult(0, "count=2 4:10001:com.phantomsu.app 5:2000:com.example.other", "")
        assertNull(repository.refresh(moduleSessionId = 3).moduleSessionId)
        assertEquals(emptyList<Long>(), gateway.moduleReads)

        gateway.sessions = CommandResult(0, "count=3 4:10001:com.phantomsu.app 5:2000:com.example.other 6:2000:com.phantomsu.app", "")
        assertEquals(6L, repository.refresh(moduleSessionId = 3).moduleSessionId)
        assertEquals(listOf(6L), gateway.moduleReads)
    }

    @Test
    fun unreadableRegistryKeepsItsError() = runBlocking {
        val gateway = FakeGateway().apply {
            sessions = CommandResult(0, "count=1 6:2000:com.phantomsu.app", "")
            modules = CommandResult(1, "", "ERR session expired")
        }

        val snapshot = ManagerRepository(gateway).refresh()

        assertEquals("ERR session expired", snapshot.moduleError)
        assertEquals(emptyList<ModuleInfo>(), snapshot.modules)
    }

    @Test
    fun failedSessionReportDoesNotDisplayLivePid() = runBlocking {
        val gateway = FakeGateway().apply {
            sessionReply = CommandResult(1, "live=1 pid=123 client_uid=0", "failed")
        }
        val snapshot = ManagerRepository(gateway).refresh()
        assertEquals(SessionReportState.UNAVAILABLE, snapshot.sessionReportState)
        assertEquals(false, snapshot.sessionLive)
        assertEquals("", snapshot.sessionPid)
    }

    @Test
    fun failedRefreshReplacesPreviouslyLiveSnapshot() = runBlocking {
        val gateway = FakeGateway().apply {
            sessionReply = CommandResult(0, "live=1 pid=123 client_uid=0", "")
        }
        val repository = ManagerRepository(gateway)
        assertEquals(true, repository.refresh().sessionLive)
        gateway.readFailure = IllegalStateException("read failed")
        val failed = repository.refresh()
        assertEquals(ServiceState.REFRESH_FAILED, failed.service)
        assertEquals(SessionReportState.UNAVAILABLE, failed.sessionReportState)
        assertEquals(false, failed.sessionLive)
        assertEquals("", failed.sessionPid)
        assertNull(failed.moduleSessionId)
        gateway.readFailure = null
        assertEquals(true, repository.refresh().sessionLive)
    }

    @Test
    fun refreshCancellationPropagates() = runBlocking {
        val cancellation = CancellationException("cancelled")
        val gateway = FakeGateway().apply { readFailure = cancellation }
        assertEquals(cancellation, runCatching { ManagerRepository(gateway).refresh() }.exceptionOrNull())
    }

    private class FakeGateway : SrmGateway {
        override val available = true
        var ping = CommandResult(0, "pong uid=2000", "")
        var readFailure: Exception? = null
        var sessionReply = CommandResult(0, "live=0", "")
        var sessions = CommandResult(0, "count=0", "")
        var inventory = CommandResult(0, "", "")
        var modules = CommandResult(0, "count=0", "")
        val moduleReads = mutableListOf<Long>()

        override suspend fun srm(session: Long?, vararg args: String): CommandResult = when (args.first()) {
            "ping" -> { readFailure?.let { throw it }; ping }
            "sessions" -> sessions
            "modules" -> {
                moduleReads.add(checkNotNull(session))
                modules
            }
            else -> CommandResult(0, "", "")
        }

        override suspend fun shell(script: String, stdin: String?): CommandResult = when (script) {
            "uname -r" -> CommandResult(0, "4.19.113-test\n", "")
            "cat /proc/modules" -> inventory
            "sh /data/local/tmp/srm/gateway.sh session" -> sessionReply
            else -> CommandResult(0, "", "")
        }
    }
}
