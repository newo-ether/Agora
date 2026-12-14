package com.newoether.agora.ui.chat.message

import org.intellij.markdown.MarkdownElementTypes
import org.intellij.markdown.ast.ASTNode

/** Stamp the characters that survive inline parsing, not closing markers or link destinations. */
internal fun StreamingGlyphFadeSpec.inlineFade(
    source: String,
    node: ASTNode,
    display: String,
): StreamingGlyphNodeFade? {
    val tail = nodeFade(source, node.startOffset, node.endOffset) ?: return null
    if (display.isEmpty()) return null
    if (node.endOffset - node.startOffset == display.length) return tail

    val start = source.offsetByCodePoints(node.endOffset, -tail.tailCodePoints)
    val visible = LongArray(tail.tailCodePoints)
    var count = 0
    var dst = 0
    val hidden = mutableListOf<IntRange>()
    fun collectHidden(part: ASTNode) {
        if (part.type == MarkdownElementTypes.LINK_DESTINATION || part.type == MarkdownElementTypes.LINK_TITLE) {
            hidden += part.startOffset until part.endOffset
        } else {
            part.children.forEach(::collectHidden)
        }
    }
    collectHidden(node)
    var range = 0
    var birth = 0
    var src = node.startOffset
    while (src < node.endOffset && dst < display.length) {
        while (range < hidden.size && hidden[range].last < src) range++
        val cp = source.codePointAt(src)
        if ((range == hidden.size || src < hidden[range].first) && cp == display.codePointAt(dst)) {
            if (src >= start) visible[count++] = tail.birthTimesMs[birth]
            dst += Character.charCount(cp)
        }
        if (src >= start) birth++
        src += Character.charCount(cp)
    }
    // Synthetic citations and other substitutions can introduce non-source characters.
    if (dst != display.length) return tail
    if (count == 0) return null
    return StreamingGlyphNodeFade(count, visible.copyOf(count))
}

/**
 * MarkdownCodeFence slices the AST and applies replaceIndent. Closing markers, a pending
 * line and stripped whitespace must never lend their timestamps to earlier visible code.
 * Resolve only the active suffix, keeping source offsets in UTF-16 and ages in code points.
 */
internal fun StreamingGlyphFadeSpec.codeFade(
    source: String,
    range: IntRange,
    code: String,
): StreamingGlyphNodeFade? {
    if (code.isEmpty() || range.isEmpty()) return null
    val end = range.last + 1
    val tail = nodeFade(source, range.first, end) ?: return null
    var src = end
    var dst = code.length
    var birth = tail.birthTimesMs.size
    var write = birth
    val visible = LongArray(birth)
    // Match from the end so indentation is stripped from the start of each line.
    // replaceIndent drops a blank final line even if the previous line is blank too.
    val newline = source.lastIndexOf('\n', range.last)
    if (newline >= range.first && (newline + 1 until end).all { source[it].isWhitespace() }) {
        birth -= source.codePointCount(newline, end)
        src = newline
    }
    while (birth > 0 && dst > 0 && src > range.first) {
        val original = source.codePointBefore(src)
        val rendered = code.codePointBefore(dst)
        src -= Character.charCount(original)
        birth--
        if (original == rendered || original == 13 && rendered == 10) {
            visible[--write] = tail.birthTimesMs[birth]
            dst -= Character.charCount(rendered)
        }
    }
    if (write == visible.size) return null
    return StreamingGlyphNodeFade(visible.size - write, visible.copyOfRange(write, visible.size))
}
