package com.srm.manager

import com.srm.manager.data.CommandResult
import com.srm.manager.data.ManagerRepository
import com.srm.manager.data.LocalPackageException
import com.srm.manager.data.InstallGateDecision
import com.srm.manager.data.ManagerSnapshot
import com.srm.manager.data.ModuleDetail
import com.srm.manager.data.ModuleReplacementGuard
import com.srm.manager.data.ModuleZipValidator
import com.srm.manager.data.PendingManagerOperation
import com.srm.manager.data.RecoveryDiagnostic
import com.srm.manager.data.ReplacementJournalStore
import com.srm.manager.data.ServiceClassifier
import com.srm.manager.data.ServiceState
import com.srm.manager.data.RiskProtectionState
import com.srm.manager.data.RootProfile
import com.srm.manager.data.ShortcutConfirmResult
import com.srm.manager.data.ShortcutRequest
import com.srm.manager.data.SrmFormat
import com.srm.manager.data.confirmShortcutRequest
import com.srm.manager.data.installResultSucceeded
import com.srm.manager.data.parseRiskProtectionStatus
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
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

data class UiState(
    val snapshot: ManagerSnapshot = ManagerSnapshot(),
    val busy: Boolean = false,
    val message: UiMessage? = null,
    val sessionId: Long? = null,
    val sessionPkg: String = "com.phantomsu.app",
    val webUiModule: String? = null,
    val webUiHtml: String? = null,
    val webUiError: UiMessage? = null,
    val webUiFullScreen: Boolean = false,
    val webUiInsets: Boolean = true,
    val actionModule: String? = null,
    val actionOutput: String? = null,
    val actionExit: Int? = null,
    val actionRunning: Boolean = false,
    val actionError: UiMessage? = null,
    /** Transient launcher shortcut review. It never triggers work by itself. */
    val shortcutRequest: ShortcutRequest? = null,
)

