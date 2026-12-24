package com.newoether.agora.ui.chat.message

import android.app.Application
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.sp
import androidx.test.core.app.ApplicationProvider
import com.newoether.agora.model.ChatMessage
import com.newoether.agora.model.MessageSegment
import com.newoether.agora.model.MessageStatus
import com.newoether.agora.model.Participant
import com.newoether.agora.ui.components.LatexBitmapCache
import com.newoether.agora.ui.components.LatexRenderKey
import com.newoether.agora.ui.motion.AgoraMotionPolicy
import com.newoether.agora.ui.motion.LocalAgoraMotionPolicy
import com.newoether.agora.ui.theme.AgoraTheme
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import ru.noties.jlatexmath.JLatexMathAndroid

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "en-w500dp-h900dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SegmentDetailFormulaScaleTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun thoughtFormulaFollowsChatScaleRatherThanUiScale() {
        JLatexMathAndroid.init(ApplicationProvider.getApplicationContext())
        val latex = "\\frac{x^2+1}{y+1}"
        val message = ChatMessage(
            id = "thought-formula",
            text = "",
            participant = Participant.MODEL,
            status = MessageStatus.SUCCESS,
            segments = listOf(MessageSegment(type = "thought", content = "\\[$latex\\]")),
        )
        val largeScale = 150
        var uiScale by mutableIntStateOf(100)
        var chatScale by mutableIntStateOf(100)
        var color = 0
        compose.setContent {
            CompositionLocalProvider(
                LocalDensity provides Density(1f),
                LocalAgoraMotionPolicy provides AgoraMotionPolicy(reduceMotion = true),
            ) {
                AgoraTheme(uiFontScalePercent = uiScale, chatFontScalePercent = chatScale) {
                    val onSurface = MaterialTheme.colorScheme.onSurface.toArgb()
                    SideEffect { color = onSurface }
                    MessageSegmentDetailHost(
                        conversationId = "thought-formula-conversation",
                        authoritativeMessages = listOf(message),
                        streamingMessage = null,
                        observeMessage = { flowOf(null) },
                        parseInlineDollarMath = false,
                        onMediaClick = { _, _ -> },
                    ) { openDetail ->
                        Button(onClick = { openDetail(message.id, listOf(0), false) }) {
                            Text("Open thought")
                        }
                    }
                }
            }
        }
        // Measure the rendered formula, not the asynchronously replaced placeholder.
        val formulaColor = compose.runOnIdle { color }
        runBlocking {
            withTimeout(5_000) {
                for (scale in listOf(100, largeScale)) {
                    val size = with(Density(1f, fontScale = scale / 100f)) { 20.sp.toPx() }
                    LatexBitmapCache.awaitRendered(LatexRenderKey(latex, size, formulaColor, display = true))
                }
            }
        }
        compose.onNodeWithText("Open thought").performClick()
        compose.waitUntil(timeoutMillis = 5_000) {
            compose.onAllNodesWithContentDescription(latex, useUnmergedTree = true)
                .fetchSemanticsNodes().size == 1
        }
        val formula = compose.onNodeWithContentDescription(latex, useUnmergedTree = true)
        val originalWidth = formula.fetchSemanticsNode().boundsInRoot.width
        assertTrue("The formula should be visible", originalWidth > 0f)

        compose.runOnIdle { uiScale = largeScale }
        assertEquals(originalWidth, formula.fetchSemanticsNode().boundsInRoot.width, 1f)

        compose.runOnIdle { chatScale = largeScale }
        val enlargedWidth = formula.fetchSemanticsNode().boundsInRoot.width
        assertTrue(
            "Chat scale should enlarge the formula: $originalWidth → $enlargedWidth",
            enlargedWidth > originalWidth,
        )
    }
}
