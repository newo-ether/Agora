package com.newoether.agora.viewmodel

import com.newoether.agora.automation.ConversationExecutionCoordinator
import com.newoether.agora.data.local.ChatDao
import com.newoether.agora.data.local.ChatEntity
import com.newoether.agora.data.local.MessageContextTopology
import com.newoether.agora.data.repository.ConversationRepository
import com.newoether.agora.data.repository.ConversationSubagentLifecycle
import com.newoether.agora.model.ChatMessage
import com.newoether.agora.model.MessageSegment
import com.newoether.agora.model.MessageStatus
import com.newoether.agora.model.Participant
import com.newoether.agora.util.DebugLog
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.coVerifyOrder
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import java.util.ArrayDeque
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ConversationUiStateAssemblerTest {
    @Test
    fun `streaming deltas and terminal handoff bypass blocked structural projection`() = runTest {
        val pendingProjectionTasks = ArrayDeque<Runnable>()
        var projectionBlocked = false
        val projectionDelegate = StandardTestDispatcher(testScheduler)
        val projectionDispatcher = object : CoroutineDispatcher() {
            override fun dispatch(context: CoroutineContext, block: Runnable) {
                if (projectionBlocked) {
                    pendingProjectionTasks.addLast(block)
                } else {
                    projectionDelegate.dispatch(context, block)
                }
            }
        }
        val root = ChatMessage(
            id = "root",
            text = "request",
            participant = Participant.USER,
            timestamp = 1L,
        )
        val activeStub = ChatMessage(
            id = "active",
            parentId = root.id,
            text = "",
            participant = Participant.MODEL,
            status = MessageStatus.SENDING,
            timestamp = 2L,
            runId = "run",
        )
        var latestStreaming = activeStub.copy(text = "partial")
        val assembler = ConversationUiStateAssembler(
            conversations = mockk(),
            registry = mockk(),
            executionCoordinator = mockk(),
            currentConversationId = MutableStateFlow(CONVERSATION_ID),
            scope = backgroundScope,
            projectionDispatcher = projectionDispatcher,
        )
        assembler.renderStore.replaceConversation(
            allMessages = listOf(root, activeStub),
            streamingMessage = latestStreaming,
            selectedChildren = emptyMap(),
        )
        runCurrent()
        assertEquals(latestStreaming, assembler.messages.value.last())

        projectionBlocked = true
        assembler.renderStore.setSelectedChildren(
            mapOf<String?, String>(null to root.id, root.id to activeStub.id),
        )
        runCurrent()
        assertTrue(pendingProjectionTasks.isNotEmpty())

        repeat(6) { zeroBasedIndex ->
            val callCount = zeroBasedIndex + 1
            latestStreaming = activeStub.copy(
                text = "partial",
                status = MessageStatus.TOOL_CALLING,
                segments = (1..callCount).map { callIndex ->
                    MessageSegment(
                        type = "tool",
                        toolCallId = "call-$callIndex",
                        toolArgs = "",
                    )
                },
            )
            assembler.renderStore.setStreamingMessage(latestStreaming)
            runCurrent()

            assertEquals(
                (1..callCount).map { callIndex -> "call-$callIndex" },
                assembler.messages.value.last().segments.orEmpty().map(MessageSegment::toolCallId),
            )
        }

        val stopped = latestStreaming.copy(
            status = MessageStatus.STOPPED,
            segments = latestStreaming.segments.orEmpty() +
                MessageSegment(type = "answer", content = "terminal payload"),
        )
        assembler.commitTerminalStreamingMessage(CONVERSATION_ID, stopped)
        runCurrent()

        assertEquals(listOf(root.id, stopped.id), assembler.messages.value.map(ChatMessage::id))
        assertEquals(stopped, assembler.messages.value.last())
        assertEquals("terminal payload", assembler.messages.value.last().segments.orEmpty().last().content)

        projectionBlocked = false
        while (pendingProjectionTasks.isNotEmpty()) {
            pendingProjectionTasks.removeFirst().run()
        }
        runCurrent()
        assertEquals(stopped, assembler.messages.value.last())
    }

    @Test
    fun `room graph becomes ready atomically before runtime overlay is published`() = runTest {
        val conversations = mockk<ConversationRepository>()
        stubOpenFamily(conversations)
        val registry = mockk<ConversationStateRegistry>()
        val executionCoordinator = ConversationExecutionCoordinator()
        val state = generationState(isLoading = true, generating = false)
        val roomMessages = MutableSharedFlow<List<MessageContextTopology>>(replay = 1)
        coEvery { conversations.recoverConversationRuntime(CONVERSATION_ID, any()) } returns 0
        coEvery { conversations.getConversation(CONVERSATION_ID) } returns ChatEntity(
            id = CONVERSATION_ID,
            title = "Conversation",
            selectedBranchesJson = "{\"null\":\"root\"}",
        )
        every { conversations.observeMessageTopology(CONVERSATION_ID) } returns
            roomMessages
        every { registry.getOrCreate(CONVERSATION_ID) } returns state
        val currentConversationId = MutableStateFlow<String?>(null)
        val assembler = ConversationUiStateAssembler(
            conversations = conversations,
            registry = registry,
            executionCoordinator = executionCoordinator,
            currentConversationId = currentConversationId,
            scope = backgroundScope,
            projectionDispatcher = StandardTestDispatcher(testScheduler),
        )
        assembler.start()

        currentConversationId.value = CONVERSATION_ID
        runCurrent()
        assertNull(assembler.loadedMessagesConversationId.value)
        assertFalse(assembler.isLoading.value)

        roomMessages.emit(emptyList())
        runCurrent()

        assertEquals(CONVERSATION_ID, assembler.loadedMessagesConversationId.value)
        assertEquals(mapOf<String?, String>(null to "root"), assembler.renderStore.selectedChildren)
        assertTrue(assembler.isLoading.value)
        assertFalse(assembler.generationSnapshot.value.isGenerating)
        coVerifyOrder {
            conversations.recoverConversationRuntime(CONVERSATION_ID, any())
            conversations.getConversation(CONVERSATION_ID)
        }

        currentConversationId.value = null
        runCurrent()
        assertNull(assembler.loadedMessagesConversationId.value)
        assertFalse(assembler.isLoading.value)
        assertFalse(assembler.generationSnapshot.value.isGenerating)
        assertEquals(emptyList<ChatMessage>(), assembler.renderStore.allMessages)
    }

    @Test
    fun `explicit parent open validates children before publishing its room graph`() = runTest {
        val conversations = mockk<ConversationRepository>()
        val dao = stubOpenFamily(conversations)
        coEvery { dao.getSubagentIds(CONVERSATION_ID) } returns listOf("child")
        coEvery { dao.getSubagentFamilyRootId("child") } returns CONVERSATION_ID
        coEvery { conversations.recoverConversationRuntime(any(), any()) } returns 0
        coEvery { conversations.getConversation(CONVERSATION_ID) } returns ChatEntity(
            id = CONVERSATION_ID, title = "Conversation",
        )
        every { conversations.observeMessageTopology(CONVERSATION_ID) } returns
            MutableStateFlow(emptyList())
        val registry = mockk<ConversationStateRegistry>()
        every { registry.getOrCreate(CONVERSATION_ID) } returns generationState(false, false)
        val assembler = ConversationUiStateAssembler(
            conversations = conversations,
            registry = registry,
            executionCoordinator = ConversationExecutionCoordinator(),
            currentConversationId = MutableStateFlow(CONVERSATION_ID),
            scope = backgroundScope,
            projectionDispatcher = StandardTestDispatcher(testScheduler),
        )
        // This mocked repository must execute the production transaction wrapper.
        coEvery { conversations.withProviderContextSnapshot<Unit>(any()) } coAnswers {
            firstArg<suspend () -> Unit>().invoke()
        }

        assembler.start()
        runCurrent()

        assertEquals(CONVERSATION_ID, assembler.loadedMessagesConversationId.value)
        coVerifyOrder {
            conversations.recoverConversationRuntime(CONVERSATION_ID, any())
            conversations.recoverConversationRuntime("child", any())
            conversations.getConversation(CONVERSATION_ID)
        }
        io.mockk.verify(exactly = 0) { registry.getOrCreate("child") }
    }

    @Test
    fun `active automation prevents foreground recovery from stopping its live row`() = runTest {
        val conversations = mockk<ConversationRepository>()
        stubOpenFamily(conversations)
        val registry = mockk<ConversationStateRegistry>()
        val executionCoordinator = ConversationExecutionCoordinator()
        val state = generationState(isLoading = false, generating = false)
        coEvery { conversations.getConversation(CONVERSATION_ID) } returns ChatEntity(
            id = CONVERSATION_ID,
            title = "Conversation",
        )
        every { conversations.observeMessageTopology(CONVERSATION_ID) } returns
            MutableStateFlow(emptyList())
        every { registry.getOrCreate(CONVERSATION_ID) } returns state
        val ownerEntered = CompletableDeferred<Unit>()
        val releaseOwner = CompletableDeferred<Unit>()
        val ownerJob = launch {
            executionCoordinator.withAutomationConversationLock(CONVERSATION_ID) {
                ownerEntered.complete(Unit)
                releaseOwner.await()
            }
        }
        ownerEntered.await()
        val assembler = ConversationUiStateAssembler(
            conversations = conversations,
            registry = registry,
            executionCoordinator = executionCoordinator,
            currentConversationId = MutableStateFlow(CONVERSATION_ID),
            scope = backgroundScope,
            projectionDispatcher = StandardTestDispatcher(testScheduler),
        )

        assembler.start()
        runCurrent()

        assertEquals(CONVERSATION_ID, assembler.loadedMessagesConversationId.value)
        coVerify(exactly = 0) { conversations.recoverConversationRuntime(any(), any()) }

        releaseOwner.complete(Unit)
        ownerJob.join()
    }

    @Test
    fun `late callbacks for another conversation cannot change open projection state`() = runTest {
        val currentConversationId = MutableStateFlow<String?>(CONVERSATION_ID)
        val assembler = ConversationUiStateAssembler(
            conversations = mockk(),
            registry = mockk(),
            executionCoordinator = mockk(),
            currentConversationId = currentConversationId,
            scope = backgroundScope,
            projectionDispatcher = StandardTestDispatcher(testScheduler),
        )

        assembler.markActive("other")
        assertFalse(assembler.isLoading.value)
        assertFalse(assembler.generationSnapshot.value.isGenerating)

        assembler.markActive(CONVERSATION_ID)
        assembler.markIdle("other")
        assertTrue(assembler.isLoading.value)
        assembler.markIdle(CONVERSATION_ID)
        assertFalse(assembler.isLoading.value)
    }

    @Test
    fun `current projection failure is reported without replacing the selection`() = runTest {
        mockkObject(DebugLog)
        every { DebugLog.e(any(), any(), any()) } returns Unit
        try {
            val conversations = mockk<ConversationRepository>()
            stubOpenFamily(conversations)
            val executionCoordinator = ConversationExecutionCoordinator()
            coEvery { conversations.recoverConversationRuntime(CONVERSATION_ID, any()) } throws
                IllegalStateException("failed")
            val failedIds = mutableListOf<String>()
            val assembler = ConversationUiStateAssembler(
                conversations = conversations,
                registry = mockk(),
                executionCoordinator = executionCoordinator,
                currentConversationId = MutableStateFlow(CONVERSATION_ID),
                scope = backgroundScope,
                projectionDispatcher = StandardTestDispatcher(testScheduler),
                onConversationLoadFailed = failedIds::add,
            )
            assembler.renderStore.replaceConversation(
                allMessages = listOf(
                    ChatMessage(
                        id = "old-message",
                        text = "old projection",
                        participant = Participant.USER,
                        status = MessageStatus.SUCCESS,
                        timestamp = 1L,
                    )
                ),
                selectedChildren = mapOf(null to "old-message"),
            )
            assembler.markActive(CONVERSATION_ID)

            assembler.start()
            runCurrent()

            assertEquals(listOf(CONVERSATION_ID), failedIds)
            assertNull(assembler.loadedMessagesConversationId.value)
            assertFalse(assembler.isLoading.value)
            assertFalse(assembler.generationSnapshot.value.isGenerating)
            assertEquals(emptyList<ChatMessage>(), assembler.renderStore.allMessages)
            assertEquals(emptyMap<String?, String>(), assembler.renderStore.selectedChildren)
        } finally {
            unmockkObject(DebugLog)
        }
    }

    @Test
    fun `initial readiness waits for structural projection and rejects cancelled owners`() = runTest {
        val pending = ArrayDeque<Runnable>()
        val delegate = StandardTestDispatcher(testScheduler)
        var blocked = false
        val dispatcher = object : CoroutineDispatcher() {
            override fun dispatch(context: CoroutineContext, block: Runnable) {
                if (blocked) pending.addLast(block) else delegate.dispatch(context, block)
            }
        }
        val conversations = mockk<ConversationRepository>()
        stubOpenFamily(conversations)
        coEvery { conversations.recoverConversationRuntime(any(), any()) } returns 0
        coEvery { conversations.getConversation(any()) } answers {
            ChatEntity(id = firstArg(), title = "Conversation", selectedBranchesJson = "{\"null\":\"marker\"}")
        }
        every { conversations.observeMessageTopology(any()) } returns MutableStateFlow(emptyList())
        val registry = mockk<ConversationStateRegistry>()
        every { registry.getOrCreate(any()) } returns generationState(false, false)
        val selected = MutableStateFlow<String?>(null)
        val assembler = ConversationUiStateAssembler(
            conversations, registry, ConversationExecutionCoordinator(), selected, backgroundScope,
            projectionDispatcher = dispatcher,
        )
        assembler.start()
        runCurrent()
        blocked = true
        selected.value = "abandoned"
        runCurrent()
        assertTrue(pending.isNotEmpty())
        while (assembler.renderStore.selectedChildren.isEmpty()) {
            assertTrue(pending.isNotEmpty())
            pending.removeFirst().run()
            runCurrent()
        }
        // Room's atomic graph is present, but the initial branch walk is still dispatched.
        assertTrue(pending.isNotEmpty())
        assertNull(assembler.loadedMessagesConversationId.value)
        selected.value = "latest"
        runCurrent()
        assertNull(assembler.loadedMessagesConversationId.value)
        blocked = false
        while (pending.isNotEmpty()) pending.removeFirst().run()
        runCurrent()
        assertEquals("latest", assembler.loadedMessagesConversationId.value)
        assertTrue(assembler.messages.value.isEmpty())

        // Equal empty render snapshots still need a new owner-tagged structural projection.
        selected.value = "empty-next"
        runCurrent()
        assertEquals("empty-next", assembler.loadedMessagesConversationId.value)
        selected.value = null
        runCurrent()
        assertNull(assembler.loadedMessagesConversationId.value)
    }

    private fun stubOpenFamily(conversations: ConversationRepository): ChatDao {
        val dao = mockk<ChatDao>()
        every { conversations.chatDao } returns dao
        every { conversations.subagents } returns ConversationSubagentLifecycle(MutableStateFlow(emptySet()))
        coEvery { dao.getSubagentFamilyRootId(any()) } answers { firstArg<String>() }
        coEvery { dao.getSubagentIds(any()) } returns emptyList()
        coEvery { dao.getLiveRun(any()) } returns null
        coEvery { dao.getValidatedSubagentStatus(any()) } returns null
        coEvery { conversations.withProviderContextSnapshot<Unit>(any()) } coAnswers {
            firstArg<suspend () -> Unit>().invoke()
        }
        return dao
    }

    private fun generationState(
        isLoading: Boolean,
        generating: Boolean,
    ): ConversationGenerationState = mockk<ConversationGenerationState>().also { state ->
        every { state.streamingMessage } returns MutableStateFlow(null)
        every { state.isLoading } returns MutableStateFlow(isLoading)
        every { state.generating } returns MutableStateFlow(generating)
        every { state.generationSnapshot } returns MutableStateFlow(
            ConversationGenerationSnapshot(
                conversationId = CONVERSATION_ID,
                isLoading = isLoading,
                isGenerating = generating,
            ),
        )
    }

    private companion object {
        const val CONVERSATION_ID = "conversation"
    }

    @Test
    fun latestSnapshotRebindsPayloadBeforeStreamingAndPendingTailRules() {
        val root = ChatMessage(
            id = "u1",
            text = "request",
            participant = Participant.USER,
            timestamp = 1L,
        )
        val staleTerminal = ChatMessage(
            id = "m1",
            parentId = root.id,
            text = "",
            participant = Participant.MODEL,
            status = MessageStatus.STOPPED,
            timestamp = 2L,
            runId = "old-run",
        )
        val nextUser = ChatMessage(
            id = "u2",
            parentId = staleTerminal.id,
            text = "continue",
            participant = Participant.USER,
            timestamp = 3L,
            runId = "live-run",
            consumedAtPass = 0,
        )
        val activeStub = ChatMessage(
            id = "m2",
            parentId = nextUser.id,
            text = "",
            participant = Participant.MODEL,
            status = MessageStatus.SENDING,
            timestamp = 4L,
            runId = "live-run",
        )
        val pending = ChatMessage(
            id = "u3",
            parentId = activeStub.id,
            text = "queued guidance",
            participant = Participant.USER,
            timestamp = 5L,
            runId = "live-run",
            consumedAtPass = null,
        )
        val fullTerminal = staleTerminal.copy(
            text = "partial answer",
            segments = listOf(MessageSegment(type = "thought", content = "complete")),
        )
        val streaming = activeStub.copy(text = "latest stream")

        val path = applyRenderSnapshotToResolvedPath(
            resolvedPath = listOf(root, staleTerminal, nextUser, activeStub, pending),
            snapshot = ConversationRenderSnapshot(
                allMessages = listOf(root, fullTerminal, nextUser, activeStub, pending),
                streamingMessage = streaming,
            ),
        )

        assertEquals(listOf("u1", "m1", "u2", "m2"), path.map(ChatMessage::id))
        assertSame(fullTerminal, path[1])
        assertSame(streaming, path.last())
    }

    @Test
    fun switchingOwnersNeverMixesTheCoveredPathWithTheNextGraphBeforeItsBranchWalk() = runTest {
        val pending = ArrayDeque<Runnable>()
        val delegate = StandardTestDispatcher(testScheduler)
        var blocked = false
        val dispatcher = object : CoroutineDispatcher() {
            override fun dispatch(context: CoroutineContext, block: Runnable) {
                if (blocked) pending.addLast(block) else delegate.dispatch(context, block)
            }
        }
        val conversations = mockk<ConversationRepository>()
        stubOpenFamily(conversations)
        coEvery { conversations.recoverConversationRuntime(any(), any()) } returns 0
        coEvery { conversations.getConversation(any()) } returns null
        every { conversations.observeMessageTopology(any()) } answers {
            val id = firstArg<String>()
            MutableStateFlow(listOf(MessageContextTopology(
                id = "row-$id", conversationId = id, parentId = null, status = MessageStatus.SUCCESS,
                participant = Participant.MODEL, timestamp = 1L, modelName = null, runId = id,
                runSequence = 1L, consumedAtPass = null,
            )))
        }
        val registry = mockk<ConversationStateRegistry>()
        val first = generationState(false, true)
        val live = ChatMessage(id = "row-a", text = "live answer", participant = Participant.MODEL)
        every { first.generationSnapshot } returns MutableStateFlow(ConversationGenerationSnapshot("a", live))
        every { registry.getOrCreate("a") } returns first
        every { registry.getOrCreate("b") } returns generationState(false, false)
        val selected = MutableStateFlow<String?>("a")
        val assembler = ConversationUiStateAssembler(
            conversations, registry, ConversationExecutionCoordinator(), selected, backgroundScope, dispatcher,
        )
        assembler.start()
        runCurrent()
        assertEquals(listOf(live), assembler.messages.value)
        val firstOwner = assembler.renderStore.snapshot.value.owner
        blocked = true
        selected.value = "b"
        runCurrent()
        try {
            while (assembler.renderStore.snapshot.value.owner.conversationId != "b") {
                assertTrue(pending.isNotEmpty())
                pending.removeFirst().run()
                runCurrent()
            }
            assertTrue(pending.isNotEmpty())
            assertNull(assembler.loadedMessagesConversationId.value)
            assertEquals(listOf(live), assembler.messages.value)
        } finally {
            blocked = false
            while (pending.isNotEmpty()) pending.removeFirst().run()
            runCurrent()
        }
        assertEquals("b", assembler.loadedMessagesConversationId.value)
        assertEquals("row-b", assembler.messages.value.single().id)
        selected.value = "a"
        runCurrent()
        assertEquals("a", assembler.loadedMessagesConversationId.value)
        assertTrue(firstOwner !== assembler.renderStore.snapshot.value.owner)
        assertEquals(listOf(live), assembler.messages.value)
    }
}
