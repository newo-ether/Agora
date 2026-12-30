package com.newoether.agora.viewmodel

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.newoether.agora.api.GenerationRetries
import com.newoether.agora.api.LlmProvider
import com.newoether.agora.api.ProviderConfig
import com.newoether.agora.api.StreamEvent
import com.newoether.agora.data.ProviderRequestDefaults
import com.newoether.agora.data.local.ChatDatabase
import com.newoether.agora.data.local.ChatEntity
import com.newoether.agora.data.local.MessageEntity
import com.newoether.agora.data.local.RunEntity
import com.newoether.agora.data.repository.ConversationRepository
import com.newoether.agora.data.repository.failOnMaintenance
import com.newoether.agora.data.repository.TaskTitleTarget
import com.newoether.agora.data.repository.SettingsRepository
import com.newoether.agora.model.Participant
import com.newoether.agora.model.RunEndReason
import com.newoether.agora.model.RunStatus
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class TaskTitleOwnershipRoomTest {
    private lateinit var database: ChatDatabase
    private val dao get() = database.chatDao()
    private val original = ChatEntity(
        id = "execution", title = "Report", taskId = "task", origin = "task",
        createdAt = 100, lastUpdated = 101, modelId = "Fake:model",
    )
    private val reply = "Original response"
    private var providerCalls = 0

    @Before fun open() {
        database = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext<Context>(), ChatDatabase::class.java,
        ).allowMainThreadQueries().build()
    }

    @After fun close() = database.close()

    private suspend fun replaceGraph(
        header: ChatEntity = original,
        answer: String = "answer",
        prompt: String = "prompt",
    ) {
        dao.deleteConversation(original.id)
        dao.upsertConversation(header)
        dao.upsertRun(
            RunEntity(
                "run", original.id, null, RunStatus.COMPLETED, null, 1, 2,
                endedAt = 2, endReason = RunEndReason.MODEL_COMPLETED,
            ),
        )
        dao.insertMessage(
            MessageEntity(
                id = prompt, conversationId = original.id, text = "Write a report",
                participant = Participant.USER, timestamp = 1, runId = "run", runSequence = 0,
                consumedAtPass = 0,
            ),
        )
        dao.insertMessage(
            MessageEntity(
                id = answer, conversationId = original.id, parentId = prompt, text = reply,
                participant = Participant.MODEL, timestamp = 2, runId = "run", runSequence = 1,
            ),
        )
    }

    private suspend fun deliver(
        enabled: Boolean = false,
        generated: String = "Generated",
        manual: Boolean = false,
        duringRequest: suspend () -> Unit = {},
    ) {
        val settings = mockk<SettingsRepository>(relaxed = true)
        every { settings.titles.titleGenerationEnabled.state } returns MutableStateFlow(enabled)
        every { settings.titles.titleGenerationModel.state } returns MutableStateFlow(null)
        every { settings.titles.titleGenerationPrompt.state } returns MutableStateFlow("Short title")
        every { settings.generation.retries } returns MutableStateFlow(GenerationRetries())
        val registry = mockk<ProviderRegistry>()
        val directory = mockk<ProviderDirectory>()
        val provider = mockk<LlmProvider>()
        coEvery { registry.capture() } returns directory
        every { directory.providerForModel(any()) } returns "Fake"
        every { directory.canonicalModelId(any()) } answers { firstArg() }
        every { directory.isConfigured(any()) } returns true
        every { directory.instances } returns mapOf("Fake" to provider)
        every { directory.defaults } returns ProviderRequestDefaults(promptCache = false, cacheTtl = "5m")
        every { directory.customProviders } returns emptyList()
        every { directory.activeKey(any()) } returns ""
        every { directory.userCaFor(any()) } returns null
        every { directory.getEffectiveBaseUrl(any()) } returns null
        every { provider.generateResponse(any(), any<ProviderConfig>()) } answers {
            providerCalls++
            flow {
                duringRequest()
                emit(StreamEvent.TextChunk(generated))
            }
        }
        val generator = ConversationTitleGenerator(ConversationRepository(dao, database, scheduleMaintenance = failOnMaintenance), settings, registry)
        if (manual) generator.generateAndPersist(original.id, includeReply = true)
        else generator.updateTaskTitle(TaskTitleTarget(original, "answer"), reply)
    }

    private suspend fun title() = dao.getConversation(original.id)?.title

    @Test fun ordinaryTitleCannotCrossAReplacementWithTheSameName() = runTest {
        val chat = original.copy(origin = "user", taskId = null)
        for (replacement in listOf(chat.copy(createdAt = 201), original, chat.copy(parentConversationId = "new"))) {
            replaceGraph(chat)
            deliver(manual = true) { replaceGraph(replacement) }
            assertEquals(chat.title, title())
        }
    }

    @Test fun ordinaryTitleRejectsReplacedInputOrReply() = runTest {
        val chat = original.copy(origin = "user", taskId = null)
        replaceGraph(chat)
        deliver(manual = true) { replaceGraph(chat, prompt = "new-prompt") }
        assertEquals(chat.title, title())
        replaceGraph(chat)
        deliver(manual = true) { replaceGraph(chat, answer = "new-reply") }
        assertEquals(chat.title, title())
    }

    @Test fun titleWriteMaintainsTheBackupWatermarkEvenAfterAnImportFromAFasterClock() = runTest {
        val future = 4_000_000_000_000L
        for (manual in listOf(false, true)) {
            val header = if (manual) original.copy(origin = "user", taskId = null) else original
            replaceGraph(header.copy(dataChangedAt = future))
            deliver(manual = manual)
            assertEquals(if (manual) "Generated" else reply, title())
            assertEquals(future + 1, dao.getConversation(original.id)?.dataChangedAt)
        }
    }

    @Test fun originalExecutionReceivesFallback() = runTest {
        replaceGraph()
        deliver()
        assertEquals(reply, title())
    }

    @Test fun fallbackPreservesRenameBeforeTitleJobStarts() = runTest {
        replaceGraph()
        dao.updateConversationTitle(original.id, "My title", 105)
        deliver()
        assertEquals("My title", title())
    }

    @Test fun fallbackDoesNotOverwriteOrdinaryConversationRestoredUnderSameId() = runTest {
        replaceGraph(original.copy(taskId = null, origin = "user"))
        deliver()
        assertEquals(original.title, title())
    }

    @Test fun sameOwnerWithNewCreationDoesNotReceiveOldReply() = runTest {
        replaceGraph(original.copy(createdAt = 200))
        deliver()
        assertEquals(original.title, title())
    }

    @Test fun replacedMessageIsNotSentToTitleProvider() = runTest {
        replaceGraph(answer = "other-answer")
        deliver(enabled = true)
        assertEquals(0, providerCalls)
        assertEquals(original.title, title())
    }

    @Test fun completedProviderResponseCannotTitleReplacedGraphWithSameName() = runTest {
        replaceGraph()
        deliver(enabled = true) { replaceGraph(answer = "other-answer") }
        assertEquals(1, providerCalls)
        assertEquals(original.title, title())
    }

    @Test fun emptyProviderResponseFallsBackOnlyForOriginalExecution() = runTest {
        replaceGraph()
        deliver(enabled = true, generated = "") { replaceGraph(original.copy(taskId = "other")) }
        assertEquals(1, providerCalls)
        assertEquals(original.title, title())
    }

    @Test fun originalExecutionReceivesProviderTitle() = runTest {
        replaceGraph()
        deliver(enabled = true)
        assertEquals(1, providerCalls)
        assertEquals("Generated", title())
    }

    @Test fun providerFailureStillFallsBackForTheCurrentTurn() = runTest {
        replaceGraph()
        deliver(enabled = true, generated = "")
        assertEquals(1, providerCalls)
        assertEquals(reply, title())
    }

    @Test fun pendingProviderTitleDoesNotReplaceManualRename() = runTest {
        replaceGraph()
        deliver(enabled = true) { dao.updateConversationTitle(original.id, "Edited", 200) }
        assertEquals(1, providerCalls)
        assertEquals("Edited", title())
    }
}
