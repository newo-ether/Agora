package com.newoether.agora.ui.remote

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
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
            MaterialTheme { RemotePermissionSheet("ask", "Antigravity Desktop", {}, { fail("premature grant") }) }
        }
        compose.onNodeWithText("Full access").performClick()
        compose.onNodeWithText("Antigravity Desktop can edit files", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Codex", substring = true).assertDoesNotExist()
    }

    @Test fun selectionAppliesBeforeDismissAndSheetSlidesAway() {
        var mode by mutableStateOf("ask")
        var visible by mutableStateOf(true)
        compose.setContent {
            MaterialTheme {
                if (visible) RemotePermissionSheet(mode, "OpenCode CLI", { visible = false }, { mode = it })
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
