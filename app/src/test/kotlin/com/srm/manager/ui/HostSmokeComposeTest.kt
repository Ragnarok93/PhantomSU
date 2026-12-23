package com.srm.manager.ui

import androidx.compose.material3.Text
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class HostSmokeComposeTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun hostRendersContent() {
        composeRule.setContent { Text("hello") }
        composeRule.onNodeWithText("hello").assertExists()
    }
}
