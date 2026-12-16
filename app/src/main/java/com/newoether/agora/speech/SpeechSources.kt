package com.newoether.agora.speech

import com.newoether.agora.model.CitationPolicy
import java.net.URI

private val sourceLinkStart = Regex("""\(\[([^\]\r\n]+)]\((https?://)""", RegexOption.IGNORE_CASE)

/**
 * Keep a stable spoken prefix per answer. Metadata can arrive after a sentence has
 * been queued. Changing an already projected label would shift the chunker's cursor.
 */
internal class SpeechSources {
    private val decisions = mutableMapOf<Pair<Int, String>, Boolean>()

    fun reset() = decisions.clear()

    fun filter(markdown: String, urls: Set<String>, settled: Boolean): String = buildString {
        var copied = 0
        for (match in sourceLinkStart.findAll(markdown)) {
            val start = match.range.first
            if (start < copied) continue
            val target = match.groups[2]!!.range.first
            val end = sourceLinkEnd(markdown, target)
            if (end < 0) continue
            if (end >= markdown.lastIndex) {
                append(markdown, copied, start)
                return@buildString
            }
            if (markdown[end + 1] != ')') continue
            val raw = markdown.substring(target, end)
            val url = CitationPolicy.safeHttpUrl(raw) ?: continue
            val title = match.groupValues[1].trim().lowercase().removePrefix("www.")
            val uri = URI(raw)
            val host = uri.host.lowercase().removePrefix("www.")
            val key = start to url
            val source = decisions[key] ?: when {
                url in urls || title == host || title == url.lowercase() ||
                    uri.rawQuery?.split('&')?.any { it.equals("utm_source=chatgpt.com", true) } == true -> true
                settled -> false
                else -> {
                    // Wait for context, not a timer. A detached end-of-sentence note before
                    // a paragraph break is a source. Inline labels belong to the sentence.
                    var next = end + 2
                    while (next < markdown.length && markdown[next].isWhitespace()) next++
                    // Leave an unfinished continuation open to incoming annotations. Never
                    // hold more than one regular speech chunk behind an ambiguous label.
                    val continuation = markdown.length - next
                    if (continuation < StreamingTtsChunker.DEFAULT_MAX_CHUNK_CHARS &&
                        (next until markdown.length).none { markdown[it] in "。！？.!?\n" }
                    ) {
                        append(markdown, copied, start)
                        return@buildString
                    }
                    var previous = start - 1
                    while (previous >= 0 && markdown[previous].isWhitespace()) previous--
                    previous >= 0 && markdown[previous] in "。！？.!?" &&
                        markdown.substring(end + 2, next).contains('\n')
                }
            }
            if (!settled) decisions[key] = source
            append(markdown, copied, start)
            if (!source) append('(').append(match.groupValues[1]).append(')')
            copied = end + 2
        }
        append(markdown, copied, markdown.length)
    }
}

// Return the destination's closing parenthesis, the current end for a partial URL,
// or -1 for text that cannot be a source target.
private fun sourceLinkEnd(markdown: String, target: Int): Int {
    var depth = 0
    for (i in target until markdown.length) {
        val ch = markdown[i]
        if (ch.isWhitespace() || i - target > CitationPolicy.MAX_URL_CHARS) return -1
        if (ch == '(') depth++
        if (ch == ')') {
            if (depth == 0) return i
            depth--
        }
    }
    return markdown.length
}
