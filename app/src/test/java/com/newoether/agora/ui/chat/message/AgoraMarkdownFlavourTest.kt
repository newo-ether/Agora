package com.newoether.agora.ui.chat.message

import org.intellij.markdown.MarkdownElementTypes
import org.intellij.markdown.ast.ASTNode
import org.intellij.markdown.flavours.gfm.GFMTokenTypes
import org.intellij.markdown.parser.MarkdownParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AgoraMarkdownFlavourTest {
    private fun parse(text: String): ASTNode =
        MarkdownParser(AgoraMarkdownFlavour()).buildMarkdownTreeFromString(text)

    private fun children(node: ASTNode): List<ASTNode> = node.children

    private fun nodes(node: ASTNode): List<ASTNode> = listOf(node) + node.children.flatMap(::nodes)

    @Test
    fun mixedCjkLinksRetainTheirIndividualRanges() {
        val first = "**[说明](https://example.org/a_(b))**"
        val second = "**[主页](https://example.org)**"
        val input = "请看${first}和${second}了解"
        val all = nodes(parse(input))
        assertEquals(listOf(first, second), all.filter { it.type == MarkdownElementTypes.STRONG }
            .map { input.substring(it.startOffset, it.endOffset) })
        assertEquals(2, all.count { it.type == MarkdownElementTypes.INLINE_LINK })
    }

    @Test
    fun bareUrlEndsBeforeItsOwnEmphasisRunOnly() {
        val url = "https://example.org/path"
        val input = "请看**${url}**了解"
        val all = nodes(parse(input))
        val auto = all.single { it.type == GFMTokenTypes.GFM_AUTOLINK }
        assertEquals(url, input.substring(auto.startOffset, auto.endOffset))
        assertEquals(1, all.count { it.type == MarkdownElementTypes.STRONG })
        val plain = "${url}**原样"
        val literal = nodes(parse(plain)).single { it.type == GFMTokenTypes.GFM_AUTOLINK }
        assertEquals(plain.length, literal.endOffset)
    }

    @Test
    fun punctuationOnBothSidesAndSupplementaryHan() {
        for (body in listOf("“你好”", "（重要）", "「手順」", "完成!", "🚀速度", "`代码`", "<https://example.org>")) {
            val input = "𠀀**${body}**后"
            val node = nodes(parse(input)).single { it.type == MarkdownElementTypes.STRONG }
            assertEquals("**${body}**", input.substring(node.startOffset, node.endOffset))
        }
        for (literal in listOf("`前**（原样）**后`", "前\\*\\*（转义）\\*\\*后", "前** 空白 **后")) {
            assertFalse(types(parse(literal)).contains(MarkdownElementTypes.STRONG.toString()))
        }
    }

    private fun types(node: ASTNode): List<String> = buildList {
        add(node.type.toString())
        children(node).forEach { addAll(types(it)) }
    }

    @Test
    fun `CJK punctuation closes strong emphasis before more Chinese text`() {
        // The reported shape: the closing run follows CJK punctuation and a CJK letter follows it.
        assertTrue(types(parse("比如**中文。**不会")).contains(MarkdownElementTypes.STRONG.toString()))
        assertTrue(types(parse("**一句中文。**不会")).contains(MarkdownElementTypes.STRONG.toString()))
        assertTrue(types(parse("前**中文，**后")).contains(MarkdownElementTypes.STRONG.toString()))
    }

    @Test
    fun `CJK punctuation closes emphasis and opens the next run`() {
        val tree = types(parse("**中文。**不会**下一句**。"))
        assertEquals(2, tree.count { it == MarkdownElementTypes.STRONG.toString() })
    }

    @Test
    fun `Latin intra-word delimiters and arithmetic stay literal`() {
        assertFalse(types(parse("snake_case_name")).contains(MarkdownElementTypes.EMPH.toString()))
        assertFalse(types(parse("2 * 3 * 4")).contains(MarkdownElementTypes.EMPH.toString()))
        // A Latin letter after the run is not the CJK continuation the fix targets.
        assertFalse(types(parse("比如**中文。**abc")).contains(MarkdownElementTypes.STRONG.toString()))
    }

    @Test
    fun `ordinary Latin emphasis still pair`() {
        assertTrue(types(parse("**bold** text")).contains(MarkdownElementTypes.STRONG.toString()))
        assertTrue(types(parse("*italic* text")).contains(MarkdownElementTypes.EMPH.toString()))
    }
}
