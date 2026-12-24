package com.newoether.agora.ui.chat.bottombar

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.newoether.agora.model.ModelThinkingCapability
import com.newoether.agora.model.ThinkingResolution
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class ThinkingMenuItemTest {
    @get:Rule val compose = createComposeRule()

    @Test fun noEffortsToggleInPlaceAndSwitchingModelsRestoresTheEditor() {
        var capability by mutableStateOf(ModelThinkingCapability(supportedEfforts = emptyList(), supportsThinkingBudget = false))
        var enabled by mutableStateOf(true)
        val actions = mutableListOf<String>()
        compose.setContent {
            MaterialTheme {
                ThinkingMenuItem(
                    ThinkingResolution.resolve(capability, enabled, "high", false, 4096),
                    onToggle = { enabled = it; actions += "toggle:$it" },
                    onOpenSheet = { actions += "sheet" },
                )
            }
        }
        val row = compose.onNodeWithText("Thinking")
        row.performClick()
        compose.onNodeWithText("Off").assertIsDisplayed()
        row.performClick()
        compose.onNodeWithText("On").assertIsDisplayed()
        compose.onNode(isOn()).performClick()
        compose.runOnIdle {
            assertEquals(listOf("toggle:false", "toggle:true", "toggle:false"), actions)
            capability = ModelThinkingCapability(supportedEfforts = listOf("low", "high"))
        }
        row.performClick()
        compose.runOnIdle { assertEquals("sheet", actions.last()) }
        compose.onNode(isOff()).performClick()
        compose.onNodeWithText("High").assertIsDisplayed()
        row.performClick()
        compose.runOnIdle { assertEquals(listOf("sheet", "toggle:true", "sheet"), actions.takeLast(3)) }
    }
}
