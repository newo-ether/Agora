package com.newoether.agora.ui.settings

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "en-w360dp-h800dp-mdpi")
class DeepSeekSearchKeyRowTest {
    @get:Rule val compose = createComposeRule()

    @Test fun usesTheProviderNameAndCanBeSwitchedOffIfTheSavedKeyDisappears() {
        var selected by mutableStateOf(false)
        var eligible by mutableStateOf(false)
        compose.setContent {
            MaterialTheme { DeepSeekSearchKeyRow(selected, eligible) { selected = it } }
        }
        val toggle = compose.onNode(isToggleable())
        toggle.assertIsOff().assertIsNotEnabled().assert(hasText("DeepSeek", substring = true))
        compose.runOnIdle { eligible = true }
        toggle.assertIsEnabled().performClick().assertIsOn()
        compose.runOnIdle { eligible = false }
        toggle.assertIsEnabled().performClick().assertIsOff().assertIsNotEnabled()
        compose.runOnIdle { assertEquals(false, selected) }
    }
}
