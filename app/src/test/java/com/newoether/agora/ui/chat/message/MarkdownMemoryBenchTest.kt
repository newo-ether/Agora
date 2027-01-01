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
import java.lang.ref.WeakReference
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.thread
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
        val paragraphs = System.getenv("AGORA_MARKDOWN_PARAGRAPHS")?.toInt()?.coerceIn(1, 2000) ?: 240
        val previousLayouts = mutableListOf<WeakReference<Any>>()
        fun await(text: String) {
            compose.waitUntil(30_000) {
                val node = compose.onAllNodesWithText(text, useUnmergedTree = true)
                    .fetchSemanticsNodes().firstOrNull() ?: return@waitUntil false
                if (text.startsWith("Append")) previousLayouts += WeakReference<Any>(node.layoutInfo)
                true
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
        fun used() = runtime.totalMemory() - runtime.freeMemory()
        val peak = AtomicLong(used())
        val sampler = thread(isDaemon = true, name = "markdown-heap-sampler") {
            while (!Thread.currentThread().isInterrupted) {
                peak.accumulateAndGet(used(), ::maxOf)
                java.util.concurrent.locks.LockSupport.parkNanos(2_000_000)
            }
        }
        try {
            var allocated = threads.totalThreadAllocatedBytes
            fun sample(label: String) {
                val current = threads.totalThreadAllocatedBytes
                val observed = maxOf(peak.get(), used())
                val retained = heap()
                println("MARKDOWN_BENCH stage=$label heap=$retained allocated=${current - allocated} peak=$observed")
                peak.set(retained)
                allocated = threads.totalThreadAllocatedBytes
            }
            val long = (1..paragraphs).joinToString("\n\n") {
                "Paragraph $it. **Synthetic** 中文内容 with `inline code` and text. " +
                    "Measurements use isolated synthetic data. ".repeat(if (paragraphs <= 480) 3 else 0)
            }
            println("MARKDOWN_BENCH paragraphs=$paragraphs chars=${long.length} rows=${rows.size + 1} limit=${runtime.maxMemory()}")
            compose.runOnIdle { answer.value = "$long\n\nFirst checkpoint" }
            await("First checkpoint")
            sample("initial")
            val oldInputs = mutableListOf<WeakReference<String>>()
            repeat(6) { i ->
                oldInputs += WeakReference(answer.value)
                compose.runOnIdle { answer.value += "\n\nAppend $i" }
                await("Append $i")
            }
            sample("stream")
            println("MARKDOWN_BENCH oldInputsAfterAppend=${oldInputs.count { it.get() != null }}")
            oldInputs += WeakReference(answer.value)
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
            println("MARKDOWN_BENCH oldInputsAfterRelease=${oldInputs.count { it.get() != null }}")
            println("MARKDOWN_BENCH oldLayoutSamplesAfterRelease=${previousLayouts.count { it.get() != null }}/${previousLayouts.size}")
        } finally {
            sampler.interrupt()
            sampler.join(1_000)
        }
    }
}
