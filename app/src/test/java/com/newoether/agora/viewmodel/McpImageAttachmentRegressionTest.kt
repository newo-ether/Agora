package com.newoether.agora.viewmodel

import com.newoether.agora.data.local.MessageEntity
import com.newoether.agora.data.repository.ConversationRepository
import com.newoether.agora.mcp.MCP_ATTACHMENT_MARKER
import com.newoether.agora.mcp.McpRegistry
import com.newoether.agora.model.ImageArtifact
import com.newoether.agora.model.MessageStatus
import com.newoether.agora.model.Participant
import com.newoether.agora.model.RunEffectIdentity
import com.newoether.agora.model.SelectedAttachment
import com.newoether.agora.tool.McpToolProvider
import com.newoether.agora.tool.ToolExecutionResult
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import io.mockk.slot
import java.io.File
import java.nio.file.Files
import java.util.Base64
import java.util.UUID
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Upload an image, ask for an edit later, and the MCP tool receives the stored artifact bytes. */
class McpImageAttachmentRegressionTest {
    private val root = Files.createTempDirectory("agora-files").toFile()
    private val artifact = File(root, "img_${UUID.randomUUID()}.img").apply {
        writeBytes(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A) + ByteArray(256) { it.toByte() })
    }
    private val registry = mockk<McpRegistry>()
    private val loader = mockk<DurableSelectedContextLoader>()
    private val conversations = mockk<ConversationRepository>()
    private val provider = McpToolProvider(registry) { identity, ids ->
        findRunImageAttachments(conversations, loader, root, identity, ids)
    }
    private val run = RunEffectIdentity("conversation", 1L, "run", 1, "effect")
    private val context = GenerationContext(
        mcpToolsEnabled = true, conversationId = "conversation", toolEffectIdentity = run,
    )

    @After
    fun deleteFiles() {
        root.deleteRecursively()
    }

    @Test
    fun `follow-up edit sends the first-send artifact without a re-upload`() = runTest {
        val payload = MessagePayloadBuilder().buildComposerPayload(listOf(SelectedAttachment(
            uri = "content://picker/photo", type = "image", fileName = "photo.png",
            localPath = artifact.path,
            imageArtifacts = listOf(ImageArtifact(artifact.path, "image/png", artifact.length(), 16, 16)),
        )))
        val entities = listOf(
            entity("upload", null, 1L, Participant.USER, "Here is my photo", payload),
            entity("reply", "upload", 2L, Participant.MODEL, "Nice photo."),
            entity("edit", "reply", 3L, Participant.USER, "Make it brighter with the editor."),
        )
        val projected = projectProviderMessages(entities, includeStoredTranscriptions = false)
        // The image stays a visual input and gains a stable text handle on the upload turn only.
        assertEquals(listOf(artifact.path), projected.first().images)
        val id = Regex("attachment_id=(img_[a-z0-9]+)").find(projected.first().text)!!.groupValues[1]
        assertEquals(id, Regex("attachment_id=(img_[a-z0-9]+)")
            .find(projectProviderMessages(entities, includeStoredTranscriptions = true).first().text)!!
            .groupValues[1])
        assertFalse(projected.drop(1).any { "attachment_id" in it.text })

        coEvery { loader.load(any()) } returns DurableSelectedContext(projected, entities)
        // A row of another conversation can never become the anchor, even when it is newer.
        val foreign = entities.last().copy(id = "foreign", conversationId = "other", timestamp = 99L)
        coEvery { conversations.getMessagesForRuns(listOf("run")) } returns entities + foreign
        val sent = slot<String>()
        coEvery { registry.execute("mcp_editor_adjust", capture(sent)) } returns ToolExecutionResult("edited")
        val filesBefore = root.list()!!.toSet()
        // Models paste the ID they were shown; the explicit marker form must work the same way.
        for (image in listOf("\"$id\"", """{"$MCP_ATTACHMENT_MARKER":"$id"}""")) {
            val call = """{"tool_id":"mcp_editor_adjust","arguments":{"brightness":0.2,"image":$image}}"""

            val result = provider.executeOneShotResult("mcp_call_tool", call, context)

            assertFalse(result.isError)
            val arguments = Json.parseToJsonElement(sent.captured).jsonObject
            val dataUrl = arguments["image"]!!.jsonPrimitive.content
            assertTrue(dataUrl.startsWith("data:image/png;base64,"))
            assertArrayEquals(
                artifact.readBytes(),
                Base64.getDecoder().decode(dataUrl.removePrefix("data:image/png;base64,")),
            )
            assertEquals("0.2", arguments["brightness"]!!.jsonPrimitive.content)
        }
        assertEquals(filesBefore, root.list()!!.toSet())
        // Anchored on the Run's newest row like dispatch, never the UI branch; one load per call.
        coVerify(exactly = 2) {
            loader.load(DurableSelectedContextRequest("conversation", anchorMessageId = "edit",
                includeStoredTranscriptions = false))
        }
    }

    @Test
    fun `references outside the conversation path or app storage never dispatch`() = runTest {
        val outside = Files.createTempFile("outside", ".img").toFile().apply {
            writeBytes(artifact.readBytes())
            deleteOnExit()
        }
        for (path in listOf(artifact.path, outside.path)) {
            val payload = MessagePayloadBuilder().buildComposerPayload(listOf(SelectedAttachment(
                uri = "content://picker/photo", type = "image", localPath = path,
            )))
            val upload = entity("upload", null, 1L, Participant.USER, "photo", payload)
            val id = imageAttachmentId(path)!!
            // The selected path no longer holds the upload (other conversation, branch or Compact).
            val loaded = if (path == artifact.path) emptyList() else listOf(upload)
            coEvery { loader.load(any()) } returns DurableSelectedContext(emptyList(), loaded)
            coEvery { conversations.getMessagesForRuns(listOf("run")) } returns listOf(upload)
            val result = provider.executeOneShotResult(
                "mcp_call_tool",
                """{"tool_id":"mcp_editor_adjust","arguments":{"image":{"$MCP_ATTACHMENT_MARKER":"$id"}}}""",
                context,
            )
            assertTrue(result.isError)
            assertTrue(result.text.contains(id))
        }
        coVerify(exactly = 0) { registry.execute(any(), any()) }
    }

    @Test
    fun `without a tool Run a marker is refused and a bare id is sent as written`() = runTest {
        val unbound = context.copy(toolEffectIdentity = null)
        val id = imageAttachmentId(artifact.path)!!
        val marker = provider.executeOneShotResult(
            "mcp_call_tool",
            """{"tool_id":"mcp_editor_adjust","arguments":{"image":{"$MCP_ATTACHMENT_MARKER":"$id"}}}""",
            unbound,
        )
        assertTrue(marker.isError)
        coVerify(exactly = 0) { registry.execute(any(), any()) }

        val sent = slot<String>()
        coEvery { registry.execute("mcp_editor_adjust", capture(sent)) } returns ToolExecutionResult("edited")
        provider.executeOneShotResult(
            "mcp_call_tool", """{"tool_id":"mcp_editor_adjust","arguments":{"image":"$id"}}""", unbound,
        )
        assertEquals(id, Json.parseToJsonElement(sent.captured).jsonObject["image"]!!.jsonPrimitive.content)
        coVerify(exactly = 0) { conversations.getMessagesForRuns(any()) }
    }

    @Test
    fun `title source of an image-only message never carries the attachment label`() {
        val payload = MessagePayloadBuilder().buildComposerPayload(listOf(SelectedAttachment(
            uri = "content://picker/photo", type = "image", fileName = "photo.png", localPath = artifact.path,
        )))
        val upload = entity("upload", null, 1L, Participant.USER, "", payload)
        assertTrue("attachment_id" in projectProviderMessages(listOf(upload), true).single().text)
        val titleInput = projectProviderMessages(listOf(upload), true, includeImageAttachmentIds = false).single()
        assertEquals("", titleInput.text)
        assertFalse("attachment_id" in titleSourceText(titleInput))
    }

    private fun entity(
        id: String,
        parentId: String?,
        timestamp: Long,
        participant: Participant,
        text: String,
        payload: MessagePayloadBuilder.MessagePayload? = null,
    ) = MessageEntity(
        id = id, parentId = parentId, conversationId = "conversation", text = text,
        images = payload?.allImages.orEmpty(),
        attachmentMeta = payload?.attachmentMeta?.let { Json.encodeToString(it) },
        status = MessageStatus.SUCCESS, participant = participant, timestamp = timestamp,
        runId = "run",
    )
}
