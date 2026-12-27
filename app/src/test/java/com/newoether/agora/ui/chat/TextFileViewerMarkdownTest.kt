package com.newoether.agora.ui.chat

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import com.newoether.agora.ui.theme.AgoraTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "en-w400dp-h900dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TextFileViewerMarkdownTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun fencedAndIndentedCodeFollowOnlyCodeFontSizeAndKeepLongLinesUnwrapped() {
        var uiScale by mutableIntStateOf(100)
        var codeSize by mutableIntStateOf(14)
        val prose = "Preview prose."
        val fenced = "fenced ".repeat(16).trimEnd()
        val indented = "indented ".repeat(16).trimEnd()
        val blocks = listOf(fenced, indented)
        val content = "$prose\n\n```kotlin\n$fenced\n```\n\n    $indented"

        compose.setContent {
            AgoraTheme(uiFontScalePercent = uiScale, codeBlockFontSizeSp = codeSize) {
                TextFileViewer(content = content, fileName = "attachment.md", onClose = {})
            }
        }

        val baselineProse = layout(prose).size
        val baselineCode = blocks.associateWith { layout(it).size }

        compose.runOnIdle { uiScale = 150 }
        val enlargedProse = layout(prose).size
        assertTrue(enlargedProse.height > baselineProse.height)
        for (block in blocks) {
            assertEquals(baselineCode.getValue(block), layout(block).size)
        }

        compose.runOnIdle { codeSize = 20 }
        assertEquals(enlargedProse, layout(prose).size)
        for (block in blocks) {
            val enlargedCode = layout(block)
            assertTrue(enlargedCode.size.height > baselineCode.getValue(block).height)
            assertEquals(1, enlargedCode.lineCount)
            assertEquals(block.length, enlargedCode.getLineEnd(0, visibleEnd = true))
        }
    }

    private fun layout(text: String): TextLayoutResult {
        // Markdown can rebuild its asynchronous content after either typography change.
        compose.waitUntil(5_000) {
            compose.onAllNodesWithText(text, useUnmergedTree = true).fetchSemanticsNodes().size == 1
        }
        val layouts = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText(text, useUnmergedTree = true)
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        return layouts.single()
    }
}