class ManagerController(
    private val repository: ManagerRepository,
) {
    private var replacementGuard: ModuleReplacementGuard =
        ModuleReplacementGuard(ReplacementJournalStore.inMemory())

    internal constructor(
        repository: ManagerRepository,
        replacementGuard: ModuleReplacementGuard,
    ) : this(repository) {
        this.replacementGuard = replacementGuard
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()
    private val _riskProtection = MutableStateFlow(RiskProtectionState.UNKNOWN)
    /** Actual risk-scanner switch, or UNKNOWN when it cannot be read. */
    internal val riskProtection: StateFlow<RiskProtectionState> =
        _riskProtection.asStateFlow()
    private var refreshQueued = false
    private var refreshQueuedStartService = false
    private var activeJob: Job? = null
    private var lastSafetyDiagnostic: RecoveryDiagnostic? = null
    private val sessionLock = Mutex()

    /**
     * Re-reads the pages. The root service is started only when [startService]
     * is true, after an explicit "Start root session" run; passive page loads
     * and navigation never start it. A refresh requested while an operation is
     * busy runs once that operation finishes instead of being dropped.
     */
    fun refresh(startService: Boolean = false) {
        if (_state.value.busy) {
            refreshQueued = true
            refreshQueuedStartService = refreshQueuedStartService || startService
            return
        }
        runOperation {
            refreshSnapshot(startService = startService)
            val snapshot = _state.value.snapshot
            if (snapshot.service == com.srm.manager.data.ServiceState.READY) ensureManagerSession()
            val current = _state.value.snapshot
            val failureNote = current.startNote
                ?: current.serviceDetail.takeIf {
                    current.service != com.srm.manager.data.ServiceState.READY && it.isNotBlank()
                }
            failureNote?.let { showMessage(UiMessage.Plain(it)) }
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

    private suspend fun refreshSnapshot(
        reportRecovery: Boolean = true,
        startService: Boolean = false,
    ) {
        val snapshot = repository.refresh(
            _state.value.sessionId,
            _state.value.sessionPkg,
            startService = startService,
        )
        _state.value = _state.value.copy(snapshot = snapshot, sessionId = snapshot.moduleSessionId)
        val protection = if (snapshot.service == ServiceState.READY) {
            val reply = runCatching { repository.riskProtectionStatus() }.getOrNull()
            if (reply != null && reply.exit == 0) {
                parseRiskProtectionStatus(reply.stdout)
            } else {
                RiskProtectionState.UNKNOWN
            }
        } else {
            RiskProtectionState.UNKNOWN
        }
        _riskProtection.value = protection
        if (reportRecovery) reportRecoveryState(snapshot)
    }

    private fun reportRecoveryState(snapshot: ManagerSnapshot) {
        val unavailable = snapshot.serviceDown || snapshot.moduleError != null ||
            _state.value.sessionId == null
        val diagnostic = replacementGuard.reconcile(
            installed = if (unavailable) null else snapshot.modules,
            inventoryUnavailable = unavailable,
        )
        if (diagnostic == null) {
            lastSafetyDiagnostic = null
        } else if (diagnostic != lastSafetyDiagnostic) {
            lastSafetyDiagnostic = diagnostic
            showMessage(UiMessage.Safety(diagnostic))
        }
    }

    private val actorUid: Int get() = _state.value.snapshot.actorUid

    fun grant(uid: Int, pkg: String, onResult: ((CommandResult?, Throwable?) -> Unit)? = null) =
        act(ManagerOperation.Access(AccessOperation.GRANT), onResult) { repository.grant(uid, pkg, actorUid) }

    fun deny(uid: Int, pkg: String, onResult: ((CommandResult?, Throwable?) -> Unit)? = null) =
        act(ManagerOperation.Access(AccessOperation.DENY), onResult) { repository.deny(uid, pkg, actorUid) }

    fun revoke(uid: Int, onResult: ((CommandResult?, Throwable?) -> Unit)? = null) =
        act(ManagerOperation.Access(AccessOperation.REVOKE), onResult) { repository.revoke(uid, actorUid) }

    fun setProfile(key: String, profile: RootProfile, onResult: ((CommandResult?, Throwable?) -> Unit)? = null) =
        act(ManagerOperation.Profile(key, reset = false), onResult) { repository.setProfile(key, profile) }

    fun resetProfile(key: String, onResult: ((CommandResult?, Throwable?) -> Unit)? = null) =
        act(ManagerOperation.Profile(key, reset = true), onResult) { repository.resetProfile(key) }

    /** Answers a waiting request: "once", seconds as text, or "" for a permanent grant. */
    fun approve(id: Int, spec: String, onResult: ((CommandResult?, Throwable?) -> Unit)? = null) =
        act(ManagerOperation.Access(AccessOperation.APPROVE), onResult) { repository.approve(id, spec) }

    fun reject(id: Int, onResult: ((CommandResult?, Throwable?) -> Unit)? = null) =
        act(ManagerOperation.Access(AccessOperation.REJECT), onResult) { repository.reject(id) }

    /** Lifts a deny veto, which brings back any unexpired grant below it. */
    fun undeny(pkg: String, onResult: ((CommandResult?, Throwable?) -> Unit)? = null) =
        act(ManagerOperation.Access(AccessOperation.UNDENY), onResult) { repository.undeny(pkg) }

    fun openSession() = runOperation {
        val pkg = _state.value.sessionPkg
        val (id, result) = repository.openSession(pkg)
        val message = if (id != null) UiMessage.SessionOpened(id, pkg) else outcomeMessage(result, null)
        _state.value = _state.value.copy(sessionId = id ?: _state.value.sessionId, message = message)
        refreshSnapshot()
    }

    fun closeSession(id: Long) = act(ManagerOperation.CloseSession) { repository.closeSession(id) }

    /**
     * Sets the device SELinux mode through the root service ("permissive" or
     * "enforcing"). The message reports the mode the device answers with after
     * the attempt, so a refused write cannot look like a success.
     */
    fun setSelinux(mode: String) = act(ManagerOperation.Selinux(mode)) {
        repository.selinux(_state.value.sessionId, mode)
    }

    /** Starts the read-only BPF trace diagnostic; the helper runs until stopped. */
    fun startBpfDiag() = act(ManagerOperation.Bpf(true)) { repository.bpfDiag("start") }

    /** Stops the BPF trace diagnostic and waits for its kernel objects to close. */
    fun stopBpfDiag() = act(ManagerOperation.Bpf(false)) { repository.bpfDiag("stop") }

    /** Runs a jailbreak capability action (`overlay` or `adb-root`, with `on` or `off`). */
    fun jailbreak(action: String, option: String?) {
        val jbOperation = when (action) {
            "activate" -> JailbreakOperation.ACTIVATE
            "save" -> JailbreakOperation.SAVE_POLICY
            "overlay" -> if (option == "on") JailbreakOperation.MOUNT_MODULES else JailbreakOperation.REMOVE_OVERLAY
            "adb-root" -> if (option == "on") JailbreakOperation.ADB_ROOT_ON else JailbreakOperation.ADB_ROOT_OFF
            else -> return
        }
        act(ManagerOperation.Jailbreak(jbOperation)) { repository.jailbreak(action, option) }
    }

    /**
     * Drives real Zygisk injection through srmd's KernelSU-Next late-load path:
     * effective-permissive policy (zygote included) + module overlay + provider
     * late-load.sh, then verifies the provider reports zygote64 injected.
     */
    fun startZygiskInjection() = act(ManagerOperation.Zygisk(true)) {
        repository.startZygiskInjection(_state.value.sessionId, _state.value.sessionPkg)
    }

    fun stopZygiskInjection() = act(ManagerOperation.Zygisk(false)) {
        repository.stopZygiskInjection()
    }

    /** Reloads module services through the scoped internal job and reads its final status. */
    fun softRestart() = act(ManagerOperation.SoftRestart) { repository.softRestart() }

    fun setZygiskUmount(pkg: String, enabled: Boolean) = act(
        if (enabled) ManagerOperation.Umount(pkg) else ManagerOperation.Mount(pkg),
    ) {
        repository.setZygiskUmount(pkg, enabled)
    }

    fun setModuleEnabled(id: String, enable: Boolean) {
        if (packageSession() == null) return
        act(if (enable) ManagerOperation.Enable(id) else ManagerOperation.Disable(id)) {
            runModuleCommand { session -> repository.setModuleEnabled(session, id, enable) }
        }
    }

    /** KernelSU-Next uninstall semantics: mark for removal, restorable until the next sweep. */
    fun removeModule(id: String) {
        if (packageSession() == null) return
        act(ManagerOperation.Remove(id)) {
            runModuleCommand { session -> repository.removeModule(session, id, immediate = false) }
        }
    }

    /** Undoes a pending removal marker before srmd sweeps it. */
    fun restoreModule(id: String) {
        if (packageSession() == null) return
        act(ManagerOperation.Restore(id)) {
            runModuleCommand { session -> repository.restoreModule(session, id) }
        }
    }

    /** Runs action.sh on demand and opens a full-screen output screen. */
    fun runModuleAction(id: String) {
        if (packageSession() == null) return
        runOperation {
            _state.value = _state.value.copy(
                actionModule = id,
                actionOutput = null,
                actionExit = null,
                actionRunning = true,
                actionError = null,
            )
            val result = runModuleCommand { session -> repository.runModuleAction(session, id) }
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
            }
            _state.value = _state.value.copy(
                actionOutput = output.takeIf { it.isNotEmpty() },
                actionExit = if (ok) rc else result.exit,
                actionRunning = false,
                actionError = if (ok) null else outcomeMessage(result, ManagerOperation.ModuleAction(id)),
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
            is ShortcutConfirmResult.Refuse -> {
                // ShortcutReviewDialog recomputes and displays the structured reason.
            }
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
        var result = repository.moduleWebroot(session, id, "index.html")
        if (result.exit != 0 && isSessionFailure(result)) {
            val renewed = renewManagerSession(session)
            if (renewed != null) result = repository.moduleWebroot(renewed, id, "index.html")
        }
        if (result.exit == 0) {
            _state.value = _state.value.copy(
                webUiModule = id,
                webUiHtml = result.stdout,
                webUiError = null,
                webUiFullScreen = false,
            )
        } else if (isSessionFailure(result)) {
            _state.value = _state.value.copy(
                webUiModule = null,
                webUiHtml = null,
                webUiError = null,
                webUiFullScreen = false,
            )
            showMessage(UiMessage.SessionRequired)
        } else {
            _state.value = _state.value.copy(
                webUiModule = id,
                webUiHtml = null,
                webUiError = outcomeMessage(result, null),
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
        var result = repository.moduleInfo(session, id)
        if (result.exit != 0 && isSessionFailure(result)) {
            val renewed = renewManagerSession(session) ?: return null
            result = repository.moduleInfo(renewed, id)
        }
        return if (result.exit == 0) SrmFormat.parseModuleInfo(result.stdout) else null
    }

    /** Reads a module's resolved actionIcon or webuiIcon as base64 for UI and shortcuts. */
    suspend fun moduleIconBase64(id: String, webui: Boolean): String? {
        val detail = moduleDetail(id) ?: return null
        val path = if (webui) detail.webuiIcon else detail.actionIcon
        if (path.isBlank()) return null
        return repository.readModuleIconBase64(path)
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
            return CommandResult(1, "", SESSION_REQUIRED_ERROR)
        }
        if (state.webUiModule != id) return CommandResult(1, "", "WebUI is not open")
        val module = state.snapshot.modules.find { it.id == id }
        if (module != null && (!module.enabled || module.removePending)) {
            return CommandResult(1, "", "module is not enabled")
        }
        var result = repository.moduleWebUiExec(state.sessionPkg, command, options)
        if (result.exit != 0 && isSessionFailure(result)) {
            val renewed = renewManagerSession(session)
            if (renewed != null) result = repository.moduleWebUiExec(state.sessionPkg, command, options)
        }
        if (result.exit != 0 && isSessionFailure(result)) {
            return CommandResult(1, "", SESSION_REQUIRED_ERROR)
        }
        return result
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
            return WebrootAsset.failure(SESSION_REQUIRED_ERROR)
        }
        var asset = repository.moduleWebrootBytes(session, id, path)
        if (!asset.ok && isSessionFailureText(asset.error.orEmpty())) {
            val renewed = renewManagerSession(session)
            if (renewed != null) asset = repository.moduleWebrootBytes(renewed, id, path)
        }
        if (!asset.ok && isSessionFailureText(asset.error.orEmpty())) {
            return WebrootAsset.failure(SESSION_REQUIRED_ERROR)
        }
        return asset
    }

    fun installModule(openStream: () -> InputStream?) = installModules(listOf(openStream))

    /**
     * Installs selected packages one at a time in selection order. Each stream
     * is reopened for validation and upload so large archives stay bounded and a
     * failed item does not stop later items. A package that targets an installed
     * module is blocked unless its existing data can be protected.
     */
    fun installModules(openStreams: List<() -> InputStream?>) {
        if (openStreams.isEmpty()) return
        val session = packageSession() ?: return
        runOperation {
            val outcomes = mutableListOf<PackageInstallResult>()
            for ((index, open) in openStreams.withIndex()) {
                currentCoroutineContext().ensureActive()
                val (installed, failure) = installOne(open, session)
                outcomes += PackageInstallResult(index + 1, installed, failure)
            }
            showMessage(
                UiMessage.InstallSummary(
                    failed = outcomes.count { !it.installed },
                    results = outcomes,
                ),
            )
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
        onFinished: (Boolean, UiMessage) -> Unit,
    ) {
        fun fail(failure: PackageInstallFailure) {
            runCatching(cleanup)
            onFinished(false, UiMessage.RepositoryInstall(RepositoryInstallResult(false, label, failure)))
        }
        if (_state.value.busy) {
            fail(PackageInstallFailure.BusyRetry)
            return
        }
        val state = _state.value
        if (state.snapshot.serviceDown || state.snapshot.moduleError != null || state.sessionId == null) {
            fail(PackageInstallFailure.SessionRequired)
            return
        }
        val session = state.sessionId
        runOperation {
            var ok = false
            var failure: PackageInstallFailure? = null
            try {
                val outcome = installOne(openStream, session)
                ok = outcome.first
                failure = outcome.second
            } catch (cancelled: CancellationException) {
                failure = PackageInstallFailure.Cancelled
                throw cancelled
            } finally {
                runCatching(cleanup)
                onFinished(ok, UiMessage.RepositoryInstall(RepositoryInstallResult(ok, label, failure)))
            }
        }
    }

    private suspend fun installOne(
        openStream: () -> InputStream?,
        session: Long,
    ): Pair<Boolean, PackageInstallFailure?> {
        var pendingOperation: PendingManagerOperation? = null
        var backendAccepted = false
        var failure: PackageInstallFailure? = null
        try {
            withContext(Dispatchers.IO) {
                val first = openStream()
                if (first == null) {
                    failure = PackageInstallFailure.OpenFailed
                    return@withContext
                }
                val inspection = first.use { input -> ModuleZipValidator.inspect(input) }
                if (inspection.problem != null) {
                    failure = PackageInstallFailure.Validation(inspection.problem)
                    return@withContext
                }
                val snapshot = _state.value.snapshot
                val inventoryUnavailable = snapshot.serviceDown || snapshot.moduleError != null ||
                    _state.value.sessionId == null
                val decision = replacementGuard.beginInstall(
                    targetModuleId = inspection.moduleId,
                    expectedVersion = inspection.version,
                    expectedVersionCode = inspection.versionCode,
                    installed = if (inventoryUnavailable) null else snapshot.modules,
                    inventoryUnavailable = inventoryUnavailable,
                )
                if (decision is InstallGateDecision.Blocked) {
                    failure = PackageInstallFailure.Safety(decision.diagnostic, decision.detail)
                    return@withContext
                }
                pendingOperation = (decision as InstallGateDecision.Allowed).operation
                val second = openStream()
                if (second == null) {
                    failure = PackageInstallFailure.ReopenFailed
                    return@withContext
                }
                val result = second.use { input -> repository.installModuleZip(session, input) }
                backendAccepted = installResultSucceeded(result)
                if (!backendAccepted) {
                    val detail = result.stderr.trim().ifBlank { result.stdout.trim() }
                    failure = if (detail.isNotEmpty()) {
                        PackageInstallFailure.Backend(detail)
                    } else {
                        PackageInstallFailure.Unknown
                    }
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (local: LocalPackageException) {
            failure = PackageInstallFailure.Local(local.error)
        } catch (error: Exception) {
            val detail = error.message.orEmpty().trim()
            failure = if (detail.isNotEmpty()) {
                PackageInstallFailure.Backend(detail)
            } else {
                PackageInstallFailure.Unknown
            }
        }
        val operation = pendingOperation
        if (operation != null && backendAccepted) {
            val diagnostic = verifyInstalledOperation(operation)
            if (diagnostic == RecoveryDiagnostic.RECOVERY_VERIFIED) {
                lastSafetyDiagnostic = null
                return true to null
            }
            lastSafetyDiagnostic = diagnostic
            return false to PackageInstallFailure.Safety(diagnostic)
        }
        if (operation != null) {
            // The intent record stays unresolved so a restart cannot drop it.
            lastSafetyDiagnostic = null
        }
        if (!_state.value.snapshot.serviceDown) {
            try {
                refreshSnapshot(reportRecovery = false)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // Keep the operation outcome; recovery is reported on the next refresh.
            }
        }
        return false to (failure ?: PackageInstallFailure.Unknown)
    }

    private suspend fun verifyInstalledOperation(operation: PendingManagerOperation): RecoveryDiagnostic {
        val snapshot = try {
            refreshSnapshot(reportRecovery = false)
            _state.value.snapshot
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return RecoveryDiagnostic.RECOVERY_INCOMPLETE
        }
        val unavailable = snapshot.serviceDown || snapshot.moduleError != null ||
            _state.value.sessionId == null
        return replacementGuard.verifyOperation(
            operationId = operation.operationId,
            installed = if (unavailable) null else snapshot.modules,
            inventoryUnavailable = unavailable,
        )
    }

    companion object {
        /** Stable marker the WebUI bridge maps to a localized, actionable message. */
        const val SESSION_REQUIRED_ERROR = "session required"
    }

    private fun packageSession(): Long? {
        val state = _state.value
        if (state.snapshot.serviceDown || state.snapshot.moduleError != null || state.sessionId == null) {
            showMessage(UiMessage.SessionRequired)
            return null
        }
        return state.sessionId
    }

    /** Runs one session-gated module call and retries once after renewing an expired session. */
    private suspend fun runModuleCommand(block: suspend (Long) -> CommandResult): CommandResult {
        val session = _state.value.sessionId ?: return CommandResult(1, "", "no manager session")
        val first = block(session)
        if (!isSessionFailure(first)) return first
        val renewed = renewManagerSession(session) ?: return first
        return block(renewed)
    }

    private fun isSessionFailure(result: CommandResult): Boolean =
        isSessionFailureText(result.stderr.ifBlank { result.stdout })

    /** True when srmd refused a module request because SRM_SESSION was missing or stale. */
    private fun isSessionFailureText(text: String): Boolean {
        if (text.isBlank()) return false
        return text.contains("SRM_SESSION") ||
            text.contains("session expired") ||
            text.contains("ERR no session")
    }

    /**
     * Replaces a manager session that srmd expired while the app kept its id.
     * The refresh drops the dead id from state; ensureManagerSession opens a
     * fresh session when the root route is live. Callers retry once with it.
     */
    private suspend fun renewManagerSession(failed: Long): Long? = sessionLock.withLock {
        val current = _state.value.sessionId
        if (current != null && current != failed) return@withLock current
        refreshSnapshot()
        var state = _state.value
        if (state.sessionId == null) {
            ensureManagerSession()
            state = _state.value
        }
        state.sessionId?.takeIf { it != failed }
    }

    fun cancelOperation() {
        val job = activeJob ?: return
        showMessage(UiMessage.Cancelling)
        job.cancel()
    }

    fun consumeMessage() {
        _state.value = _state.value.copy(message = null)
    }

    /** Shows a local, non-backend notice such as a rejected stale review. */
    fun inform(message: UiMessage) = showMessage(message)

    private fun showMessage(message: UiMessage) {
        _state.value = _state.value.copy(message = message)
    }

    /** Structured command outcome; backend detail is kept as technical data. */
    private fun outcomeMessage(result: CommandResult, operation: ManagerOperation?): UiMessage {
        val detail = result.stdout.trim().lineSequence().firstOrNull()?.trim().orEmpty()
        if (result.exit == 0) {
            return UiMessage.OperationResult(
                operation = operation,
                failed = false,
                detail = detail.takeIf { it.isNotEmpty() },
                exitCode = result.exit,
            )
        }
        if (isSessionFailure(result)) return UiMessage.SessionRequired
        val state = ServiceClassifier.classify(result)
        if (state != ServiceState.READY && state != ServiceState.DOWN) {
            return UiMessage.ServiceStateFailure(state)
        }
        val reason = detail.ifEmpty { result.stderr.trim() }
        return UiMessage.OperationResult(
            operation = operation,
            failed = true,
            detail = reason.takeIf { it.isNotEmpty() },
            exitCode = result.exit,
        )
    }

    private fun act(
        operation: ManagerOperation,
        onResult: ((CommandResult?, Throwable?) -> Unit)? = null,
        block: suspend () -> CommandResult,
    ) {
        if (_state.value.busy) {
            showMessage(UiMessage.Busy)
            onResult?.invoke(null, IllegalStateException("Another operation is running."))
            return
        }
        runOperation {
            var result: CommandResult? = null
            var failure: Throwable? = null
            try {
                result = block()
                showMessage(outcomeMessage(result, operation))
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
            showMessage(UiMessage.Busy)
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
                        actionError = UiMessage.Cancelled,
                    )
                }
                showMessage(UiMessage.Cancelled)
                throw cancelled
            } catch (failure: Exception) {
                val message = when (failure) {
                    is LocalPackageException -> UiMessage.OperationFailure(localError = failure.error)
                    else -> UiMessage.OperationFailure(detail = failure.message)
                }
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
                    val queuedStartService = refreshQueuedStartService
                    refreshQueued = false
                    refreshQueuedStartService = false
                    refresh(startService = queuedStartService)
                }
            }
        }
    }
}
