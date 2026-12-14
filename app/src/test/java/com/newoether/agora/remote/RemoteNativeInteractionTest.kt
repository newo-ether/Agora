package com.newoether.agora.remote

import com.newoether.agora.model.MarkdownImage
import com.newoether.agora.model.ToolImageAttachment
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Test

class RemoteNativeInteractionTest {
    @Test fun partialImageHydrationPreservesFileSlots() {
        val link = "attachment:2:abc"
        val image = ToolImageAttachment("/tmp/photo.png", "image/png", 128, 128, 64)
        val message = RemoteMessage(
            "input", "turn", null, "user", "", 1,
            attachmentNames = listOf("note.txt", "missing.jpg", "photo.png"),
            imageLinks = listOf("attachment:1:def", link),
            inlineImages = mapOf(link to MarkdownImage(image)),
        )
        val projected = projectRemoteMessages(listOf(message)).single()
        assertEquals(listOf(image.path), projected.images)
        val items = projected.attachmentMeta!!.items
        assertEquals(listOf("file", "file", "image"), items.map { it.type })
        assertEquals(0, items.last().imageIndex)
        assertEquals(image, projected.markdownImages[link]?.attachment)
    }

    @Test fun nativeQuestionsRetainIdsAndExplicitSkips() {
        val prompt = Json.decodeFromString<RemoteQuestion>(
            """{"id":"nonce","turnId":"turn","questions":[
                {"id":"one","question":"Free text","options":null},
                {"id":"two","question":"Pick","options":[{"label":"A","description":"detail"}]}
            ]}"""
        )
        val reply = prompt.reply(mapOf(2L to listOf("A", "extra")))
        assertEquals("nonce", reply.requestId)
        assertEquals("turn", reply.turnId)
        assertEquals(mapOf("one" to emptyList(), "two" to listOf("A", "extra")), reply.answers)
        assertEquals(mapOf("one" to emptyList<String>(), "two" to emptyList()), prompt.reply(emptyMap()).answers)
    }
}
