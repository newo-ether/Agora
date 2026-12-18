package com.newoether.agora.viewmodel

import com.newoether.agora.data.HindsightHttpResponse
import com.newoether.agora.data.HindsightHttpTransport
import com.newoether.agora.data.HindsightMemoryBackend
import com.newoether.agora.data.HindsightMemoryConfig
import com.newoether.agora.data.HindsightMemorySettings
import com.newoether.agora.data.HindsightScope
import com.newoether.agora.data.local.MessageEntity
import com.newoether.agora.data.local.RunEntity
import com.newoether.agora.data.repository.ConversationRepository
import com.newoether.agora.data.repository.SettingsRepository
import com.newoether.agora.model.ChatMessage
import com.newoether.agora.model.MessageStatus
import com.newoether.agora.model.Participant
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private class ScriptedTransport(var body: String = "{}", var code: Int = 200) : HindsightHttpTransport {
    val bodies = mutableListOf<String>()

    override suspend fun post(
        url: String,
        body: String,
        headers: Map<String, String>,
        replaySafe: Boolean,
        timeoutMillis: Long,
    ): HindsightHttpResponse {
        bodies += body
        return HindsightHttpResponse(code = code, body = this.body)
    }

    override suspend fun get(
        url: String,
        headers: Map<String, String>,
        timeoutMillis: Long,
    ): HindsightHttpResponse = HindsightHttpResponse(code = code, body = this.body)
}

private fun settings(autoRecall: Boolean = true, autoRetain: Boolean = true, everyN: Int = 2) =
    HindsightMemorySettings(
        enabled = true,
        config = HindsightMemoryConfig("http://localhost:8888", "my-bank"),
        autoRecallEnabled = autoRecall,
        autoRetainEnabled = autoRetain,
        retainEveryNTurns = everyN,
    )

private fun row(
    participant: Participant,
    text: String,
    timestampMs: Long,
    status: MessageStatus = MessageStatus.SUCCESS,
    toolCallJson: String? = null,
    parentId: String? = null,
) = MessageEntity(
    id = "${participant.name}-$timestampMs",
    conversationId = "c1",
    parentId = parentId,
    text = text,
    status = status,
    participant = participant,
    timestamp = timestampMs,
    runId = "r1",
    toolCallJson = toolCallJson,
)

/** A linear branch: each row links to the previous one by parent id. */
private fun branch(): List<MessageEntity> {
    val u1 = row(Participant.USER, "Question one", 1_000)
    val a1 = row(Participant.MODEL, "Answer one", 2_000, parentId = u1.id)
    val u2 = row(Participant.USER, "Question two", 3_000, parentId = a1.id)
    val a2 = row(Participant.MODEL, "Answer two", 4_000, parentId = u2.id)
    return listOf(u1, a1, u2, a2)
}

private fun chatMessages(): List<ChatMessage> = listOf(
    ChatMessage(text = "What tea do I like?", participant = Participant.USER, timestamp = 1),
)

class HindsightAutoRecallTest {

    @Test
    fun firstTurnRecallsAndFormatsTheBlock() = runTest {
        val transport = ScriptedTransport(
            body = """{"results":[{"text":"User likes oolong tea","type":"world"}]}""",
        )
        val recall = HindsightAutoRecall(HindsightMemoryBackend(transport))
        val block = recall.firstTurnBlock("c1", chatMessages(), settings())

        assertTrue(block.startsWith("<hindsight_memories>"))
        assertTrue(block.contains("- [world] User likes oolong tea"))
        assertTrue(transport.bodies.single().contains("\"query\":\"What tea do I like?\""))
        // Memoized per conversation: a second provider pass does not recall again.
        assertEquals(block, recall.firstTurnBlock("c1", chatMessages(), settings()))
        assertEquals(1, transport.bodies.size)
    }

    @Test
    fun failureMemoizesEmptyWithoutRetry() = runTest {
        val transport = ScriptedTransport(code = 503, body = "down")
        val recall = HindsightAutoRecall(HindsightMemoryBackend(transport))
        assertEquals("", recall.firstTurnBlock("c1", chatMessages(), settings()))
        transport.code = 200
        assertEquals("", recall.firstTurnBlock("c1", chatMessages(), settings()))
        assertEquals(1, transport.bodies.size)
    }

