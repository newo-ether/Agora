package com.newoether.agora.ui.settings

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import com.newoether.agora.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "en-rUS-w360dp-h640dp")
class ModelContextFieldTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun enterOverrideClearAndChangeUnrecognizedModel() {
        val app = RuntimeEnvironment.getApplication()
        var model by mutableStateOf("OpenAI:gpt-4o")
        var global by mutableStateOf(65_536)
        lateinit var draft: ModelContextDraft
        compose.setContent {
            MaterialTheme {
                draft = rememberModelContextDraft(null, null)
                ModelContextField(draft, model, global)
            }
        }
        compose.onNodeWithText(app.getString(R.string.model_context_auto, 128_000)).assertIsDisplayed()
        compose.runOnIdle { assertNull(draft.edit) }
        val input = compose.onNode(hasSetTextAction())
        input.performTextReplacement("10")
        compose.runOnIdle { assertFalse(draft.valid) }
        compose.onNodeWithText(app.getString(R.string.model_context_invalid)).assertIsDisplayed()
        input.performTextReplacement("512K")
        compose.runOnIdle {
            assertEquals(524_288, draft.edit?.tokens)
            model = "Relay:unknown-private-model"
        }
        compose.onNodeWithText(app.getString(R.string.model_context_reset, global)).assertIsDisplayed()
        compose.onNodeWithContentDescription(app.getString(R.string.gen_reset)).performClick()
        compose.runOnIdle {
            assertNull(requireNotNull(draft.edit).tokens)
            global = 131_072
        }
        compose.onNodeWithText(app.getString(R.string.model_context_global, global)).assertIsDisplayed()
    }

    @Test
    fun exactTokenValuesLocalizedDigitsAndBoundedShortcuts() {
        assertEquals(1_050_000, parseModelContext("1050000"))
        assertEquals(1_048_576, parseModelContext("1m"))
        assertEquals(262_144, parseModelContext("٢٥٦k"))
        assertEquals(128, parseModelContext(" 128 "))
        listOf("", "0", "125", "-999", "100000001", "2147483647M", "5Kx", "4e5", "8.5").forEach {
            assertNull(it, parseModelContext(it))
        }
        assertNull(ModelContextDraft("80000", changed = false) {}.edit)
    }
}
