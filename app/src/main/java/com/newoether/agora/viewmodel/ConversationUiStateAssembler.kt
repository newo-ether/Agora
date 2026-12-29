package com.newoether.agora.viewmodel

import com.newoether.agora.ui.chat.resolveVisibleMessagePath
import com.newoether.agora.ui.chat.applyStreamingMessageToResolvedPath
import com.newoether.agora.automation.ConversationExecutionCoordinator
import com.newoether.agora.data.repository.ConversationRepository
import com.newoether.agora.data.repository.recoverOpenedConversationFamily
import com.newoether.agora.model.ChatMessage
import com.newoether.agora.model.ConversationTodoItem
import com.newoether.agora.ui.chat.interaction.UserInteraction
import com.newoether.agora.util.DebugLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.runningFold
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

/** A selection placeholder has no owner; only the actual query may confirm an empty list. */
internal fun observeSelectedConversationTodo(
    selectedConversationId: Flow<String?>,
    observeTodo: (String) -> Flow<List<ConversationTodoItem>>,
) = observeSelectedPlan(selectedConversationId, observeTodo, emptyList())

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
internal fun <T> observeSelectedPlan(
    selectedConversationId: Flow<String?>,
    observe: (String) -> Flow<T>,
    empty: T,
): Flow<Pair<String?, T>> = selectedConversationId.flatMapLatest { id ->
    if (id == null) flowOf(null to empty)
    else observe(id).map<T, Pair<String?, T>> { id to it }
        .onStart { emit(null to empty) }
}

/** The cover observes the same selected-owner projections that the tools row renders. */
internal fun observeConversationContentReadiness(
    selectedConversationId: Flow<String?>,
    loadedMessagesConversationId: Flow<String?>,
    todo: Flow<Pair<String?, List<ConversationTodoItem>>>,
    family: Flow<SubagentFamilySnapshot>,
    interactions: Flow<Pair<String?, List<UserInteraction>>>,
): Flow<String?> = combine(
    selectedConversationId, loadedMessagesConversationId, todo, family, interactions,
) { selected, loaded, todos, agents, requests ->
    selected?.takeIf {
        loaded == it && todos.first == it && agents.forSelection(it) != null && requests.first == it
    }
}.distinctUntilChanged()

internal fun applyRenderSnapshotToResolvedPath(
    resolvedPath: List<ChatMessage>,
    snapshot: ConversationRenderSnapshot,
    latestMessagesById: Map<String, ChatMessage> = snapshot.allMessages.associateBy(ChatMessage::id),
): List<ChatMessage> {
    val reboundPath = resolvedPath.map { message ->
        latestMessagesById[message.id] ?: message
    }
    return applyStreamingMessageToResolvedPath(reboundPath, snapshot.streamingMessage)
}

private data class ConversationPathStructure(
    val owner: ConversationRenderOwner,
    val allMessages: List<ChatMessage>,
    val selectedChildren: Map<String?, String>,
)

/**
 * Combines the open conversation's Room graph and runtime overlay into stable UI projections.
 *
 * [ConversationRenderStore] remains the atomic projection store. This assembler owns only the
 * open-conversation collectors and mirror values; it cannot submit runtime commands or mutate a
 * Run. Its single collection job is owned by the injected ViewModel scope.
 */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
