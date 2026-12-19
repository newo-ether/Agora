package com.newoether.agora.ui.settings

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.newoether.agora.data.DefaultSystemPrompt
import com.newoether.agora.data.HtmlPreviewGuidance
import com.newoether.agora.data.PromptItemType
import com.newoether.agora.data.PromptTemplateItem
import com.newoether.agora.data.SystemPromptEntry
import com.newoether.agora.data.migrateSystemPromptsOnStartup
import com.newoether.agora.ui.motion.AgoraMotionPolicy
import com.newoether.agora.ui.motion.LocalAgoraMotionPolicy
import java.util.Locale
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "en-w400dp-h900dp-mdpi")
class SystemPromptHtmlPreviewEditorTest {
    @get:Rule val compose = createComposeRule()
    private val saves = mutableListOf<SystemPromptEntry>()
    private var backs = 0
    private val removedAction = "Add HTML Preview Guidance"

    @Test fun onlyCompleteUnescapedVariablesBecomeChips() {
        val doc = PromptDocument(emptyList(), message = false)
        val value = """\{{time}} {{memory_catalog}}{{skill_catalog}} {{time} {{unknown}}"""
        assertEquals(listOf("memory_catalog", "skill_catalog"), doc.markers(value).map { it.groupValues[1] }.toList())
    }


    @Test
    fun defaultPromptKeepsOneTextItemPerVariableGap() {
        val items = DefaultSystemPrompt.create(Locale.ENGLISH).systemItems

        assertEquals(4, items.count { it.type == PromptItemType.CUSTOM })
        assertEquals(3, items.count { it.type == PromptItemType.PREDEFINED })
        items.zipWithNext().forEach { (left, right) ->
            assertFalse(
                "adjacent text items should be merged",
                left.type == PromptItemType.CUSTOM && right.type == PromptItemType.CUSTOM,
            )
        }
        assertTrue(HtmlPreviewGuidance.isPresent(items))
    }

    @Test
    fun insertMenuNoLongerOffersHtmlGuidance() {
        showEditor(entry(emptyList()))
        compose.onNodeWithText("Add Variable").performClick()
        compose.onNodeWithText("Memory Catalog").assertExists()
        compose.onNodeWithText(removedAction).assertDoesNotExist()
    }

    @Test
    fun removingGuidanceTextFromTheMergedItemSurvivesRestart() {
        showEditor(DefaultSystemPrompt.create(Locale.ENGLISH))
        compose.onNode(hasSetTextAction() and hasText("## Interactive HTML preview", substring = true))
            .performTextReplacement("You are an assistant in Agora.")
        compose.onNodeWithContentDescription("Save").performClick()
        compose.runOnIdle {
            var restored = saves.single()
            repeat(2) {
                restored = migrateSystemPromptsOnStartup(
                    Json.decodeFromString<List<SystemPromptEntry>>(Json.encodeToString(listOf(restored))),
                    Locale.ENGLISH,
                ).single()
                assertFalse(HtmlPreviewGuidance.isPresent(restored.systemItems))
            }
        }
    }

    @Test
    fun backDiscardDoesNotSaveEditedText() {
        showEditor(entry(emptyList()))
        compose.onAllNodes(hasSetTextAction())[1].performTextReplacement("Draft text")
        compose.onNodeWithContentDescription("Back").performClick()
        compose.onNodeWithText("Discard").performClick()
        compose.runOnIdle {
            assertEquals(1, backs)
            assertTrue(saves.isEmpty())
        }
    }

    @Test fun plainAndVisualShareOneDocumentAndSaveStructuredItems() {
        showEditor(entry(listOf(text("Keep {{time}} literal "))))
        compose.onAllNodes(hasSetTextAction())[1].performTextReplacement("""\{{time}} {{memory_catalog}}""")
        compose.onNodeWithText("Plain Text").assertIsNotSelected().performClick().assertIsSelected()
        compose.onNodeWithContentDescription("Save").performClick()
        compose.runOnIdle {
            assertEquals(listOf("{{time}} ", "memory_catalog"), saves.single().systemItems.map { it.value })
        }
    }

    @Test fun messageRoleLabelsFollowTheTabAndSaveTheSamePromptKey() {
        showEditor(entry(emptyList()))
        for ((tab, label) in listOf("User" to "User Message", "Assistant" to "Assistant Reply")) {
            compose.onNodeWithText(tab).performClick()
            compose.onNodeWithText("[$label]", substring = true).assertExists()
            val plain = compose.onNodeWithText("Plain Text")
            plain.assertIsNotSelected().performClick().assertIsSelected()
            compose.onNode(hasSetTextAction() and hasText("{{prompt}}", substring = true)).assertExists()
            plain.performClick().assertIsNotSelected()
        }
        compose.onNodeWithContentDescription("Save").performClick()
        compose.runOnIdle {
            val saved = saves.single()
            for (items in listOf(saved.userItems, saved.assistantItems)) {
                assertEquals(1, items.count { it.type == PromptItemType.PREDEFINED && it.value == "prompt" })
            }
        }
    }

    private fun showEditor(entry: SystemPromptEntry) = compose.setContent {
        CompositionLocalProvider(LocalAgoraMotionPolicy provides AgoraMotionPolicy(reduceMotion = true)) {
            MaterialTheme {
                SystemPromptEditorPage(
                    entry = entry,
                    onSave = { title, system, user, assistant ->
                        saves += entry.copy(title = title, systemItems = system, userItems = user, assistantItems = assistant)
                    },
                    onBack = { backs += 1 },
                    showDocFab = false,
                )
            }
        }
    }

    private fun entry(items: List<PromptTemplateItem>) = SystemPromptEntry(
        title = "My prompt",
        systemItems = items,
        userItems = listOf(text("user prefix")),
        assistantItems = listOf(text("assistant suffix")),
    )

    private fun text(value: String) = PromptTemplateItem(type = PromptItemType.CUSTOM, value = value)
}
