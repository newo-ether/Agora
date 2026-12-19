package com.newoether.agora.speech

import com.newoether.agora.model.CitationPolicy

/**
 * Incrementally converts a growing assistant Markdown reply into short, speakable chunks for
 * low-latency streaming TTS during Voice Chat.
 *
 * Strategy:
 * - Waits until open fenced code blocks (` ``` ` / `~~~`) or display math blocks (`$$` / `\[`)
 *   close before emitting text past them so raw code or LaTeX never leaks into speech.
 * - Uses a shorter boundary on the very first chunk (splitting at commas/clauses once enough
 *   characters have arrived) to minimize time-to-first-audio.
 * - Splits subsequent chunks on natural sentence terminators, falling back to commas or spaces
 *   only when a single sentence exceeds [maxChunkChars].
 */
internal class StreamingTtsChunker(
    private val firstChunkMinChars: Int = DEFAULT_FIRST_MIN_CHARS,
    private val firstChunkSoftMaxChars: Int = DEFAULT_FIRST_SOFT_MAX_CHARS,
    private val maxChunkChars: Int = DEFAULT_MAX_CHUNK_CHARS,
) {
    private var emittedCleanLength = 0
    private var emittedChunksCount = 0
    private val emittedChunks = mutableListOf<String>()
    private var lastFullMarkdown = ""

    /** Characters of the cleaned reply text already handed out as speech chunks. */
    val consumedLength: Int get() = emittedCleanLength

    /**
     * Feeds the latest cumulative assistant [fullMarkdown] and returns zero or more newly ready
     * speech chunks. Pass [tailClosed] = true when the text so far is followed by something that is
     * not answer text (a tool call or thinking block), so the trailing sentence is spoken right away
     * instead of waiting for more text or the end of the whole reply.
     */
    fun onMarkdownUpdate(fullMarkdown: String, tailClosed: Boolean = false): List<String> {
        lastFullMarkdown = fullMarkdown
        val stableMarkdown = trimIncompleteTrailingConstructs(fullMarkdown, tailClosed)
        val cleaned = TtsTextPreprocessor.prepareForSpeech(stableMarkdown)
        if (cleaned.length <= emittedCleanLength) return emptyList()
        val pending = cleaned.substring(emittedCleanLength)
        val ready = mutableListOf<String>()
        var cursor = 0
        while (cursor < pending.length) {
            val remaining = pending.substring(cursor)
            val splitIndex = if (emittedChunksCount == 0 && ready.isEmpty()) {
                findFirstChunkSplit(remaining)
            } else {
                findRegularChunkSplit(remaining)
            }
            if (splitIndex <= 0) break
            val piece = remaining.substring(0, splitIndex).trim()
            if (TtsTextPreprocessor.hasSpeech(piece)) {
                ready += piece
                emittedChunks += piece
                emittedChunksCount++
            }
            cursor += splitIndex
        }
        if (tailClosed && cursor < pending.length) {
            val pieces = TtsTextPreprocessor.splitIntoChunks(
                text = pending.substring(cursor),
                maxChars = maxChunkChars,
                firstChunkMaxChars = maxChunkChars,
            )
            ready += pieces
            emittedChunks += pieces
            emittedChunksCount += pieces.size
            cursor = pending.length
        }
        emittedCleanLength += cursor
        return ready
    }

    /** Flushes any trailing unspoken text once the LLM stream finishes. */
    fun flush(): List<String> {
        val cleaned = TtsTextPreprocessor.prepareForSpeech(lastFullMarkdown)
        if (cleaned.length <= emittedCleanLength) return emptyList()
        val tail = cleaned.substring(emittedCleanLength).trim()
        emittedCleanLength = cleaned.length
        if (tail.isEmpty()) return emptyList()
        val pieces = TtsTextPreprocessor.splitIntoChunks(
            text = tail,
            maxChars = maxChunkChars,
            firstChunkMaxChars = maxChunkChars,
        )
        emittedChunks += pieces
        emittedChunksCount += pieces.size
        return pieces
    }

    /** Returns the tail of text that has already been queued/spoken so barge-in can build a cutNote. */
    fun spokenExcerpt(maxChars: Int = 80): String {
        val joined = emittedChunks.joinToString(" ").trim()
        if (joined.length <= maxChars) return joined
        return "…" + joined.takeLast(maxChars).trimStart()
    }

    fun reset() {
        emittedCleanLength = 0
        emittedChunksCount = 0
        emittedChunks.clear()
        lastFullMarkdown = ""
    }

    private fun findFirstChunkSplit(text: String): Int {
        // Prefer any sentence terminator immediately once we have at least a few characters.
        for (i in text.indices) {
            val ch = text[i]
            if (ch == '\n' && i >= 6) return i + 1
            if (isSentenceEnd(text, i) && i + 1 >= 6) return includeClosingPunct(text, i)
            if (i + 1 >= firstChunkMinChars && isClausePause(ch)) {
                return includeClosingPunct(text, i)
            }
            if (i + 1 >= firstChunkSoftMaxChars) {
                return fallbackHardSplit(text, firstChunkSoftMaxChars)
            }
        }
        return -1
    }

    private fun findRegularChunkSplit(text: String): Int {
        for (i in text.indices) {
            val ch = text[i]
            if (ch == '\n' && (i >= 8 || !TtsTextPreprocessor.hasSpeech(text.take(i)))) return i + 1
            if (isSentenceEnd(text, i)) {
                return includeClosingPunct(text, i)
            }
            if (i + 1 >= maxChunkChars) {
                return fallbackHardSplit(text, maxChunkChars)
            }
        }
        return -1
    }

    private fun isSentenceEnd(text: String, index: Int): Boolean {
        val ch = text[index]
        if (ch == '。' || ch == '！' || ch == '？' || ch == '；') return true
        if (ch == '.' || ch == '!' || ch == '?' || ch == ';') {
            val next = text.getOrNull(index + 1) ?: return false // wait for space/newline in streaming
            if (!next.isWhitespace() && next !in CLOSING_PUNCT) return false
            if (ch == '.' && text.getOrNull(index - 1)?.isDigit() == true && next.isDigit()) return false
            return true
        }
        return false
    }

    private fun isClausePause(ch: Char): Boolean =
        ch == '，' || ch == ',' || ch == '、' || ch == '：' || ch == ':'

    private fun includeClosingPunct(text: String, endIndex: Int): Int {
        var i = endIndex
        while (i + 1 < text.length && text[i + 1] in CLOSING_PUNCT) i++
        return i + 1
    }

    private fun fallbackHardSplit(text: String, limit: Int): Int {
        val cap = limit.coerceAtMost(text.length)
        for (i in (cap - 1) downTo (cap / 2)) {
            val ch = text[i]
            if (isClausePause(ch) || ch.isWhitespace()) return i + 1
        }
        return TtsTextPreprocessor.safeBoundary(text, cap)
    }

    /**
     * Trims unclosed fenced code blocks, unclosed display math, or dangling Markdown links/images
     * at the streaming tail so half-streamed syntax is held back until it closes.
     */
    private fun trimIncompleteTrailingConstructs(markdown: String, tailClosed: Boolean): String {
        var cut = markdown.length
        // A hard chunk limit can fall inside the marker even before its opening bracket arrives.
        if (!tailClosed) {
            val prefix = "contentReference["
            for (size in (prefix.length - 1) downTo 1) {
                val start = markdown.length - size
                if (start >= 0 && markdown.regionMatches(start, prefix, 0, size, ignoreCase = true)) {
                    cut = if (markdown.getOrNull(start - 1) == ':') start - 1 else start
                    break
                }
            }
            if (markdown.endsWith(':') || markdown.endsWith('(')) cut--
        }
        val ref = markdown.lastIndexOf("contentReference[", ignoreCase = true)
        if (ref >= 0 && markdown.length - ref < 96 && markdown.indexOf('}', ref) == -1) {
            cut = minOf(cut, if (markdown.getOrNull(ref - 1) == ':') ref - 1 else ref)
        }
        // Check unclosed fenced code blocks (``` or ~~~).
        val fenceRegex = Regex("(?m)^\\s*(```+|~~~+)")
        val fences = fenceRegex.findAll(markdown).toList()
        if (fences.size % 2 == 1) {
            cut = minOf(cut, fences.last().range.first)
        }
        val prefix = markdown.substring(0, cut)
        // Check unclosed $$ display math.
        val dollarMatches = Regex("\\$\\$").findAll(prefix).toList()
        if (dollarMatches.size % 2 == 1) {
            cut = minOf(cut, dollarMatches.last().range.first)
        }
        // Check unclosed \[ display math.
        val openBracket = prefix.lastIndexOf("\\[")
        val closeBracket = prefix.lastIndexOf("\\]")
        if (openBracket >= 0 && openBracket > closeBracket) {
            cut = minOf(cut, openBracket)
        }
        // Check trailing unclosed Markdown link/image `[label](url...`
        val safePrefix = markdown.substring(0, cut)
        val lastOpenBracket = safePrefix.lastIndexOf('[')
        if (lastOpenBracket >= 0 && safePrefix.length - lastOpenBracket <=
            CitationPolicy.MAX_URL_CHARS + CitationPolicy.MAX_METADATA_CHARS
        ) {
            val after = safePrefix.substring(lastOpenBracket)
            val wrapped = safePrefix.getOrNull(lastOpenBracket - 1) == '('
            val target = after.indexOf("](")
            // Wait for both closers in ([source](url)), even on a long, split URL.
            val close = if (target >= 0) after.indexOf(')', target) else -1
            val incomplete = when {
                target < 0 -> after.length <= CitationPolicy.MAX_METADATA_CHARS && (']' !in after || after.endsWith(']'))
                close < 0 -> true
                else -> wrapped && close == after.lastIndex
            }
            if (incomplete && '\n' !in after) {
                cut = minOf(cut, if (wrapped) lastOpenBracket - 1 else lastOpenBracket)
            }
        }
        // A reference may arrive over several deltas. Hold the raw envelope so
        // removing it later cannot move the cursor past the following prose.
        val opener = markdown.lastIndexOf('\uE200')
        if (opener > markdown.lastIndexOf('\uE201')) cut = minOf(cut, opener)
        val bracket = markdown.lastIndexOf('【')
        if (bracket > markdown.lastIndexOf('】') && markdown.length - bracket < 96 &&
            markdown.startsWith("【turn", bracket, ignoreCase = true)
        ) cut = minOf(cut, bracket)
        return markdown.substring(0, cut)
    }

    companion object {
        const val DEFAULT_FIRST_MIN_CHARS = 12
        const val DEFAULT_FIRST_SOFT_MAX_CHARS = 48
        const val DEFAULT_MAX_CHUNK_CHARS = 180
        private val CLOSING_PUNCT = setOf('"', '\'', '”', '’', '」', '』', ')', '）', '】', ']')
    }
}
