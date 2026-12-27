package com.newoether.agora.ui.remote

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.newoether.agora.remote.RemotePermission
import com.newoether.agora.remote.RemotePermissionCatalog
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class, qualifiers = "en-w412dp-h800dp-mdpi")
class RemotePermissionSheetTest {
    @get:Rule val compose = createComposeRule()

    @Test fun fullAccessWarningNamesTheActualClient() {
        compose.setContent {
            MaterialTheme { RemotePermissionSheet("ask", "DeepSeek Harness", RemotePermission.choices("deepseek", null), {}, { fail("premature grant") }) }
        }
        compose.onNodeWithText("Full access").performClick()
        compose.onNodeWithText("DeepSeek Harness can edit files", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Codex", substring = true).assertDoesNotExist()
    }

    @Test fun harnessOnlyOffersNativeChoicesAndRechecksBeforeConfirmingAutoReview() {
        var choices by mutableStateOf(RemotePermission.choices("deepseek",
            RemotePermissionCatalog(listOf("read-only", "ask", "auto", "guardian"))))
        compose.setContent {
            MaterialTheme { RemotePermissionSheet("ask", "DeepSeek Harness", choices, {}, { fail("premature grant") }) }
        }
        compose.onNodeWithText("Read Only").assertIsDisplayed()
        compose.onNodeWithText("Workspace Write").assertIsSelected()
        compose.onNodeWithText("Approve for me").assertDoesNotExist()
        compose.onNodeWithText("Full access").assertDoesNotExist()
        compose.onNodeWithText("Auto review (EXP)").performClick()
        compose.onNodeWithText("DeepSeek Harness can approve", substring = true).assertIsDisplayed()
        compose.runOnIdle { choices = choices - RemotePermission.AUTO_REVIEW }
        compose.onNodeWithText("Auto review (EXP)").assertDoesNotExist()
        compose.onNodeWithText("DeepSeek Harness can approve", substring = true).assertDoesNotExist()
    }

    @Test fun selectionAppliesBeforeDismissAndSheetSlidesAway() {
        var mode by mutableStateOf("ask")
        var visible by mutableStateOf(true)
        compose.setContent {
            MaterialTheme {
                if (visible) RemotePermissionSheet(mode, "Codex CLI", RemotePermission.choices("codex", null), { visible = false }, { mode = it })
            }
        }
        val option = compose.onNodeWithText("Approve for me")
        option.assertIsDisplayed()
        compose.mainClock.autoAdvance = false
        option.performClick()
        compose.mainClock.advanceTimeBy(64)
        compose.runOnIdle {
            assertEquals("guardian", mode)
            assertTrue(visible)
        }
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        assertFalse(visible)
    }
}
