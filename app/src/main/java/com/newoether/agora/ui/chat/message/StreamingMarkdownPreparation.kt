package com.newoether.agora.ui.chat.message

import com.newoether.agora.ui.components.parseLatexSpans

/**
 * One worker, one math preference. Offsets refer to [raw] and [prepared] respectively.
 * Markdown structure still belongs to IncrementalMarkdownDocument, including references
 * that resolve across this purely textual checkpoint.
 */
internal class StreamingMarkdownPreparation(private val inlineDollarMath: Boolean) {
    private var raw = ""
    private var prepared = ""
    private var rawOffset = 0
    private var preparedOffset = 0

    internal var processedCodeUnits = 0L
        private set

    fun update(input: String): String {
        if (input == raw) return prepared
        if (!input.startsWith(raw)) {
            rawOffset = 0
            preparedOffset = 0
        }

        val suffix = input.substring(rawOffset)
        var candidate = 0
        processedCodeUnits += suffix.length
        val spans = parseLatexSpans(suffix, inlineDollarMath) { newline, followsDisplay ->
            if (newline >= CHECKPOINT_INTERVAL && suffix.canSplit(newline, followsDisplay)) {
                candidate = newline
            }
        }
        val rendered = suffix.renderMarkdownSpans(spans, earlierMath = rawOffset > 0)
        val result = if (preparedOffset == 0) rendered else buildString(preparedOffset + rendered.length) {
            append(prepared, 0, preparedOffset)
            append(rendered)
        }
        if (candidate > 0 && suffix.hasIndependentLines(candidate)) {
            // A short cold tail locates the exact prepared offset even when earlier formulas,
            // table insertions or media rewrites changed the length. Keep the newline in it.
            val tail = suffix.substring(candidate)
            if (tail.length < candidate) {
                processedCodeUnits += tail.length
                val tailText = tail.renderMarkdownSpans(parseLatexSpans(tail, inlineDollarMath), earlierMath = true)
                if (rendered.endsWith(tailText)) {
                    rawOffset += candidate
                    preparedOffset = result.length - tailText.length
                }
            }
        }
        raw = input
        prepared = result
        return result
    }

    private fun String.canSplit(newline: Int, followsDisplay: Boolean): Boolean {
        // Never freeze a separator that a later inline formula can absorb as alternate text.
        if (!followsDisplay) {
            val end = this[newline - 1]
            if (!end.isLetterOrDigit() && end !in ".!?。，！？") return false
            // A future delimiter row can still turn this line into a table header.
            var index = newline - 1
            while (index >= 0 && this[index] != '\n') {
                if (this[index] == '|') return false
                index--
            }
        }
        var next = newline + 1
        while (next < length && this[next].isWhitespace()) next++
        return next < length && (this[next].isLetterOrDigit() || this[next] in "#>*-")
    }

    // Code fences and HTML media can span lines. Keep their entire region in canonical preparation.
    private fun String.hasIndependentLines(end: Int): Boolean {
        val prefix = substring(0, end)
        return "```" !in prefix && "~~~" !in prefix &&
            !prefix.contains("<video", ignoreCase = true) && !prefix.contains("<audio", ignoreCase = true)
    }

    private companion object {
        const val CHECKPOINT_INTERVAL = 2048
    }
}
