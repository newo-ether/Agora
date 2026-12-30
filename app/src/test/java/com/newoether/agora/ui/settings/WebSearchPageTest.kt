package com.newoether.agora.ui.settings

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.newoether.agora.data.WebSearchKeyEditor
import com.newoether.agora.data.repository.WebSearchSettings
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "en-w360dp-h800dp-mdpi")
class WebSearchPageTest {
    @get:Rule val compose = createComposeRule()

    @Test fun revealingOneProviderDoesNotRevealItsReplacement() {
        val settings = mockk<WebSearchSettings>(relaxed = true)
        val provider = MutableStateFlow("brave")
        val documentation = MutableStateFlow(false)
        every { settings.webSearchEnabled.state } returns MutableStateFlow(true)
        every { settings.webSearchProvider.state } returns provider
        every { settings.webSearchNumResults.state } returns MutableStateFlow(5)
        every { settings.baseUrl } returns MutableStateFlow("")
        every { settings.keyEditor } returns MutableStateFlow(
            WebSearchKeyEditor(mapOf("brave" to "first", "exa" to "second"), readable = true),
        )
        compose.setContent { MaterialTheme { SettingsWebSearchPage(settings, documentation) {} } }
        compose.onNodeWithContentDescription("Show Value").performClick()
        compose.onNodeWithContentDescription("Hide Value").assertExists()
        compose.runOnIdle { provider.value = "exa" }
        compose.onNodeWithText("Exa API Key (optional)").assertExists()
        compose.onNodeWithContentDescription("Show Value").assertExists()
        compose.onNodeWithContentDescription("Hide Value").assertDoesNotExist()
    }
}
