package com.newoether.agora.speech

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TtsTextPreprocessorTest {
    @Test fun onlyAnExactSourceQueryParameterSuppressesDescriptiveLabels() {
        fun read(query: String) = TtsTextPreprocessor.prepareForSpeech(
            "查看([操作手册](https://example.org/topic_(A)?$query))了解详情。",
        )
        assertEquals("查看了解详情。", read("q=1&utm_source=chatgpt.com&x=2"))
        for (other in listOf("next=utm_source=chatgpt.com", "utm_source=chatgpt.com.au",
            "next=%26utm_source=chatgpt.com", "q=1#utm_source=chatgpt.com")) {
            assertEquals("查看(操作手册)了解详情。", read(other))
        }
    }

    @Test fun citationDoesNotConsumeTheBracesFollowingIt() {
        val text = "Hello:contentReference[oaicite:23]{index=12}{world}"
        assertEquals("Hello{world}", TtsTextPreprocessor.prepareForSpeech(text))
    }

    @Test
    fun symbolsDoNotEndTheTurnOrSplitSupplementaryLetters() {
        val chunks = StreamingTtsChunker()
        assertEquals(listOf("Hello there."), chunks.onMarkdownUpdate("Hello there. 😂\n"))
        assertEquals(listOf("下一句。"), chunks.onMarkdownUpdate("Hello there. 😂\n下一句。"))
        assertTrue(chunks.flush().isEmpty())
        assertEquals(emptyList<String>(), TtsTextPreprocessor.splitIntoChunks("😂👨‍👩‍👦！！"))
        chunks.reset()
        assertEquals(listOf("Final sentence."), chunks.onMarkdownUpdate("Final sentence. 😂"))
        assertTrue(chunks.flush().isEmpty())
        val long = "a".repeat(15) + "𠀀" + "你好"
        assertEquals(long, TtsTextPreprocessor.splitIntoChunks(long, 16).joinToString(""))
        assertTrue(CloudTtsProtocol.isEmptyFragment(422, "text produced no synthesizable fragments: '😂'"))
        assertFalse(CloudTtsProtocol.isEmptyFragment(401, "text produced no synthesizable fragments"))
        assertFalse(CloudTtsProtocol.isEmptyFragment(500, "service unavailable"))
    }

    @Test
    fun citationsAreSilentEvenAcrossDeltas() {
        val chunks = StreamingTtsChunker(maxChunkChars = 16)
        val start = "这是第一句。\uE200cite\uE202turn9search4\uE202turn9search5"
        val complete = start + "\uE201接着说。【turn9view1】\uE200filecite\uE202turn3file8\uE201"
        assertEquals(listOf("这是第一句。"), chunks.onMarkdownUpdate(start))
        assertEquals(listOf("接着说。"), chunks.onMarkdownUpdate(complete))
        assertTrue(chunks.flush().isEmpty())
        assertEquals("这是第一句。接着说。", TtsTextPreprocessor.prepareForSpeech(complete))
        val notes = ":contentReference[oaicite:1]{index=1}([Docs](https://example.org/?utm_source=chatgpt.com))"
        assertEquals("看正文。", TtsTextPreprocessor.prepareForSpeech("看正文。$notes"))
    }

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
