package com.srm.manager.ui

import android.content.res.Configuration
import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.test.platform.app.InstrumentationRegistry
import com.ghostlock.app.R
import com.ghostlock.app.ui.phantomColors
import com.srm.manager.data.PackageProvenance
import com.srm.manager.data.PackageProvenanceKind
import com.srm.manager.data.PackageReview
import com.srm.manager.data.PackageWarning
import com.srm.manager.data.RecoveryDiagnostic
import com.srm.manager.data.RiskProtectionState
import com.srm.manager.data.VersionChange
import java.io.File
import java.util.Locale
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain

/**
 * Renders the visible B4 warning and recovery diagnostics with the real
 * composables and local resources for visual acceptance evidence.
 */
class ReplacementSafetyScreenshotInstrumentedTest {
    private val compose = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(DeviceReadyRule()).around(compose)

    private fun review() = PackageReview(
        provenance = PackageProvenance(
            kind = PackageProvenanceKind.LOCAL_FILE,
            label = "Local file",
            sourceUrl = null,
            expectedModuleId = "fixture-module",
        ),
        archiveName = "fixture-module.zip",
        archiveBytes = 2048,
        computedSha256 = "a".repeat(64),
        digestExpected = "a".repeat(64),
        moduleId = "fixture-module",
        moduleName = "Fixture Module",
        moduleVersion = "2.0.0",
        moduleVersionCode = 2,
        installedVersion = "1.0.0",
        installedVersionCode = 1,
        versionChange = VersionChange.UPGRADE,
        warnings = listOf(PackageWarning.UnsafeReplacement),
    )

    private fun saveScreenshot(name: String): File {
        compose.waitForIdle()
        val bitmap = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
        assertTrue("Screenshot capture failed for $name", bitmap != null)
        val dir = File(
            InstrumentationRegistry.getInstrumentation().targetContext.getExternalFilesDir(null),
            "b4-screenshots",
        ).apply { mkdirs() }
        val file = File(dir, "$name.png")
        file.outputStream().use { output ->
            assertTrue(bitmap!!.compress(Bitmap.CompressFormat.PNG, 100, output))
        }
        bitmap.recycle()
        assertTrue("Screenshot $name is empty", file.length() > 1024)
        return file
    }

    private fun withLargeFont(large: Boolean, block: () -> Unit) {
        if (!large) {
            block()
            return
        }
        val resources = compose.activity.resources
        val previous = Configuration(resources.configuration)
        val scaled = Configuration(previous).apply { fontScale = 2.0f }
        @Suppress("DEPRECATION")
        resources.updateConfiguration(scaled, resources.displayMetrics)
        try {
            block()
        } finally {
            @Suppress("DEPRECATION")
            resources.updateConfiguration(previous, resources.displayMetrics)
        }
    }

    private fun renderWarning(name: String, dark: Boolean, zh: Boolean, large: Boolean) = withLargeFont(large) {
        val base = compose.activity
        val localized = if (zh) {
            val configuration = Configuration(base.resources.configuration)
            configuration.setLocale(Locale.SIMPLIFIED_CHINESE)
            base.createConfigurationContext(configuration)
        } else {
            base
        }
        val warning = localized.getString(R.string.mgr_review_warn_unsafe_replacement)
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(
                LocalContext provides localized,
                LocalResources provides localized.resources,
                LocalDensity provides Density(density.density, if (large) 2.0f else density.fontScale),
            ) {
                MaterialTheme(colorScheme = phantomColors(dark)) {
                    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                        Box(Modifier.fillMaxSize()) {
                            PackageReviewDialog(
                                review = review(),
                                riskProtection = RiskProtectionState.ENABLED,
                                onCancel = {},
                                onConfirm = {},
                            )
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText(warning, substring = true).performScrollTo().assertIsDisplayed()
        saveScreenshot(name)
    }

    private fun renderFeedback(name: String, dark: Boolean, zh: Boolean, large: Boolean) = withLargeFont(large) {
        val base = compose.activity
        val localized = if (zh) {
            val configuration = Configuration(base.resources.configuration)
            configuration.setLocale(Locale.SIMPLIFIED_CHINESE)
            base.createConfigurationContext(configuration)
        } else {
            base
        }
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(
                LocalContext provides localized,
                LocalResources provides localized.resources,
                LocalDensity provides Density(density.density, if (large) 2.0f else density.fontScale),
            ) {
                MaterialTheme(colorScheme = phantomColors(dark)) {
                    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Card(
                                shape = RoundedCornerShape(16.dp),
                                colors = CardDefaults.cardColors(
                                    containerColor = MaterialTheme.colorScheme.secondaryContainer,
                                ),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    val message = safetyDiagnosticText(RecoveryDiagnostic.PRESERVATION_UNKNOWN)
                                    Text(
                                        message,
                                        modifier = Modifier.weight(1f).semantics { error(message) },
                                        fontSize = 13.sp,
                                        color = MaterialTheme.colorScheme.error,
                                    )
                                    TextButton(onClick = {}) {
                                        Text(localized.getString(R.string.mgr_action_dismiss))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
        val message = localized.getString(R.string.mgr_safety_preservation_unknown)
        compose.onNodeWithText(message).assertIsDisplayed()
        saveScreenshot(name)
    }

    @Test
    fun reviewWarningEnglishLight() = renderWarning("b4-review-warning-en-light", dark = false, zh = false, large = false)

    @Test
    fun reviewWarningEnglishDark() = renderWarning("b4-review-warning-en-dark", dark = true, zh = false, large = false)

    @Test
    fun reviewWarningChinese() = renderWarning("b4-review-warning-zh", dark = false, zh = true, large = false)

    @Test
    fun reviewWarningLargeText() = renderWarning("b4-review-warning-large-text", dark = false, zh = false, large = true)

    @Test
    fun safetyFeedbackEnglishLight() = renderFeedback("b4-safety-feedback-en-light", dark = false, zh = false, large = false)

    @Test
    fun safetyFeedbackEnglishDark() = renderFeedback("b4-safety-feedback-en-dark", dark = true, zh = false, large = false)

    @Test
    fun safetyFeedbackChinese() = renderFeedback("b4-safety-feedback-zh", dark = false, zh = true, large = false)

    @Test
    fun safetyFeedbackLargeText() = renderFeedback("b4-safety-feedback-large-text", dark = false, zh = false, large = true)
}
