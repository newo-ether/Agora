package com.newoether.agora.ui.settings

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "en-w410dp-h900dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SettingsHeadingTest {
    @get:Rule val compose = createComposeRule()

    @Test fun addressMenuAndIconStayCentered() = checkAddress(400, 1f, LayoutDirection.Ltr)

    @Test fun narrowRtlLargeText() = checkAddress(320, 1.3f, LayoutDirection.Rtl)

    private fun checkAddress(width: Int, scale: Float, direction: LayoutDirection) {
        var value by mutableStateOf("https://example.test")
        compose.setContent {
            CompositionLocalProvider(
                LocalDensity provides Density(1f, scale),
                LocalLayoutDirection provides direction,
            ) {
                MaterialTheme(colorScheme = if (scale > 1) lightColorScheme() else darkColorScheme()) {
                    Box(Modifier.width(width.dp)) {
                        SettingsIconContent(Icons.Rounded.Link) {
                            TailcatField("Server URL", value, { value = it }, "URL")
                        }
                    }
                }
            }
        }
        fun checkCenters(label: String, choice: String) {
            val icon = compose.onNodeWithTag("settings-leading-icon").fetchSemanticsNode().boundsInRoot
            val heading = compose.onNodeWithText(label).fetchSemanticsNode().boundsInRoot
            val selector = compose.onNodeWithText(choice).fetchSemanticsNode().boundsInRoot
            assertTrue(heading.width > 0 && !heading.overlaps(selector))
            assertEquals(16f, heading.top, 1f)
            compose.onNodeWithText(choice).assertTouchHeightIsEqualTo(48.dp)
            assertEquals(heading.center.y, icon.center.y, 1f)
            assertEquals(selector.center.y, icon.center.y, 1f)
        }
        checkCenters("Server URL", "IP / URL")
        compose.onNodeWithText("IP / URL").performClick()
        compose.onNodeWithText("Tailcat").assertIsDisplayed().performClick()
        compose.waitForIdle()
        checkCenters("Tailcat Address", "Tailcat")
        compose.onNodeWithText("Tailcat").performClick()
        compose.onNodeWithText("IP / URL").assertIsDisplayed().performClick()
        compose.waitForIdle()
        assertEquals("https://example.test", value)
        checkCenters("Server URL", "IP / URL")
    }

    @Test fun secondFieldAndSupportingTextDoNotMoveTheLeadingIcon() {
        compose.setContent {
            MaterialTheme {
                SettingsIconContent(Icons.Rounded.Link) {
                    McpLabeledField("Name", "", {}, supportingText = "Support")
                    McpLabeledField("Description", "", {})
                }
            }
        }
        val center = compose.onNodeWithTag("settings-leading-icon").fetchSemanticsNode().boundsInRoot.center
        val name = compose.onNodeWithText("Name").fetchSemanticsNode().boundsInRoot
        assertEquals(16f, name.top, 1f)
        assertEquals(name.center.y, center.y, 1f)
        assertEquals(16f, name.left - center.x - 12f, 1f)
    }
}
