package com.srm.manager

import com.srm.manager.data.CommandResult
import com.srm.manager.data.ManagerRepository
import com.srm.manager.data.ManagerSnapshot
import com.srm.manager.data.ModuleDetail
import com.srm.manager.data.ModuleZipValidator
import com.srm.manager.data.ServiceClassifier
import com.srm.manager.data.ServiceState
import com.srm.manager.data.ServiceText
import com.srm.manager.data.ShortcutConfirmResult
import com.srm.manager.data.ShortcutRequest
import com.srm.manager.data.SrmFormat
import com.srm.manager.data.confirmShortcutRequest
import com.srm.manager.data.WebrootAsset
import java.io.ByteArrayOutputStream
import java.io.InputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext

data class UiState(
    val snapshot: ManagerSnapshot = ManagerSnapshot(),
    val busy: Boolean = false,
    val message: String? = null,
    val sessionId: Long? = null,
    val sessionPkg: String = "com.phantomsu.app",
    val webUiModule: String? = null,
    val webUiHtml: String? = null,
    val webUiError: String? = null,
    val webUiFullScreen: Boolean = false,
    val webUiInsets: Boolean = true,
    val actionModule: String? = null,
    val actionOutput: String? = null,
    val actionExit: Int? = null,
    val actionRunning: Boolean = false,
    val actionError: String? = null,
    /** Transient launcher shortcut review. It never triggers work by itself. */
    val shortcutRequest: ShortcutRequest? = null,
)

