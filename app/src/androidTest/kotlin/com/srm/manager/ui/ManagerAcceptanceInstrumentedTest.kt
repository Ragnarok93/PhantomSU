package com.srm.manager.ui

import android.app.Activity
import android.app.KeyguardManager
import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityOptionsCompat
import androidx.test.platform.app.InstrumentationRegistry
import com.ghostlock.app.R
import com.ghostlock.app.data.AppearancePreferences
import com.ghostlock.app.ui.MainActivity
import com.ghostlock.app.ui.ManagerLockGate
import com.ghostlock.app.ui.PhantomPage
import com.ghostlock.app.ui.staticShortcutPage
import com.srm.manager.data.BackupAuthorization
import com.srm.manager.data.BackupCodec
import com.srm.manager.data.BackupJournal
import com.srm.manager.data.BackupJournalCodec
import com.srm.manager.data.BackupModule
import com.srm.manager.data.CatalogSource
import com.srm.manager.data.CatalogStore
import com.srm.manager.data.DEFAULT_INDEX
import com.srm.manager.data.ManagerSettings
import com.srm.manager.data.ManagerSettingsStore
import com.srm.manager.data.ModuleInfo
import com.srm.manager.data.ModuleViewStore
import com.srm.manager.data.NavigationAction
import com.srm.manager.data.PackageBlockingReason
import com.srm.manager.data.PackageProvenance
import com.srm.manager.data.PackageProvenanceKind
import com.srm.manager.data.PackageReview
import com.srm.manager.data.PackageRisk
import com.srm.manager.data.PackageUnknownEvidence
import com.srm.manager.data.PermissionTemplate
import com.srm.manager.data.PhantomWebroot
import com.srm.manager.data.RiskProtectionState
import com.srm.manager.data.SettingsBackup
import com.srm.manager.data.TemplateStore
import com.srm.manager.data.VersionChange
import com.srm.manager.data.WebUiDownloadPhase
import com.srm.manager.data.WebUiDownloadPolicy
import com.srm.manager.data.WebUiDownloadProgress
import com.srm.manager.data.WebUiDownloadRequest
import com.srm.manager.data.WebUiDownloadSource
import com.srm.manager.data.defaultSources
import com.srm.manager.data.formatByteSize
import java.io.File
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.Dispatchers
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain

/**
 * Inert physical-device checks for the Manager surfaces. Every dependency is
 * either a fake callback, an in-memory store or a temporary sandbox removed
 * after the test. No live Manager preferences, journal, credentials, grants,
 * modules, document providers or network endpoints are read or written.
 */
class ManagerAcceptanceInstrumentedTest {
    private val compose = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(DeviceReadyRule()).around(compose)

    private val contexts = mutableListOf<InertContext>()

    @After
    fun removeSandboxes() {
        contexts.forEach { it.cleanup() }
        contexts.clear()
    }

    private fun label(id: Int, vararg args: Any): String = compose.activity.getString(id, *args)

    private fun inertContext(hideKeyguard: Boolean = false): InertContext =
        InertContext(compose.activity, hideKeyguard).also { contexts += it }

    private data class ShortcutEntry(
        val id: String,
        val labelRes: Int,
        val action: String,
        val targetPackage: String,
        val targetClass: String,
    )

    @Test
    fun staticShortcutContractTargetsExactPagesWithoutLaunchingActivity() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val info = context.packageManager.getActivityInfo(
            ComponentName(context, MainActivity::class.java),
            PackageManager.GET_META_DATA,
        )
        assertTrue(info.exported)
        val metadata = info.metaData
        assertTrue(metadata != null && metadata.containsKey("android.app.shortcuts"))
        assertEquals(R.xml.shortcuts, metadata!!.getInt("android.app.shortcuts"))

