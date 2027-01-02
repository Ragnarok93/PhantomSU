package com.ghostlock.app.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.ShortcutManager
import android.net.Uri
import android.os.Bundle
import android.provider.DocumentsContract
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.ghostlock.app.GhostlockApplication
import com.ghostlock.app.R
import com.srm.manager.ManagerController
import com.srm.manager.data.AndroidHarnessSource
import com.srm.manager.data.HarnessDeployer
import com.srm.manager.data.ManagerRepository
import com.srm.manager.data.ModuleReplacementGuard
import com.srm.manager.data.ReplacementJournalStore
import com.srm.manager.data.ShizukuGateway
import com.srm.manager.data.ShortcutContract
import com.srm.manager.data.ShortcutRequest
import com.srm.manager.ui.ManagerApp
import com.srm.manager.ui.ManagerTheme
import com.srm.manager.ui.ModuleActionScreen
import com.srm.manager.ui.ModuleWebUiScreen

class MainActivity : ComponentActivity() {
    private val viewModel by viewModels<GhostlockViewModel> {
        viewModelFactory {
            initializer { GhostlockViewModel((application as GhostlockApplication).createRepository()) }
        }
    }

    private var pendingDocumentRequest: DocumentRequest? = null
    private var pendingShortcut by mutableStateOf<ShortcutRequest?>(null)
    private var pendingPage by mutableStateOf<PhantomPage?>(null)
    private var navigationToken by mutableIntStateOf(0)
    /** `available` is checked per call, so a Shizuku server that starts after
     * this controller was built is picked up without restarting the app. */
    private val managerController: ManagerController by lazy {
        ManagerController(
            ManagerRepository(
                ShizukuGateway(),
                harness = HarnessDeployer(AndroidHarnessSource(applicationContext.assets)),
            ),
            ModuleReplacementGuard(ReplacementJournalStore.android(applicationContext)),
        )
    }
    private val documentPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        val request = pendingDocumentRequest
        pendingDocumentRequest = null
        if (uri != null && request != null) viewModel.onDocumentResult(request, uri.toString())
    }
    private val documentsPicker =
        registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris: List<Uri> ->
            val request = pendingDocumentRequest
            pendingDocumentRequest = null
            if (uris.isNotEmpty() && request != null) {
                viewModel.onDocumentsResult(request, uris.map(Uri::toString))
            }
        }

    private val folderPicker = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        viewModel.onDebugExportLocationPicked(uri?.let(::documentTreeRelativePath))
    }

    private val profileDocumentCreator =
        /* octet-stream, not text/plain: SAF appends ".txt" to a text/plain
         * document whose name is not a recognised text extension, which turned
         * "…conf" into "…conf.txt". */
        registerForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri: Uri? ->
            viewModel.onExportProfileDocumentPicked(uri?.toString())
        }

    /** Maps a SAF tree URI to the external-storage-relative MediaStore path. */
    private fun documentTreeRelativePath(uri: Uri): String? {
        val documentId = runCatching { DocumentsContract.getTreeDocumentId(uri) }.getOrNull()
            ?: return null
        if (!documentId.startsWith("primary:")) return null
        return documentId.substringAfter(':').trim('/').ifEmpty { null }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        viewModel.initialize()
        if (savedInstanceState == null) {
            pendingShortcut = parseShortcutIntent(intent)
            staticShortcutPage(intent.action)?.let { target ->
                pendingPage = target
                navigationToken += 1
            }
        } else {
            pendingPage = savedInstanceState.getString(STATE_PENDING_PAGE)
                ?.let { name -> PhantomPage.entries.firstOrNull { it.name == name } }
            navigationToken = savedInstanceState.getInt(STATE_NAVIGATION_TOKEN, navigationToken)
        }
        setContent {
            PhantomSuRoute(
                viewModel = viewModel,
                managerController = managerController,
                onEffect = ::handleEffect,
                shortcut = pendingShortcut,
                onShortcutConsumed = { pendingShortcut = null },
                pendingPage = pendingPage,
                navigationToken = navigationToken,
                onPageConsumed = { pendingPage = null },
            )
        }
        // System bar colors and icon appearance are applied by PhantomSuTheme so
        // they follow the selected light, dark, AMOLED and dynamic palette.
        if (savedInstanceState == null) consumeRunRequest(intent)
    }

    /**
     * P0-onboarding: a launch can ask for a run directly, so the run path no
     * longer depends on finding and tapping a control:
     *
     *   adb shell am start -n com.phantomsu.app/com.ghostlock.app.ui.MainActivity \
     *       --ez com.phantomsu.app.extra.RUN_NOW true
     *
     * The ViewModel validates access first and reports the blocking cause.
     */
    private fun consumeRunRequest(intent: Intent?) {
        if (intent?.getBooleanExtra(EXTRA_RUN_NOW, false) == true) viewModel.onAutostartRun()
    }

    // Public only so tests can deliver a new intent to the live activity.
    public override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        parseShortcutIntent(intent)?.let { pendingShortcut = it }
        staticShortcutPage(intent.action)?.let { target ->
            pendingPage = target
            navigationToken += 1
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        pendingPage?.let { outState.putString(STATE_PENDING_PAGE, it.name) }
        outState.putInt(STATE_NAVIGATION_TOKEN, navigationToken)
    }

    /** Only explicit launcher shortcuts are parsed. No action runs here. */
    private fun parseShortcutIntent(intent: Intent?): ShortcutRequest? {
        if (intent?.action != ShortcutContract.ACTION_OPEN_SHORTCUT) return null
        val actorUid = if (intent.hasExtra(ShortcutContract.EXTRA_ACTOR_UID)) {
            intent.getIntExtra(ShortcutContract.EXTRA_ACTOR_UID, -1)
        } else {
            null
        }
        val request = ShortcutContract.parse(
            intent.getStringExtra(ShortcutContract.EXTRA_KIND),
            intent.getStringExtra(ShortcutContract.EXTRA_MODULE_ID),
            actorUid,
        ) ?: return null
        // Report launcher shortcut usage only; navigation still runs no action here.
        runCatching {
            getSystemService(ShortcutManager::class.java)
                ?.reportShortcutUsed(ShortcutContract.shortcutId(request))
        }
        return request
    }

    override fun onResume() {
        super.onResume()
        viewModel.refreshAccessStatus()
    }

    override fun onDestroy() {
        managerController.dispose()
        super.onDestroy()
    }

    private fun handleEffect(effect: GhostlockEffect) {
        when (effect) {
            is GhostlockEffect.PickDocument -> {
                pendingDocumentRequest = effect.request
                val mimeTypes = when (effect.request) {
                    DocumentRequest.ImportOffsetsHocon ->
                        arrayOf("text/plain", "application/octet-stream")

                    DocumentRequest.ImportOffsetsJson ->
                        arrayOf("application/json", "text/plain", "application/octet-stream")

                    else -> arrayOf("*/*")
                }
                when (effect.request) {
                    DocumentRequest.ImportOffsetsHocon, DocumentRequest.ImportOffsetsJson ->
                        documentsPicker.launch(mimeTypes)

                    else -> documentPicker.launch(mimeTypes)
                }
            }

            GhostlockEffect.PickDebugFolder -> folderPicker.launch(null)

            is GhostlockEffect.CreateProfileDocument ->
                profileDocumentCreator.launch(effect.suggestedName)

            is GhostlockEffect.Share -> shareOffsets(effect.uri.toUri())

            /* The chain just proved uid 0, which is what srmd checks before it
             * runs. Start the root service here so the Manager page is live
             * without a second tap. */
            GhostlockEffect.RootSessionReady -> managerController.refresh(startService = true)
            is GhostlockEffect.Toast -> Toast.makeText(this, effect.resourceId, Toast.LENGTH_SHORT).show()
            is GhostlockEffect.Clipboard -> {
                getSystemService(ClipboardManager::class.java)
                    ?.setPrimaryClip(ClipData.newPlainText("ghostlock-log", effect.text))
            }

            is GhostlockEffect.KeepScreenAwake -> if (effect.enabled) {
                window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            } else {
                window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }

            /* The package can disappear between the readiness check and this
             * tap (uninstalled, or uninstalled for the current user); the
             * launch intent then resolves to nothing and startActivity throws
             * ActivityNotFoundException on the main thread, taking the app
             * down instead of naming the cause. */
            GhostlockEffect.OpenShizuku -> {
                val intent = packageManager.getLaunchIntentForPackage(SHIZUKU_PACKAGE)
                if (intent == null || runCatching { startActivity(intent) }.isFailure) {
                    Toast.makeText(this, R.string.shizuku_status_not_installed, Toast.LENGTH_SHORT)
                        .show()
                }
            }
        }
    }

    private fun shareOffsets(uri: Uri) {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(Intent.createChooser(intent, getString(R.string.export_share)))
    }

    companion object {
        /** Boolean extra: start a run on launch, without UI navigation. */
        const val EXTRA_RUN_NOW = "com.phantomsu.app.extra.RUN_NOW"
        private const val STATE_PENDING_PAGE = "pending_page"
        private const val STATE_NAVIGATION_TOKEN = "pending_navigation_token"
        private const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"
    }
}

