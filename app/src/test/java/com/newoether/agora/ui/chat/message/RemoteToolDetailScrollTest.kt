package com.newoether.agora.ui.chat.message

import android.app.Application
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import com.newoether.agora.model.MessageSegment
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "en")
class RemoteToolDetailScrollTest {
    @get:Rule val compose = createComposeRule()

    private fun preview(version: String, id: String = "id") = MessageSegment(
        type = "tool", toolName = "Read", toolCallId = id, toolState = "running",
        remoteToolSource = "filo", remoteSegmentId = "node:$id", remoteDetailRevision = version,
    )

    private fun MessageSegment.full(lines: Int) = copy(
        toolArgs = """{"file_path":"sample.txt"}""", toolState = "succeeded",
        toolResult = (1..lines).joinToString("\n") { "$it→line $it" }, remoteDetailRevision = null,
    )

    private val scroll = ScrollState(0)
    private val current = mutableStateOf(preview("first"))
    private val waiting = CompletableDeferred<Unit>()
    private val next = CompletableDeferred<Unit>()
    private val loader: suspend (MessageSegment) -> MessageSegment = {
        when (it.remoteDetailRevision) {
            "first" -> it.full(32)
            "second" -> { withContext(NonCancellable) { waiting.await() }; it.full(44) }
            else -> { next.await(); it.full(56) }
        }
    }

    private fun open() {
        compose.setContent {
            MaterialTheme {
                FollowRemoteDetailTail(scroll, current.value.toolCallId!!)
                CompositionLocalProvider(LocalToolDetailLoader provides loader) {
                    Column(Modifier.height(128.dp).verticalScroll(scroll)) {
                        ToolDetailContent(current.value) { _, _ -> }
                    }
                }
            }
        }
        compose.runOnIdle {
            assertTrue(scroll.maxValue > 500)
            scroll.dispatchRawDelta(300f)
            assertEquals(300, scroll.value)
        }
    }

    @Test fun consecutiveRevisionsNeverCollapseTheScrolledDocumentWhileFetching() {
        open()
        try {
            val original = compose.runOnIdle { current.value = preview("second"); scroll.maxValue }
            compose.runOnIdle {
                assertEquals(original, scroll.maxValue)
                assertEquals(300, scroll.value)
                current.value = preview("third")
            }
            compose.runOnIdle { assertEquals(300, scroll.value); next.complete(Unit) }
            val latest = compose.runOnIdle {
                assertTrue(scroll.maxValue > original)
                assertEquals(300, scroll.value)
                waiting.complete(Unit)
                scroll.maxValue
            }
            compose.runOnIdle {
                assertEquals(latest, scroll.maxValue)
                assertEquals(300, scroll.value)
            }
        } finally {
            next.complete(Unit)
            waiting.complete(Unit)
        }
    }

    @Test fun aReaderAtTheBottomFollowsAnAppend() {
        open()
        try {
            val end = compose.runOnIdle {
                scroll.dispatchRawDelta(scroll.maxValue.toFloat())
                current.value = preview("second")
                scroll.maxValue
            }
            compose.runOnIdle { assertEquals(end, scroll.value); waiting.complete(Unit) }
            compose.runOnIdle {
                assertTrue(scroll.maxValue > end)
                assertEquals(scroll.maxValue, scroll.value)
            }
        } finally {
            waiting.complete(Unit)
        }
    }

    @Test fun switchingToolsCannotRetainAnOldBodyOrAcceptItsLateResult() {
        open()
        compose.runOnIdle { current.value = preview("second") }
        compose.runOnIdle { current.value = preview("third", id = "other") }
        val empty = compose.runOnIdle { waiting.complete(Unit); scroll.maxValue }
        compose.runOnIdle {
            assertEquals(empty, scroll.maxValue)
            assertTrue(empty < 500)
            next.complete(Unit)
        }
        compose.runOnIdle { assertTrue(scroll.maxValue > 500) }
    }
}