internal class ConversationUiStateAssembler(
    private val conversations: ConversationRepository,
    private val registry: ConversationStateRegistry,
    private val executionCoordinator: ConversationExecutionCoordinator,
    private val currentConversationId: StateFlow<String?>,
    private val scope: CoroutineScope,
    private val projectionDispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val onConversationLoadFailed: (String) -> Unit = {},
) {
    val renderStore = ConversationRenderStore()

    val allMessages: StateFlow<List<ChatMessage>> = renderStore.snapshot
        .map { it.allMessages }
        .distinctUntilChanged()
        .stateIn(scope, SharingStarted.Eagerly, emptyList())

    private val _loadedMessagesConversationId = MutableStateFlow<String?>(null)
    val loadedMessagesConversationId: StateFlow<String?> =
        _loadedMessagesConversationId.asStateFlow()
    private val projectionLock = Any()
    private var opening: ConversationRenderOwner? = null

    private val structuralMessages = renderStore.snapshot.map { snapshot ->
        ConversationPathStructure(snapshot.owner, snapshot.allMessages, snapshot.selectedChildren)
    }
        .distinctUntilChanged()
        .mapLatest { snapshot ->
            withContext(projectionDispatcher) {
                snapshot to resolveVisibleMessagePath(
                    allMessages = snapshot.allMessages,
                    streamingMsg = null,
                    selectedChildren = snapshot.selectedChildren,
                )
            }
        }

    private val indexedRenderSnapshots = renderStore.snapshot
        .runningFold(
            ConversationRenderSnapshot() to emptyMap<String, ChatMessage>(),
        ) { previous, snapshot ->
            snapshot to if (previous.first.allMessages === snapshot.allMessages) {
                previous.second
            } else {
                snapshot.allMessages.associateBy(ChatMessage::id)
            }
        }
        .drop(1)

    private val _messages = MutableStateFlow<List<ChatMessage>>(emptyList())
    val messages = _messages.asStateFlow()

    init {
        scope.launch {
            combine(structuralMessages, indexedRenderSnapshots) { structure, indexed -> structure to indexed }
                .collect { (projection, indexed) ->
                    val (structure, path) = projection
                    val (snapshot, byId) = indexed
                    // Same-owner deltas and terminal handoffs bypass a pending branch walk.
                    // A replacement graph must never hydrate the old owner's path by matching IDs.
                    val owner = structure.owner
                    if (owner !== snapshot.owner) return@collect
                    val visible = applyRenderSnapshotToResolvedPath(path, snapshot, byId)
                    synchronized(projectionLock) {
                        if (renderStore.snapshot.value !== snapshot) return@synchronized
                        if (owner.conversationId != null &&
                            (opening !== owner || currentConversationId.value != owner.conversationId)) return@synchronized
                        _messages.value = visible
                        if (owner.conversationId != null && snapshot.allMessages === structure.allMessages &&
                            snapshot.selectedChildren == structure.selectedChildren) {
                            _loadedMessagesConversationId.value = owner.conversationId
                        }
                    }
                }
        }
    }

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    private val _generatingInConversationId = MutableStateFlow<String?>(null)
    val generatingInConversationId: StateFlow<String?> =
        _generatingInConversationId.asStateFlow()

    private val _generationSnapshot = MutableStateFlow(ConversationGenerationSnapshot())
    val generationSnapshot: StateFlow<ConversationGenerationSnapshot> =
        _generationSnapshot.asStateFlow()

    private val generationMirror = ConversationGenerationMirror(
        currentConversationId = currentConversationId,
        onSnapshot = { conversationId, snapshot ->
            _generationSnapshot.value = snapshot
            renderStore.setStreamingMessage(snapshot.streamingMessage)
            _isLoading.value = snapshot.isLoading
            _generatingInConversationId.value =
                if (snapshot.isGenerating) conversationId else null
        },
    )

    private var collectionJob: Job? = null

    fun start() {
        if (collectionJob != null) return
        collectionJob = scope.launch {
            currentConversationId.collectLatest { id ->
                val owner = id?.let(::ConversationRenderOwner)
                synchronized(projectionLock) {
                    opening = owner
                    _loadedMessagesConversationId.value = null
                }
                if (id != null && owner != null) {
                    try {
                        collectConversation(owner)
                    } catch (error: CancellationException) {
                        throw error
                    } catch (error: Exception) {
                        DebugLog.e("ConversationUi", "Failed to load conversation projection", error)
                        if (currentConversationId.value == id) {
                            // The store deliberately retains the previous conversation under the
                            // switching cover until the target's first atomic snapshot arrives.
                            // A real load failure must retire that protected snapshot before the
                            // owner releases the cover, or the old graph/loading mirror would be
                            // exposed under the newly selected conversation.
                            clearAllProjection()
                            onConversationLoadFailed(id)
                        }
                    }
                } else {
                    clearAllProjection()
                }
            }
        }
    }

    fun markActive(conversationId: String) {
        if (currentConversationId.value == conversationId) {
            _isLoading.value = true
            _generatingInConversationId.value = conversationId
        }
    }

    fun markIdle(conversationId: String) {
        if (currentConversationId.value == conversationId) {
            _isLoading.value = false
            _generatingInConversationId.value = null
        }
    }

    fun commitTerminalStreamingMessage(conversationId: String, message: ChatMessage) {
        if (currentConversationId.value == conversationId) {
            renderStore.commitTerminalStreamingMessage(message)
        }
    }

    fun clearConversationGraph() {
        renderStore.clear()
        synchronized(projectionLock) {
            opening = null
            _messages.value = emptyList()
            _loadedMessagesConversationId.value = null
        }
    }

    private fun clearAllProjection() {
        clearConversationGraph()
        _generationSnapshot.value = ConversationGenerationSnapshot()
        _isLoading.value = false
        _generatingInConversationId.value = null
    }

    private suspend fun collectConversation(owner: ConversationRenderOwner) = coroutineScope {
        val id = requireNotNull(owner.conversationId)
        conversations.recoverOpenedConversationFamily(id, executionCoordinator)
        val state = registry.getOrCreate(id)

        val conversation = conversations.getConversation(id)
        val restoredChildren = withContext(projectionDispatcher) {
            conversation?.selectedBranchesJson?.let { raw ->
                runCatching {
                    Json.decodeFromString<Map<String, String>>(raw)
                        .mapKeys { (key, _) -> if (key == "null") null else key }
                }.getOrNull()
            }.orEmpty()
        }
        var generationMirrorStarted = false
        conversations.observeMessageTopology(id)
            .distinctUntilChanged()
            .mapLatest { topology ->
                withContext(projectionDispatcher) {
                    topology.map { message -> message.toUiChatMessageStub() }
                }
            }
            .collect { mapped ->
                if (!generationMirrorStarted) {
                    renderStore.replaceConversation(
                        allMessages = mapped,
                        selectedChildren = restoredChildren,
                        owner = owner,
                    )
                } else {
                    renderStore.setAllMessages(mapped)
                }
                if (!generationMirrorStarted) {
                    generationMirrorStarted = true
                    generationMirror.publishCurrent(id, state)
                    launch {
                        generationMirror.collect(id, state)
                    }
                }
            }
    }
}

internal val emptyPlan = com.newoether.agora.model.ConversationPlan()
