package com.srm.manager.ui

import android.content.res.Configuration
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.test.platform.app.InstrumentationRegistry
import com.ghostlock.app.R
import com.ghostlock.app.ui.OnboardingDialog
import java.util.Locale
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain

/** Large-font and localized onboarding rendering with reachable controls. */
class OnboardingLargeFontInstrumentedTest {
    private val compose = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(DeviceReadyRule()).around(compose)

    private fun label(id: Int): String =
        InstrumentationRegistry.getInstrumentation().targetContext.getString(id)

    @Test
    fun largeFontKeepsContentAndAcceptReachable() {
        var accepted by mutableStateOf(false)
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, 2.0f)) {
                MaterialTheme {
                    Box(Modifier.fillMaxSize()) {
                        OnboardingDialog(onAccept = { accepted = true })
                    }
                }
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText(label(R.string.mgr_host_onboarding_title)).assertIsDisplayed()
        compose.onNodeWithText(label(R.string.mgr_host_onboarding_data_loss))
            .performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(label(R.string.mgr_host_onboarding_accept))
            .assertIsDisplayed().assertIsEnabled().performClick()
        compose.runOnIdle { assertTrue(accepted) }
    }

    @Test
    fun simplifiedChineseAtLargeFontShowsLocalizedContentAndReachableAccept() {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        val configuration = Configuration(base.resources.configuration)
        configuration.setLocale(Locale.SIMPLIFIED_CHINESE)
        val chinese = base.createConfigurationContext(configuration)
        var accepted by mutableStateOf(false)
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(
                LocalContext provides chinese,
                LocalResources provides chinese.resources,
                LocalDensity provides Density(density.density, 2.0f),
            ) {
                MaterialTheme {
                    Box(Modifier.fillMaxSize()) {
                        OnboardingDialog(onAccept = { accepted = true })
                    }
                }
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText("使用 PhantomSU 之前").assertIsDisplayed()
        compose.onNodeWithText("数据丢失风险", substring = true)
            .performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("我了解").assertIsDisplayed().assertIsEnabled().performClick()
        compose.runOnIdle { assertTrue(accepted) }
    }
}
