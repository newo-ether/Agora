package com.newoether.agora.speech

import com.newoether.agora.model.CitationPolicy

/**
 * Cleans assistant Markdown replies and splits them into sentence-aligned chunks so TTS engines
 * start speaking quickly and stay within per-request character limits (such as DashScope's 600
 * character cap).
 */
internal object TtsTextPreprocessor {
    // Supplementary letters are valid prose too. Emoji, joiners and punctuation alone
    // must never become standalone synthesis requests.
    private val speech = Regex("""[\p{L}\p{N}]""")
    fun hasSpeech(text: String): Boolean = speech.containsMatchIn(text)

    private val fencedCodeBlock = Regex("```[\\s\\S]*?```|~~~[\\s\\S]*?~~~")
    private val displayMath = Regex("\\$\\$[\\s\\S]*?\\$\\$|\\\\\\[[\\s\\S]*?\\\\\\]")
    private val inlineMath = Regex("\\\\\\(([\\s\\S]*?)\\\\\\)")
    private val markdownImage = Regex("!\\[[^\\]]*]\\([^)]*\\)")
    private val markdownLink = Regex("\\[([^\\]]+)]\\([^)]*\\)")
    private val rawUrl = Regex("https?://\\S+")
    private val reference = Regex(""":?contentReference\[oaicite:\d+\]\{index=\d+\}""", RegexOption.IGNORE_CASE)
    private val sourceNote = Regex("""\(\[[^\]\n]+\]\(https?://[^\s)]*utm_source=chatgpt\.com[^\s)]*\)\)""")
    private val htmlTag = Regex("<[^>]+>")
    private val headingOrQuotePrefix = Regex("(?m)^\\s*(?:#{1,6}\\s+|>+\\s*|[-*+]\\s+|\\d+\\.\\s+)")
    private val horizontalRule = Regex("(?m)^\\s*([-*_]\\s*){3,}$")
    private val tableDivider = Regex("(?m)^\\s*\\|?(?:\\s*:?-{3,}:?\\s*\\|)+\\s*$")
    private val inlineCode = Regex("`([^`]+)`")
    private val emphasisMarkers = Regex("(\\*\\*|__|~~|\\*|_)")
    private val citationBracket = Regex("\\[\\d+(?:\\s*,\\s*\\d+)*]")
    private val multiBlankLines = Regex("\\n{2,}")
    private val horizontalSpaces = Regex("[ \\t]+")

    /**
     * Strips Markdown syntax, code fences, images, raw URLs and formatting markers while keeping
     * natural prose and punctuation for speech synthesis.
     */
    fun prepareForSpeech(markdown: String): String {
        if (markdown.isBlank()) return ""
        var text = markdown.replace("\r\n", "\n").replace('\r', '\n')
        text = CitationPolicy.stripPrivateMarkers(text)
        text = reference.replace(text, "")
        text = sourceNote.replace(text, "")
        text = fencedCodeBlock.replace(text, "\n")
        text = displayMath.replace(text, "\n")
        text = inlineMath.replace(text) { it.groupValues[1] }
        text = markdownImage.replace(text, "")
        text = markdownLink.replace(text) { it.groupValues[1] }
        text = rawUrl.replace(text, "")
        text = citationBracket.replace(text, "")
        text = horizontalRule.replace(text, "\n")
        text = tableDivider.replace(text, "\n")
        text = headingOrQuotePrefix.replace(text, "")
        text = inlineCode.replace(text) { it.groupValues[1] }
        text = htmlTag.replace(text, "")
        text = emphasisMarkers.replace(text, "")
        text = text.replace('|', ' ')
        text = horizontalSpaces.replace(text, " ")
        text = text.lines().joinToString("\n") { it.trim() }
        text = multiBlankLines.replace(text, "\n")
        return text.trim()
    }