    @Test
    fun laterTurnsAndDisabledSettingsNeverRecall() = runTest {
        val transport = ScriptedTransport(
            body = """{"results":[{"text":"x","type":"world"}]}""",
        )
        val recall = HindsightAutoRecall(HindsightMemoryBackend(transport))
        val conversation = chatMessages() +
            ChatMessage(text = "answer", participant = Participant.MODEL, timestamp = 2)
        assertEquals("", recall.firstTurnBlock("c1", conversation, settings()))
        assertEquals("", recall.firstTurnBlock("c2", chatMessages(), settings(autoRecall = false)))
        assertEquals("", recall.firstTurnBlock("c3", emptyList(), settings()))
        assertTrue(transport.bodies.isEmpty())
    }

    @Test
    fun persistedBlockSurvivesASecondInstance() = runTest {
        val dir = java.nio.file.Files.createTempDirectory("hindsight-recall").toFile()
        val transport = ScriptedTransport(
            body = """{"results":[{"text":"User likes oolong tea","type":"world"}]}""",
        )
        val block = HindsightAutoRecall(HindsightMemoryBackend(transport), dir)
            .firstTurnBlock("c1", chatMessages(), settings())
        assertTrue(block.contains("oolong"))

        // A restarted process reads the stored block instead of recalling again.
        val again = HindsightAutoRecall(HindsightMemoryBackend(transport), dir)
            .firstTurnBlock("c1", chatMessages(), settings())
        assertEquals(block, again)
        assertEquals(1, transport.bodies.size)
        dir.deleteRecursively()
    }

    @Test
    fun editedFirstPromptRecallsAfresh() = runTest {
        val dir = java.nio.file.Files.createTempDirectory("hindsight-recall").toFile()
        val transport = ScriptedTransport(body = """{"results":[{"text":"old fact","type":"world"}]}""")
        HindsightAutoRecall(HindsightMemoryBackend(transport), dir)
            .firstTurnBlock("c1", chatMessages(), settings())

        transport.body = """{"results":[{"text":"new fact","type":"world"}]}"""
        val edited = listOf(
            ChatMessage(text = "What is my project deadline?", participant = Participant.USER, timestamp = 2),
        )
        val block = HindsightAutoRecall(HindsightMemoryBackend(transport), dir)
            .firstTurnBlock("c1", edited, settings())
        assertTrue(block.contains("new fact"))
        assertEquals(2, transport.bodies.size)
        dir.deleteRecursively()
    }

    @Test
    fun queryUsesLastTurnsAndIsCapped() {
        val recall = HindsightAutoRecall(null)
        val settings = settings().copy(recallContextTurns = 2, recallMaxQueryChars = 20)
        val query = recall.buildQuery(
            listOf(
                ChatMessage(text = "first question about backups", participant = Participant.USER, timestamp = 1),
                ChatMessage(text = "second question about tea", participant = Participant.USER, timestamp = 2),
            ),
            settings,
        )
        assertEquals("first question about", query)
    }
}

class HindsightAutoRetainTest {

    private fun rows() = branch()

    private fun fixture(settings: HindsightMemorySettings, rows: List<MessageEntity>): HindsightAutoRetain {
        val conversations = mockk<ConversationRepository>()
        val settingsRepo = mockk<SettingsRepository>()
        val run = mockk<RunEntity> { every { id } returns "r1" }
        coEvery { conversations.getConversation(any()) } returns null
        coEvery { conversations.getRunsForConversationSnapshot("c1") } returns listOf(run)
        coEvery { conversations.getMessagesForRuns(listOf("r1")) } returns rows
        every { settingsRepo.hindsightMemory } returns MutableStateFlow(settings)
        return HindsightAutoRetain(conversations, settingsRepo, HindsightMemoryBackend(ScriptedTransport()), mockk())
    }

