package com.srm.manager.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.ghostlock.app.R
import com.srm.manager.data.DiagnosticsArchive
import com.srm.manager.data.ManagerSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class DiagnosticsPrivacyTest {
    @get:Rule
    val compose = createComposeRule()

    private val context get() = RuntimeEnvironment.getApplication()

    @Test
    fun auditIsOffByDefaultAndOptInCoversOnlyOnePreview() {
        val previews = mutableListOf<Boolean>()
        compose.setContent {
            Column { DiagnosticsPreviewControls(true) { previews.add(it) } }
        }
        val toggle = compose.onNodeWithText(context.getString(R.string.mgr_diag_include_audit, 50))
        val preview = compose.onNodeWithText(context.getString(R.string.mgr_diag_preview_archive))
        toggle.assertIsOff()
        preview.performClick()
        toggle.performClick().assertIsOn()
        preview.performClick()
        toggle.assertIsOff()
        preview.performClick()
        compose.runOnIdle { assertEquals(listOf(false, true, false), previews) }
    }

    @Test
    @Config(qualifiers = "zh-rCN", fontScale = 2.0f)
    fun chineseConsentClearsWhenAuditBecomesUnavailable() {
        val hasEntries = mutableStateOf(true)
        val previews = mutableListOf<Boolean>()
        compose.setContent {
            Column { DiagnosticsPreviewControls(hasEntries.value) { previews.add(it) } }
        }
        val toggle = compose.onNodeWithText(context.getString(R.string.mgr_diag_include_audit, 50))
        toggle.performClick().assertIsOn()
        compose.runOnIdle { hasEntries.value = false }
        toggle.assertDoesNotExist()
        compose.onNodeWithText(context.getString(R.string.mgr_diag_preview_archive)).performClick()
        compose.runOnIdle { hasEntries.value = true }
        toggle.assertIsOff()
        assertEquals(listOf(false), previews)
    }

    @Test
    fun archiveOmitsUnknownFieldsAndMultilineValues() {
        val report = DiagnosticsArchive.build(
            "0.1", 1, "test", "13", 33, ManagerSnapshot(), false,
            managerConfig = mapOf("theme_mode" to "dark", "extra" to "private-value",
                "language" to "en\nprivate-value"),
            dependencies = mapOf("catalog_supported" to "true", "extra" to "private-value"),
        )
        assertTrue(report.contains("theme_mode=dark"))
        assertTrue(report.contains("catalog_supported=true"))
        assertFalse(report.contains("private-value"))
        assertFalse(report.contains("[Recent logs]"))
    }

    @Test
    fun diagnosticTextHidesQuotedValuesAndAuthorizationHeaders() {
        val input = listOf(
            "Authorization: Basic private-value",
            "proxy-authorization: Bearer private-value",
            "refresh_token=private-value",
            "accessToken=private-value",
            "password='a private-value with spaces'",
            """{"api_key": "private-value with spaces"}""",
        )
        for (line in input) {
            assertFalse(DiagnosticsArchive.redact(line).contains("private-value"))
        }
    }

    @Test
    fun redactsTwoPartPackageNamesWithoutHidingVersionNumbers() {
        val redacted = DiagnosticsArchive.redact(
            "failed pkg=com.termux other=android.os version=v0.1 build=1.2.3",
        )
        assertFalse(redacted.contains("com.termux"))
        assertFalse(redacted.contains("android.os"))
        assertTrue(redacted.contains("version=v0.1"))
        assertTrue(redacted.contains("build=1.2.3"))
    }

    @Test
    fun includedLogEntriesAreBoundedAndStayOnOneLine() {
        val entries = (0..50).map { "item-$it\nnext " + "a".repeat(600) }
        val report = DiagnosticsArchive.build(
            "0.1", 1, "test", "13", 33, ManagerSnapshot(), false, logs = entries,
        )
        val rows = report.substringAfter("[Recent logs]\n").trimEnd().lines()
        assertEquals(50, rows.size)
        assertTrue(rows.first().startsWith("item-1 next"))
        assertTrue(rows.last().startsWith("item-50 next"))
        assertTrue(rows.all { it.length <= 500 })
    }
}
