package com.newoether.agora.ui.chat.message

import org.intellij.markdown.ast.ASTNode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.system.measureNanoTime

class StreamingMarkdownPreparationTest {
    private val flavour = AgoraMarkdownFlavour()

    private fun paragraph(index: Int) =
        "第 $index 步 **Analysis**. Given \\(x_{$index} = \\sqrt{y}\\) and \$z=x+1\$，请计算以下表达式的结果。\n\n" +
            "\\[\\sum_{j=1}^{$index}\\frac{1}{j^2} + \\text{中文}\\]\n\n" +
            "结果 **verified** [link][proof] 😀. Use the next approximation.\n\n"

    @Test fun coldAndStreamingAgreeAtPartialDelimitersMediaCodeAndLateReferences() {
        val prefix = paragraph(3).repeat(14)
        val tail = "增长 \\(a + b\\) 与 \$u\$ \n\n" +
            "  \\(next\\) after an absorbed blank.\n\n" +
            "Foo\n| Key | Data |\n|---|---|\n| A | \\(b\\) |\n\n" +
            "```txt\n\\[literal\\]\n\n```\n\n" +
            "`\\(x\\)` and \\\$5.\n\n[proof]: https://example.org/ref\n\n" +
            "![A](https://example.org/a.png)\n\n/home/agora/music.mp3\n\n" +
            "<video src=\"https://example.org/a.mp4\"></video>\n\n\\[a\n\n+b\\]\n\n结果。"
        for (mode in listOf(false, true)) {
            val streaming = StreamingMarkdownPreparation(mode)
            val doc = IncrementalMarkdownDocument(flavour)
            for (offset in 0..tail.length) {
                val input = prefix + tail.take(offset)
                val expected = input.toRenderableMarkdownText(mode)
                val actual = streaming.update(input)
                assertEquals("offset=$offset mode=$mode", expected, actual)
                val snapshot = doc.update(actual, input, true)
                if (offset % 29 == 0 || offset == tail.length) {
                    compare(IncrementalMarkdownDocument(flavour).update(expected, input, true), snapshot)
                }
            }
            val replacement = prefix.replace("第", "Last") + "No earlier reference."
            val reset = streaming.update(replacement)
            assertEquals(replacement.toRenderableMarkdownText(mode), reset)
            assertTrue(doc.update(reset, replacement, false).references.isEmpty())
        }
    }

    @Test fun ambiguousMultilineConstructsStayMutableAcrossRepeatedBodies() {
        val body = "abc \\(v\\) and text.\n\nnext line.\n\n".repeat(80) + "tail"
        val cases = listOf(
            "\\[" to "\\]", "\\(" to "\\)", "$$" to "$$",
            "```\n" to "\n```", "~~~\n" to "\n~~~",
            "<audio src=\"https://example.org/x.mp3\">" to "</audio>",
            "<video src=\"https://example.org/x.mp4\">" to "</video>",
        )
        for ((open, close) in cases) {
            val streaming = StreamingMarkdownPreparation(true)
            val start = "\\(x\\) $open$body"
            for (input in listOf(start, start + close, "$start$close\n\nAfter.")) {
                assertEquals(input.toRenderableMarkdownText(true), streaming.update(input))
            }
        }
    }

    @Test fun completingMathPreservesClosedTreesAndRewindsOnlyChangedDefinitions() {
        val document = IncrementalMarkdownDocument(flavour)
        val prefix = "See [ref].\n\n[ref]: https://example.org/one\n\n"
        fun parse(text: String) = document.update(text.toRenderableMarkdownText(), text, true)
        val open = parse(prefix + "Expression \\(a+b")
        val scanned = document.scannedCodeUnits
        val closed = parse(prefix + "Expression \\(a+b\\)")
        assertSame(open.stableBlocks[0], closed.stableBlocks[0])
        assertSame(open.stableBlocks[1], closed.stableBlocks[1])
        assertEquals(closed.tail.length.toLong(), document.scannedCodeUnits - scanned)
        val changed = parse(prefix.replace("one", "two") + "done")
        assertSame(open.stableBlocks.first(), changed.stableBlocks.first())
        assertEquals("https://example.org/two", changed.references.values.single())
        assertTrue(parse("See [ref].\n\n").references.isEmpty())
    }

