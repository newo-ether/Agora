package com.newoether.agora.viewmodel

import com.newoether.agora.model.AttachmentMeta
import com.newoether.agora.model.MessageSegment
import com.newoether.agora.model.Participant

/** Both local history and remote projections share only visible answers and attachment labels. */
internal class ConversationShareDocument(private val title: String) {
    private val blocks = mutableListOf<String>()
    val hasContent get() = blocks.isNotEmpty()

    fun append(
        participant: Participant, text: String, segments: List<MessageSegment>?,
        attachments: AttachmentMeta?, imageCount: Int,
    ) {
        when (participant) {
            Participant.USER -> {
                val names = attachments?.items?.mapNotNull { it.fileName?.takeIf(String::isNotBlank) }.orEmpty()
                val summary = listOfNotNull(
                    if (names.isNotEmpty()) "Attachments: ${names.joinToString(", ")}" else null,
                    if (imageCount > 0) "Images: $imageCount" else null,
                ).joinToString("\n")
                add("User", listOf(text.trim(), summary).filter { it.isNotBlank() }.joinToString("\n\n"))
            }
            Participant.MODEL -> {
                var answered = false
                segments.orEmpty().forEach { segment ->
                    when (segment.type) {
                        "answer" -> if (segment.content.isNotBlank()) {
                            add("Assistant", segment.content)
                            answered = true
                        }
                        "transcription" -> add("Transcription", segment.content)
                    }
                }
                if (!answered) add("Assistant", text)
            }
            Participant.ERROR -> add("Error", text)
        }
    }

    private fun add(label: String, content: String) {
        if (content.isNotBlank()) blocks += "## $label\n\n${content.trim()}"
    }

    fun render(): String {
        val heading = title.trim().takeIf { it.isNotBlank() }?.let { "# $it" }
        return (listOfNotNull(heading) + blocks).joinToString("\n\n")
    }
}
