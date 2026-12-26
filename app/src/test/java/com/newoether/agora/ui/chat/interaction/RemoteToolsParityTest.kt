package com.newoether.agora.ui.chat.interaction

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.newoether.agora.model.ConversationTodoItem
import com.newoether.agora.viewmodel.AskUserController
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class, qualifiers = "en-w412dp-h800dp-mdpi")
class RemoteToolsParityTest {
    @get:Rule val compose = createComposeRule()

    @Test fun liveQuestionAndBothCapsulesUseOneRowAndGoalOpensTodoSheet() {
        val request = AskUserController.Request(1, "session", "Which?", listOf("A", "B"), false, true)
        var pending by mutableStateOf(true)
        var inset = 0f
        compose.setContent {
            MaterialTheme {
                val questions = if (pending) listOf(request) else emptyList()
                ConversationInteractionHost(
                    "session", if (pending) listOf(UserInteraction.Question(questions)) else emptyList(),
                    questions, true, {}, { pending = false }, { _, _, _ -> },
                ) { waiting, reveal, expanded, expansion, interaction ->
                    ConversationToolsRow(
                        "session", listOf(ConversationTodoItem("Test")), emptyList(), {}, {},
                        goal = ConversationGoal(ConversationTodoItem("Ship", "in_progress"), "In progress"),
                        hasInteraction = waiting, interactionExpanded = expanded,
                        interactionExpansion = expansion, interactionRevealKey = reveal,
                        onMessageInsetChanged = { inset = it }, interaction = interaction,
                    )
                }
            }
        }
        compose.onNodeWithText("Which?").assertIsDisplayed()
        compose.onNodeWithText("Todo").assertExists()
        compose.onNodeWithText("Goal").assertExists()
        compose.waitForIdle()
        val expandedInset = inset
        compose.mainClock.autoAdvance = false
        compose.onNodeWithText("Skip").performClick()
        compose.mainClock.advanceTimeBy(112)
        compose.waitForIdle()
        assertTrue(!pending && inset == expandedInset)
        compose.onNodeWithText("Which?", useUnmergedTree = true).assertExists()
        compose.mainClock.advanceTimeBy(144)
        compose.waitForIdle()
        // The shared row can retain its expanded inset while re-centering the remaining tools.
        compose.onNodeWithText("Which?", useUnmergedTree = true).assertExists()
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        assertTrue("Only the capsules remain: $inset / $expandedInset", inset > 0 && inset < expandedInset)
        compose.onNodeWithText("Goal").assertIsDisplayed().performClick()
        compose.onNodeWithText("Ship").assertIsDisplayed()
    }
}
