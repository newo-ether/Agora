package com.newoether.agora.webui
import com.newoether.agora.automation.ConversationExecutionCoordinator
import com.newoether.agora.data.CustomProviderConfig
import com.newoether.agora.data.local.DrawerConversationRow
import com.newoether.agora.data.local.ChatEntity
import com.newoether.agora.data.local.SyncRoot
import com.newoether.agora.data.repository.ConversationSubagentLifecycle
import com.newoether.agora.sync.ChatSyncChange
import com.newoether.agora.sync.PeerSyncState
import com.newoether.agora.sync.PeerRecord
import com.newoether.agora.sync.PeerSyncService
import com.newoether.agora.data.repository.ConversationRepository
import com.newoether.agora.model.ThinkingSegmentDisplayModes
import com.newoether.agora.model.ToolCallDisplayModes
import com.newoether.agora.viewmodel.ConversationLifecycleController
import com.newoether.agora.viewmodel.ConversationStateRegistry
import io.mockk.Runs
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The drawer row's menu commands. Pin, rename and delete all belong to the phone's one
 * conversation owner, and a delete is answered only to the connection that asked for it.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class WebUiConversationMenuTest {
    private var deleteAccepted = true
    private var deleteOutcome: Boolean? = true
    private var deleteOrigin: Any? = null
    private val list = MutableStateFlow(
        listOf(DrawerConversationRow("a", "Alpha", false, false), DrawerConversationRow("b", "Beta", false, false)),
    )
    private var binding: SyncRoot? = null
    private val delivery = MutableStateFlow<Map<String, String>>(emptyMap())
    private val peer = mockk<PeerSyncService> {
        every { chatStatuses } returns delivery
        every { pairId } returns "pair"
        every { audience } returns "Desktop · test"
        coEvery { managedChats() } answers { listOf(PeerRecord(checkNotNull(binding).root, "b", "Beta")) }
        coEvery { manage("root", "trash", "pair") } returns null
    }
    private val conversations = mockk<ConversationRepository> {
        coEvery { getConversation("b") } returns ChatEntity("b", "Beta")
        coEvery { isHiddenBySync("b") } returns false
        every { database } returns mockk {
            every { syncHistoryDao() } returns mockk {
                coEvery { local("b") } answers { binding }
                coEvery { state(any()) } returns null
            }
        }
        every { observeDrawerConversations(any()) } answers { list.map { rows -> rows.take(firstArg<Int>()) } }
        every { subagents } returns ConversationSubagentLifecycle(MutableStateFlow(emptySet()))
        every { chatDao } returns mockk {
            every { observeSubagentParentIds(any()) } returns kotlinx.coroutines.flow.flowOf(emptyList())
            every { observeParentConversationId(any()) } returns kotlinx.coroutines.flow.flowOf(null)
        }
    }
    private val generation = mockk<com.newoether.agora.viewmodel.MessageGenerationController>(relaxed = true)
    private val generating = MutableStateFlow<Set<String>>(emptySet())
    private val registry = mockk<ConversationStateRegistry> {
        every { activeConversationIds } returns generating
    }
    private val lifecycle = mockk<ConversationLifecycleController> {
        every { setPinned(any(), any()) } just Runs
        every { rename(any(), any()) } just Runs
        every { deleteLocal(any(), any(), any()) } answers {
            deleteOrigin = firstArg<Any>()
            deleteOutcome?.let { outcome -> lastArg<(Boolean) -> Unit>().invoke(outcome) }
            deleteAccepted
        }
    }
    private val openTarget = MutableStateFlow(WebUiChatSession.OpenTarget(null, browserSeq = 0L, movedByServer = false))
    private val transitions = com.newoether.agora.viewmodel.BranchReplacementTransitionCoordinator()
    private val session = mockk<WebUiChatSession> {
        every { isSubmissionFrozen(any()) } returns false
        every { openTarget } returns this@WebUiConversationMenuTest.openTarget
        every { snackbars } returns MutableSharedFlow<String>(extraBufferCapacity = 4)
        every { scrollRequests } returns MutableSharedFlow<WebSyncEvent.ScrollToBottom>(extraBufferCapacity = 4)
        every { composerState } returns MutableSharedFlow<WebUiComposerState>(extraBufferCapacity = 4)
        every { branchTransitions } returns transitions
        coEvery { rowCommand(any(), any(), any()) } just Runs
        every { openConversationId } answers { this@WebUiConversationMenuTest.openTarget.value.conversationId }
        coEvery { start() } just Runs
        coEvery { close() } just Runs
        coEvery { endUploads() } just Runs
    }

    private val questions = com.newoether.agora.viewmodel.AskUserController()
    private val approval = com.newoether.agora.viewmodel.ShellConfirmationController(MutableStateFlow(true), {})

    @Test
    fun syncUsesOneDrawerTargetAndReReadsTheGrantBeforeStatusFlowsCatchUp() = sync { send, received ->
        every { peer.state } returns MutableStateFlow(PeerSyncState(enabled = true, paired = true))
        every { peer.pauseGeneration } returns 0L
        every { peer.lastConfirmed } returns MutableStateFlow(emptyMap())
        coEvery { peer.changeChatSync("b", any(), "pair", any()) } coAnswers {
            check(arg<suspend () -> Boolean>(3)())
            binding = when (arg<ChatSyncChange>(1)) {
                ChatSyncChange.START -> SyncRoot("secret-root", "pair", "b")
                ChatSyncChange.STOP -> null
                else -> error("Unexpected operation")
            }
        }
        val connection = received().single { it.type == "connection" }.string("connectionId")
        suspend fun request(action: String, number: Int, token: String = ""): JsonObject {
            send("""{"type":"conversation_sync","value":"$action","conversationId":"b","connectionId":"$connection","seq":0,"actionId":$number,"requestId":"$token"}""")
            val event = received().single { it.type == "conversation_sync" }
            assertEquals(connection, event.string("connectionId"))
            assertEquals("b", event.string("conversationId"))
            assertEquals("0", event.string("seq"))
            assertEquals(number.toString(), event.string("actionId"))
            assertEquals("true", event.string("success"))
            assertEquals("true", event.string("available"))
            assertEquals("false", event.string("paused"))
            assertEquals("false", event.string("canRetry"))
            assertEquals("Desktop · test", event.string("device"))
            assertTrue(!event.toString().contains("secret-root"))
            return event
        }
        val first = request("inspect", 1)
        assertEquals("false", first.string("shared"))
        coVerify(exactly = 0) { peer.changeChatSync(any(), any(), any(), any()) }
        val started = request("start", 2, first.string("requestId"))
        assertEquals("true", started.string("shared"))
        assertEquals("pending", started.string("status"))
        assertTrue(started.string("requestId") != first.string("requestId"))
        val stopped = request("stop", 3, started.string("requestId"))
        assertEquals("false", stopped.string("shared"))
        coVerify(exactly = 0) { session.open(any(), any()) }
        coVerify(exactly = 0) { peer.manage(any(), any(), any()) }
        coVerify(exactly = 0) { conversations.deleteConversation(any()) }
    }

    @Test
    fun drawerUpdatesAndClearsDeliveryWithoutOpeningAConversation() = sync { _, received ->
        received()
        for (status in listOf("Pending", "Synced", "Paused", null)) {
            delivery.value = if (status == null) emptyMap() else mapOf("b" to status)
            val rows = received().last { it.type == "conversations" }["items"]!!.let {
                kotlinx.serialization.json.Json.decodeFromJsonElement<List<WebConversation>>(it)
            }
            assertEquals(status, rows.single { it.id == "b" }.syncStatus)
            assertEquals(null, rows.single { it.id == "a" }.syncStatus)
        }
        coVerify(exactly = 0) { session.open(any(), any()) }
    }

    @Test
    fun drawerPublishesPendingInteractionsWithoutOpeningTheConversationAndClearsOnAnswer() = sync { _, received ->
        received()
        val request = questions.open("b", "Choose", emptyList(), false, blocking = false)
        val rows = received().last { it.type == "conversations" }["items"]!!.let {
            kotlinx.serialization.json.Json.decodeFromJsonElement<List<WebConversation>>(it)
        }
        assertEquals("question", rows.single { it.id == "b" }.interaction)
        assertEquals(null, rows.single { it.id == "a" }.interaction)
        questions.submit(request.id, emptyList(), "answer")
        val cleared = received().last { it.type == "conversations" }["items"]!!.let {
            kotlinx.serialization.json.Json.decodeFromJsonElement<List<WebConversation>>(it)
        }
        assertTrue(cleared.all { it.interaction == null })
        coVerify(exactly = 0) { session.open(any(), any()) }
        verify(exactly = 0) { registry.getOrCreate(any()) }
    }

    @Test
    fun titleUsesTheCanonicalGeneratorWithTheNamedDrawerRowAndThisBrowserAsOrigin() = sync { send, _ ->
        send("""{"type":"conversation_title","conversationId":"b"}""")
        verify(exactly = 1) { generation.generateTitle("b", session, true) }
        generating.value = setOf("b")
        send("""{"type":"conversation_title","conversationId":"b"}""")
        send("""{"type":"conversation_title"}""")
        send("""{"type":"conversation_title","conversationId":" "}""")
        verify(exactly = 2) { generation.generateTitle("b", session, true) }
        verify(exactly = 2) { generation.generateTitle(any(), any(), any()) }
    }

    @Test
    fun pinUsesTheConversationLifecycleOwnerThePhoneUses() = sync { send, received ->
        received()
        generating.value = setOf("b")
        send("""{"type":"pin","conversationId":"b","enabled":true}""")
        verify(exactly = 1) { lifecycle.setPinned("b", true) }
        coVerify(exactly = 0) { conversations.setConversationPinned(any(), any()) }
    }

    @Test
    fun renameUsesTheConversationLifecycleOwnerAndABlankTitleIsNotACommand() = sync { send, received ->
        received()
        generating.value = setOf("b")
        send("""{"type":"conversation_rename","conversationId":"b","text":"  Kept  "}""")
        verify(exactly = 1) { lifecycle.rename("b", "Kept") }
        send("""{"type":"conversation_rename","conversationId":"b","text":"   "}""")
        send("""{"type":"conversation_rename","conversationId":"b"}""")
        verify(exactly = 1) { lifecycle.rename(any(), any()) }
    }

    private suspend fun preview(send: suspend (String) -> Unit, received: () -> List<JsonObject>): JsonObject {
        val connection = received().single { it.type == "connection" }.string("connectionId")
        send("""{"type":"conversation_delete_preview","conversationId":"b","actionId":4,"connectionId":"$connection"}""")
        return received().single { it.type == "conversation_delete_preview" }
    }

    private fun JsonObject.confirm(action: Int, id: String = "b") =
        """{"type":"conversation_delete","conversationId":"$id","actionId":$action,"connectionId":${get("connectionId")},"requestId":${get("requestId")}}"""

    @Test
    fun branchConfirmationRejectsRootChangesAndCannotTrashAConversation() = runTest {
        openTarget.value = WebUiChatSession.OpenTarget("b", 1L, false)
        val deletes = WebConversationDeletes("session", session, conversations, lifecycle) { peer }
        val command = WebSyncCommand("conversation_delete_preview", conversationId = "b", messageId = "m",
            actionId = 1L, seq = 1L, connectionId = "session")
        suspend fun offer(): WebSyncCommand {
            var token: String? = null
            deletes.handle(command) { token = (it as WebSyncEvent.ConversationDeletePreview).requestId }
            return command.copy(type = "delete", actionId = 2L, requestId = checkNotNull(token))
        }
        binding = SyncRoot("root", "pair", "b")
        val old = offer()
        binding = SyncRoot("other", "pair", "b")
        assertTrue(!deletes.authorizeBranch(old))
        assertTrue(!deletes.authorizeBranch(offer().copy(messageId = "other")))
        deletes.handle(offer().copy(type = "conversation_delete", messageId = null)) {
            assertTrue(!(it as WebSyncEvent.ConversationDelete).success)
        }
        assertTrue(deletes.authorizeBranch(offer()))
        coVerify(exactly = 0) { peer.manage(any(), any(), any()) }
    }

    @Test
    fun sharedDeleteRequiresScopeAndMovesToTrashOnlyOnce() = sync { send, received ->
        binding = SyncRoot("root", "pair", "b")
        val offer = preview(send, received)
        assertEquals("Android · Desktop · test", offer.string("device"))
        send(offer.confirm(5))
        assertEquals("true", received().single { it.type == "conversation_delete" }.string("success"))
        send(offer.confirm(6))
        assertEquals("false", received().single { it.type == "conversation_delete" }.string("success"))
        coVerify(exactly = 1) { peer.manage("root", "trash", "pair") }
        verify(exactly = 0) { lifecycle.deleteLocal(any(), any(), any()) }
    }

    @Test
    fun localConfirmationDoesNotDeleteANewOwnerWithTheSameIdAndTitle() = sync { send, received ->
        coEvery { conversations.getConversation("b") } returns ChatEntity("b", "Beta", createdAt = 10L)
        val offer = preview(send, received)
        coEvery { conversations.getConversation("b") } returns ChatEntity("b", "Beta", createdAt = 11L)
        send(offer.confirm(5))
        assertEquals("false", received().single { it.type == "conversation_delete" }.string("success"))
        verify(exactly = 0) { lifecycle.deleteLocal(any(), any(), any()) }
        coVerify(exactly = 0) { peer.manage(any(), any(), any()) }
    }

    @Test
    fun localConfirmationDoesNotCarryOverToNewShare() = sync { send, received ->
        val offer = preview(send, received)
        binding = SyncRoot("root", "pair", "b")
        send(offer.confirm(5))
        assertEquals("false", received().single { it.type == "conversation_delete" }.string("success"))
        coVerify(exactly = 0) { peer.manage(any(), any(), any()) }
        verify(exactly = 0) { lifecycle.deleteLocal(any(), any(), any()) }
    }

    @Test
    fun sharedConfirmationDoesNotBecomeALocalDelete() = sync { send, received ->
        binding = SyncRoot("root", "pair", "b")
        val offer = preview(send, received)
        binding = null
        send(offer.confirm(5))
        assertEquals("false", received().single { it.type == "conversation_delete" }.string("success"))
        coVerify(exactly = 0) { peer.manage(any(), any(), any()) }
        verify(exactly = 0) { lifecycle.deleteLocal(any(), any(), any()) }
    }

    @Test
    fun confirmationCannotSwitchRowsOrBeReplayed() = sync { send, received ->
        val offer = preview(send, received)
        send(offer.confirm(5, "a"))
        send(offer.confirm(6))
        assertEquals(listOf("false", "false"), received().filter { it.type == "conversation_delete" }.map { it.string("success") })
        verify(exactly = 0) { lifecycle.deleteLocal(any(), any(), any()) }
    }

    @Test
    fun deleteRunsTheConversationLifecycleOwnerWithThisConnectionAsOriginAndAnswersItsActionId() = sync { send, received ->
        val offer = preview(send, received)
        generating.value = setOf("b")
        send(offer.confirm(7))
        val event = received().single { it.type == "conversation_delete" }
        assertEquals("b", event.string("conversationId"))
        assertEquals("7", event.string("actionId"))
        assertEquals("true", event.string("success"))
        assertTrue(deleteOrigin === session)
    }

    @Test
    fun aDeleteTheConversationOwnerRefusesIsAnsweredAsAFailureWithoutTouchingStorage() = sync { send, received ->
        val offer = preview(send, received)
        deleteAccepted = false
        deleteOutcome = null
        send(offer.confirm(9))
        val event = received().single { it.type == "conversation_delete" }
        assertEquals("9", event.string("actionId"))
        assertEquals("false", event.string("success"))
        coVerify(exactly = 0) { conversations.deleteConversation(any()) }
    }

    @Test
    fun aDeleteWithoutAnActionIdIsNotACommand() = sync { send, received ->
        received()
        send("""{"type":"conversation_delete","conversationId":"b"}""")
        assertTrue(received().none { it.type == "conversation_delete" })
        verify(exactly = 0) { lifecycle.deleteLocal(any(), any(), any()) }
    }

    @Test
    fun editWaitingForFadeDoesNotBlockTheConnectionCommandReader() = sync { send, received ->
        received()
        val entered = kotlinx.coroutines.CompletableDeferred<Unit>()
        coEvery { session.rowCommand(any(), any(), any()) } coAnswers {
            val request = transitions.begin("a", "old")!!
            entered.complete(Unit)
            transitions.awaitFade(request.id)
        }
        send("""{"type":"edit","conversationId":"a","seq":1,"messageId":"u","text":"edit"}""")
        assertTrue(entered.isCompleted)
        send("""{"type":"pin","conversationId":"b","enabled":true}""")
        verify(exactly = 1) { lifecycle.setPinned("b", true) }
        transitions.abortCurrent()
    }

    @Test
    fun recompactRowCommandReachesTheCurrentSession() = sync { send, _ ->
        send("""{"type":"recompact","conversationId":"a","seq":1,"messageId":"compact_target"}""")
        coVerify(exactly = 1) { session.rowCommand(match { it.type == "recompact" && it.messageId == "compact_target" }, any(), any()) }
    }

    private fun sync(
        block: suspend TestScope.(send: suspend (String) -> Unit, received: () -> List<JsonObject>) -> Unit,
    ) = runTest {
        val coordinator = ConversationExecutionCoordinator()
        val sync = WebUiSync(
            peerSync = { peer },
            conversations = conversations,
            registry = registry,
            executionCoordinator = coordinator,
            hydration = mockk(relaxed = true),
            customProviders = MutableStateFlow<List<CustomProviderConfig>>(emptyList()),
            display = MutableStateFlow(
                WebDisplayContext(
                    resources = mockk(relaxed = true),
                    toolCallDisplayMode = ToolCallDisplayModes.DEFAULT,
                    thinkingSegmentDisplayMode = ThinkingSegmentDisplayModes.DEFAULT,
                    autoExpandActiveGroup = true,
                    parseInlineDollarMath = false,
                    autoWrapCodeBlocks = false,
                ),
            ),
            openChatSession = { session.withProjection(it, conversations, registry, coordinator) },
            forkShare = mockk(relaxed = true),
            conversationLifecycle = lifecycle,
            generation = generation,
            askUser = questions,
            shellConfirmation = approval,
            contextAccounting = WebUiContextAccounting(
                conversations, mockk(), { mockk() }, { it }, MutableStateFlow(90), MutableStateFlow(true),
            ),
            search = { emptyList() },
            projectionDispatcher = StandardTestDispatcher(testScheduler),
        )
        val incoming = Channel<String>(Channel.UNLIMITED)
        val sent = Channel<String>(Channel.UNLIMITED)
        backgroundScope.launch { sync.serve("login", incoming) { sent.send(it) } }
        runCurrent()
        block(
            { text -> incoming.send(text); runCurrent() },
            {
                runCurrent()
                generateSequence { sent.tryReceive().getOrNull() }
                    .map { Json.parseToJsonElement(it).jsonObject }
                    .toList()
            },
        )
    }

    private val JsonObject.type: String get() = string("type")

    private fun JsonObject.string(key: String): String = this[key]!!.jsonPrimitive.content
}
