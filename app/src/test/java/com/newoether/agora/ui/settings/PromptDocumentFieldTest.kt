package com.newoether.agora.ui.settings

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import com.newoether.agora.data.PredefinedVariables
import com.newoether.agora.data.PromptItemType
import com.newoether.agora.data.PromptTemplateItem
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = Application::class, qualifiers = "en-w400dp-h900dp-mdpi")
class PromptDocumentFieldTest {
    @get:Rule val compose = createComposeRule()
    private lateinit var view: View
    private lateinit var outer: ScrollState
    private val chipColor = Color(0xff00ff00)
    private fun host(body: String) {
        val document = PromptDocument(listOf(
            PredefinedVariables.promptItem(),
            PromptTemplateItem(type = PromptItemType.CUSTOM, value = body),
        ), message = true)
        compose.setContent {
            MaterialTheme(colorScheme = lightColorScheme(secondaryContainer = chipColor)) {
                view = LocalView.current
                var plain by remember { mutableStateOf(false) }
                outer = rememberScrollState(100)
                Column(Modifier.fillMaxSize().verticalScroll(outer)) {
                    Spacer(Modifier.height(160.dp))
                    PromptDocumentField(document, plain, { plain = it }, {}, { "User Message" })
                    Spacer(Modifier.fillMaxWidth().height(1200.dp).testTag("outside"))
                }
            }
        }
        compose.waitForIdle()
    }

    @Test fun plainTextPreservesTheRichEditorBodyTypography() {
        host(" Body text")
        fun layout(): TextLayoutResult {
            val results = mutableListOf<TextLayoutResult>()
            compose.onNode(hasSetTextAction()).performSemanticsAction(SemanticsActions.GetTextLayoutResult) {
                it(results)
            }
            return results.single()
        }
        val rich = layout().layoutInput
        compose.onNode(isToggleable()).performClick()
        val plain = layout().layoutInput
        assertTrue(plain.text.text.contains("{{prompt}}"))
        assertEquals(rich.style, plain.style)
    }

    @Test fun draggingPastEitherBoundaryDoesNotMoveThePage() {
        host("\nLine".repeat(42))
        val field = compose.onNode(hasSetTextAction())
        repeat(2) {
            repeat(5) { field.performTouchInput { swipeUp() } }
            compose.runOnIdle { assertEquals(100, outer.value) }
            repeat(5) { field.performTouchInput { swipeDown() } }
            compose.runOnIdle { assertEquals(100, outer.value) }
            compose.onNode(isToggleable()).performClick()
        }
        compose.onNodeWithTag("outside").performTouchInput { swipeUp() }
        compose.runOnIdle { assertTrue(outer.value > 100) }
    }

    @Test fun shortDocumentAlsoKeepsGesturesInsideTheField() {
        host("")
        val field = compose.onNode(hasSetTextAction())
        field.performTouchInput { swipeUp() }
        compose.runOnIdle { assertEquals(100, outer.value) }
        field.performTouchInput { swipeDown() }
        compose.runOnIdle { assertEquals(100, outer.value) }
    }

    private fun chipWidths(): List<Int> {
        val bounds = compose.onNode(hasSetTextAction()).fetchSemanticsNode().boundsInRoot
        return compose.runOnIdle {
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            try {
                view.draw(Canvas(bitmap))
                val row = IntArray(view.width)
                val argb = chipColor.toArgb()
                (bounds.top.toInt() until bounds.bottom.toInt()).map { y ->
                    bitmap.getPixels(row, 0, row.size, 0, y, row.size, 1)
                    val first = row.indexOf(argb)
                    if (first < 0) 0 else row.lastIndexOf(argb) - first + 1
                }.filter { it > 0 }
            } finally {
                bitmap.recycle()
            }
        }
    }

    @Test fun roundedBackgroundFollowsTextAndIsDrawnOnlyInRichMode() {
        host("\nLine".repeat(42))
        val widths = chipWidths()
        assertTrue("The transformed variable has a filled background", widths.size > 5)
        assertTrue("Top corners are inset", widths.first() < widths.max())
        val field = compose.onNode(hasSetTextAction())
        field.performTouchInput { swipeUp() }
        assertTrue(chipWidths().isEmpty())
        repeat(4) { field.performTouchInput { swipeDown() } }
        assertEquals(widths, chipWidths())
        compose.onNode(isToggleable()).performClick()
        assertTrue(chipWidths().isEmpty())
    }
}
