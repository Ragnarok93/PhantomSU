import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.ghostlock.app.ui.*
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class ComponentTest {
    @get:Rule val compose = createComposeRule()

    private val tab = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)
    private val choices = listOf(0 to "Immediately", 60 to "1 minute", 300 to "5 minutes")

    @Test
    fun narrowLargeTextChoicesStackAndRemainSelectable() {
        compose.setContent {
            var selected by remember { mutableStateOf(60) }
            CompositionLocalProvider(LocalDensity provides Density(1f, 1.8f)) {
                Box(Modifier.width(252.dp)) { SettingChoices(choices, selected) { selected = it } }
            }
        }
        val bounds = choices.map { (_, text) ->
            compose.onNodeWithText(text).assertIsDisplayed().assertHeightIsAtLeast(48.dp)
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))
                .fetchSemanticsNode().boundsInRoot
        }
        assertTrue(bounds.zipWithNext().all { (a, b) -> a.bottom <= b.top })
        compose.onNodeWithText("1 minute").assertIsSelected()
        compose.onNodeWithText("5 minutes").performClick().assertIsSelected()
        compose.onNodeWithText("1 minute").assertIsNotSelected()
    }

    private fun navigation(width: Int, scale: Float, floating: Boolean) {
        val items = listOf("Home", "Superuser", "Modules", "Settings").map { NavItem(it, it, Icons.Outlined.Home) }
        compose.setContent {
            var selected by remember { mutableStateOf("Home") }
            MaterialTheme(colorScheme = phantomColors(false)) {
                CompositionLocalProvider(LocalDensity provides Density(1f, scale)) {
                    Box(Modifier.width(width.dp)) {
                        PhantomNavigation(items, selected, floating, { selected = it })
                    }
                }
            }
        }
        compose.onAllNodes(tab).assertCountEquals(4)
        for (item in items) {
            val label = hasText(item.title) or hasContentDescription(item.title)
            compose.onNode(tab and label).assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
                .performClick().assertIsSelected()
            compose.onAllNodes(tab and isSelected()).assertCountEquals(1)
        }
    }

    @Test fun pillShowsAllLabelsAtPhoneWidth() {
        navigation(360, 1f, true)
        compose.onNodeWithText("Superuser").assertIsDisplayed()
    }

    @Test fun pillRetainsAccessibleNamesAtLargeScale() = navigation(320, 2f, true)
    @Test fun standardNavigationRemainsAvailable() = navigation(320, 2f, false)

    @Test fun allStockTextPairsHaveReadableContrast() {
        for (dark in listOf(true, false)) with(phantomColors(dark)) {
            for ((ink, paper) in listOf(
                onSurface to surface, onSurfaceVariant to surfaceContainer, primary to surface,
                onPrimary to primary, onPrimaryContainer to primaryContainer, onErrorContainer to errorContainer,
            )) {
                val a = ink.luminance() + 0.05f
                val b = paper.luminance() + 0.05f
                assertTrue("Poor contrast for $ink on $paper", maxOf(a, b) / minOf(a, b) >= 4.5f)
            }
        }
    }

    @Test fun disabledToggleHasOneAccessibleTargetAndCannotChangeState() {
        compose.setContent {
            AppearanceToggle("Lock", false, enabled = false) { error("Disabled switch changed") }
        }
        val switch = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch)
        compose.onAllNodes(switch).assertCountEquals(1)
        compose.onNode(switch and hasText("Lock")).assertIsNotEnabled().assertIsOff()
            .assertHeightIsAtLeast(48.dp)
    }

    @Test fun overviewKeepsUnknownCountsSeparateFromZeroAndRoutesClicks() {
        var destination = ""
        compose.setContent {
            Column(Modifier.width(320.dp)) {
                OverviewCounts("Apps", "0", { destination = "apps" }, "Modules", "—", { destination = "modules" })
            }
        }
        compose.onNode(hasText("Apps") and hasText("0")).performClick()
        org.junit.Assert.assertEquals("apps", destination)
        compose.onNode(hasText("Modules") and hasText("—")).performClick()
        org.junit.Assert.assertEquals("modules", destination)
    }

    @Test fun headingsAndThemeOptionsRemainDiscoverable() {
        compose.setContent {
            Box(Modifier.width(360.dp)) {
                PhantomGroup("Appearance") {
                    SettingChoices(listOf(0 to "System", 1 to "Light", 2 to "Dark"), 1) {}
                }
            }
        }
        compose.onNodeWithText("Appearance").assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
        compose.onNodeWithText("Light").assertIsSelected()
        val first = compose.onNodeWithText("System").fetchSemanticsNode().boundsInRoot
        val last = compose.onNodeWithText("Dark").fetchSemanticsNode().boundsInRoot
        assertTrue(first.top == last.top && first.right < last.left)
    }
}
