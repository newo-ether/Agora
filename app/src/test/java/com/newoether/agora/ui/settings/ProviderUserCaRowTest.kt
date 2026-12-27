package com.newoether.agora.ui.settings

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.newoether.agora.data.newProviderEditorDraft
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "en-w360dp-h800dp-mdpi")
class ProviderUserCaRowTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun singleSwitchExplainsTheHostAndClearsOnHostChange() {
        var draft by mutableStateOf(newProviderEditorDraft("1h"))
        compose.setContent {
            MaterialTheme { ProviderUserCaRow(draft, enabled = true) { draft = it } }
        }
        val row = compose.onNode(isToggleable())
        row.assertIsOff().assertIsNotEnabled()
        compose.runOnIdle { draft = draft.withBaseUrl("https://Relay.Example:443/v1?key=unused") }
        row.assertIsEnabled().assertIsOff().assert(hasText("relay.example", substring = true))
        row.performClick().assertIsOn()
        compose.runOnIdle {
            assertEquals("relay.example", draft.userCaHost)
            draft = draft.withBaseUrl("https://other.example/v1")
        }
        row.assertIsOff().assertIsEnabled().assert(hasText("other.example", substring = true))
        row.performClick().assertIsOn()
        compose.runOnIdle { draft = draft.withBaseUrl("http://other.example/v1") }
        row.assertIsOff().assertIsNotEnabled()
    }
}
