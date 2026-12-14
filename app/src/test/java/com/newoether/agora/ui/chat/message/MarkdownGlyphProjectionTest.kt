package com.newoether.agora.ui.chat.message

import org.intellij.markdown.parser.MarkdownParser
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MarkdownGlyphProjectionTest {
    @Test
    fun inlineSyntaxDoesNotLendAgesToLinkLabelsOrEmphasis() {
        val source = "**甲**和[乙](https://example.org/丙)丙"
        val node = MarkdownParser(AgoraMarkdownFlavour()).buildMarkdownTreeFromString(source).children.first()
        val spec = StreamingGlyphFadeSpec(source.length, LongArray(source.length) { it.toLong() })
        val fade = checkNotNull(spec.inlineFade(source, node, "甲和乙丙"))
        assertArrayEquals(longArrayOf(2, 5, 7, source.lastIndex.toLong()), fade.birthTimesMs)
    }

    @Test
    fun appendAndCloseFence_preservesVisibleGlyphAges() {
        val tracker = StreamingTailFadeTracker()
        val parser = MarkdownParser(AgoraMarkdownFlavour())
        var source = "~~~kt\n"
        val chunks = listOf("val a = 1", "\n", "val b = 2", "\n", "~", "~", "~", "\n")
        chunks.forEachIndexed { index, chunk ->
            source += chunk
            val sample = tracker.update(source, (index + 1) * 60L)
            val node = parser.buildMarkdownTreeFromString(source).children.first()
            val range = checkNotNull(markdownCodeSourceRange(source, node, true))
            val code = source.substring(range).replaceIndent()
            val spec = StreamingGlyphFadeSpec(sample.birthTimesMs.size, sample.birthTimesMs)
            val visible = checkNotNull(spec.codeFade(source, range, code))
            assertEquals(code.length, visible.tailCodePoints)
            assertEquals(60L, visible.birthTimesMs[code.indexOf('1')])
            if ('2' in code) assertEquals(180L, visible.birthTimesMs[code.indexOf('2')])
        }
    }

    @Test
    fun discardedIndentationAndSurrogatePairs_doNotShiftAges() {
        val source = "\n  🐦\n  x\n"
        val spec = StreamingGlyphFadeSpec(9, LongArray(9) { it.toLong() })
        val fade = checkNotNull(spec.codeFade(source, source.indices, source.replaceIndent()))
        assertArrayEquals(longArrayOf(3, 4, 7), fade.birthTimesMs)
        val pruned = StreamingGlyphFadeSpec(1, longArrayOf(8))
        assertNull(pruned.codeFade(source, source.indices, source.replaceIndent()))
    }
}
