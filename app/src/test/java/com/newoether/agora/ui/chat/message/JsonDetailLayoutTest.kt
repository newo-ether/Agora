package com.newoether.agora.ui.chat.message

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "en-w420dp-h900dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class JsonDetailLayoutTest {
    @get:Rule val compose = createComposeRule()
    private val document = mutableStateOf("")
    private val width = mutableStateOf(300)
    private val scale = mutableStateOf(1f)
    private val rtl = mutableStateOf(false)
    private val sentence = "Maximum number of items to return."

    private fun mount(source: String) {
        document.value = source
        compose.setContent {
            CompositionLocalProvider(
                LocalDensity provides Density(1f, scale.value),
                LocalLayoutDirection provides if (rtl.value) LayoutDirection.Rtl else LayoutDirection.Ltr,
            ) {
                MaterialTheme {
                    Box(Modifier.width(width.value.dp).verticalScroll(rememberScrollState()).testTag("json")) {
                        JsonOrPlainView(document.value)
                    }
                }
            }
        }
    }

    private fun text(value: String): SemanticsNodeInteraction {
        compose.waitUntil(5_000) { compose.onAllNodesWithText(value).fetchSemanticsNodes().isNotEmpty() }
        return compose.onNodeWithText(value)
    }

    private fun layout(value: String): TextLayoutResult {
        val results = mutableListOf<TextLayoutResult>()
        text(value).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
        return results.single().also {
            println("root=${width.value} scale=${scale.value} rtl=${rtl.value} chars=${value.length} available=${it.layoutInput.constraints.maxWidth} width=${it.size.width} lines=${it.lineCount}")
            assertFalse(it.hasVisualOverflow)
            assertEquals(value.length, it.getLineEnd(it.lineCount - 1))
        }
    }

    private fun bounds(value: String) = text(value).getUnclippedBoundsInRoot()

    @Test fun findRemoteToolsUsesTheRemainingRootWidthForTheLimitDescription() {
        mount("""{"data":{"tools":[{"input_schema":{"properties":{"limit":{"description":"$sentence","default":7}}}}]}}""")
        val description = layout(sentence)
        assertEquals(252, description.layoutInput.constraints.maxWidth)
        assertTrue(description.lineCount <= 2)
        assertTrue(bounds(sentence).top >= bounds("description").bottom)
        assertTrue(bounds("7").bottom > bounds("default").top && bounds("7").top < bounds("default").bottom)
    }

    @Test fun mixedNestingAndLongKeysShareOneIndentBudgetEvenWithLargeTextAndRtl() {
        width.value = 176
        scale.value = 1.7f
        val label = "a_very_long_parameter_name_that_has_to_wrap"
        val wrapped = (1..9).fold("""{"$label":"$sentence"}""") { body, i -> """[{"level$i":$body}]""" }
        mount(wrapped)
        for (direction in listOf(false, true)) {
            compose.runOnIdle { rtl.value = direction }
            assertTrue(layout(label).lineCount > 1)
            val result = layout(sentence)
            assertEquals(141, result.layoutInput.constraints.maxWidth)
            assertTrue(result.lineCount <= 6)
            assertTrue(bounds(sentence).top >= bounds(label).bottom)
            val root = compose.onNodeWithTag("json").getUnclippedBoundsInRoot()
            assertTrue(bounds(sentence).left >= root.left && bounds(sentence).right <= root.right)
        }
    }

    @Test fun evenAShortNumberGetsAFullLineWhenAWrappedKeyConsumesTheRow() {
        width.value = 164
        val label = "root_key_wider_than_the_available_space"
        mount("""{"$label":1234,"lines":"a\nb","items":[3,4]}""")
        assertTrue(layout(label).lineCount > 1)
        assertTrue(bounds("1234").top >= bounds(label).bottom)
        assertTrue(bounds("a\nb").top >= bounds("lines").bottom)
        assertTrue(bounds("3").top < bounds("1").bottom)
        assertTrue(bounds("4").top < bounds("2").bottom)
    }

    @Test fun streamingLeafMovesBelowItsKeyWhenItOutgrowsTheRow() {
        val prefix = "{\"description\":\""
        width.value = 196
        mount(prefix + "Max")
        assertTrue(bounds("Max").top < bounds("description").bottom)
        compose.runOnIdle { document.value = prefix + sentence }
        assertTrue(bounds(sentence).top >= bounds("description").bottom)
        assertTrue(layout(sentence).size.width >= 190)
        compose.runOnIdle { document.value += "\",\"n\":12}" }
        assertTrue(bounds("12").top < bounds("n").bottom)
        compose.runOnIdle { width.value = 400 }
        assertTrue(bounds(sentence).top < bounds("description").bottom)
    }
}
