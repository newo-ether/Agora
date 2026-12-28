package com.newoether.agora.ui.remote

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.remember
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import com.newoether.agora.R
import com.newoether.agora.remote.RemoteQuestion
import com.newoether.agora.ui.chat.interaction.QuestionDrafts
import com.newoether.agora.ui.chat.interaction.UserInteractionBar
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class, qualifiers = "w360dp-h800dp")
class RemoteApprovalUiTest {
    @get:Rule val compose = createComposeRule()

    private fun label(id: Int) = RuntimeEnvironment.getApplication().getString(id)

    private fun render(tool: String, raw: String, title: Int, decision: Int, expected: Boolean) {
        val question = RemoteQuestion(
            id = "request", turnId = "turn", approval = "fileChange",
            questions = listOf(RemoteQuestion.Item("decision", "fileChange", "raw fallback")),
            approvalTool = RemoteQuestion.Tool(tool, Json.parseToJsonElement(raw).jsonObject),
        )
        val source = label(R.string.remote_source_antigravity_desktop)
        val request = question.approvalCard(source, "test")
        val decisions = mutableListOf<Pair<Boolean, Boolean>>()
        compose.setContent {
            MaterialTheme {
                UserInteractionBar(
                    conversationId = "test", interactions = listOf(request), autoWrapCodeBlocks = true,
                    onSubmitQuestions = { error("Unexpected question") },
                    onSkipQuestion = { error("Unexpected skip") },
                    onShellDecision = { _, allow, always -> decisions += allow to always },
                    onHeightChanged = {}, minimizedIn = emptySet(), onMinimizedChange = { _, _ -> },
                    drafts = remember { QuestionDrafts() }, pageIn = emptyMap(), onPageChange = { _, _ -> },
                    onCardGone = {},
                )
            }
        }
        val layouts = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText(source + " · " + label(title)).assertIsDisplayed()
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        val layout = layouts.single()
        assertFalse("The file action must fit beside the source", layout.hasVisualOverflow)
        for (line in 0 until layout.lineCount) assertFalse(layout.isLineEllipsized(line))
        compose.onNodeWithText("source.kt").assertIsDisplayed()
        compose.onNodeWithText("src", substring = true).assertExists()
        compose.onNodeWithText("raw fallback").assertDoesNotExist()
        compose.onNodeWithText(label(R.string.shell_confirm_always)).assertDoesNotExist()
        compose.onNodeWithText(label(decision)).assertIsDisplayed().performClick()
        compose.waitForIdle()
        assertEquals(listOf(expected to false), decisions)
    }

    @Test fun writeUsesTheFileCardAndAllowsOnce() {
        render("file_write", """{"path":"src/source.kt","content":"val sample = 42"}""",
            R.string.tool_file_write, R.string.shell_confirm_allow, true)
    }

    @Test fun editUsesTheFileCardAndCanBeDenied() {
        render("file_edit", """{"path":"src/source.kt","old_string":"before","new_string":"after","replace_all":true}""",
            R.string.tool_file_edit, R.string.shell_confirm_deny, false)
    }
}
