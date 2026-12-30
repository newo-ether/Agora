package com.newoether.agora.ui.settings

import android.app.Application
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "en-w360dp-h800dp-mdpi")
class SettingsControlsTest {
    @get:Rule val compose = createComposeRule()

    @Test fun switchHasOneSemanticTargetAndWaitsForItsOwnerToPublish() {
        var checked by mutableStateOf(false)
        var enabled by mutableStateOf(true)
        val changes = mutableListOf<Boolean>()
        compose.setContent {
            MaterialTheme {
                SettingsSwitchItem("Option", "Description", Icons.Rounded.Tune, checked, enabled = enabled) {
                    changes += it
                }
            }
        }
        compose.onAllNodes(isToggleable(), useUnmergedTree = true).assertCountEquals(1)
        val row = compose.onNode(isToggleable())
        row.assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch))
            .assert(hasText("Option")).assert(hasText("Description")).assertIsOff().performClick()
        row.assertIsOff()
        compose.runOnIdle {
            assertEquals(listOf(true), changes)
            checked = true
            enabled = false
        }
        row.assertIsOn().assertIsNotEnabled().performTouchInput { click() }
        compose.runOnIdle { assertEquals(listOf(true), changes) }
    }

    @Test fun formattedChoicesExposeSelectionRejectDisabledInputAndEmitTypedValues() {
        val changes = mutableListOf<Int>()
        var selected by mutableStateOf(1)
        compose.setContent {
            MaterialTheme {
                SettingsChoiceItem(
                    title = "Width",
                    description = "Description",
                    icon = Icons.Rounded.Tune,
                    selected = selected,
                    selectedLabel = selected.toString(),
                    choices = listOf(1 to "Default", 2 to "Blocked", 3 to "Wide"),
                    enabled = { it != 2 },
                ) { changes += it }
            }
        }
        compose.onNodeWithText("1").performClick()
        compose.onNodeWithText("Default").assertIsSelected()
        compose.onNodeWithText("Blocked").assertIsNotEnabled().performTouchInput { click() }
        compose.onNodeWithText("Wide").assertIsNotSelected().performClick()
        compose.onNode(isPopup()).assertDoesNotExist()
        compose.onNodeWithText("1").assertExists()
        compose.runOnIdle {
            assertEquals(listOf(3), changes)
            selected = 3
        }
        compose.onNodeWithText("3").performClick()
        compose.onNodeWithText("Wide").assertIsSelected().performClick()
        compose.onNode(isPopup()).assertDoesNotExist()
        compose.runOnIdle { assertEquals(listOf(3, 3), changes) }
    }
}
