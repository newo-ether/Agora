package com.newoether.agora.ui.settings

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.newoether.agora.data.WebSearchKeyEditor
import com.newoether.agora.data.repository.SettingsRepository
import com.newoether.agora.viewmodel.ChatViewModel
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
        val settings = mockk<SettingsRepository>(relaxed = true)
        val viewModel = mockk<ChatViewModel>()
        val provider = MutableStateFlow("brave")
        every { viewModel.settings } returns settings
        every { settings.application.showDocumentationFab.state } returns MutableStateFlow(false)
        every { settings.webSearch.webSearchEnabled.state } returns MutableStateFlow(true)
        every { settings.webSearch.webSearchProvider.state } returns provider
        every { settings.webSearch.webSearchNumResults.state } returns MutableStateFlow(5)
        every { settings.webSearch.baseUrl } returns MutableStateFlow("")
        every { settings.webSearch.keyEditor } returns MutableStateFlow(
            WebSearchKeyEditor(mapOf("brave" to "first", "exa" to "second"), readable = true),
        )
        compose.setContent { MaterialTheme { SettingsWebSearchPage(viewModel) {} } }
        compose.onNodeWithContentDescription("Show Value").performClick()
        compose.onNodeWithContentDescription("Hide Value").assertExists()
        compose.runOnIdle { provider.value = "exa" }
        compose.onNodeWithText("Exa API Key (optional)").assertExists()
        compose.onNodeWithContentDescription("Show Value").assertExists()
        compose.onNodeWithContentDescription("Hide Value").assertDoesNotExist()
    }
}