    /**
     * Splits cleaned text into chunks of at most [maxChars] characters, preferring paragraph and
     * sentence boundaries. The first chunk can use a smaller [firstChunkMaxChars] target to reduce
     * time-to-first-audio.
     */
    fun splitIntoChunks(
        text: String,
        maxChars: Int = 360,
        firstChunkMaxChars: Int = 140,
    ): List<String> {
        val cleaned = text.trim()
        if (cleaned.isEmpty()) return emptyList()
        val limit = maxChars.coerceAtLeast(16)
        val firstLimit = firstChunkMaxChars.coerceIn(16, limit)
        val sentences = extractSentences(cleaned)
        val chunks = mutableListOf<String>()
        val current = StringBuilder()

        fun flush() {
            val built = current.toString().trim()
            if (built.isNotEmpty()) chunks += built
            current.setLength(0)
        }

        for (sentence in sentences) {
            val targetLimit = if (chunks.isEmpty()) firstLimit else limit
            if (sentence.length > targetLimit) {
                flush()
                chunks += hardSplit(sentence, if (chunks.isEmpty()) firstLimit else limit)
                continue
            }
            val joiner = if (current.isEmpty()) "" else " "
            if (current.length + joiner.length + sentence.length > targetLimit) {
                flush()
            }
            if (current.isNotEmpty()) current.append(' ')
            current.append(sentence)
        }
        flush()
        return chunks.filter(::hasSpeech)
    }

    private fun extractSentences(text: String): List<String> {
        val result = mutableListOf<String>()
        val buf = StringBuilder()
        var i = 0
        while (i < text.length) {
            val ch = text[i]
            if (ch == '\n') {
                val item = buf.toString().trim()
                if (item.isNotEmpty()) result += item
                buf.setLength(0)
                i++
                continue
            }
            buf.append(ch)
            val isCjkEnd = ch == '。' || ch == '！' || ch == '？' || ch == '；'
            val isAsciiEnd = (ch == '.' || ch == '!' || ch == '?' || ch == ';') &&
                (i + 1 >= text.length || text[i + 1].isWhitespace()) &&
                !isDecimalOrAbbreviation(text, i)
            if (isCjkEnd || isAsciiEnd) {
                // Keep closing quotes or brackets attached to the sentence.
                while (i + 1 < text.length && text[i + 1] in CLOSING_PUNCT) {
                    i++
                    buf.append(text[i])
                }
                val item = buf.toString().trim()
                if (item.isNotEmpty()) result += item
                buf.setLength(0)
            }
            i++
        }
        val tail = buf.toString().trim()
        if (tail.isNotEmpty()) result += tail
        return result
    }

    private fun isDecimalOrAbbreviation(text: String, index: Int): Boolean {
        if (text[index] != '.') return false
        val prev = text.getOrNull(index - 1) ?: return false
        val next = text.getOrNull(index + 1)
        if (prev.isDigit() && next != null && next.isDigit()) return true
        return false
    }

    private fun hardSplit(sentence: String, limit: Int): List<String> {
        val parts = mutableListOf<String>()
        var start = 0
        while (start < sentence.length) {
            val end = (start + limit).coerceAtMost(sentence.length)
            if (end == sentence.length) {
                parts += sentence.substring(start, end).trim()
                break
            }
            var split = -1
            for (i in (end - 1) downTo start + (limit / 2)) {
                val c = sentence[i]
                if (c == '，' || c == ',' || c == '、' || c == '：' || c == ':' || c.isWhitespace()) {
                    split = i + 1
                    break
                }
            }
            val actualEnd = if (split > start) split else safeBoundary(sentence, end)
            val piece = sentence.substring(start, actualEnd).trim()
            if (piece.isNotEmpty()) parts += piece
            start = actualEnd
        }
        return parts
    }

    fun safeBoundary(text: String, end: Int): Int =
        if (end in 1 until text.length && text[end].isLowSurrogate() && text[end - 1].isHighSurrogate()) end - 1 else end

    private val CLOSING_PUNCT = setOf('"', '\'', '”', '’', '」', '』', ')', '）', ']', '】')
}
