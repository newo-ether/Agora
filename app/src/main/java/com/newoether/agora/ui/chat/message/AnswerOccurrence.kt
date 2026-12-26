package com.newoether.agora.ui.chat.message

import com.newoether.agora.sync.AnswerTransfers
import java.io.File
import org.intellij.markdown.MarkdownElementTypes
import org.intellij.markdown.ast.ASTNode
import org.intellij.markdown.flavours.gfm.GFMFlavourDescriptor
import org.intellij.markdown.parser.MarkdownParser

/** Match the current stored answer, not an arbitrary path supplied by a receiver. */
internal fun answerOccurrence(source: String, slot: String, kind: Int): String? {
    val text = if (kind == AnswerTransfers.PICTURE) source else source.embedHtmlVideoTags().embedStandaloneVideoPaths()
    val root = MarkdownParser(GFMFlavourDescriptor()).buildMarkdownTreeFromString(text)
    val definitions = MarkdownDocumentReferenceHandler(markdownReferenceDefinitions(root, text))
    if (kind == AnswerTransfers.PICTURE) {
        for ((node, occurrence) in markdownImageOccurrences(text, root, definitions, "answer")) {
            val link = markdownImageLink(text, node, definitions) ?: continue
            val index = occurrence.substringAfterLast(':').toInt()
            if (AnswerTransfers.slot(kind, index, link) == slot)
                return "$occurrence\n" + (markdownImageSnapshotKey(link) ?: continue)
        }
        return null
    }
    fun match(node: ASTNode): String? {
        if (node.type == MarkdownElementTypes.IMAGE) {
            val link = markdownImageLink(text, node, definitions)?.let(::markdownVideoLink) ?: return null
            return link.takeIf { AnswerTransfers.slot(kind, 0, it) == slot }
        }
        return node.children.firstNotNullOfOrNull(::match)
    }
    return match(root)
}

internal fun historicalPicture(folder: File, message: String, occurrence: String): File? =
    MarkdownImageSnapshotStore(folder).peek("$message:$occurrence")?.image?.path?.let(::File)