@Composable
private fun PhantomSuRoute(
    viewModel: GhostlockViewModel,
    managerController: ManagerController,
    onEffect: (GhostlockEffect) -> Unit,
    shortcut: ShortcutRequest?,
    onShortcutConsumed: () -> Unit,
    pendingPage: PhantomPage?,
    navigationToken: Int,
    onPageConsumed: () -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val managerState by managerController.state.collectAsStateWithLifecycle()
    LaunchedEffect(viewModel.effects) {
        viewModel.effects.collect(onEffect)
    }
    LaunchedEffect(shortcut) {
        if (shortcut != null) {
            managerController.requestShortcut(shortcut)
            onShortcutConsumed()
        }
    }
    val actions = object : GhostlockActions {
            override fun onRun() = viewModel.onRun()
            override fun onProfileInvalid() = viewModel.onProfileInvalid()
            override fun onStatusClick() = viewModel.onStatusClick()
            override fun onCloseExecutionSheet() = viewModel.onCloseExecutionSheet()
            override fun onCopyLogs() = viewModel.copyLogs()
            override fun onImportOffsetsHocon() = viewModel.importOffsetsHocon()
            override fun onImportOffsetsJson() = viewModel.importOffsetsJson()
            override fun onDocumentsResult(request: DocumentRequest, uris: List<String>) =
                viewModel.onDocumentsResult(request, uris)

            override fun onParseOta() = viewModel.promptParseUrl()
            override fun onParseImage() = viewModel.parseOffsets()
            override fun onCpuPairSelected(index: Int) = viewModel.selectCpuPair(index)
            override fun onSafeModeChanged(enabled: Boolean) = viewModel.toggleSafeMode(enabled)
            override fun onForceAttackTestChanged(enabled: Boolean) =
                viewModel.toggleForceAttackTest(enabled)

            override fun onShizukuChanged(enabled: Boolean) = viewModel.toggleShizuku(enabled)
            override fun onOpenManagerPicker() = viewModel.onOpenManagerPicker()
            override fun onCloseManagerPicker() = viewModel.onCloseManagerPicker()
            override fun onManagerSelected(pkg: String?) = viewModel.onManagerSelected(pkg)
            override fun onDialogItemSelected(index: Int) = viewModel.onDialogItemSelected(index)
            override fun onDialogInputChange(value: String) = viewModel.onDialogInputChange(value)
            override fun onDialogConfirm(value: String) = viewModel.onDialogConfirm(value)
            override fun onDialogDismiss() = viewModel.onDialogDismiss()
            override fun onDialogDismissFinished() = viewModel.onDialogDismissFinished()
            override fun onOverwriteConfirm() = viewModel.onOverwriteConfirm()
            override fun onOverwriteDismiss() = viewModel.onOverwriteDismiss()
            override fun onExecutionFieldChanged(path: String, value: String) =
                viewModel.updateExecutionField(path, value)

            override fun onRouteChanged(index: Int) = viewModel.onRouteChanged(index)
            override fun onFallbackChanged(index: Int) = viewModel.onFallbackChanged(index)
            override fun onExportProfile() = viewModel.onExportProfile()
            override fun onSaveProfileEdits() = viewModel.onSaveProfileEdits()
            override fun onSaveProfileAs() = viewModel.onSaveProfileAs()
            override fun onExportProfileEdits() = viewModel.onExportProfileEdits()
            override fun onRevertProfileEdits() = viewModel.onRevertProfileEdits()
            override fun onOpenAdvanced() = viewModel.onOpenAdvanced()
            override fun onCloseAdvanced() = viewModel.onCloseAdvanced()
            override fun onShowAbout() = viewModel.onShowAbout()
            override fun onCloseAbout() = viewModel.onCloseAbout()
            override fun onDebugExportChanged(enabled: Boolean) = viewModel.onDebugExportChanged(enabled)
            override fun onDebugExportLocationPick() = viewModel.onDebugExportLocationPick()
            override fun onDebugKernelLogChanged(enabled: Boolean) =
                viewModel.onDebugKernelLogChanged(enabled)

            override fun onOpenParameters() = viewModel.onOpenParameters()
            override fun onCloseParameters() = viewModel.onCloseParameters()
            override fun onOpenLoadConfig() = viewModel.onOpenLoadConfig()
            override fun onCloseLoadConfig() = viewModel.onCloseLoadConfig()
            override fun onOpenUserProfileDetail(name: String) =
                viewModel.onOpenUserProfileDetail(name)

            override fun onCloseUserProfileDetail() = viewModel.onCloseUserProfileDetail()
            override fun onLoadUserProfile(name: String) = viewModel.onLoadUserProfile(name)
            override fun onUnloadUserProfile() = viewModel.onUnloadUserProfile()
            override fun onEditUserProfile(name: String) = viewModel.onEditUserProfile(name)
            override fun onUserProfileRename(name: String) = viewModel.onUserProfileRename(name)
            override fun onUserProfileExport(name: String) = viewModel.onUserProfileExport(name)
            override fun onConvertUserProfile(name: String) = viewModel.onConvertUserProfile(name)
            override fun onUserProfileDelete(name: String) = viewModel.onUserProfileDelete(name)
            override fun onUserProfileDeleteConfirm() = viewModel.onUserProfileDeleteConfirm()
            override fun onUserProfileDeleteDismiss() = viewModel.onUserProfileDeleteDismiss()
            override fun onOpenBuiltinProfiles() = viewModel.onOpenBuiltinProfiles()
            override fun onCloseBuiltinProfiles() = viewModel.onCloseBuiltinProfiles()
            override fun onSelectBuiltinProfile(release: String?) =
                viewModel.onSelectBuiltinProfile(release)

            override fun onOpenProfileOverrides() = viewModel.onOpenProfileOverrides()
            override fun onCloseProfileOverrides() = viewModel.onCloseProfileOverrides()
            override fun onOpenAdvancedOverrides() = viewModel.onOpenAdvancedOverrides()
            override fun onCloseAdvancedOverrides() = viewModel.onCloseAdvancedOverrides()
            override fun onProfileOverrideChanged(path: String, value: String) =
                viewModel.onProfileOverrideChanged(path, value)
        }
    Box(Modifier.fillMaxSize()) {
        val overlayOpen = managerState.webUiModule != null || managerState.actionModule != null
        Box(
            Modifier.fillMaxSize().then(
                if (overlayOpen) Modifier.clearAndSetSemantics {} else Modifier,
            ),
        ) {
            PhantomSuApp(
                state = state,
                actions = actions,
                managerController = managerController,
                pendingPage = pendingPage,
                navigationToken = navigationToken,
                onPendingPageConsumed = onPageConsumed,
                manager = { rootAccess ->
                    ManagerTheme {
                        ManagerApp(managerController, embedded = true, rootAccess = rootAccess)
                    }
                },
            )
        }
        if (managerState.webUiModule != null) {
            ManagerTheme { ModuleWebUiScreen(managerState, managerController) }
        } else if (managerState.actionModule != null) {
            ManagerTheme { ModuleActionScreen(managerState, managerController) }
        }
    }
}