        val androidNs = "http://schemas.android.com/apk/res/android"
        val parser = context.resources.getXml(R.xml.shortcuts)
        val entries = mutableListOf<ShortcutEntry>()
        var event = parser.eventType
        while (event != org.xmlpull.v1.XmlPullParser.END_DOCUMENT) {
            if (event == org.xmlpull.v1.XmlPullParser.START_TAG && parser.name == "shortcut") {
                val id = parser.getAttributeValue(androidNs, "shortcutId")
                val labelRes = parser.getAttributeResourceValue(androidNs, "shortcutShortLabel", 0)
                var nested = parser.next()
                var action = ""
                var targetPackage = ""
                var targetClass = ""
                while (nested != org.xmlpull.v1.XmlPullParser.END_TAG || parser.name != "shortcut") {
                    if (nested == org.xmlpull.v1.XmlPullParser.START_TAG && parser.name == "intent") {
                        action = parser.getAttributeValue(androidNs, "action").orEmpty()
                        targetPackage = parser.getAttributeValue(androidNs, "targetPackage").orEmpty()
                        targetClass = parser.getAttributeValue(androidNs, "targetClass").orEmpty()
                    }
                    if (nested == org.xmlpull.v1.XmlPullParser.END_DOCUMENT) break
                    nested = parser.next()
                }
                entries += ShortcutEntry(id, labelRes, action, targetPackage, targetClass)
                event = nested
            } else {
                event = parser.next()
            }
        }
        parser.close()
        val expectedPackage = context.packageName
        assertEquals(
            listOf(
                ShortcutEntry(
                    "superuser_shortcut",
                    R.string.mgr_host_page_superuser,
                    "ACTION_SUPERUSER",
                    expectedPackage,
                    "com.ghostlock.app.ui.MainActivity",
                ),
                ShortcutEntry(
                    "modules_shortcut",
                    R.string.mgr_host_page_modules,
                    "ACTION_MODULES",
                    expectedPackage,
                    "com.ghostlock.app.ui.MainActivity",
                ),
                ShortcutEntry(
                    "settings_shortcut",
                    R.string.mgr_host_page_settings,
                    "ACTION_SETTINGS",
                    expectedPackage,
                    "com.ghostlock.app.ui.MainActivity",
                ),
            ),
            entries,
        )
        assertEquals(PhantomPage.Apps, staticShortcutPage("ACTION_SUPERUSER"))
        assertEquals(PhantomPage.Modules, staticShortcutPage("ACTION_MODULES"))
        assertEquals(PhantomPage.Settings, staticShortcutPage("ACTION_SETTINGS"))
        assertNull(staticShortcutPage("ACTION_RUN"))
        assertNull(staticShortcutPage(null))
    }

    @Test
    fun lockGateHidesContentAndShowsAccessibleCredentialError() {
        val fake = inertContext(hideKeyguard = true)
        val title = label(R.string.mgr_lock_title)
        val unavailable = label(R.string.mgr_lock_no_credential)
        val unlock = label(R.string.mgr_lock_unlock)
        val error = label(R.string.mgr_lock_credential_unavailable)
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(
                LocalContext provides fake,
                LocalDensity provides Density(density.density, 2.0f),
            ) {
                MaterialTheme {
                    Box(Modifier.fillMaxSize()) {
                        ManagerLockGate(enabled = true, relockSeconds = 0) {
                            Text("inert-protected-content")
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText("inert-protected-content").assertDoesNotExist()
        compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.OnClick))
            .assertCountEquals(1)
        compose.onNodeWithText(title).performScrollTo().assertIsDisplayed()
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
        compose.onNodeWithText(unavailable).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(unlock).performScrollTo().assertIsDisplayed()
            .assertIsEnabled().performClick()
        compose.waitForIdle()
        compose.onNodeWithText(error).performScrollTo().assertIsDisplayed()
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Error))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
        compose.onNodeWithText(title).performScrollTo().assertIsDisplayed()
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
        compose.onNodeWithText(unlock).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("inert-protected-content").assertDoesNotExist()
    }

    private fun updateReview(blocked: Boolean = false) = PackageReview(
        provenance = PackageProvenance(
            kind = PackageProvenanceKind.REMOTE_UPDATE,
            label = "Remote update",
            sourceUrl = "https://example.org/probe.zip",
            advertisedVersion = "2.0.0",
            advertisedVersionCode = 2L,
        ),
        archiveName = "probe-2.0.0.zip",
        archiveBytes = 2048,
        computedSha256 = "a".repeat(64),
        digestExpected = "a".repeat(64),
        moduleId = "probe",
        moduleName = "Probe Module",
        moduleVersion = "2.0.0",
        moduleVersionCode = 2,
        installedVersion = "1.0.0",
        installedVersionCode = 1,
        versionChange = VersionChange.UPGRADE,
        riskReasons = listOf(
            PackageRisk.REMOTE_UPDATE_PROVENANCE,
            PackageRisk.NO_PUBLISHER_SIGNATURE,
        ),
        unknownEvidence = listOf(
            PackageUnknownEvidence.PUBLISHER_IDENTITY_UNAVAILABLE,
            PackageUnknownEvidence.DEVICE_COMPATIBILITY_UNVERIFIED,
        ),
        blockingReasons = if (blocked) listOf(PackageBlockingReason.DigestMismatch) else emptyList(),
    )

    @Test
    fun updateReviewRendersInertLargeFontConfirmAndCancelActions() {
        val confirm = AtomicInteger()
        val cancel = AtomicInteger()
        val review = updateReview()
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, 2.0f)) {
                MaterialTheme {
                    PackageReviewDialog(
                        review = review,
                        riskProtection = RiskProtectionState.ENABLED,
                        onCancel = { cancel.incrementAndGet() },
                        onConfirm = { confirm.incrementAndGet() },
                    )
                }
            }
        }
        compose.onNodeWithText(label(R.string.mgr_review_title)).assertIsDisplayed()
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
        compose.onNodeWithText(label(R.string.mgr_review_install)).assertIsEnabled()
            .performClick()
        compose.waitForIdle()
        assertEquals(1, confirm.get())
        assertEquals(0, cancel.get())
        compose.onNodeWithText(label(R.string.mgr_common_cancel)).assertIsEnabled()
            .performClick()
        compose.waitForIdle()
        assertEquals(1, confirm.get())
        assertEquals(1, cancel.get())
    }

    @Test
    fun blockedUpdateReviewCannotConfirmAndAnnouncesError() {
        val confirm = AtomicInteger()
        val cancel = AtomicInteger()
        val review = updateReview(blocked = true)
        compose.setContent {
            MaterialTheme {
                PackageReviewDialog(
                    review = review,
                    riskProtection = RiskProtectionState.UNKNOWN,
                    onCancel = { cancel.incrementAndGet() },
                    onConfirm = { confirm.incrementAndGet() },
                )
            }
        }
        compose.onNodeWithText(label(R.string.mgr_review_title_blocked)).assertIsDisplayed()
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
        compose.onNode(
            hasText(label(R.string.mgr_review_status_blocked)) and
                SemanticsMatcher.keyIsDefined(SemanticsProperties.Error),
        ).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(label(R.string.mgr_review_install)).assertIsNotEnabled()
        compose.onNodeWithText(label(R.string.mgr_common_cancel)).performClick()
        compose.waitForIdle()
        assertEquals(0, confirm.get())
        assertEquals(1, cancel.get())
    }

    @Test
    fun settingsRecoveryRestoresSandboxJournalAndPreservesUnrelatedData() {
        val fake = inertContext()
        val oldSources = defaultSources + CatalogSource("https://example.org/inert-index.json", enabled = true)
        val oldTemplates = listOf(PermissionTemplate(id = "inert-local", name = "Inert Local", deny = true))
        val unrelated = fake.getSharedPreferences("inert_unrelated_local_only", Context.MODE_PRIVATE)
        assertTrue(unrelated.edit().putString("local_only", "keep-me").putInt("version", 7).commit())
        val appearance = AppearancePreferences(fake)
        appearance.themeMode = "dark"
        appearance.language = "en"
        appearance.navigationStyle = "standard"
        appearance.bannersEnabled = false
        val settingsStore = ManagerSettingsStore(fake)
        settingsStore.settings = ManagerSettings(
            useDirectGateway = false,
            autoCloseMinutes = 15,
            auditRetentionDays = 90,
        )
        CatalogStore(fake).sources = oldSources
        assertTrue(TemplateStore(fake).save(oldTemplates))
        val previous = SettingsBackup.current(fake)

        appearance.themeMode = "light"
        appearance.language = "zh"
        appearance.navigationStyle = "floating"
        appearance.bannersEnabled = true
        settingsStore.settings = ManagerSettings(
            useDirectGateway = true,
            autoCloseMinutes = 30,
            auditRetentionDays = 30,
        )
        CatalogStore(fake).sources = listOf(CatalogSource("https://example.org/changed.json"))
        assertTrue(TemplateStore(fake).save(emptyList()))
        val journal = File(fake.filesDir, "phantomsu-backup-journal.json")
        journal.writeText(
            BackupJournalCodec.encode(
                BackupJournal(startedAt = "2026-12-27T00:00:00Z", previous = previous),
            ),
        )

        val recovered = label(R.string.mgr_bak_recovered)
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(
                LocalContext provides fake,
                LocalResources provides fake.resources,
                LocalDensity provides Density(density.density, 2.0f),
            ) {
                MaterialTheme {
                    BackupSettingsScreen(ioDispatcher = Dispatchers.IO)
                }
            }
        }
        compose.waitUntil(timeoutMillis = 15_000) {
            compose.onAllNodesWithText(recovered).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText(recovered).assertIsDisplayed()
        assertEquals("dark", appearance.themeMode)
        assertEquals("en", appearance.language)
        assertEquals("standard", appearance.navigationStyle)
        assertFalse(appearance.bannersEnabled)
        assertEquals(
            ManagerSettings(useDirectGateway = false, autoCloseMinutes = 15, auditRetentionDays = 90),
            settingsStore.settings,
        )
        assertEquals(oldSources, CatalogStore(fake).sources)
        assertEquals(oldTemplates, TemplateStore(fake).load())
        assertEquals("keep-me", unrelated.getString("local_only", null))
        assertEquals(7, unrelated.getInt("version", 0))
        assertFalse(journal.exists())
        assertNull(SettingsBackup.recover(fake))
    }

    @Test
    fun persistedModuleLifecycleFilterSurvivesReopenAndRendersAtLargeFont() {
        val fake = inertContext()
        val store = ModuleViewStore(fake)
        store.statusFilter = ModuleStatusFilter.DISABLED.name
        val reopened = ModuleViewStore(fake)
        assertEquals("DISABLED", reopened.statusFilter)
        assertEquals(ModuleStatusFilter.DISABLED, parseModuleStatusFilter(reopened.statusFilter))
        val modules = listOf(
            ModuleInfo("enabled-mod", "enabled", "1"),
            ModuleInfo("disabled-mod", "disabled", "1"),
            ModuleInfo("removal-mod", "remove-pending", "1"),
        )
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(
                LocalContext provides fake,
                LocalResources provides fake.resources,
                LocalDensity provides Density(density.density, 2.0f),
            ) {
                MaterialTheme {
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                        ModuleBrowser(
                            modules = modules,
                            sessionId = 1L,
                            lookup = { null },
                            card = { row -> Text(row.module.id) },
                        )
                    }
                }
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText(label(R.string.mgr_browser_filter_disabled)).assertIsSelected()
        compose.onNodeWithText("enabled-mod").assertDoesNotExist()
        compose.onNodeWithText("removal-mod").assertDoesNotExist()
        compose.onNodeWithText("disabled-mod").performScrollTo().assertIsDisplayed()

        compose.onNodeWithText(label(R.string.mgr_browser_filter_enabled)).performClick()
        compose.waitForIdle()
        assertEquals("ENABLED", ModuleViewStore(fake).statusFilter)
        assertEquals(ModuleStatusFilter.ENABLED, parseModuleStatusFilter(ModuleViewStore(fake).statusFilter))
        compose.onNodeWithText("enabled-mod").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("disabled-mod").assertDoesNotExist()
    }

    @Test
    fun webUiDownloadDialogsValidateAndShowProgressAtLargeFont() {
        val fake = inertContext()
        val request = WebUiDownloadRequest(
            path = "files/report.zip",
            url = "https://phantomsu.local/files/report.zip",
            suggestedFilename = "report.zip",
        )
        val confirmed = AtomicReference<String?>(null)
        val cancelled = AtomicInteger()
        val stage = mutableStateOf("confirm")
        val progress = mutableStateOf(WebUiDownloadProgress(WebUiDownloadPhase.FETCHING, 0L, -1L))
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(
                LocalContext provides fake,
                LocalResources provides fake.resources,
                LocalDensity provides Density(density.density, 2.0f),
            ) {
                MaterialTheme {
                    if (stage.value == "confirm") {
                        WebUiDownloadConfirmDialog(
                            request = request,
                            onCancel = { cancelled.incrementAndGet() },
                            onConfirm = {
                                confirmed.set(it)
                                stage.value = "progress"
                            },
                        )
                    } else {
                        WebUiDownloadProgressDialog(
                            progress = progress.value,
                            filename = request.suggestedFilename,
                            onCancel = { cancelled.incrementAndGet() },
                        )
                    }
                }
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText(label(R.string.mgr_webui_download_title)).assertIsDisplayed()
        compose.onNodeWithText(label(R.string.mgr_webui_download_source, request.path)).assertIsDisplayed()
        compose.onNode(hasSetTextAction()).performTextReplacement("bad/name")
        compose.waitForIdle()
        compose.onNodeWithText(label(R.string.mgr_webui_download_err_chars)).assertIsDisplayed()
        compose.onNodeWithText(label(R.string.mgr_webui_download_choose)).assertIsNotEnabled()
        compose.onNode(hasSetTextAction()).performTextReplacement("  final.zip  ")
        compose.waitForIdle()
        compose.onNodeWithText(label(R.string.mgr_webui_download_choose)).assertIsEnabled().performClick()
        compose.waitForIdle()
        assertEquals("final.zip", confirmed.get())
        assertEquals(0, cancelled.get())

        compose.onNodeWithText(label(R.string.mgr_webui_download_progress_title)).assertIsDisplayed()
        compose.onNodeWithText(label(R.string.mgr_webui_download_fetching)).assertIsDisplayed()
        compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo))
            .assert(
                SemanticsMatcher.expectValue(
                    SemanticsProperties.ProgressBarRangeInfo,
                    ProgressBarRangeInfo.Indeterminate,
                ),
            )
        compose.runOnIdle {
            progress.value = WebUiDownloadProgress(WebUiDownloadPhase.SAVING, 512L, 1024L)
        }
        compose.waitForIdle()
        compose.onNodeWithText(
            label(
                R.string.mgr_webui_download_saving,
                formatByteSize(512L),
                formatByteSize(1024L),
            ),
        ).assertIsDisplayed()
        compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo))
            .assert(
                SemanticsMatcher.expectValue(
                    SemanticsProperties.ProgressBarRangeInfo,
                    ProgressBarRangeInfo(0.5f, 0f..1f, 0),
                ),
            )
        compose.onNodeWithText(label(R.string.mgr_webui_download_cancel)).assertIsEnabled().performClick()
        compose.waitForIdle()
        assertEquals(1, cancelled.get())
    }

    @Test
    fun featureAvailabilityScrollsAtLargeFontInEnglish() {
        val fake = inertContext()
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(
                LocalContext provides fake,
                LocalResources provides fake.resources,
                LocalDensity provides Density(density.density, 2.0f),
            ) {
                MaterialTheme {
                    Box(Modifier.fillMaxSize()) {
                        Box(Modifier.height(360.dp).verticalScroll(rememberScrollState())) {
                            FeatureAvailabilitySection()
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText(label(R.string.mgr_feature_availability_title)).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(label(R.string.mgr_feature_kernel_profiles)).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(label(R.string.mgr_feature_secondary_users)).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(label(R.string.mgr_feature_secondary_users_detail)).performScrollTo().assertIsDisplayed()
        assertTrue(
            compose.onAllNodesWithText(label(R.string.mgr_feature_unsupported))
                .fetchSemanticsNodes().size >= 5,
        )
    }

    @Test
    fun featureAvailabilityIsLocalizedInChineseAtLargeFont() {
        val fake = inertContext()
        val configuration = android.content.res.Configuration(fake.resources.configuration)
        configuration.setLocale(Locale.SIMPLIFIED_CHINESE)
        val zh = fake.createConfigurationContext(configuration)
        assertEquals("功能可用性", zh.getString(R.string.mgr_feature_availability_title))
        assertEquals("不支持", zh.getString(R.string.mgr_feature_unsupported))
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(
                LocalContext provides zh,
                LocalResources provides zh.resources,
                LocalDensity provides Density(density.density, 2.0f),
            ) {
                MaterialTheme {
                    Box(Modifier.fillMaxSize()) {
                        Box(Modifier.height(360.dp).verticalScroll(rememberScrollState())) {
                            FeatureAvailabilitySection()
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText("功能可用性").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("按应用内核配置").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("不支持：仅支持 Android 用户 0。此前端拒绝工作资料和其他用户。")
            .performScrollTo().assertIsDisplayed()
    }

    @Test
    fun backupPreviewShowsExcludedSectionsInSandbox() {
        val fake = inertContext()
        val registry = AcceptanceRegistry()
        val backupFile = File(fake.filesDir, "preview-excluded.json")
        val current = SettingsBackup.current(fake)
        val incoming = current.copy(
            authorizations = listOf(BackupAuthorization(10001, "com.example.app", true, once = true)),
            modules = listOf(BackupModule("fixture", enabled = true, removePending = false, version = "1.0")),
        )
        backupFile.writeText(BackupCodec.encode(incoming))
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(
                LocalContext provides fake,
                LocalResources provides fake.resources,
                LocalDensity provides Density(density.density, 2.0f),
                LocalActivityResultRegistryOwner provides AcceptanceRegistryOwner(registry),
            ) {
                MaterialTheme {
                    BackupSettingsScreen(ioDispatcher = Dispatchers.IO)
                }
            }
        }
        compose.waitUntil(timeoutMillis = 15_000) {
            compose.onAllNodesWithText(label(R.string.mgr_bak_contents_title)).fetchSemanticsNodes().isNotEmpty()
        }
        compose.waitForIdle()
        compose.onNodeWithText(label(R.string.mgr_bak_import_settings))
            .assertIsEnabled()
            .performSemanticsAction(SemanticsActions.OnClick)
        compose.waitUntil(timeoutMillis = 10_000) { registry.launches == 1 }
        assertEquals(1, registry.launches)
        assertEquals("OpenDocument", registry.lastContract)
        compose.runOnIdle { registry.deliver(Uri.fromFile(backupFile)) }
        compose.waitUntil(timeoutMillis = 15_000) {
            compose.onAllNodesWithText(label(R.string.mgr_bak_restore_title)).fetchSemanticsNodes().isNotEmpty()
        }
        val names = label(R.string.mgr_bak_section_authorizations) + ", " + label(R.string.mgr_bak_section_modules)
        compose.onNodeWithText(label(R.string.mgr_bak_excluded_present, names)).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(label(R.string.mgr_bak_restore_selected)).assertExists()
    }

    @Test
    fun webUiNestedHistoryExternalLinksAndDownloadPolicyStayIsolated() {
        val history = WebUiHistory(PhantomWebroot.BASE_URL)
        history.visit(PhantomWebroot.BASE_URL + "settings")
        history.visit(PhantomWebroot.BASE_URL + "settings/advanced")
        assertEquals("https://phantomsu.local/settings/advanced", history.current)
        assertTrue(history.canGoBack)
        assertEquals("https://phantomsu.local/settings", history.back())
        assertEquals("https://phantomsu.local/", history.back())
        assertNull(history.back())
        assertEquals(NavigationAction.OPEN_EXTERNAL, PhantomWebroot.navigationAction("https://example.org/docs"))
        assertEquals(NavigationAction.BLOCK, PhantomWebroot.navigationAction("file:///data/local/tmp/x.html"))
        assertEquals(NavigationAction.BLOCK, PhantomWebroot.navigationAction("javascript:alert(1)"))
        val trusted = WebUiDownloadPolicy.sourceFrom(
            "https://phantomsu.local/files/report.zip",
            "attachment; filename=\"report.zip\"",
        )
        assertTrue(trusted is WebUiDownloadSource.Available)
        assertEquals("files/report.zip", (trusted as WebUiDownloadSource.Available).request.path)
        assertEquals(WebUiDownloadSource.Untrusted, WebUiDownloadPolicy.sourceFrom("https://example.org/report.zip", null))
        assertEquals(WebUiDownloadSource.Untrusted, WebUiDownloadPolicy.sourceFrom("file:///etc/passwd", null))
    }

    private class AcceptanceRegistry : ActivityResultRegistry() {
        var launches = 0
        var lastContract = ""
        private var lastRequestCode = -1

        override fun <I, O> onLaunch(
            requestCode: Int,
            contract: ActivityResultContract<I, O>,
            input: I,
            options: ActivityOptionsCompat?,
        ) {
            launches++
            lastContract = contract::class.java.simpleName
            lastRequestCode = requestCode
        }

        fun deliver(uri: Uri) {
            check(lastRequestCode >= 0)
            dispatchResult(lastRequestCode, Activity.RESULT_OK, Intent().setData(uri))
        }
    }

    private class AcceptanceRegistryOwner(registry: ActivityResultRegistry) : ActivityResultRegistryOwner {
        override val activityResultRegistry: ActivityResultRegistry = registry
    }

    private class InertContext(
        base: Context,
        private val hideKeyguard: Boolean = false,
    ) : ContextWrapper(base) {
        private val stores = mutableMapOf<String, MemoryPreferences>()
        private val sandbox = File(
            base.cacheDir,
            "inert-acceptance-${System.nanoTime()}-${hashCode()}",
        ).apply { mkdirs() }

        override fun getApplicationContext(): Context = this

        override fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
            synchronized(stores) { stores.getOrPut(name) { MemoryPreferences() } }

        override fun getFilesDir(): File = sandbox

        override fun getCacheDir(): File = sandbox

        override fun getSystemService(name: String): Any? =
            if (hideKeyguard && name == KEYGUARD_SERVICE) null else super.getSystemService(name)

        fun cleanup() {
            sandbox.deleteRecursively()
        }
    }

    private class MemoryPreferences : SharedPreferences {
        private val data = linkedMapOf<String, Any?>()
        private val listeners = linkedSetOf<SharedPreferences.OnSharedPreferenceChangeListener>()

        override fun getAll(): MutableMap<String, *> = synchronized(data) { HashMap(data) }

        override fun getString(key: String, defValue: String?): String? =
            synchronized(data) { data[key] as? String ?: defValue }

        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(key: String, defValues: MutableSet<String>?): MutableSet<String>? =
            synchronized(data) { (data[key] as? Set<String>)?.toMutableSet() ?: defValues }

        override fun getInt(key: String, defValue: Int): Int =
            synchronized(data) { data[key] as? Int ?: defValue }

        override fun getLong(key: String, defValue: Long): Long =
            synchronized(data) { data[key] as? Long ?: defValue }

        override fun getFloat(key: String, defValue: Float): Float =
            synchronized(data) { data[key] as? Float ?: defValue }

        override fun getBoolean(key: String, defValue: Boolean): Boolean =
            synchronized(data) { data[key] as? Boolean ?: defValue }

        override fun contains(key: String): Boolean = synchronized(data) { data.containsKey(key) }

        override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
            private val changes = linkedMapOf<String, Any?>()
            private val removals = linkedSetOf<String>()
            private var clearRequested = false

            override fun putString(key: String, value: String?): SharedPreferences.Editor =
                apply { changes[key] = value; removals.remove(key) }

            override fun putStringSet(
                key: String,
                values: MutableSet<String>?,
            ): SharedPreferences.Editor = apply {
                changes[key] = values?.toMutableSet()
                removals.remove(key)
            }

            override fun putInt(key: String, value: Int): SharedPreferences.Editor =
                apply { changes[key] = value; removals.remove(key) }

            override fun putLong(key: String, value: Long): SharedPreferences.Editor =
                apply { changes[key] = value; removals.remove(key) }

            override fun putFloat(key: String, value: Float): SharedPreferences.Editor =
                apply { changes[key] = value; removals.remove(key) }

            override fun putBoolean(key: String, value: Boolean): SharedPreferences.Editor =
                apply { changes[key] = value; removals.remove(key) }

            override fun remove(key: String): SharedPreferences.Editor =
                apply { changes.remove(key); removals += key }

            override fun clear(): SharedPreferences.Editor = apply {
                changes.clear()
                removals.clear()
                clearRequested = true
            }

            override fun commit(): Boolean {
                val changed = linkedSetOf<String>()
                synchronized(this@MemoryPreferences) {
                    if (clearRequested) {
                        changed += data.keys
                        data.clear()
                    }
                    for (key in removals) {
                        if (data.remove(key) != null) changed += key
                    }
                    for ((key, value) in changes) {
                        data[key] = value
                        changed += key
                    }
                }
                val current = synchronized(listeners) { listeners.toList() }
                changed.forEach { key ->
                    current.forEach { it.onSharedPreferenceChanged(this@MemoryPreferences, key) }
                }
                return true
            }

            override fun apply() {
                commit()
            }
        }

        override fun registerOnSharedPreferenceChangeListener(
            listener: SharedPreferences.OnSharedPreferenceChangeListener,
        ) {
            synchronized(listeners) { listeners += listener }
        }

        override fun unregisterOnSharedPreferenceChangeListener(
            listener: SharedPreferences.OnSharedPreferenceChangeListener,
        ) {
            synchronized(listeners) { listeners -= listener }
        }
    }
}
