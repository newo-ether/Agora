package com.newoether.agora.ui.settings

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.newoether.agora.ui.motion.AgoraMotionPolicy
import com.newoether.agora.ui.motion.LocalAgoraMotionPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "en-w400dp-h900dp-mdpi")
class McpHeadersGroupTest {
    @get:Rule val compose = createComposeRule()

    @Test fun reducedMotionSkipsTravelAndEditingDoesNotReplayTheTransition() {
        var rows by mutableStateOf(listOf(McpHeaderDraft(name = "X-Existing")))
        compose.setContent {
            CompositionLocalProvider(LocalAgoraMotionPolicy provides AgoraMotionPolicy(true)) {
                MaterialTheme { McpHeadersGroup(rows) { rows = it } }
            }
        }
        val add = compose.onNodeWithText("Add Header")
        fun top() = add.fetchSemanticsNode().boundsInRoot.top
        val before = top()
        compose.mainClock.autoAdvance = false
        compose.onAllNodes(hasSetTextAction())[0].performTextReplacement("X-Edited")
        compose.mainClock.advanceTimeBy(64)
        assertEquals(before, top(), 1f)
        add.performClick()
        compose.mainClock.advanceTimeBy(64)
        val added = top()
        assertTrue(added > before)
        compose.mainClock.advanceTimeBy(320)
        assertEquals(added, top(), 1f)
        compose.onNodeWithText("X-Edited").assertExists()
    }

    @Test fun headerAreaAnimatesAndDeletionTakesEffectBeforeTheFadeEnds() {
        var rows by mutableStateOf(emptyList<McpHeaderDraft>())
        compose.setContent { MaterialTheme { McpHeadersGroup(rows) { rows = it } } }
        val add = compose.onNodeWithText("Add Header")
        fun top() = add.fetchSemanticsNode().boundsInRoot.top
        val empty = top()
        compose.mainClock.autoAdvance = false
        fun advance() {
            compose.mainClock.advanceTimeByFrame()
            compose.waitForIdle()
            compose.mainClock.advanceTimeBy(112)
            compose.waitForIdle()
        }
        fun settle() = compose.mainClock.advanceTimeBy(352)
        add.performClick()
        advance()
        val appearing = top()
        settle()
        val one = top()
        assertTrue("empty $empty, appearing $appearing, one $one", appearing > empty && appearing < one)
        compose.onNodeWithText("No custom headers").assertDoesNotExist()
        compose.onAllNodes(hasSetTextAction())[0].performTextInput("X-First")
        add.performClick()
        advance()
        val growing = top()
        settle()
        val two = top()
        assertTrue("one $one, growing $growing, two $two", growing > one && growing < two)
        compose.onAllNodes(hasSetTextAction())[2].performTextInput("X-Second")
        compose.onAllNodesWithContentDescription("Delete Header")[0].performClick()
        advance()
        compose.runOnIdle { assertEquals("X-Second", rows.single().name) }
        assertTrue(top() > one && top() < two)
        settle()
        compose.onNodeWithText("X-Second").assertExists()
        compose.onNodeWithContentDescription("Delete Header").performClick()
        advance()
        assertTrue(top() > empty && top() < one)
        settle()
        assertEquals(empty, top(), 1f)
        compose.onNodeWithText("No custom headers").assertExists()
    }
}
