package com.newoether.agora.ui.chat.message

import com.newoether.agora.model.AttachmentItem
import com.newoether.agora.model.AttachmentMeta
import com.newoether.agora.model.AttachmentStorage
import com.newoether.agora.model.ChatMessage
import com.newoether.agora.model.ImageArtifact
import com.newoether.agora.model.MarkdownImage
import com.newoether.agora.model.MessageSegment
import com.newoether.agora.model.Participant
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

class ChatMediaGalleryTest {
    private val filesDir = File("private/files").absoluteFile
    private fun artifact(path: String) = ImageArtifact(
        path = path,
        mimeType = "image/png",
        sizeBytes = 10,
    )

    @Test
    fun galleryCollectsEveryMessageImageInOrderAndDropsPdfPages() {
        val messages = listOf(
            ChatMessage(
                text = "user",
                participant = Participant.USER,
                images = listOf("/pdf-page-1.png", "/pdf-page-2.png", "/photo.jpg"),
                attachmentMeta = AttachmentMeta(
                    items = listOf(
                        AttachmentItem(type = "pdf", imageIndex = 0, pageCount = 2),
                        AttachmentItem(type = "image", imageIndex = 2),
                    ),
                ),
            ),
            ChatMessage(
                text = "tool",
                participant = Participant.MODEL,
                segments = listOf(
                    MessageSegment(
                        type = "tool",
                        toolImages = listOf(artifact("/tool.png"), artifact("")),
                    ),
                ),
                markdownImages = mapOf("shot" to MarkdownImage(attachment = artifact("/md.png"))),
            ),
            ChatMessage(
                text = "answer",
                participant = Participant.MODEL,
                images = listOf("/generated.png", "/photo.jpg"),
            ),
        )

        assertEquals(
            listOf("/photo.jpg", "/tool.png", "/md.png", "/generated.png"),
            chatMediaGallery(messages, filesDir),
        )
    }

    @Test
    fun galleryIsEmptyForTextOnlyChat() {
        assertEquals(emptyList<String>(), chatMediaGallery(listOf(ChatMessage(text = "hi", participant = Participant.USER)), filesDir))
    }

    @Test
    fun originalOnlyImagesShareTheGalleryOrderAndDoNotReplaceIndexedPreviews() {
        val path = File(filesDir, "images/sync_a.png").path
        val original = AttachmentItem(type = "image", originalUri = "file://$path")
        val message = ChatMessage(
            text = "", participant = Participant.USER, images = listOf("preview.png", "legacy.png"),
            attachmentMeta = AttachmentMeta(listOf(
                original.copy(imageIndex = 0),
                original.copy(type = "file"),
                original,
                original.copy(unavailable = true),
                original.copy(imageIndex = 99),
            )),
        )
        val items = storedMediaDisplayItems(message, filesDir)
        val projection = projectStoredMediaOccurrences(items.map { it.second to it.third })
        assertEquals(listOf("preview.png", path, path, "legacy.png"), projection.urls)
        assertEquals(listOf(0, null, 1, null, 2, 3), projection.indexByDisplayItem)
        assertEquals(listOf("preview.png", path, "legacy.png"), chatMediaGallery(listOf(message), filesDir))
    }

    @Test
    fun unavailableOrUntrustedOriginalsDoNotBecomeGalleryEntries() {
        val original = AttachmentItem(type = "image", originalUri = File(filesDir, "images/a.png").path)
        val message = ChatMessage(
            text = "", participant = Participant.USER,
            attachmentMeta = AttachmentMeta(listOf(
                original.copy(unavailable = true),
                original.copy(storage = AttachmentStorage.LOCAL_SANDBOX_RUNTIME),
                original.copy(originalUri = "https://example.org/image.png"),
                original.copy(originalUri = File(filesDir, "images/../private.png").path),
                original.copy(originalUri = File(filesDir, "images/%2e%2e%2fprivate.png").path),
                original.copy(originalUri = File(filesDir.parentFile, "images/other.png").path),
            )),
        )
        assertEquals(emptyList<String>(), chatMediaGallery(listOf(message), filesDir))
    }
}
