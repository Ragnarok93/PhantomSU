package com.srm.manager.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import com.ghostlock.app.R
import com.ghostlock.app.data.AppearancePreferences
import com.ghostlock.app.ui.PhantomSuTheme
import com.srm.manager.data.BackupJournal
import com.srm.manager.data.BackupJournalCodec
import com.srm.manager.data.ManagerSnapshot
import com.srm.manager.data.SelinuxState
import com.srm.manager.data.ServiceState
import com.srm.manager.data.SettingsBackup
import com.srm.manager.data.UpdatePreferences
import com.srm.manager.data.ZygiskPhase
import com.srm.manager.data.ZygiskState
import com.srm.manager.data.ZygiskStatus
import com.srm.manager.UiState
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class ManagerRecoveryProviderUiTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val context get() = RuntimeEnvironment.getApplication()
    private val journal get() = File(context.filesDir, "phantomsu-backup-journal.json")

    private fun label(id: Int, vararg args: Any): String = context.getString(id, *args)

    private fun waitFor(predicate: () -> Boolean, message: String) {
        val deadline = System.currentTimeMillis() + 10_000
        while (System.currentTimeMillis() < deadline) {
            testIdleMain()
            composeRule.waitForIdle()
            if (runCatching(predicate).getOrDefault(false)) return
            Thread.sleep(20)
        }
        throw AssertionError(message)
    }

    private fun waitForText(text: String) {
        waitFor({
            composeRule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
        }, "Missing text: $text")
    }

    private fun longProviderSnapshot(): ManagerSnapshot {
        val providerId = "com.example.provider.".repeat(6) + "long-name"
        val providerVersion = "2026.12.25-long-version"
        val providerName = "Very long Zygisk provider display name ".repeat(6).trim()
        val adapter = "Very long provider adapter description ".repeat(5).trim()
        return ManagerSnapshot(
            service = ServiceState.READY,
            moduleSessionId = 7L,
            sessionLive = true,
            zygisk = ZygiskState(
                phase = ZygiskPhase.ACTIVE,
                providerId = providerId,
                providerVersion = providerVersion,
                providerName = providerName,
                adapter = adapter,
                status = ZygiskStatus(available = false),
                detail = "stale provider detail",
            ),
        )
    }

    @Test
    fun managerAppRecoversInterruptedJournalOnceAndKeepsPreviousSettings() {
        UpdatePreferences(context).checkOnLaunch = false
        val appearance = AppearancePreferences(context)
        appearance.themeMode = "light"
        val previous = SettingsBackup.current(context).copy(
            appearance = SettingsBackup.current(context).appearance + ("theme_mode" to "dark"),
        )
        journal.writeText(
            BackupJournalCodec.encode(
                BackupJournal(startedAt = "2026-12-21T00:00:00Z", previous = previous),
            ),
        )
        val firstController = refreshedController(FakeManagerGateway())
        val secondController = refreshedController(FakeManagerGateway())
        try {
            var render by mutableStateOf(true)
            var secondMount by mutableStateOf(false)
            val recovered = label(R.string.mgr_msg_recovery_recovered)
            composeRule.setContent {
                if (render) {
                    PhantomSuTheme {
                        ManagerApp(if (secondMount) secondController else firstController)
                    }
                }
            }
            waitForText(recovered)
            composeRule.onAllNodesWithText(recovered).assertCountEquals(1)
            assertEquals("dark", AppearancePreferences(context).themeMode)
            assertFalse(journal.exists())
            assertTrue(firstController.state.value.message != null)

            // Remount with a fresh controller, as on a later app start: no replay.
            composeRule.runOnIdle { render = false }
            composeRule.waitForIdle()
            composeRule.runOnIdle {
                secondMount = true
                render = true
            }
            composeRule.waitForIdle()
            Thread.sleep(150)
            testIdleMain()
            composeRule.waitForIdle()
            composeRule.onAllNodesWithText(recovered).assertCountEquals(0)
            assertEquals("dark", AppearancePreferences(context).themeMode)
            assertFalse(journal.exists())
            assertEquals(null, secondController.state.value.message)
        } finally {
            firstController.dispose()
            secondController.dispose()
        }
    }

    private fun mountCorruptJournalAndAssertAccurateError() {
        UpdatePreferences(context).checkOnLaunch = false
        AppearancePreferences(context).themeMode = "dark"
        journal.writeText("{invalid")
        val controller = refreshedController(FakeManagerGateway())
        try {
            composeRule.setContent {
                PhantomSuTheme { ManagerApp(controller) }
            }
            val error = label(R.string.mgr_msg_recovery_corrupt)
            waitForText(error)
            composeRule.onNodeWithText(error).assertIsDisplayed()
                .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Error))
            composeRule.onAllNodesWithText(error).assertCountEquals(1)
            assertEquals("{invalid", journal.readText())
            assertEquals("dark", AppearancePreferences(context).themeMode)

            // No automatic retry or silent second attempt changes the journal or settings.
            Thread.sleep(200)
            testIdleMain()
            composeRule.waitForIdle()
            composeRule.onAllNodesWithText(error).assertCountEquals(1)
            assertEquals("{invalid", journal.readText())
            assertEquals("dark", AppearancePreferences(context).themeMode)
        } finally {
            controller.dispose()
        }
    }

    @Test
    @Config(fontScale = 2.0f)
    fun corruptJournalShowsAccurateEnglishErrorAtLargeFontWithoutAutoRetry() {
        mountCorruptJournalAndAssertAccurateError()
    }

    @Test
    @Config(fontScale = 2.0f, qualifiers = "zh-rCN")
    fun corruptJournalShowsAccurateChineseErrorAtLargeFontWithoutAutoRetry() {
        assertTrue(context.getString(R.string.mgr_msg_recovery_corrupt).contains("恢复"))
        mountCorruptJournalAndAssertAccurateError()
    }

    @Test
    fun providerStatusShowsDisconnectedStaleAndUnavailableValuesFromFakeSnapshots() {
        var snapshot by mutableStateOf(
            ManagerSnapshot(service = ServiceState.DOWN),
        )
        composeRule.setContent {
            PhantomSuTheme {
                Column {
                    ProviderStatus(snapshot, detailed = true)
                }
            }
        }
        // Service down is unavailable, never injected or ready.
        composeRule.onNodeWithText(label(R.string.mgr_provider_unavailable)).assertExists()
        composeRule.onAllNodesWithText(label(R.string.mgr_provider_injected)).assertCountEquals(0)
        composeRule.onAllNodesWithText(label(R.string.mgr_provider_ready)).assertCountEquals(0)

        // Active phase with an unavailable probe is unconfirmed, not injected.
        val unconfirmed = ManagerSnapshot(
            service = ServiceState.READY,
            zygisk = ZygiskState(phase = ZygiskPhase.ACTIVE, status = ZygiskStatus(available = false)),
        )
        assertEquals(ProviderSummary.Unconfirmed, unconfirmed.providerSummary())
        composeRule.runOnIdle { snapshot = unconfirmed }
        composeRule.waitForIdle()
        composeRule.onNodeWithText(label(R.string.mgr_provider_unconfirmed)).assertExists()
        composeRule.onAllNodesWithText(label(R.string.mgr_provider_injected)).assertCountEquals(0)

        val inventory = ManagerSnapshot(
            service = ServiceState.READY,
            zygisk = ZygiskState(phase = ZygiskPhase.UNSUPPORTED),
        )
        assertEquals(ProviderSummary.InventoryUnavailable, inventory.providerSummary())
        composeRule.runOnIdle { snapshot = inventory }
        composeRule.waitForIdle()
        composeRule.onNodeWithText(label(R.string.mgr_provider_inventory_unavailable)).assertExists()

        val noProvider = ManagerSnapshot(
            service = ServiceState.READY,
            moduleSessionId = 4L,
            zygisk = ZygiskState(phase = ZygiskPhase.UNSUPPORTED),
        )
        assertEquals(ProviderSummary.NoProvider, noProvider.providerSummary())
        composeRule.runOnIdle { snapshot = noProvider }
        composeRule.waitForIdle()
        composeRule.onNodeWithText(label(R.string.mgr_provider_no_compatible)).assertExists()

        val selinux = ManagerSnapshot(
            service = ServiceState.READY,
            zygisk = ZygiskState(phase = ZygiskPhase.NEEDS_PERMISSIVE),
            selinuxState = SelinuxState(available = false),
        )
        assertEquals(ProviderSummary.SelinuxUnavailable, selinux.providerSummary())
        composeRule.runOnIdle { snapshot = selinux }
        composeRule.waitForIdle()
        composeRule.onNodeWithText(label(R.string.mgr_provider_selinux_unavailable)).assertExists()

        val long = longProviderSnapshot()
        composeRule.runOnIdle { snapshot = long }
        composeRule.waitForIdle()
        composeRule.onNodeWithText(
            listOf(long.zygisk.providerId, long.zygisk.providerVersion).joinToString(" · "),
        ).assertExists()
        composeRule.onNodeWithText(
            listOf(long.zygisk.providerName, label(R.string.mgr_provider_adapter, long.zygisk.adapter))
                .joinToString(" · "),
        ).assertExists()
    }

    @Test
    fun diagnosticsScreenShowsDisconnectedServiceAndStaleProviderWithFakeState() {
        UpdatePreferences(context).checkOnLaunch = false
        val controller = refreshedController(FakeManagerGateway())
        try {
            var snapshot by mutableStateOf(ManagerSnapshot(service = ServiceState.DOWN))
            composeRule.setContent {
                PhantomSuTheme {
                    DiagnosticsScreen(UiState(snapshot = snapshot), controller)
                }
            }
            composeRule.onNodeWithText(label(R.string.mgr_diag_unavailable)).assertExists()
            composeRule.onNodeWithText(label(R.string.mgr_diag_zygisk_unavailable)).assertExists()
            // Disconnected service never renders the injected/ready provider state.
            composeRule.onAllNodesWithText(label(R.string.mgr_provider_injected)).assertCountEquals(0)

            val stale = longProviderSnapshot()
            composeRule.runOnIdle { snapshot = stale }
            composeRule.waitForIdle()
            composeRule.onNodeWithText(label(R.string.mgr_provider_unconfirmed)).assertExists()
            composeRule.onAllNodesWithText(label(R.string.mgr_provider_injected)).assertCountEquals(0)
            composeRule.onNodeWithText("stale provider detail").assertExists()
            composeRule.onNodeWithText(
                listOf(stale.zygisk.providerName, label(R.string.mgr_provider_adapter, stale.zygisk.adapter))
                    .joinToString(" · "),
            ).assertExists()
        } finally {
            controller.dispose()
        }
    }

    private fun mountLongProviderInDiagnostics() {
        val controller = refreshedController(FakeManagerGateway())
        val long = longProviderSnapshot()
        try {
            composeRule.setContent {
                PhantomSuTheme {
                    DiagnosticsScreen(UiState(snapshot = long), controller)
                }
            }
            composeRule.onNodeWithText(label(R.string.mgr_provider_unconfirmed)).assertExists()
            composeRule.onAllNodesWithText(label(R.string.mgr_provider_injected)).assertCountEquals(0)
            composeRule.onNodeWithText(
                listOf(long.zygisk.providerId, long.zygisk.providerVersion).joinToString(" · "),
            ).assertExists()
            composeRule.onNodeWithText(
                listOf(long.zygisk.providerName, label(R.string.mgr_provider_adapter, long.zygisk.adapter))
                    .joinToString(" · "),
            ).assertExists()
            composeRule.onNodeWithText("stale provider detail").assertExists()
        } finally {
            controller.dispose()
        }
    }

    @Test
    @Config(fontScale = 2.0f)
    fun diagnosticsProviderAtLargeFontEnglishKeepsLongFakeFieldsVisible() {
        mountLongProviderInDiagnostics()
    }

    @Test
    @Config(fontScale = 2.0f, qualifiers = "zh-rCN")
    fun diagnosticsProviderAtLargeFontSimplifiedChineseKeepsLongFakeFieldsVisible() {
        assertTrue(context.getString(R.string.mgr_provider_unconfirmed).contains("确认"))
        mountLongProviderInDiagnostics()
    }
}
