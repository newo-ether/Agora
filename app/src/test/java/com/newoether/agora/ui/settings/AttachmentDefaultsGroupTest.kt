package com.newoether.agora.ui.settings

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import com.newoether.agora.data.AttachmentModes
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "en-w360dp-h800dp-mdpi")
class AttachmentDefaultsGroupTest {
    @get:Rule val compose = createComposeRule()

    @Test fun changeOnlyVideoAndHideLinkOptionsWhenOff() {
        var enabled by mutableStateOf(true)
        var modes by mutableStateOf(AttachmentModes())
        compose.setContent {
            MaterialTheme {
                AttachmentDefaultsGroup(modes, enabled, enabled) { type, link ->
                    assertEquals("video", type)
                    modes = modes.copy(video = link)
                }
            }
        }
        compose.onNodeWithText("Only new attachments", substring = true).assertDoesNotExist()
        for (label in listOf("Photos", "Videos", "PDF", "Other Files")) {
            compose.onNodeWithText(label).assertWidthIsEqualTo(360.dp).assertHeightIsAtLeast(64.dp)
        }
        compose.onNodeWithText("Videos").performClick()
        compose.onNodeWithText("Embed Frames").performClick()
        compose.runOnIdle {
            assertEquals(AttachmentModes(video = false), modes)
            enabled = false
        }
        compose.onNodeWithText("Sandbox is off", substring = true).assertDoesNotExist()
        compose.onAllNodesWithText("Sandbox Link").assertCountEquals(0)
        compose.onNodeWithText("PDF").assertHasNoClickAction()
        compose.onNodeWithText("Embed Pages").assertIsDisplayed()
        compose.runOnIdle { enabled = true }
        compose.onAllNodesWithText("Sandbox Link").assertCountEquals(2)
        compose.onNodeWithText("Embed Frames").assertIsDisplayed()
    }
}
