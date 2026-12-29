package com.newoether.agora.webui

import com.newoether.agora.automation.ConversationExecutionCoordinator
import com.newoether.agora.data.repository.ConversationRepository
import com.newoether.agora.data.repository.recoverOpenedConversationFamily
import com.newoether.agora.model.ChatConversation
import com.newoether.agora.model.ChatMessage
import com.newoether.agora.ui.chat.resolveVisibleMessagePath
import com.newoether.agora.util.DebugLog
import com.newoether.agora.viewmodel.ConversationGenerationSnapshot
import com.newoether.agora.viewmodel.ConversationRenderOwner
import com.newoether.agora.viewmodel.ConversationRenderStore
import com.newoether.agora.viewmodel.ConversationStateRegistry
import com.newoether.agora.viewmodel.toUiChatMessageStub
import com.newoether.agora.webui.WebUiChatSession.OpenTarget
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** One selected Room graph feeds both runtime handoffs and the browser's thin path. */
@OptIn(ExperimentalCoroutinesApi::class)
internal class WebUiConversationProjection(
    private val target: StateFlow<OpenTarget>,
    private val conversations: ConversationRepository,
    private val registry: ConversationStateRegistry,
    private val coordinator: ConversationExecutionCoordinator,
    private val scope: CoroutineScope,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
) {
    private data class Selection(val opened: OpenTarget, val row: ChatConversation?, val failed: Boolean = false)
    private val selection = target.flatMapLatest { opened ->
        val id = opened.conversationId ?: return@flatMapLatest flowOf(null)
        conversations.observeConversation(id).map { Selection(opened, it) }.catch {
            DebugLog.e("WebUiProjection", "Failed to observe conversation metadata", it)
            emit(Selection(opened, null, failed = true))
        }
    }.stateIn(scope, SharingStarted.Eagerly, null)

    fun references(opened: OpenTarget) = selection.filterNotNull().filter { it.opened === opened }
        .map { it.row?.modelId to it.row?.systemPromptId }.distinctUntilChanged()

    sealed interface Frame {
        val opened: OpenTarget
        data class Unavailable(override val opened: OpenTarget, val failed: Boolean) : Frame
        data class Ready(
            override val opened: OpenTarget,
            val all: List<ChatMessage>,
            val path: List<ChatMessage>,
            val generating: Boolean,
            val generation: StateFlow<ConversationGenerationSnapshot>,
            val payloadRevision: StateFlow<Long>,
        ) : Frame
    }

    val store = ConversationRenderStore()
    private val current = MutableStateFlow<Frame?>(null)
    val frames = current.asStateFlow()
    val visiblePath: List<ChatMessage> get() =
        (current.value as? Frame.Ready)?.takeIf { it.opened === target.value }?.path.orEmpty()
    private var observation: Job? = null

    /** Runtime callbacks must work even before a socket collector subscribes. */
    fun start() {
        if (observation != null) return
        observation = scope.launch {
            target.collectLatest { opened ->
                current.value = null
                val id = opened.conversationId
                if (id == null) {
                    store.clear()
                    return@collectLatest
                }
                try {
                    observe(opened, id)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    DebugLog.e("WebUiProjection", "Failed to load conversation", error)
                    if (target.value === opened) unavailable(opened, failed = true)
                }
            }
        }
    }

    suspend fun close() {
        observation?.cancelAndJoin()
        current.value = null
        store.clear()
    }

    private fun unavailable(opened: OpenTarget, failed: Boolean) {
        store.clear()
        current.value = Frame.Unavailable(opened, failed)
    }

    private suspend fun observe(opened: OpenTarget, id: String) = coroutineScope {
        val selected = selection.filterNotNull().filter { it.opened === opened }
        val first = selected.first()
        if (first.row == null || first.row.taskId != null) {
            if (target.value === opened) unavailable(opened, first.failed)
            return@coroutineScope
        }
        conversations.recoverOpenedConversationFamily(id, coordinator)
        val generation = registry.getOrCreate(id).generationSnapshot
        val owner = ConversationRenderOwner(id)
        val edges = selected.map { item ->
            if (item.row == null || item.row.taskId != null) {
                if (target.value === opened) unavailable(opened, item.failed)
                this@coroutineScope.cancel()
                throw CancellationException()
            }
            WebUiSync.decodeSelectedChildren(item.row.selectedBranchesJson)
        }.distinctUntilChanged()
        val revision = MutableStateFlow(0L)
        val stubs = conversations.observeMessageTopology(id).map { rows ->
            revision.value++
            withContext(dispatcher) { rows.map { it.toUiChatMessageStub() } }
        }.distinctUntilChanged()
        // The render store needs actual token counts and live payloads. Neither invalidates a
        // structural walk or goes into the wire path.
        launch {
            var previousRows: List<ChatMessage>? = null
            var previousEdges: Map<String?, String>? = null
            combine(stubs, edges) { rows, selectedChildren -> rows to selectedChildren }
                .collect { (rows, selectedChildren) ->
                    if (target.value !== opened) throw CancellationException()
                    if (store.snapshot.value.owner !== owner) {
                        store.replaceConversation(rows, selectedChildren, generation.value.streamingMessage, owner)
                    } else {
                        // A branch-only invalidation cannot replay old stubs over a terminal handoff.
                        if (previousRows !== rows) store.setAllMessages(rows)
                        if (previousEdges !== selectedChildren) store.setSelectedChildren(selectedChildren)
                    }
                    previousRows = rows
                    previousEdges = selectedChildren
                }
        }
        // Runtime commands can atomically commit a branch before Room emits its invalidation.
        // An edit waits for this exact path before launching generation.
        val graph = store.snapshot.filter { it.owner === owner }
            .map { it.allMessages to it.selectedChildren }
            .distinctUntilChanged()
            .map { (rows, selectedChildren) ->
                withContext(dispatcher) { rows.map { it.pathStub() } to selectedChildren }
            }.distinctUntilChanged()
        val runtime = generation.map { snapshot ->
            if (target.value !== opened) throw CancellationException()
            if (store.snapshot.value.owner === owner) store.setStreamingMessage(snapshot.streamingMessage)
            snapshot.copy(streamingMessage = snapshot.streamingMessage?.pathStub())
        }.distinctUntilChanged()
        combine(graph, runtime) { (rows, selectedChildren), snapshot ->
            val path = withContext(dispatcher) {
                resolveVisibleMessagePath(rows, snapshot.streamingMessage, selectedChildren)
            }
            Frame.Ready(opened, rows, path, snapshot.isGenerating, generation, revision)
        }.collect { page ->
            if (target.value === opened) current.value = page
        }
    }

    private fun ChatMessage.pathStub() = ChatMessage(
        id = id, parentId = parentId, text = "", participant = participant, status = status,
        timestamp = timestamp, modelName = modelName, runId = runId, runSequence = runSequence,
        consumedAtPass = consumedAtPass,
    )

    suspend fun awaitPath(conversationId: String, messageId: String) {
        val opened = target.value
        if (opened.conversationId != conversationId) return
        combine(frames, target) { frame, selected ->
            selected !== opened || frame?.opened === opened && when (frame) {
                is Frame.Ready -> frame.path.any { it.id == messageId }
                is Frame.Unavailable -> true
            }
        }.first { it }
    }
}
