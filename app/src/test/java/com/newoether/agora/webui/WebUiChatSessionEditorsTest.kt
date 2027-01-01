package com.newoether.agora.webui

import com.newoether.agora.data.PromptCatalog
import com.newoether.agora.data.ProviderRequestDefaults
import com.newoether.agora.data.repository.ConversationSettingsEditor
import com.newoether.agora.data.repository.ConversationBranchSelections
import com.newoether.agora.data.repository.ConversationDraftPersistence
import com.newoether.agora.automation.ConversationExecutionCoordinator
import com.newoether.agora.data.local.ChatEntity
import com.newoether.agora.data.ConversationSettings
import com.newoether.agora.data.repository.ConversationRepository
import com.newoether.agora.data.repository.ConversationSettingsTransferCoordinator
import com.newoether.agora.data.repository.SettingsRepository
import com.newoether.agora.model.ChatConversation
import com.newoether.agora.presentation.validGenerationParameters
import com.newoether.agora.presentation.withGenerationParameters
import com.newoether.agora.viewmodel.*
import io.mockk.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class WebUiChatSessionEditorsTest {
    @get:Rule val temporary = TemporaryFolder()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val shared = MutableStateFlow(mapOf("a" to ConversationSettings(thinkingEnabled = false, temperature = 0.7f)))
    private val preserve = MutableStateFlow(true)
    private val compactModel = MutableStateFlow<String?>("OpenAI:compact")
    private val prompt = com.newoether.agora.data.SystemPromptEntry(id = "prompt", title = "Prompt")
    private val conversation = MutableStateFlow(ChatConversation("a", "Test", modelId = "OpenAI:test"))
    private val snapshot = MutableStateFlow(ConversationGenerationSnapshot())
    private val stopping = MutableStateFlow(false)
    private val generating = MutableStateFlow(false)
    private val state = mockk<ConversationGenerationState> {
        every { generationSnapshot } returns snapshot
        every { this@mockk.generating } returns this@WebUiChatSessionEditorsTest.generating
        every { queueMutationMutex } returns kotlinx.coroutines.sync.Mutex()
        every { this@mockk.stopping } returns this@WebUiChatSessionEditorsTest.stopping
        every { queuedSends } returns MutableStateFlow(emptyList())
    }
    private val edits = mockk<ConversationSettingsEditor>()
    private val settings = mockk<SettingsRepository> {
        every { conversationEdits } returns edits
        every { models.selected } returns MutableStateFlow("OpenAI:test")
        every { models.enabled } returns MutableStateFlow(setOf("OpenAI:test", "OpenAI:compact"))
        every { application.developerOptionsEnabled.state } returns MutableStateFlow(false)
        every { application.debugModelEnabled.state } returns MutableStateFlow(false)
        every { models.aliases } returns MutableStateFlow(emptyMap())
        every { models.providerNames } returns MutableStateFlow(emptyMap())
        every { prompts.catalog } returns MutableStateFlow(PromptCatalog(listOf(prompt), "prompt"))
        every { providers.customProviders } returns MutableStateFlow(emptyList())
        every { conversationSettings } returns shared
        every { generation.codeExecutionEnabled } returns MutableStateFlow(false)
        every { generation.googleSearchEnabled } returns MutableStateFlow(false)
        every { generation.thinkingEnabled.state } returns MutableStateFlow(true)
        every { generation.thinkingLevel.state } returns MutableStateFlow("medium")
        every { generation.thinkingBudgetEnabled.state } returns MutableStateFlow(false)
        every { generation.thinkingBudgetTokens.state } returns MutableStateFlow(4096)
        every { generation.openAiServiceTierEnabled.state } returns MutableStateFlow(false)
        every { generation.openAiServiceTier.state } returns MutableStateFlow("auto")
        every { providers.defaults } returns MutableStateFlow(ProviderRequestDefaults())
        every { webSearch.webSearchEnabled.state } returns MutableStateFlow(true)
        every { tools.shellEnabled.state } returns MutableStateFlow(true)
        every { tools.sandboxEnabled.state } returns MutableStateFlow(false)
        every { localModels.lowContextMode.state } returns MutableStateFlow(false)
        every { generation.maxContextWindow.state } returns MutableStateFlow(32768)
        every { models.contexts } returns MutableStateFlow(emptyMap())
        every { localModels.models } returns MutableStateFlow(emptyList())
        every { generation.defaultTemperature.state } returns MutableStateFlow(0.6f)
        every { generation.defaultMaxTokens.state } returns MutableStateFlow(null)
        every { generation.defaultTopP.state } returns MutableStateFlow(null)
        every { generation.defaultFrequencyPenalty.state } returns MutableStateFlow(null)
        every { generation.defaultPresencePenalty.state } returns MutableStateFlow(null)
        every { compaction.contextCompactModel.state } returns compactModel
        every { compaction.contextCompactPrompt.state } returns MutableStateFlow("configured summary")
        every { compaction.contextCompactRetainCount.state } returns MutableStateFlow(4)
        every { compaction.contextCompactPreserveSystemPrompt.state } returns preserve
        coEvery { awaitInitialLoad() } just Runs
        every { edits.update(any(), any()) } answers {
            val id = firstArg<String>()
            shared.value = shared.value + (id to secondArg<(ConversationSettings) -> ConversationSettings>()(shared.value[id] ?: ConversationSettings()))
        }
    }
    private val phoneDrafts = mockk<ConversationDraftPersistence>(relaxUnitFun = true)
    private val branches = mockk<ConversationBranchSelections>()
    private val conversations = mockk<ConversationRepository>(relaxed = true) {
        every { branchSelections } returns branches
        every { drafts } returns phoneDrafts
        every { observeConversation(any()) } answers {
            if (firstArg<String>() == "a") conversation else flowOf(ChatConversation(firstArg(), "Test", modelId = "OpenAI:test"))
        }
        coEvery { updateConversationSystemPrompt("a", any()) } coAnswers {
            conversation.value = conversation.value.copy(systemPromptId = secondArg())
            true
        }
        every { observeMessageTopology(any()) } returns flowOf(emptyList())
        coEvery { getConversation(any()) } returns null
        coEvery { recoverConversationRuntime(any(), any()) } returns 0
    }.apply { stubOpenRecovery() }
    private val generation = mockk<MessageGenerationController> {
        coEvery { compactManual(any(), any()) } returns CompactResult.NotNeeded
    }
    private val stopAdapter = mockk<GenerationStopAdapter>(relaxed = true)
    private val session by lazy { WebUiChatSession(
        generation, stopAdapter, ChatClients(), conversations,
        mockk<ConversationStateRegistry> { every { getOrCreate(any()) } returns state },
        ConversationExecutionCoordinator(), settings, mockk<ConversationSettingsTransferCoordinator>(relaxed = true),
        mockk<AttachmentImportProcessor>(), scope, temporary.newFolder(), text = WebUiSessionText(kotlinx.coroutines.flow.flowOf("%1\$s Account")) { it.reason.name },
    ) }
    @After fun finish() { scope.cancel() }
    private suspend fun ready(id: String? = null, seq: Long = 0): WebUiComposerState {
        session.open(id, seq)
        return withTimeout(5_000) { session.composerState.first { it.conversationId == id && it.seq == seq && it.modelValid } }
    }
    @Test fun serverMoveKeepsSequenceButRejectsStopForTheFormerConversation() = runBlocking {
        val target = GenerationStopTarget(1)
        every { state.generationSnapshot } returns MutableStateFlow(
            ConversationGenerationSnapshot("a", isGenerating = true, stopTarget = target),
        )
        session.start()
        val first = ready("a", 7)
        assertTrue(first.generating)
        assertEquals(target.requestId, first.stopRequestId)
        session.stop(7)
        verify(exactly = 1) { stopAdapter.stop("a", session) }
        assertTrue(session.openForkIfCurrent("b", session.openTarget.value))
        session.stop(7)
        session.stop(7, "a", target.requestId)
        session.stop(6, "b", target.requestId)
        verify(exactly = 0) { stopAdapter.stop("b", session) }
        verify(exactly = 0) { stopAdapter.stopExpected(any(), any(), any()) }
        session.stop(7, "b", "new")
        verify(exactly = 1) { stopAdapter.stopExpected("b", session, "new") }
    }

    @Test fun disconnectRejectsLateBrowserCommandsAndRuntimeNavigationAndReleasesPathWaiters() = runBlocking {
        session.start()
        ready("a", 7)
        val waiting = async(start = CoroutineStart.UNDISPATCHED) { session.awaitProjectedPath("a", "missing") }
        session.endUploads()
        session.stop(7, "a", "stale")
        session.open("b", 8)
        session.send("stale", 7)
        session.edit("stale", 1, 7)
        assertEquals("a", session.openConversationId)
        assertEquals("", session.composerState.first().text)
        verify(exactly = 0) { stopAdapter.stopExpected(any(), any(), any()) }
        session.close()
        withTimeout(5_000) { waiting.await() }
        session.open("a", 9)
        assertFalse(session.openForkIfCurrent("a", session.openTarget.value))
        assertNull(session.openConversationId)
    }

    @Test fun deleteReceiptWaitsForCompletionAndRejectsStaleDuplicateAndCancelledWork() = runBlocking {
        ready("a", 4)
        val row = com.newoether.agora.model.ChatMessage(id = "u", text = "input",
            participant = com.newoether.agora.model.Participant.USER)
        var completion: ((Boolean) -> Unit)? = null
        every { generation.deleteMessage(any(), "a", row.id, any(), any()) } answers {
            completion = arg(4)
            1
        }
        val receipts = mutableListOf<WebSyncEvent.RowAction>()
        val command = WebSyncCommand("delete", conversationId = "a", seq = 4, messageId = row.id, actionId = 8)
        session.rowCommand(command.copy(seq = 3), listOf(row)) { receipts += it }
        assertNull(completion)
        val pending = async { session.rowCommand(command, listOf(row)) { receipts += it } }
        withTimeout(5_000) { while (completion == null) yield() }
        assertTrue(receipts.isEmpty())
        assertFalse(pending.isCompleted)
        completion!!(false)
        pending.await()
        assertEquals(listOf(WebSyncEvent.RowAction("a", 4, 8, emptyList(), false)), receipts)
        session.rowCommand(command, listOf(row)) { receipts += it }
        verify(exactly = 1) { generation.deleteMessage(any(), "a", row.id, any(), any()) }
        completion = null
        val cancelled = async { session.rowCommand(command.copy(actionId = 9), listOf(row)) { receipts += it } }
        withTimeout(5_000) { while (completion == null) yield() }
        cancelled.cancelAndJoin()
        completion!!(true)
        assertEquals(1, receipts.size)
        completion = null
        val replaced = async { session.rowCommand(command.copy(actionId = 10), listOf(row)) { receipts += it } }
        withTimeout(5_000) { while (completion == null) yield() }
        withTimeout(5_000) { ready("b", 5) }
        completion!!(true)
        replaced.await()
        assertEquals(1, receipts.size)
    }
    @Test fun conversationDeletionUsesNewChatForRootsAndMissingParents() = runBlocking {
        for (parent in listOf(null, "missing-parent")) {
            ready("a", 1)
            session.settleDeletedConversation("a", parent)
            val destination = withTimeout(5_000) {
                session.openTarget.first { it.conversationId == null && it.movedByServer }
            }
            assertEquals(1L, destination.browserSeq)
        }
    }
    @Test fun conversationDeletionDoesNotReplaceANewerExplicitSelection() = runBlocking {
        ready("a", 1)
        ready("b", 2)
        val before = session.openTarget.value
        session.settleDeletedConversation("a", "parent")
        ready("b", 3)
        assertEquals(before.copy(browserSeq = 3L), session.openTarget.value)
        coVerify(exactly = 0) { conversations.getConversation("parent") }
    }
    @Test fun wholeTreeDeleteKeepsItsReceiptAfterTheCanonicalServerMoveToParent() = runBlocking {
        ready("a", 4)
        val row = com.newoether.agora.model.ChatMessage(id = "u", text = "input",
            participant = com.newoether.agora.model.Participant.USER)
        var completion: ((Boolean) -> Unit)? = null
        every { generation.deleteMessage(any(), "a", row.id, any(), any()) } answers {
            completion = arg(4)
            1
        }
        val receipts = mutableListOf<WebSyncEvent.RowAction>()
        val command = WebSyncCommand("delete", conversationId = "a", seq = 4, messageId = row.id, actionId = 8)
        val pending = async { session.rowCommand(command, listOf(row)) { receipts += it } }
        withTimeout(5_000) { while (completion == null) yield() }
        coEvery { conversations.getConversation("parent") } returns ChatEntity("parent", "Parent")
        session.settleDeletedConversation("a", "parent")
        withTimeout(5_000) { session.openTarget.first { it.conversationId == "parent" && it.movedByServer } }
        completion!!(true)
        pending.await()
        assertEquals(listOf(WebSyncEvent.RowAction("a", 4, 8, emptyList(), true)), receipts)
        completion = null
        ready("a", 5)
        val explicitExit = async {
            session.rowCommand(command.copy(seq = 5, actionId = 9), listOf(row)) { receipts += it }
        }
        withTimeout(5_000) { while (completion == null) yield() }
        ready(null, 6)
        completion!!(true)
        explicitExit.await()
        assertEquals(1, receipts.size)
        completion = null
        ready("a", 7)
        val disconnected = async {
            session.rowCommand(command.copy(seq = 7, actionId = 10), listOf(row)) { receipts += it }
        }
        withTimeout(5_000) { while (completion == null) yield() }
        session.endUploads()
        completion!!(true)
        disconnected.await()
        assertEquals(1, receipts.size)
    }

    @Test fun failedBranchSelectionPublishesCommittedReceiptBeforeRethrowing() = runBlocking {
        val user = com.newoether.agora.model.ChatMessage(id = "u", text = "question", participant = com.newoether.agora.model.Participant.USER,
            timestamp = 1, runId = "input")
        val first = user.copy(id = "m1", parentId = "u", participant = com.newoether.agora.model.Participant.MODEL,
            timestamp = 2, runId = "first")
        val second = first.copy(id = "m2", timestamp = 3, runId = "second")
        val graph = listOf(user, first, second)
        val snapshot = com.newoether.agora.data.local.ProviderContextTopologySnapshot(
            """{"null":"u","u":"m1"}""", graph.map { message ->
                com.newoether.agora.data.local.MessageContextTopology(message.id, "a", message.parentId,
                    message.status, message.participant, message.timestamp, modelName = null,
                    runId = message.runId!!, runSequence = 0, consumedAtPass = null)
            })
        coEvery { conversations.getProviderContextTopologySnapshot("a") } returns snapshot
        val failure = IllegalStateException("fixture mutation failure")
        coEvery { branches.selectRunBranch("a", "input", "second", any()) } throws failure
        ready("a", 6)
        val command = WebSyncCommand("branch", conversationId = "a", seq = 6, actionId = 12,
            messageId = "m1", direction = 1, branchAnchorMessageId = "m1", branchAnchorParentId = "u",
            branchIndex = 0, totalBranches = 2)
        val receipts = mutableListOf<WebSyncEvent.RowAction>()
        val thrown = runCatching { session.rowCommand(command, listOf(user, first)) { receipts += it } }.exceptionOrNull()
        assertSame(failure, thrown)
        assertEquals(1, receipts.size)
        assertEquals(listOf("u", "m1"), receipts.single().path.map { it.id })
        assertEquals(12L, receipts.single().actionId)
        assertFalse(receipts.single().success)
    }
    @Test fun branchSelectionRevalidatesTopologyAndRejectsStaleDuplicateInvalidAndBusyCommands() = runBlocking {
        val user = com.newoether.agora.model.ChatMessage(id = "u", text = "question", timestamp = 1,
            participant = com.newoether.agora.model.Participant.USER, runId = "run-input")
        val first = user.copy(id = "m1", parentId = "u", participant = com.newoether.agora.model.Participant.MODEL,
            timestamp = 2, runId = "run-first")
        val second = first.copy(id = "m2", timestamp = 3, runId = "run-second")
        val graph = listOf(user, first, second)
        var selected = first.id
        fun snapshot() = com.newoether.agora.data.local.ProviderContextTopologySnapshot(
            """{"null":"u","u":"$selected"}""", graph.map { message ->
                com.newoether.agora.data.local.MessageContextTopology(message.id, "a", message.parentId,
                    message.status, message.participant, message.timestamp, modelName = null,
                    runId = message.runId!!, runSequence = 0, consumedAtPass = null)
            })
        coEvery { conversations.getProviderContextTopologySnapshot("a") } answers { snapshot() }
        coEvery { branches.selectRunBranch("a", "run-input", "run-second", any()) } coAnswers {
            selected = arg<Map<String?, String>>(3).getValue("u")
        }
        session.start()
        ready("a", 5)
        val path = listOf(user, first)
        val command = WebSyncCommand("branch", conversationId = "a", seq = 5, messageId = first.id,
            actionId = 10, direction = 1, branchAnchorMessageId = first.id, branchAnchorParentId = "u",
            branchIndex = 0, totalBranches = 2)
        session.rowCommand(command.copy(seq = 4), path)
        session.rowCommand(command.copy(conversationId = "b"), path)
        session.rowCommand(command.copy(actionId = 1, direction = 0), path)
        session.rowCommand(command.copy(actionId = 2, direction = -1), path)
        session.rowCommand(command.copy(actionId = 3, branchAnchorMessageId = "old"), path)
        session.rowCommand(command.copy(actionId = 4, totalBranches = 3), path)
        session.rowCommand(command.copy(actionId = 5), listOf(user))
        generating.value = true
        session.rowCommand(command.copy(actionId = 6), path)
        generating.value = false
        stopping.value = true
        session.rowCommand(command.copy(actionId = 7), path)
        stopping.value = false
        coVerify(exactly = 0) { branches.selectRunBranch(any(), any(), any(), any()) }
        val before = snapshot().messages
        var receipt: WebSyncEvent.RowAction? = null
        session.rowCommand(command, path) { receipt = it }
        val selectedReceipt = requireNotNull(receipt)
        assertEquals(listOf("u", "m2"), selectedReceipt.path.map { it.id })
        assertEquals(10L, selectedReceipt.actionId)
        assertEquals(5L, selectedReceipt.seq)
        assertTrue(selectedReceipt.success)
        session.rowCommand(command, path)
        session.rowCommand(command.copy(actionId = 11), path)
        coVerify(exactly = 1) { branches.selectRunBranch("a", "run-input", "run-second", mapOf(null to "u", "u" to "m2")) }
        assertEquals("m2", selected)
        assertEquals(before, snapshot().messages)
        assertEquals(11L, session.composerState.first().actionId)
        session.endUploads()
        session.rowCommand(command.copy(actionId = 12), path)
        coVerify(exactly = 1) { branches.selectRunBranch(any(), any(), any(), any()) }
        coVerify(exactly = 0) { conversations.upsertConversation(any()) }
        coVerify(exactly = 0) { phoneDrafts.upsertNewChatPersist(any(), any()) }
        verify(exactly = 0) { edits.update(any(), any()) }
    }

    @Test fun composerUpdatesModelDefaultsWithoutReplacingExplicitChatChoices() = runBlocking {
        val windows = MutableStateFlow(emptyMap<String, Int>())
        every { settings.models.contexts } returns windows
        session.start()
        val initial = ready()
        assertEquals(32_768, initial.generationDefaults.contextWindow)
        assertEquals(32_768, initial.controls?.contextWindow)
        windows.value = mapOf("OpenAI:test" to 123_456, "Other:test" to 10_000)
        val updated = withTimeout(5_000) { session.composerState.first { it.controls?.contextWindow == 123_456 } }
        assertEquals(123_456, updated.generationDefaults.contextWindow)
        assertNull(updated.generationParameters.contextWindow)
        shared.value = mapOf("a" to ConversationSettings(contextWindow = 524_288))
        val chat = ready("a", 1)
        assertEquals(123_456, chat.generationDefaults.contextWindow)
        assertEquals(524_288, chat.controls?.contextWindow)
        windows.value = emptyMap()
        val fallback = withTimeout(5_000) { session.composerState.first { it.generationDefaults.contextWindow == 32_768 } }
        assertEquals(524_288, fallback.controls?.contextWindow)
    }

    @Test fun advancedSaveUpdatesOnlySixFieldsAndResetLeavesCurrentToolsIntact() = runBlocking {
        session.start()
        val initial = ready()
        assertEquals(0.6f, initial.generationDefaults.temperature)
        assertEquals("configured summary", initial.compactDefaults!!.prompt)
        session.settingCommand(WebSyncCommand("setting", setting = "thinkingEnabled", enabled = false))
        session.editorCommand(WebSyncCommand("advanced", parameters = ConversationSettings(temperature = 1.2f, thinkingEnabled = true)))
        val local = session.composerState.first()
        assertEquals(1.2f, local.generationParameters.temperature)
        assertEquals(false, local.generationParameters.thinkingEnabled)
        verify(exactly = 0) { edits.update(any(), any()) }
        coVerify(exactly = 0) { phoneDrafts.upsertNewChatPersist(any(), any()) }
        ready("a", 1)
        shared.value = shared.value + ("a" to shared.value.getValue("a").copy(shellEnabled = false))
        val draft = ConversationSettings(contextWindow = 65536, temperature = 1f, maxTokens = 8192,
            topP = 0.5f, frequencyPenalty = -1f, presencePenalty = 2f, shellEnabled = true)
        session.editorCommand(WebSyncCommand("advanced", conversationId = "a", seq = 1, parameters = draft))
        assertEquals(draft.withGenerationParameters(draft).copy(thinkingEnabled = false, shellEnabled = false), shared.value.getValue("a"))
        session.editorCommand(WebSyncCommand("advanced", conversationId = "a", seq = 1, parameters = ConversationSettings()))
        assertEquals(ConversationSettings(thinkingEnabled = false, shellEnabled = false), shared.value.getValue("a"))
    }
    @Test fun promptSelectionStaysLocalAndSharedWritesRejectStaleMissingAndClosedRequests() = runBlocking {
        session.start()
        ready()
        session.editorCommand(WebSyncCommand("system_prompt", value = "prompt", actionId = 1))
        assertEquals("prompt", session.composerState.first().systemPromptId)
        coVerify(exactly = 0) { phoneDrafts.upsertNewChatPersist(any(), any()) }
        ready("a", 2)
        val command = WebSyncCommand("system_prompt", conversationId = "a", seq = 2, value = "prompt", actionId = 2)
        listOf(command.copy(seq = 1), command.copy(conversationId = "b"), command.copy(value = "missing")).forEach { session.editorCommand(it) }
        assertNull(conversation.value.systemPromptId)
        session.editorCommand(command)
        assertEquals("prompt", session.composerState.first().systemPromptId)
        session.editorCommand(command.copy(value = null, actionId = 3))
        assertNull(session.composerState.first().systemPromptId)
        ready(null, 3)
        assertEquals("prompt", session.composerState.first().systemPromptId)
        session.endUploads()
        session.editorCommand(command.copy(conversationId = null, seq = 3, value = null))
        assertEquals("prompt", session.composerState.first().systemPromptId)
        coVerify(exactly = 2) { conversations.updateConversationSystemPrompt("a", any()) }
        coVerify(exactly = 0) { conversations.upsertConversation(any()) }
    }
    @Test fun advancedRefusesInvalidStaleAndClosedRequestsWithoutMutation() = runBlocking {
        session.start()
        ready("a", 3)
        val original = shared.value
        listOf(ConversationSettings(temperature = Float.NaN), ConversationSettings(contextWindow = 20),
            ConversationSettings(maxTokens = 0), ConversationSettings(topP = 2f),
            ConversationSettings(frequencyPenalty = -3f), ConversationSettings(presencePenalty = Float.POSITIVE_INFINITY)).forEach {
            assertFalse(validGenerationParameters(it))
            session.editorCommand(WebSyncCommand("advanced", conversationId = "a", seq = 3, actionId = 2, parameters = it))
        }
        session.editorCommand(WebSyncCommand("advanced", conversationId = "a", seq = 2, parameters = ConversationSettings(temperature = 1f)))
        session.editorCommand(WebSyncCommand("advanced", conversationId = "old", seq = 3, parameters = ConversationSettings(temperature = 1f)))
        session.endUploads()
        session.editorCommand(WebSyncCommand("advanced", conversationId = "a", seq = 3, parameters = ConversationSettings(temperature = 1f)))
        assertEquals(original, shared.value)
        verify(exactly = 0) { edits.update(any(), any()) }
    }
    @Test fun compactKeepsCapturedOwnerRequestAndPreservePreferenceAcrossSelectionChange() = runBlocking {
        val started = CompletableDeferred<CompactRequest>()
        val release = CompletableDeferred<Unit>()
        coEvery { generation.compactManual("a", any()) } coAnswers {
            started.complete(secondArg()); release.await(); CompactResult.Created("compact")
        }
        session.start()
        ready("a", 7)
        val original = shared.value
        session.editorCommand(WebSyncCommand("compact", conversationId = "a", seq = 7, actionId = 11, modelId = "OpenAI:compact", text = "own summary", retainCount = 0))
        val captured = withTimeout(5_000) { started.await() }
        assertEquals(11L, session.composerState.first().actionId)
        preserve.value = false
        ready("b", 8)
        release.complete(Unit)
        coVerify(timeout = 5_000, exactly = 1) { generation.compactManual("a", CompactRequest("OpenAI:compact", "own summary", 0, preserveSystemPrompt = true)) }
        assertTrue(captured.preserveSystemPrompt)
        assertEquals(0L, session.composerState.first().actionId)
        assertEquals(original, shared.value)
        verify(exactly = 0) { edits.update(any(), any()) }
    }
    @Test fun recompactUsesTheSelectedCompactAndCapturedConfiguredRequest() = runBlocking {
        val started = CompletableDeferred<CompactRequest>()
        val release = CompletableDeferred<Unit>()
        coEvery { generation.compactManual("a", any()) } coAnswers {
            started.complete(secondArg()); release.await(); CompactResult.Created("compact_target")
        }
        session.start()
        ready("a", 9)
        val target = com.newoether.agora.model.ChatMessage(id = "compact_target", text = "summary",
            participant = com.newoether.agora.model.Participant.MODEL)
        val command = WebSyncCommand("recompact", conversationId = "a", seq = 9, messageId = target.id)
        session.rowCommand(command.copy(seq = 8), listOf(target))
        session.rowCommand(command.copy(conversationId = "other"), listOf(target))
        session.rowCommand(command, emptyList())
        session.editorCommand(command.copy(messageId = null, modelId = "OpenAI:compact", text = "summary", retainCount = 0))
        assertFalse(started.isCompleted)
        session.rowCommand(command, listOf(target))
        val request = withTimeout(5_000) { started.await() }
        assertEquals(CompactRequest("OpenAI:compact", "configured summary", 4,
            replaceMessageId = target.id, preserveSystemPrompt = true), request)
        preserve.value = false
        ready("b", 10)
        release.complete(Unit)
        coVerify(timeout = 5_000, exactly = 1) { generation.compactManual("a", request) }
        assertEquals("b", session.openConversationId)
        coVerify(exactly = 0) { conversations.upsertConversation(any()) }
    }
    @Test fun recompactUsesTheCurrentModelForBlankConfigurationAndReportsFailure() = runBlocking {
        compactModel.value = ""
        coEvery { generation.compactManual("a", any()) } returns CompactResult.Failed(CompactFailureReason.GENERIC)
        session.start()
        ready("a", 4)
        val notice = async(start = CoroutineStart.UNDISPATCHED) { session.snackbars.first() }
        val target = com.newoether.agora.model.ChatMessage(id = "compact_target", text = "summary",
            participant = com.newoether.agora.model.Participant.MODEL)
        session.rowCommand(WebSyncCommand("recompact", conversationId = "a", seq = 4, messageId = target.id), listOf(target))
        assertEquals("GENERIC", withTimeout(5_000) { notice.await() })
        coVerify(exactly = 1) { generation.compactManual("a", CompactRequest("OpenAI:test", "configured summary", 4,
            replaceMessageId = target.id, preserveSystemPrompt = true)) }
    }
    @Test fun compactRejectsNewChatStaleInvalidAndStoppingRequests() = runBlocking {
        session.start()
        ready()
        val command = WebSyncCommand("compact", modelId = "OpenAI:compact", text = "summary", retainCount = 4)
        session.editorCommand(command)
        ready("a", 4)
        val selected = command.copy(conversationId = "a", seq = 4)
        listOf(command, selected.copy(modelId = "missing"), selected.copy(text = " "),
            selected.copy(retainCount = -1), selected.copy(retainCount = null)).forEach { session.editorCommand(it) }
        stopping.value = true
        session.editorCommand(selected)
        stopping.value = false
        snapshot.value = ConversationGenerationSnapshot("a", streamingMessage = com.newoether.agora.model.ChatMessage(id = com.newoether.agora.util.Constants.COMPACT_MSG_PREFIX + "active",
            participant = com.newoether.agora.model.Participant.MODEL, text = "", status = com.newoether.agora.model.MessageStatus.SENDING))
        withTimeout(5_000) { session.composerState.first { it.compacting } }
        session.editorCommand(selected)
        coVerify(exactly = 0) { generation.compactManual(any(), any()) }
    }
    @Test fun compactFailureUsesCanonicalFormatterAndAcknowledgesWithoutSettingsWrites() = runBlocking {
        coEvery { generation.compactManual(any(), any()) } returns CompactResult.Failed(CompactFailureReason.GENERATION_BUSY)
        session.start()
        ready("a", 1)
        val failure = async(start = CoroutineStart.UNDISPATCHED) { session.snackbars.first() }
        session.editorCommand(WebSyncCommand("compact", conversationId = "a", seq = 1, actionId = 9, modelId = "OpenAI:compact", text = "summary", retainCount = 4))
        assertEquals("GENERATION_BUSY", withTimeout(5_000) { failure.await() })
        withTimeout(5_000) { session.composerState.first { it.actionId == 9L } }
        coEvery { generation.compactManual(any(), any()) } throws IllegalStateException("test failure")
        val generic = async(start = CoroutineStart.UNDISPATCHED) { session.snackbars.first() }
        session.editorCommand(WebSyncCommand("compact", conversationId = "a", seq = 1, actionId = 10, modelId = "OpenAI:compact", text = "summary", retainCount = 4))
        assertEquals("GENERIC", withTimeout(5_000) { generic.await() })
        verify(exactly = 0) { edits.update(any(), any()) }
    }
    @Test fun disconnectCancelsOnlySessionWaitAndDoesNotReplayCompact() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val cancelled = CompletableDeferred<Unit>()
        coEvery { generation.compactManual(any(), any()) } coAnswers {
            started.complete(Unit)
            try { awaitCancellation() } finally { cancelled.complete(Unit) }
        }
        session.start()
        ready("a", 1)
        session.editorCommand(WebSyncCommand("compact", conversationId = "a", seq = 1, modelId = "OpenAI:compact", text = "summary", retainCount = 4))
        withTimeout(5_000) { started.await() }
        scope.cancel()
        withTimeout(5_000) { cancelled.await() }
        coVerify(exactly = 1) { generation.compactManual(any(), any()) }
    }

    @Test fun composerOwnsOneConversationRowAndNoUnusedQueueOrStopSubscriptions() = runBlocking<Unit> {
        val queue = MutableStateFlow(emptyList<QueuedSend>())
        every { state.queuedSends } returns queue
        session.start()
        ready("a", 1)
        withTimeout(5_000) {
            queue.subscriptionCount.first { it == 0 }
            stopping.subscriptionCount.first { it == 0 }
        }
        assertEquals(1, conversation.subscriptionCount.value)
        verify(exactly = 1) { conversations.observeConversation("a") }
        val collector = launch { session.composerState.collect {} }
        try {
            withTimeout(5_000) {
                queue.subscriptionCount.first { it == 1 }
                stopping.subscriptionCount.first { it == 1 }
            }
            session.close()
            withTimeout(5_000) {
                conversation.subscriptionCount.first { it == 0 }
                queue.subscriptionCount.first { it == 0 }
                stopping.subscriptionCount.first { it == 0 }
            }
        } finally {
            collector.cancelAndJoin()
        }
    }

    @Test fun reopenedConversationWaitsForItsOwnModelAndPromptTogether() = runBlocking {
        session.start()
        val first = ready("a", 1)
        assertEquals("OpenAI:test", first.modelId)
        val second = CompletableDeferred<ChatConversation>()
        every { conversations.observeConversation("a") } returns kotlinx.coroutines.flow.flow {
            emit(second.await())
        }
        session.open("a", 2)
        try {
            val waiting = withTimeout(5_000) { session.composerState.first { it.seq == 2L } }
            assertFalse(waiting.modelValid)
            assertNull(waiting.systemPromptId)
            second.complete(conversation.value.copy(modelId = "OpenAI:compact", systemPromptId = "prompt"))
            val ready = withTimeout(5_000) { session.composerState.first { it.seq == 2L && it.modelValid } }
            assertEquals("OpenAI:compact", ready.modelId)
            assertEquals("prompt", ready.systemPromptId)
        } finally {
            second.cancel()
        }
    }

    @Test fun runtimeProjectionStaysReadyWithoutAnyWebSocketCollector() = runBlocking {
        val row = com.newoether.agora.data.local.MessageContextTopology(
            id = "live", conversationId = "a", parentId = null, status = com.newoether.agora.model.MessageStatus.SENDING,
            participant = com.newoether.agora.model.Participant.MODEL, timestamp = 1, tokenCount = 42,
            modelName = null, runId = "run", runSequence = 0, consumedAtPass = null,
        )
        val topology = MutableStateFlow(listOf(row))
        every { conversations.observeMessageTopology("a") } returns topology
        val live = com.newoether.agora.model.ChatMessage(
            id = row.id, text = "stream", participant = row.participant, status = row.status, runId = row.runId,
        )
        snapshot.value = ConversationGenerationSnapshot("a", live, isGenerating = true)
        session.start()
        session.open("a", 1)
        try {
            withTimeout(5_000) { session.awaitProjectedPath("a", row.id) }
            assertEquals(42, session.renderStore.allMessages.single().tokenCount)
            assertEquals(live, session.renderStore.streamingMessage)
            assertEquals(0, session.projection.visiblePath.single().tokenCount)
            assertTrue(session.projection.visiblePath.single().text.isEmpty())
            assertEquals(1, topology.subscriptionCount.value)
            assertEquals(1, conversation.subscriptionCount.value)
            coVerify(exactly = 1) { conversations.recoverConversationRuntime("a", any()) }
            val terminal = live.copy(status = com.newoether.agora.model.MessageStatus.STOPPED)
            session.renderStore.commitTerminalStreamingMessage(terminal)
            snapshot.value = snapshot.value.copy(streamingMessage = terminal, isGenerating = false)
            withTimeout(5_000) {
                session.projection.frames.first { it is WebUiConversationProjection.Frame.Ready && !it.generating }
            }
            assertNull(session.renderStore.streamingMessage)
            assertEquals(terminal, session.renderStore.allMessages.single())
        } finally {
            session.close()
        }
        withTimeout(5_000) { topology.subscriptionCount.first { it == 0 } }
        Unit
    }

    @Test fun sameIdReopenReleasesOldWaitersAndRejectsLateTopology() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val old = com.newoether.agora.data.local.MessageContextTopology(
            id = "old", conversationId = "a", parentId = null, status = com.newoether.agora.model.MessageStatus.SUCCESS,
            participant = com.newoether.agora.model.Participant.USER, timestamp = 1, modelName = null,
            runId = "old", runSequence = 0, consumedAtPass = 0,
        )
        every { conversations.observeMessageTopology("a") } returns kotlinx.coroutines.flow.flow {
            entered.complete(Unit)
            withContext(NonCancellable) { release.await() }
            emit(listOf(old))
        }
        session.start()
        session.open("a", 1)
        try {
            withTimeout(5_000) { entered.await() }
            val waiting = async(start = CoroutineStart.UNDISPATCHED) { session.awaitProjectedPath("a", "missing") }
            every { conversations.observeMessageTopology("a") } returns flowOf(listOf(old.copy(id = "current")))
            session.open("a", 2)
            withTimeout(5_000) { waiting.await() }
            assertTrue(session.projection.visiblePath.isEmpty())
            release.complete(Unit)
            withTimeout(5_000) { session.awaitProjectedPath("a", "current") }
            assertEquals(listOf("current"), session.projection.visiblePath.map { it.id })
            assertEquals(listOf("current"), session.renderStore.allMessages.map { it.id })
        } finally {
            release.complete(Unit)
            session.close()
        }
    }

    @Test fun committedEditReleasesTheOriginWithoutWaitingForAnotherRoomEmission() = runBlocking {
        val topology = MutableStateFlow(emptyList<com.newoether.agora.data.local.MessageContextTopology>())
        every { conversations.observeMessageTopology("a") } returns topology
        session.start()
        ready("a", 1)
        try {
            withTimeout(5_000) { session.projection.frames.first { it is WebUiConversationProjection.Frame.Ready } }
            val committed = com.newoether.agora.model.ChatMessage(
                id = "edited", participant = com.newoether.agora.model.Participant.USER, text = "private body",
            )
            val waiting = async(start = CoroutineStart.UNDISPATCHED) {
                session.awaitProjectedPath("a", committed.id)
            }
            session.renderStore.commitGraph(listOf(committed), mapOf(null to committed.id), null)
            withTimeout(5_000) { waiting.await() }
            assertTrue(topology.value.isEmpty())
            assertEquals("edited", session.projection.visiblePath.single().id)
            assertTrue(session.projection.visiblePath.single().text.isEmpty())
            assertEquals("private body", session.renderStore.allMessages.single().text)
        } finally {
            session.close()
        }
    }
}
