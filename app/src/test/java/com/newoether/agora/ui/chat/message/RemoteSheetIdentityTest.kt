package com.newoether.agora.ui.chat.message

import android.app.Application
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.newoether.agora.model.ChatMessage
import com.newoether.agora.model.MessageSegment
import com.newoether.agora.model.MessageStatus
import com.newoether.agora.model.Participant
import com.newoether.agora.ui.theme.AgoraTheme
import kotlinx.coroutines.flow.flowOf
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "en-w500dp-h900dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)class RemoteSheetIdentityTest {
    @get:Rule val compose = createComposeRule()

    private fun tool(id: String) = MessageSegment(
        type = "tool", content = "", toolName = id, remoteToolSource = "filo",
        toolCallId = id, remoteSegmentId = "node:$id", toolArgs = "{}", toolResult = "ok",
    )

    @Test fun flatDetailStaysOnTheToolThatWasTapped() = exercise(false)

    @Test fun groupedDetailKeepsItsPagesWhenTheTreeChanges() = exercise(true)

    private fun exercise(group: Boolean) {
        val first = tool("older")
        val selected = tool("selected")
        val unrelated = tool("unrelated")
        val initial = ChatMessage(id = "response", text = "", participant = Participant.MODEL,
            status = MessageStatus.SUCCESS, segments = listOf(first, selected))
        var visible by mutableStateOf(listOf(initial))
        compose.setContent {
            AgoraTheme {
                MessageSegmentDetailHost("owner", visible, null, { flowOf(null) },
                    parseInlineDollarMath = false, onMediaClick = { _, _ -> }) { open ->
                    Button(onClick = {
                        open(initial, if (group) listOf(0, 1) else listOf(1), group)
                    }) { Text("Open") }
                }
            }
        }
        compose.onNodeWithText("Open").performClick()
        if (group) compose.onNodeWithText("Selected").performClick()
        compose.onNodeWithText("Selected").assertExists()
        compose.runOnIdle { visible = listOf(initial.copy(segments = listOf(selected, unrelated, first))) }
        compose.onNodeWithText("Unrelated").assertDoesNotExist()
        compose.onNodeWithText("Selected").assertExists()
        compose.runOnIdle { visible = emptyList() }
        compose.onNodeWithText("Selected").assertExists()
        compose.runOnIdle { visible = listOf(initial.copy(segments = listOf(first, unrelated))) }
        compose.onNodeWithText("Selected").assertExists()
        compose.onNodeWithText("Unrelated").assertDoesNotExist()
    }
}