    @Test fun oldParseCannotPublishOnGestureReleaseOrSupersedeNewerResults() {
        val publication = StreamingMarkdownPublication()
        fun result(revision: Long, text: String) = PreparedMarkdownResult(
            revision, StreamingMarkdownSnapshot(text, emptyList(), text, null, true), text,
        )
        val old = result(publication.begin(), "old")
        publication.setActive("formula", true)
        assertNull(publication.offer(old))
        val next = result(publication.begin(), "next")
        assertNull(publication.setActive("formula", false))
        assertSame(next, publication.offer(next))
        assertNull(publication.offer(old))
        publication.setActive("code", true)
        publication.setActive("formula", true)
        val latest = result(publication.begin(), "latest")
        assertNull(publication.offer(latest))
        assertNull(publication.offer(next))
        assertNull(publication.setActive("code", false))
        assertSame(latest, publication.setActive("formula", false))
        assertNull(publication.setActive("formula", false))
    }

    @Test fun largeBilingualAnswerMatchesColdProjectionWhileLimitingRepeatedWork() {
        val source = buildString { repeat(1_200) { append(paragraph(it)) } }
        assertTrue(source.length in 100_000..500_000)
        val preparation = StreamingMarkdownPreparation(true)
        val document = IncrementalMarkdownDocument(flavour)
        val cold = mutableListOf<Long>()
        val streaming = mutableListOf<Long>()
        val updates = mutableListOf<Long>()
        lateinit var first: StableMarkdownBlock
        val tail = listOf("新", "增 ", "\\(", "v^", "2\\)", " 与 ", "$$", "x+1", "$$", "\n\n", "[proof]: https://example.org/ref")
        var input = source
        lateinit var actual: String
        val initial = measureNanoTime { actual = preparation.update(input) }
        val initialDocument = measureNanoTime { first = document.update(actual, input, true).stableBlocks.first() }
        assertEquals(source.toRenderableMarkdownText(true), actual)
        val processed = preparation.processedCodeUnits
        for (delta in tail) {
            input += delta
            lateinit var expected: String
            cold += measureNanoTime { expected = input.toRenderableMarkdownText(true) }
            streaming += measureNanoTime { actual = preparation.update(input) }
            assertEquals(expected, actual)
            lateinit var snapshot: StreamingMarkdownSnapshot
            updates += measureNanoTime { snapshot = document.update(actual, input, true) }
            assertSame(first, snapshot.stableBlocks.first())
        }
        val repeated = preparation.processedCodeUnits - processed
        assertTrue("Reprocessed $repeated code units", repeated < source.length / 4)
        val terminal = document.update(preparation.update(input), input, false)
        val reference = IncrementalMarkdownDocument(flavour)
        lateinit var expected: StreamingMarkdownSnapshot
        val full = measureNanoTime { expected = reference.update(actual, input, false) }
        compare(expected, terminal)
        assertEquals("https://example.org/ref", terminal.references.values.single())
        fun List<Long>.medianMicros() = sorted()[size / 2] / 1000
        println("JVM chars=${source.length} formulas=3600 initialPrepUs=${initial / 1000} " +
            "initialDocumentUs=${initialDocument / 1000} finalColdDocumentUs=${full / 1000} " +
            "medianColdPrepUs=${cold.medianMicros()} medianStreamPrepUs=${streaming.medianMicros()} " +
            "medianStreamDocumentUs=${updates.medianMicros()} tailRescanned=$repeated")
    }

    private fun compare(expected: StreamingMarkdownSnapshot, actual: StreamingMarkdownSnapshot) {
        assertEquals(expected.inputContent, actual.inputContent)
        assertEquals(expected.isStreaming, actual.isStreaming)
        assertEquals(expected.references, actual.references)
        assertEquals(expected.tail, actual.tail)
        assertEquals(expected.stableBlocks.size, actual.stableBlocks.size)
        expected.stableBlocks.zip(actual.stableBlocks).forEach { (a, b) ->
            assertEquals(a.startOffset, b.startOffset)
            assertEquals(a.endOffset, b.endOffset)
            assertEquals(a.sourceContent, b.sourceContent)
            compareNodes(a.root, b.root)
        }
        assertEquals(expected.liveBlock?.startOffset, actual.liveBlock?.startOffset)
        expected.liveBlock?.let { compareNodes(it.root, requireNotNull(actual.liveBlock).root) }
    }

    private fun compareNodes(a: ASTNode, b: ASTNode) {
        assertEquals(a.type, b.type)
        assertEquals(a.startOffset, b.startOffset)
        assertEquals(a.endOffset, b.endOffset)
        assertEquals(a.children.size, b.children.size)
        a.children.zip(b.children).forEach { (left, right) -> compareNodes(left, right) }
    }
}
