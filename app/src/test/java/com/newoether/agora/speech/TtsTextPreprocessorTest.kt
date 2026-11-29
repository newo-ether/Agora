package com.newoether.agora.speech

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TtsTextPreprocessorTest {
    @Test
    fun prepareForSpeechStripsMarkdownArtifactsAndPreservesProse() {
        val md = """
            # Heading Title
            Here is **bold**, *italic*, `inlineCode`, and a [link text](https://example.com/a).
            See also https://example.com/raw [1, 2] and ![alt](img.png).

            ```kotlin
            val ignored = 42
            ```

            $$ E = mc^2 $$

            > Quoted sentence.
        """.trimIndent()

        val cleaned = TtsTextPreprocessor.prepareForSpeech(md)
        assertTrue(cleaned.contains("Heading Title"))
        assertTrue(cleaned.contains("bold"))
        assertTrue(cleaned.contains("inlineCode"))
        assertTrue(cleaned.contains("link text"))
        assertTrue(cleaned.contains("Quoted sentence."))
        assertFalse(cleaned.contains("val ignored"))
        assertFalse(cleaned.contains("mc^2"))
        assertFalse(cleaned.contains("https://"))
        assertFalse(cleaned.contains("[1, 2]"))
        assertFalse(cleaned.contains("img.png"))
        assertFalse(cleaned.contains("**"))
    }

    @Test
    fun splitIntoChunksUsesSmallerFirstChunkAndRespectsSentenceBoundaries() {
        val text = "第一句话很短。第二句话稍微长一点，用来测试切分效果。第三句话也会被合并或者单独切出来，保证单次请求不会超过字数限制。"
        val chunks = TtsTextPreprocessor.splitIntoChunks(text, maxChars = 40, firstChunkMaxChars = 16)
        assertTrue(chunks.size >= 3)
        assertEquals("第一句话很短。", chunks.first())
        assertTrue(chunks.all { it.length <= 40 })
    }

    @Test
    fun splitIntoChunksHardSplitsLongSentenceWithinLimit() {
        val longSentence = "这是一个很长的句子，中间有逗号分隔，用来验证超过单块上限时会被切开，并且每一块都不超过指定长度。"
        val chunks = TtsTextPreprocessor.splitIntoChunks(longSentence, maxChars = 24, firstChunkMaxChars = 24)
        assertTrue(chunks.size >= 2)
        assertTrue(chunks.all { it.length <= 24 })
    }

    @Test
    fun splitIntoChunksKeepsDecimalsIntact() {
        val text = "Version 3.14 is ready. Next sentence follows."
        val chunks = TtsTextPreprocessor.splitIntoChunks(text, maxChars = 40, firstChunkMaxChars = 30)
        assertEquals(listOf("Version 3.14 is ready.", "Next sentence follows."), chunks)
    }

    @Test
    fun blankOrCodeOnlyProducesEmptyResult() {
        assertEquals("", TtsTextPreprocessor.prepareForSpeech("```\nonly code\n```"))
        assertTrue(TtsTextPreprocessor.splitIntoChunks("   ").isEmpty())
    }
}
