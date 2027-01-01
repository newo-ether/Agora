package com.newoether.agora.ui.chat.message

import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.unit.dp
import java.lang.management.ManagementFactory
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Isolated worker measurements, never a heap threshold for normal CI or a phone memory estimate. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class, qualifiers = "w411dp-h891dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MarkdownMemoryBenchTest {
    @get:Rule val compose = createComposeRule()

    @Test fun longAnswers() {
        assumeTrue(System.getenv("AGORA_MARKDOWN_BENCH") == "1")
        val rows = List(2_000) { "Synthetic answer $it" }
        val streaming = mutableStateOf(true)
        val owner = mutableStateOf(0)
        val answer = mutableStateOf("Warmup")
        val list = LazyListState()
        val threads = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
        val runtime = Runtime.getRuntime()
        fun await(text: String) {
            compose.waitUntil(30_000) {
                compose.onAllNodesWithText(text, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
            }
            compose.waitForIdle()
        }
        fun heap(): Long {
            repeat(2) { System.gc() }
            return runtime.totalMemory() - runtime.freeMemory()
        }
        compose.setContent {
            MaterialTheme {
                val assets = rememberChatMarkdownAssets(MaterialTheme.colorScheme.onSurface)
                key(owner.value) {
                    LazyColumn(state = list, modifier = Modifier.size(360.dp, 600.dp)) {
                        item(key = "answer") {
                            StreamingMarkdownMessage(answer.value, streaming.value, assets.renderContext,
                                modifier = Modifier.heightIn(min = 600.dp))
                        }
                        items(rows.size) { index ->
                            StreamingMarkdownMessage(rows[index], false, assets.renderContext,
                                modifier = Modifier.heightIn(min = 60.dp))
                        }
                    }
                }
            }
        }
        await("Warmup")
        // Warm paths that parse history and dispose items before establishing the heap baseline.
        compose.runOnIdle { list.requestScrollToItem(1800) }
        await("Synthetic answer 1799")
        compose.runOnIdle { list.requestScrollToItem(0) }
        await("Warmup")
        heap()
        var allocated = threads.totalThreadAllocatedBytes
        fun sample(label: String) {
            val current = threads.totalThreadAllocatedBytes
            val retained = heap()
            println("MARKDOWN_BENCH stage=$label heap=$retained allocated=${current - allocated}")
            allocated = threads.totalThreadAllocatedBytes
        }
        val long = (1..240).joinToString("\n\n") {
            "Paragraph $it. **Synthetic** 中文内容 with `inline code` and text. " +
                "Measurements use isolated synthetic data. ".repeat(3)
        }
        println("MARKDOWN_BENCH paragraphs=240 chars=${long.length} rows=${rows.size + 1}")
        compose.runOnIdle { answer.value = "$long\n\nFirst checkpoint" }
        await("First checkpoint")
        sample("initial")
        repeat(6) { i ->
            compose.runOnIdle { answer.value += "\n\nAppend $i" }
            await("Append $i")
        }
        sample("stream")
        compose.runOnIdle { streaming.value = false }
        await("Append 5")
        sample("terminal")
        repeat(2) { i ->
            compose.runOnIdle { list.requestScrollToItem(1800) }
            await("Synthetic answer 1799")
            assertEquals(1800, list.firstVisibleItemIndex)
            compose.runOnIdle { list.requestScrollToItem(0) }
            await("Append 5")
            sample("scroll$i")
            compose.runOnIdle { owner.value++ }
            await("Append 5")
            sample("switch$i")
        }
        compose.runOnIdle {
            owner.value++
            answer.value = "Short answer"
        }
        await("Short answer")
        sample("released")
    }
}