class ManagerController(
    private val repository: ManagerRepository,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()
    private var refreshQueued = false
    private var activeJob: Job? = null

    /**
     * Re-reads the pages. A stopped root service is started first, so the Retry
     * control does something instead of repeating a ping that cannot connect.
     * A refresh requested while an operation is busy runs once that operation
     * finishes instead of being dropped.
     */
    fun refresh() {
        if (_state.value.busy) {
            refreshQueued = true
            return
        }
        runOperation {
            refreshSnapshot()
            val snapshot = _state.value.snapshot
            if (snapshot.service == com.srm.manager.data.ServiceState.READY) ensureManagerSession()
            val current = _state.value.snapshot
            val failureNote = current.startNote
                ?: current.serviceDetail.takeIf {
                    current.service != com.srm.manager.data.ServiceState.READY && it.isNotBlank()
                }
            failureNote?.let { showMessage(it) }
        }
    }

    /**
     * srmd only counts a session after `srm open`; the live GhostLock route
     * alone leaves ping at sessions=0. Register the manager's own session once
     * the route is live: self-grant the gateway's pseudo-package (uid 2000) and
     * open a real srmd session for it, then reload the snapshot. A later refresh
     * adopts an existing session through refreshSnapshot(), so no duplicate is
     * opened and a new one is made only after the old one closed or expired.
     */
    private suspend fun ensureManagerSession() {
        val state = _state.value
        val snapshot = state.snapshot
        if (snapshot.serviceDown || !snapshot.sessionLive || state.sessionId != null) return
        val actor = snapshot.actorUid
        if (actor < 0) return
        // Refresh must not write a new policy decision for the Manager's own
        // pseudo-package when an allow rule already exists (for example after
        // provider reconnect). Only create the self rule when it is absent.
        if (snapshot.policy.none { it.uid == actor && it.pkg == state.sessionPkg && it.allow }) {
            repository.grant(actor, state.sessionPkg, actor)
        }
        val (id, _) = repository.openSession(state.sessionPkg)
        if (id != null) {
            _state.value = _state.value.copy(sessionId = id)
            refreshSnapshot()
        }
    }

    fun dispose() = scope.cancel()

    private suspend fun refreshSnapshot() {
        val snapshot = repository.refresh(_state.value.sessionId, _state.value.sessionPkg)
        _state.value = _state.value.copy(snapshot = snapshot, sessionId = snapshot.moduleSessionId)
    }

    private val actorUid: Int get() = _state.value.snapshot.actorUid

    fun grant(uid: Int, pkg: String, onResult: ((CommandResult?, Throwable?) -> Unit)? = null) =
        act("grant", onResult) { repository.grant(uid, pkg, actorUid) }

    fun deny(uid: Int, pkg: String, onResult: ((CommandResult?, Throwable?) -> Unit)? = null) =
        act("deny", onResult) { repository.deny(uid, pkg, actorUid) }

    fun revoke(uid: Int, onResult: ((CommandResult?, Throwable?) -> Unit)? = null) =
        act("revoke", onResult) { repository.revoke(uid, actorUid) }

    /** Answers a waiting request: "once", seconds as text, or "" for a permanent grant. */
    fun approve(id: Int, spec: String, onResult: ((CommandResult?, Throwable?) -> Unit)? = null) =
        act("approve", onResult) { repository.approve(id, spec) }

    fun reject(id: Int, onResult: ((CommandResult?, Throwable?) -> Unit)? = null) =
        act("reject", onResult) { repository.reject(id) }

    /** Lifts a deny veto, which brings back any unexpired grant below it. */
    fun undeny(pkg: String, onResult: ((CommandResult?, Throwable?) -> Unit)? = null) =
        act("undeny", onResult) { repository.undeny(pkg) }

    fun openSession() = runOperation {
        val pkg = _state.value.sessionPkg
        val (id, result) = repository.openSession(pkg)
        val message = if (id != null) "Session $id opened for $pkg" else describe(result)
        _state.value = _state.value.copy(sessionId = id ?: _state.value.sessionId, message = message)
        refreshSnapshot()
    }

    fun closeSession(id: Long) = act("Close session") { repository.closeSession(id) }

    /**
     * Sets the device SELinux mode through the root service ("permissive" or
     * "enforcing"). The message reports the mode the device answers with after
     * the attempt, so a refused write cannot look like a success.
     */
    fun setSelinux(mode: String) = act("SELinux $mode") {
        repository.selinux(_state.value.sessionId, mode)
    }

    /** Starts the read-only BPF trace diagnostic; the helper runs until stopped. */
    fun startBpfDiag() = act("BPF trace start") { repository.bpfDiag("start") }

    /** Stops the BPF trace diagnostic and waits for its kernel objects to close. */
    fun stopBpfDiag() = act("BPF trace stop") { repository.bpfDiag("stop") }

    /** Runs a jailbreak capability action (`overlay` or `adb-root`, with `on` or `off`). */
    fun jailbreak(action: String, option: String?, label: String) =
        act(label) { repository.jailbreak(action, option) }

    /**
     * Drives real Zygisk injection through srmd's KernelSU-Next late-load path:
     * effective-permissive policy (zygote included) + module overlay + provider
     * late-load.sh, then verifies the provider reports zygote64 injected.
     */
    fun startZygiskInjection() = act("Zygisk start") {
        repository.startZygiskInjection(_state.value.sessionId, _state.value.sessionPkg)
    }

    fun stopZygiskInjection() = act("Zygisk stop") {
        repository.stopZygiskInjection()
    }

    fun setZygiskUmount(pkg: String, enabled: Boolean) = act(if (enabled) "Umount $pkg" else "Mount $pkg") {
        repository.setZygiskUmount(pkg, enabled)
    }

    fun setModuleEnabled(id: String, enable: Boolean) {
        val session = packageSession() ?: return
        act(if (enable) "enable $id" else "disable $id") { repository.setModuleEnabled(session, id, enable) }
    }

    /** KernelSU-Next uninstall semantics: mark for removal, restorable until the next sweep. */
    fun removeModule(id: String) {
        val session = packageSession() ?: return
        act("remove $id") { repository.removeModule(session, id, immediate = false) }
    }

    /** Undoes a pending removal marker before srmd sweeps it. */
    fun restoreModule(id: String) {
        val session = packageSession() ?: return
        act("restore $id") { repository.restoreModule(session, id) }
    }

    /** Runs action.sh on demand and opens a full-screen output screen. */
    fun runModuleAction(id: String) {
        val session = packageSession() ?: return
        runOperation {
            _state.value = _state.value.copy(
                actionModule = id,
                actionOutput = null,
                actionExit = null,
                actionRunning = true,
                actionError = null,
            )
            val result = repository.runModuleAction(session, id)
            val ok = result.exit == 0
            val rc = Regex("""(?:^|\s)rc=(-?\d+)""").find(result.stdout)?.groupValues?.get(1)?.toIntOrNull()
                ?: result.exit
            val logPath = Regex("""(?:^|\s)log=(\S+)""").find(result.stdout)?.groupValues?.get(1)
            val log = if (ok && logPath != null) repository.readActionLog(logPath) else null
            val output = buildString {
                if (log?.exit == 0 && log.stdout.isNotEmpty()) append(log.stdout)
                else if (result.stdout.isNotBlank()) append(result.stdout)
                if (result.stderr.isNotBlank()) {
                    if (isNotEmpty()) append('\n')
                    append(result.stderr)
                }
                if (isEmpty()) append(if (ok) "Action finished with no output." else "Action failed.")
            }
            _state.value = _state.value.copy(
                actionOutput = output,
                actionExit = if (ok) rc else result.exit,
                actionRunning = false,
                actionError = if (ok) null else describe(result, "action $id"),
            )
            refreshSnapshot()
        }
    }

    fun closeModuleAction() {
        _state.value = _state.value.copy(
            actionModule = null,
            actionOutput = null,
            actionExit = null,
            actionRunning = false,
            actionError = null,
        )
    }

    /** Stores a shortcut review request only; opening a shortcut never executes an action. */
    fun requestShortcut(request: ShortcutRequest) {
        _state.value = _state.value.copy(shortcutRequest = request)
    }

    fun dismissShortcut() {
        _state.value = _state.value.copy(shortcutRequest = null)
    }

    /** Rechecks lock-independent state, identity and availability, then opens the reviewed target. */
    fun confirmShortcut() {
        val state = _state.value
        when (val result = confirmShortcutRequest(state.shortcutRequest, state.snapshot, state.sessionId)) {
            is ShortcutConfirmResult.Refuse -> showMessage(result.reason)
            is ShortcutConfirmResult.Execute -> {
                _state.value = _state.value.copy(shortcutRequest = null)
                when (result.kind) {
                    com.srm.manager.data.ShortcutKind.WEBUI -> openModuleWebUI(result.moduleId)
                    com.srm.manager.data.ShortcutKind.ACTION -> runModuleAction(result.moduleId)
                }
            }
        }
    }

    /** Loads webroot/index.html on demand for the full-screen WebUI screen. */
    fun openModuleWebUI(id: String) = runOperation {
        val session = packageSession() ?: return@runOperation
        val result = repository.moduleWebroot(session, id, "index.html")
        if (result.exit == 0) {
            _state.value = _state.value.copy(
                webUiModule = id,
                webUiHtml = result.stdout,
                webUiError = null,
                webUiFullScreen = false,
            )
        } else {
            _state.value = _state.value.copy(
                webUiModule = id,
                webUiHtml = null,
                webUiError = describe(result, "webroot"),
                webUiFullScreen = false,
            )
        }
    }

    fun closeModuleWebUI() {
        _state.value = _state.value.copy(
            webUiModule = null,
            webUiHtml = null,
            webUiError = null,
            webUiFullScreen = false,
        )
    }

    fun setModuleWebUiFullScreen(enabled: Boolean) {
        _state.value = _state.value.copy(webUiFullScreen = enabled)
    }

    fun setModuleWebUiInsets(enabled: Boolean) {
        _state.value = _state.value.copy(webUiInsets = enabled)
    }

    /** Reads one module's metadata for the WebUI bridge's `moduleInfo()` call. */
    suspend fun moduleDetail(id: String): ModuleDetail? {
        val session = _state.value.sessionId ?: return null
        val result = repository.moduleInfo(session, id)
        return if (result.exit == 0) SrmFormat.parseModuleInfo(result.stdout) else null
    }

    /**
     * Runs one module WebUI command. The manager session must be open and the
     * named WebUI must still be the one on screen; enabled/remove checks mirror
     * the Module card's icon state.
     */
    suspend fun execModuleWebUi(id: String, command: String, options: String?): CommandResult {
        val state = _state.value
        val session = state.sessionId
        if (state.snapshot.serviceDown || state.snapshot.moduleError != null || session == null) {
            return CommandResult(1, "", "no manager session")
        }
        if (state.webUiModule != id) return CommandResult(1, "", "WebUI is not open")
        val module = state.snapshot.modules.find { it.id == id }
        if (module != null && (!module.enabled || module.removePending)) {
            return CommandResult(1, "", "module is not enabled")
        }
        return repository.moduleWebUiExec(state.sessionPkg, command, options)
    }

    /**
     * Fetches one relative WebView asset (script, style, image, fetch/XHR) for
     * the open WebUI dialog. Runs on the WebView interceptor thread and does
     * not touch the busy flag or the visible message.
     */
    suspend fun fetchModuleWebrootAsset(id: String, path: String): WebrootAsset {
        val state = _state.value
        val session = state.sessionId
        if (state.snapshot.serviceDown || state.snapshot.moduleError != null || session == null) {
            return WebrootAsset.failure("no manager session")
        }
        return repository.moduleWebrootBytes(session, id, path)
    }

    fun installModule(openStream: () -> InputStream?) = installModules(listOf(openStream))

    /**
     * Installs selected packages one at a time in selection order. Each stream
     * is reopened for validation and upload so large archives stay bounded and a
     * failed item does not stop later items; installed configuration is only
     * replaced by the existing installer after a successful item.
     */
    fun installModules(openStreams: List<() -> InputStream?>) {
        if (openStreams.isEmpty()) return
        val session = packageSession() ?: return
        runOperation {
            val outcomes = mutableListOf<String>()
            for ((index, open) in openStreams.withIndex()) {
                currentCoroutineContext().ensureActive()
                val label = "Package ${index + 1}"
                val result = try {
                    withContext(Dispatchers.IO) {
                        val validationError = checkNotNull(open()) { "Could not open the selected file." }.use { input ->
                            ModuleZipValidator.validate(input)
                        }
                        if (validationError != null) {
                            CommandResult(1, "", validationError)
                        } else {
                            checkNotNull(open()) { "Could not reopen the selected file." }.use { input ->
                                repository.installModuleZip(session, input)
                            }
                        }
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    CommandResult(1, "", failure.message ?: "Could not read the selected file.")
                }
                outcomes += if (result.exit == 0) {
                    "$label: installed"
                } else {
                    "$label failed: " + result.stderr.trim().ifBlank { result.stdout.trim().ifBlank { describe(result) } }
                }
                if (!_state.value.snapshot.serviceDown) refreshSnapshot()
            }
            val summary = outcomes.joinToString(" · ")
            val failed = outcomes.count { it.contains(" failed: ") }
            showMessage(if (failed == 0) summary else "$failed failed · $summary")
        }
    }

    /**
     * Installs one downloaded repository ZIP. The file cleanup and [onFinished]
     * callback run on every path, including a busy controller, a missing
     * session, validation failure and cancellation, so no temporary archive is
     * left behind and the repository UI cannot stay stuck in a busy state.
     */
    fun installRepositoryModule(
        openStream: () -> InputStream?,
        cleanup: () -> Unit,
        label: String,
        onFinished: (Boolean, String) -> Unit,
    ) {
        if (_state.value.busy) {
            runCatching(cleanup)
            onFinished(false, "Another operation is running. Try again.")
            return
        }
        val state = _state.value
        if (state.snapshot.serviceDown || state.snapshot.moduleError != null || state.sessionId == null) {
            runCatching(cleanup)
            onFinished(false, "Refresh SRM and open a manager session to manage packages.")
            return
        }
        val session = state.sessionId
        runOperation {
            var ok = false
            var detail = ""
            try {
                withContext(Dispatchers.IO) {
                    val validationError = checkNotNull(openStream()) {
                        "Could not open the downloaded package."
                    }.use { input -> ModuleZipValidator.validate(input) }
                    if (validationError != null) {
                        detail = "$label failed: $validationError"
                    } else {
                        val result = checkNotNull(openStream()) {
                            "Could not reopen the downloaded package."
                        }.use { input -> repository.installModuleZip(session, input) }
                        ok = result.exit == 0
                        detail = if (ok) {
                            "$label: installed"
                        } else {
                            "$label failed: " + result.stderr.trim().ifBlank {
                                result.stdout.trim().ifBlank { describe(result) }
                            }
                        }
                    }
                }
                if (ok && !_state.value.snapshot.serviceDown) {
                    try {
                        refreshSnapshot()
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        // The install succeeded; a follow-up read failure must not flip the result.
                    }
                }
            } catch (cancelled: CancellationException) {
                detail = "$label failed: cancelled"
                throw cancelled
            } catch (failure: Exception) {
                detail = "$label failed: " + (failure.message ?: "Could not read the downloaded package.")
            } finally {
                runCatching(cleanup)
                if (detail.isBlank()) detail = if (ok) "$label: installed" else "$label failed"
                onFinished(ok, detail)
            }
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

    fun cancelOperation() {
        val job = activeJob ?: return
        showMessage("Cancelling operation…")
        job.cancel()
    }

    fun consumeMessage() {
        _state.value = _state.value.copy(message = null)
    }

    /** Shows a local, non-backend notice such as a rejected stale review. */
    fun inform(message: String) = showMessage(message)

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
        if (state != ServiceState.READY && state != ServiceState.DOWN) return ServiceText.headline(state)
        val reason = detail.ifEmpty { result.stderr.trim() }
            .ifBlank { "Exit code ${result.exit}" }
        return if (label != null) "$label failed: $reason" else reason
    }

    private fun act(
        label: String,
        onResult: ((CommandResult?, Throwable?) -> Unit)? = null,
        block: suspend () -> CommandResult,
    ) {
        if (_state.value.busy) {
            showMessage("Another operation is running. Wait for it to finish or cancel it.")
            onResult?.invoke(null, IllegalStateException("Another operation is running."))
            return
        }
        runOperation {
            var result: CommandResult? = null
            var failure: Throwable? = null
            try {
                result = block()
                showMessage(describe(result, label))
                refreshSnapshot()
            } catch (cancelled: CancellationException) {
                failure = cancelled
                throw cancelled
            } catch (error: Exception) {
                failure = error
                throw error
            } finally {
                onResult?.invoke(result, failure)
            }
        }
    }

    private fun runOperation(block: suspend () -> Unit) {
        if (_state.value.busy) {
            showMessage("Another operation is running. Wait for it to finish or cancel it.")
            return
        }
        _state.value = _state.value.copy(busy = true)
        activeJob = scope.launch {
            try {
                block()
            } catch (cancelled: CancellationException) {
                if (_state.value.actionModule != null) {
                    _state.value = _state.value.copy(
                        actionRunning = false,
                        actionError = "Action cancelled.",
                    )
                }
                showMessage("Operation cancelled.")
                throw cancelled
            } catch (failure: Exception) {
                val message = failure.message ?: "The requested operation failed."
                showMessage(message)
                if (_state.value.actionModule != null) {
                    _state.value = _state.value.copy(
                        actionRunning = false,
                        actionError = message,
                    )
                }
            } finally {
                activeJob = null
                _state.value = _state.value.copy(busy = false)
                if (refreshQueued) {
                    refreshQueued = false
                    refresh()
                }
            }
        }
    }
}