    @Test
    fun retainsAtCadenceWithDocumentIdAndTags() = runTest {
        val transport = ScriptedTransport()
        val conversations = mockk<ConversationRepository>()
        val settingsRepo = mockk<SettingsRepository>()
        val run = mockk<RunEntity> { every { id } returns "r1" }
        coEvery { conversations.getConversation(any()) } returns null
        coEvery { conversations.getRunsForConversationSnapshot("c1") } returns listOf(run)
        coEvery { conversations.getMessagesForRuns(listOf("r1")) } returns rows()
        every { settingsRepo.hindsightMemory } returns MutableStateFlow(settings(everyN = 2))
        val retain = HindsightAutoRetain(conversations, settingsRepo, HindsightMemoryBackend(transport), mockk())

        // A fresh third turn continuing the active branch, with a discarded sibling elsewhere.
        val finalRow = row(Participant.MODEL, "Answer three", 6_000, parentId = "USER-3000")
        val abandonedSibling = row(Participant.USER, "Question alternative", 5_500, parentId = "MODEL-2000")
        coEvery { conversations.getMessage(finalRow.id) } returns finalRow
        coEvery { conversations.getMessagesForRuns(listOf("r1")) } returns rows() + listOf(finalRow, abandonedSibling)
        retain.retainIfDue(finalRow.id)

        val body = transport.bodies.single()
        assertTrue(body.contains("\"document_id\":\"agora-c1-2\""))
        assertTrue(body.contains("User (1970-01-01T00:00:03Z): Question two"))
        assertTrue(body.contains("Assistant (1970-01-01T00:00:06Z): Answer three"))
        // Rows outside the active branch (the discarded sibling and the superseded Answer two)
        // never reach the transcript.
        assertFalse(body.contains("Question alternative"))
        assertFalse(body.contains("Answer two"))
    }

    @Test
    fun offCadenceAndToolRowsDoNothing() = runTest {
        val transport = ScriptedTransport()
        val conversations = mockk<ConversationRepository>()
        val settingsRepo = mockk<SettingsRepository>()
        val run = mockk<RunEntity> { every { id } returns "r1" }
        coEvery { conversations.getConversation(any()) } returns null
        coEvery { conversations.getRunsForConversationSnapshot("c1") } returns listOf(run)
        val toolRow = row(Participant.MODEL, "tool body", 5_000, toolCallJson = "{}")
        coEvery { conversations.getMessagesForRuns(listOf("r1")) } returns rows() + toolRow
        every { settingsRepo.hindsightMemory } returns MutableStateFlow(settings(everyN = 3))
        val cadence = HindsightAutoRetain(conversations, settingsRepo, HindsightMemoryBackend(transport), mockk())

        coEvery { conversations.getMessage(toolRow.id) } returns toolRow
        cadence.retainIfDue(toolRow.id)
        assertTrue(transport.bodies.isEmpty()) // Tool rows are not completion signals.

        val modelRow = row(Participant.MODEL, "Answer two", 4_000)
        coEvery { conversations.getMessage(modelRow.id) } returns modelRow
        cadence.retainIfDue(modelRow.id)
        assertTrue(transport.bodies.isEmpty()) // 2 user turns, cadence 3.
    }

    @Test
    fun lastTurnModeRetainsOnlyTheFinalExchange() = runTest {
        val transport = ScriptedTransport()
        val conversations = mockk<ConversationRepository>()
        val settingsRepo = mockk<SettingsRepository>()
        val run = mockk<RunEntity> { every { id } returns "r1" }
        coEvery { conversations.getConversation(any()) } returns null
        coEvery { conversations.getRunsForConversationSnapshot("c1") } returns listOf(run)
        coEvery { conversations.getMessagesForRuns(listOf("r1")) } returns rows()
        every { settingsRepo.hindsightMemory } returns MutableStateFlow(
            settings(everyN = 2).copy(retainMode = HindsightScope.RETAIN_MODE_LAST_TURN),
        )
        val retain = HindsightAutoRetain(conversations, settingsRepo, HindsightMemoryBackend(transport), mockk())
        // The trigger is the durable final answer of the loaded branch.
        val finalRow = rows().last()
        coEvery { conversations.getMessage(finalRow.id) } returns finalRow
        retain.retainIfDue(finalRow.id)

        val body = transport.bodies.single()
        assertTrue(body.contains("Question two"))
        assertFalse(body.contains("Question one"))
    }
}

