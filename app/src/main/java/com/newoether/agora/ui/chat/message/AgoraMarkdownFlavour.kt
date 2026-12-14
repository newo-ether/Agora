package com.newoether.agora.ui.chat.message

import org.intellij.markdown.MarkdownElementTypes
import org.intellij.markdown.MarkdownTokenTypes
import org.intellij.markdown.flavours.gfm.GFMFlavourDescriptor
import org.intellij.markdown.flavours.gfm.GFMTokenTypes
import org.intellij.markdown.flavours.gfm.StrikeThroughDelimiterParser
import org.intellij.markdown.flavours.gfm.lexer._GFMLexer
import org.intellij.markdown.lexer.GeneratedLexer
import org.intellij.markdown.lexer.MarkdownLexer
import org.intellij.markdown.parser.sequentialparsers.DelimiterParser
import org.intellij.markdown.parser.sequentialparsers.EmphasisLikeParser
import org.intellij.markdown.parser.sequentialparsers.SequentialParser
import org.intellij.markdown.parser.sequentialparsers.SequentialParserManager
import org.intellij.markdown.parser.sequentialparsers.TokensCache
import org.intellij.markdown.parser.sequentialparsers.impl.EmphStrongDelimiterParser

/** Preserve GFM tokenization and pairing, allowing punctuation against unspaced CJK prose. */
internal class AgoraMarkdownFlavour : GFMFlavourDescriptor() {
    override fun createInlinesLexer() = MarkdownLexer(EmphasizedUrlLexer())

    override val sequentialParserManager: SequentialParserManager
        get() {
            val base = super.sequentialParserManager
            return object : SequentialParserManager() {
                override fun getParserSequence(): List<SequentialParser> {
                    val parsers: List<SequentialParser> = base.getParserSequence()
                    return parsers.map { parser ->
                        if (parser is EmphasisLikeParser) {
                            // Same family and order as GFM; only the emphasis flanking rule differs.
                            EmphasisLikeParser(
                                CjkEmphStrongDelimiterParser(),
                                StrikeThroughDelimiterParser(),
                            )
                        } else {
                            parser
                        }
                    }
                }
            }
        }
}

/**
 * In **https://example.org**正文 the GFM token consumes both the closing run and
 * the following prose before emphasis pairing can see them. Re-lex only the suffix
 * of a bare link immediately enclosed by matching stars, preserving original offsets.
 */
private class EmphasizedUrlLexer(
    private val lexer: GeneratedLexer = _GFMLexer(),
) : GeneratedLexer by lexer {
    private var source: CharSequence = ""
    private var start = 0
    private var end = 0
    private var split = -1

    override fun reset(buffer: CharSequence, start: Int, end: Int, initialState: Int) {
        source = buffer
        this.start = start
        this.end = end
        split = -1
        lexer.reset(buffer, start, end, initialState)
    }

    override val tokenEnd: Int get() = if (split >= 0) split else lexer.tokenEnd

    override fun advance(): org.intellij.markdown.IElementType? {
        if (split >= 0) {
            lexer.reset(source, split, end, lexer.state)
            split = -1
        }
        val type = lexer.advance()
        if (type != GFMTokenTypes.GFM_AUTOLINK) return type
        var open = tokenStart
        while (open > start && source[open - 1] == '*') open--
        val count = tokenStart - open
        if (count !in 1..3 || open > start && source[open - 1] == '\\') return type
        var cursor = tokenStart
        while (cursor < lexer.tokenEnd) {
            if (source[cursor] != '*') {
                cursor++
                continue
            }
            val run = cursor
            while (cursor < lexer.tokenEnd && source[cursor] == '*') cursor++
            if (cursor - run == count && cursor < end && Character.codePointAt(source, cursor).isCjkLetter()) {
                split = run
                break
            }
        }
        return type
    }
}

