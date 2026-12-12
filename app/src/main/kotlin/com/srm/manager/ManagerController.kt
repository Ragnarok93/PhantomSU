package com.srm.manager

import com.srm.manager.data.CommandResult
import com.srm.manager.data.ManagerRepository
import com.srm.manager.data.ManagerSnapshot
import com.srm.manager.data.ServiceClassifier
import com.srm.manager.data.ServiceState
import com.srm.manager.data.ServiceText
import java.io.ByteArrayOutputStream
import java.io.InputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible

private const val MAX_PACKAGE_BYTES = 16 * 1024 * 1024

data class UiState(
    val snapshot: ManagerSnapshot = ManagerSnapshot(),
    val busy: Boolean = false,
    val message: String? = null,
    val sessionId: Long? = null,
    val sessionPkg: String = "com.phantomsu.app",
)

class ManagerController(
    private val repository: ManagerRepository,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    /**
     * Re-reads the pages. A stopped root service is started first, so the Retry
     * control does something instead of repeating a ping that cannot connect.
     */
    fun refresh() = runOperation {
        refreshSnapshot()
        _state.value.snapshot.startNote?.let { showMessage(it) }
    }

    fun dispose() = scope.cancel()

    private suspend fun refreshSnapshot() {
        val snapshot = repository.refresh(_state.value.sessionId, _state.value.sessionPkg)
        _state.value = _state.value.copy(snapshot = snapshot, sessionId = snapshot.moduleSessionId)
    }

    private val actorUid: Int get() = _state.value.snapshot.actorUid

    fun grant(uid: Int, pkg: String) = act("grant") { repository.grant(uid, pkg, actorUid) }

    fun deny(uid: Int, pkg: String) = act("deny") { repository.deny(uid, pkg, actorUid) }

    fun revoke(uid: Int) = act("revoke") { repository.revoke(uid, actorUid) }

    /** Answers a waiting request: "once", seconds as text, or "" for a permanent grant. */
    fun approve(id: Int, spec: String) = act("approve") { repository.approve(id, spec) }

    fun reject(id: Int) = act("reject") { repository.reject(id) }

    /** Lifts a deny veto, which brings back any unexpired grant below it. */
    fun undeny(pkg: String) = act("undeny") { repository.undeny(pkg) }

    fun openSession() = runOperation {
        val pkg = _state.value.sessionPkg
        val (id, result) = repository.openSession(pkg)
        val message = if (id != null) "Session $id opened for $pkg" else describe(result)
        _state.value = _state.value.copy(sessionId = id ?: _state.value.sessionId, message = message)
        refreshSnapshot()
    }

    fun closeSession(id: Long) = act("Close session") { repository.closeSession(id) }

    fun setModuleEnabled(id: String, enable: Boolean) {
        val session = packageSession() ?: return
        act(if (enable) "enable $id" else "disable $id") { repository.setModuleEnabled(session, id, enable) }
    }

    fun removeModule(id: String) {
        val session = packageSession() ?: return
        act("remove $id") { repository.removeModule(session, id, immediate = true) }
    }

    fun installModule(openStream: () -> InputStream?) {
        val session = packageSession() ?: return
        act("Install package") {
            val bytes = runInterruptible(Dispatchers.IO) {
                checkNotNull(openStream()) { "Could not open the selected file." }.use { input ->
                    val output = ByteArrayOutputStream()
                    val buffer = ByteArray(8192)
                    var count = input.read(buffer)
                    while (count != -1) {
                        require(output.size() + count <= MAX_PACKAGE_BYTES) { "Packages must be 16 MiB or smaller." }
                        output.write(buffer, 0, count)
                        count = input.read(buffer)
                    }
                    output.toByteArray()
                }
            }
            repository.installModuleZip(session, bytes)
        }
    }

    private fun packageSession(): Long? {
        val state = _state.value
        if (state.snapshot.serviceDown || state.snapshot.moduleError != null || state.sessionId == null) {
            showMessage("Refresh SRM and open a manager session to manage packages.")
            return null
        }
        return state.sessionId
    }

    fun consumeMessage() {
        _state.value = _state.value.copy(message = null)
    }

    private fun showMessage(message: String) {
        _state.value = _state.value.copy(message = message)
    }

    /** Human summary of one command; the srm client signals status by exit code. */
    private fun describe(result: CommandResult, label: String? = null): String {
        val detail = result.stdout.trim().lineSequence().firstOrNull()?.trim().orEmpty()
        if (result.exit == 0) {
            return if (label != null) {
                if (detail.isEmpty()) "$label ok" else "$label ok: $detail"
            } else {
                detail
            }
        }
        val state = ServiceClassifier.classify(result)
        if (state == ServiceState.GATEWAY_UNAVAILABLE || state == ServiceState.DENIED) return ServiceText.headline(state)
        val reason = detail.ifEmpty { result.stderr.trim() }
            .ifBlank { "Exit code ${result.exit}" }
        return if (label != null) "$label failed: $reason" else reason
    }

    private fun act(label: String, block: suspend () -> CommandResult) {
        runOperation {
            showMessage(describe(block(), label))
            refreshSnapshot()
        }
    }

    private fun runOperation(block: suspend () -> Unit) {
        if (_state.value.busy) return
        _state.value = _state.value.copy(busy = true)
        scope.launch {
            try {
                block()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                showMessage(failure.message ?: "The requested operation failed.")
            } finally {
                _state.value = _state.value.copy(busy = false)
            }
        }
    }
}