/** [EmphStrongDelimiterParser] with CJK-aware flanking. Pairing remains unchanged. */
private class CjkEmphStrongDelimiterParser : DelimiterParser() {
    override fun scan(
        tokens: TokensCache,
        iterator: TokensCache.Iterator,
        delimiters: MutableList<Info>,
    ): Int {
        if (iterator.type != MarkdownTokenTypes.EMPH) return 0
        var stepsToAdvance = 1
        var rightIterator = iterator
        val marker = getType(rightIterator)
        for (index in 0 until maxAdvance) {
            if (rightIterator.rawLookup(1) != MarkdownTokenTypes.EMPH ||
                getType(rightIterator.advance()) != marker
            ) {
                break
            }
            rightIterator = rightIterator.advance()
            stepsToAdvance += 1
        }
        val (canOpen, canClose) = canOpenClose(
            tokens, iterator, rightIterator, canSplitText = marker == '*',
        )
        for (index in 0 until stepsToAdvance) {
            delimiters.add(
                Info(
                    tokenType = MarkdownTokenTypes.EMPH,
                    position = iterator.index + index,
                    length = stepsToAdvance,
                    canOpen = canOpen,
                    canClose = canClose,
                    marker = marker,
                ),
            )
        }
        return stepsToAdvance
    }

    override fun process(
        tokens: TokensCache,
        iterator: TokensCache.Iterator,
        delimiters: MutableList<Info>,
        result: SequentialParser.ParsingResultBuilder,
    ) {
        var isStrong = false
        for (index in delimiters.indices.reversed()) {
            if (isStrong) {
                isStrong = false
                continue
            }
            val opener = delimiters[index]
            if (opener.tokenType != MarkdownTokenTypes.EMPH || opener.closerIndex == -1) continue
            isStrong = EmphStrongDelimiterParser.areAdjacentSameMarkers(
                delimiters, index, opener.closerIndex,
            )
            val closer = delimiters[opener.closerIndex]
            result.withNode(
                if (isStrong) {
                    SequentialParser.Node(
                        range = opener.position - 1..closer.position + 2,
                        type = MarkdownElementTypes.STRONG,
                    )
                } else {
                    SequentialParser.Node(
                        range = opener.position..closer.position + 1,
                        type = MarkdownElementTypes.EMPH,
                    )
                },
            )
        }
    }

    override fun canOpenClose(
        tokens: TokensCache,
        left: TokensCache.Iterator,
        right: TokensCache.Iterator,
        canSplitText: Boolean,
    ): Pair<Boolean, Boolean> {
        val (canOpen, canClose) = super.canOpenClose(tokens, left, right, canSplitText)
        val text = tokens.originalText
        if (left.start <= 0 || right.end >= text.length) return canOpen to canClose
        val before = Character.codePointBefore(text, left.start)
        val after = Character.codePointAt(text, right.end)
        // A quoted phrase can touch its surroundings at both ends. Do not turn ordinary
        // word boundaries, whitespace or a split delimiter run into a new opportunity.
        if (before == getType(left).code || after == getType(right).code) return canOpen to canClose
        val opens = before.isCjkLetter() && after.isPunctuationOrSymbol()
        val closes = after.isCjkLetter() && before.isPunctuationOrSymbol()
        return (canOpen || opens) to (canClose || closes)
    }
}



private fun Int.isPunctuationOrSymbol(): Boolean = when (Character.getType(this).toByte()) {
    Character.CONNECTOR_PUNCTUATION, Character.DASH_PUNCTUATION,
    Character.START_PUNCTUATION, Character.END_PUNCTUATION,
    Character.INITIAL_QUOTE_PUNCTUATION, Character.FINAL_QUOTE_PUNCTUATION,
    Character.OTHER_PUNCTUATION, Character.MATH_SYMBOL, Character.CURRENCY_SYMBOL,
    Character.MODIFIER_SYMBOL, Character.OTHER_SYMBOL -> true
    else -> false
}

private fun Int.isCjkLetter(): Boolean = when (Character.UnicodeScript.of(this)) {
    Character.UnicodeScript.HAN, Character.UnicodeScript.HIRAGANA,
    Character.UnicodeScript.KATAKANA, Character.UnicodeScript.HANGUL -> Character.isLetter(this)
    else -> false
}
