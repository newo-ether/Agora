package com.newoether.agora.webui

import com.newoether.agora.viewmodel.canReconfigure
import com.newoether.agora.viewmodel.canEmbed
import com.newoether.agora.viewmodel.imageCost

import com.newoether.agora.automation.ConversationExecutionCoordinator
import com.newoether.agora.data.CustomProviderConfig
import com.newoether.agora.data.ConversationSettings
import com.newoether.agora.data.forDisplay
import com.newoether.agora.data.modelProviderNameShown
import com.newoether.agora.data.local.MessageEntity
import com.newoether.agora.data.repository.ConversationRepository
import com.newoether.agora.data.repository.observeDrawerGeneratingConversationIds
import com.newoether.agora.ui.chat.observeDrawerInteractions
import com.newoether.agora.ui.chat.drawerInteraction
import com.newoether.agora.data.repository.recoverOpenedConversationFamily
import com.newoether.agora.data.replaceCustomProviderIdsForDisplay
import com.newoether.agora.model.ChatConversation
import com.newoether.agora.model.ChatMessage
import com.newoether.agora.model.Participant
import com.newoether.agora.model.MessageStatus
import com.newoether.agora.model.ModelId
import com.newoether.agora.model.OpenAiServiceTiers
import com.newoether.agora.model.ThinkingLevels
import com.newoether.agora.model.ThinkingResolution
import com.newoether.agora.data.thinkingCapabilityForSelectedModel
import com.newoether.agora.data.providerDisplayName
import com.newoether.agora.util.Constants
import com.newoether.agora.util.DebugLog
import com.newoether.agora.viewmodel.ConversationMessagePayloadHydration
import com.newoether.agora.viewmodel.ConversationStateRegistry
import com.newoether.agora.viewmodel.ConversationUiState
import com.newoether.agora.viewmodel.toUiChatMessageStub
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.channels.SendChannel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

/**
 * Chat state mirror and command entry for one WebUI connection.
 *
 * Each connection chooses its own conversation through its [WebUiChatSession]; nothing here
 * changes what the phone shows. Send and Stop go to that session's runtime client. The
 * data follows the app's own loading rules: the list uses the drawer's narrow projection, opening
 * a conversation runs the same runtime recovery the app runs, the open conversation sends only
 * its selected-branch topology, and a message body is read only while the browser watches that
 * row. Room stays the only source; this class keeps no copy of the graph.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal class WebUiSync(
    private val conversations: ConversationRepository,
    private val registry: ConversationStateRegistry,
    private val executionCoordinator: ConversationExecutionCoordinator,
    private val hydration: ConversationMessagePayloadHydration,
    private val customProviders: StateFlow<List<CustomProviderConfig>>,
    /** Resolves the selected model's native context window from provider metadata. */
    private val contextWindowForModel: (String) -> Int?,
    private val display: Flow<WebDisplayContext>,
    /** Builds the [WebUiChatSession] of one connection inside that connection's scope. */
    private val openChatSession: (CoroutineScope) -> WebUiChatSession,
    private val forkShare: com.newoether.agora.viewmodel.ConversationForkShareController,
    /** The one conversation-metadata owner the phone uses too; the drawer row menu goes through it. */
    private val conversationLifecycle: com.newoether.agora.viewmodel.ConversationLifecycleController,
    private val generation: com.newoether.agora.viewmodel.MessageGenerationController,
    private val askUser: com.newoether.agora.viewmodel.AskUserController,
    private val shellConfirmation: com.newoether.agora.viewmodel.ShellConfirmationController,
    /** Builds this connection's own context accounting; see [WebUiContextAccounting]. */
    private val contextAccounting: WebUiContextAccounting,
    private val search: suspend (String) -> List<Pair<MessageEntity, Float>>,
    private val projectionDispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val peerSync: (() -> com.newoether.agora.sync.PeerSyncService)? = null,
) {
    private val connections = java.util.concurrent.ConcurrentHashMap<String, Pair<String, WebUiChatSession>>()

    suspend fun upload(
        login: String, connectionId: String, seq: Long, name: String, mime: String?, forcedType: String?,
        size: Long?, input: io.ktor.utils.io.ByteReadChannel, uploadId: Long? = null,
    ): io.ktor.http.HttpStatusCode {
        val session = connections[connectionId]?.takeIf { it.first == login }?.second
            ?: return io.ktor.http.HttpStatusCode.NotFound
        val localId = uploadId?.let { "web-$connectionId-$it" }
        return session.upload(seq, name, mime, forcedType, size, input, localId)
    }

    suspend fun previewAttachment(
        login: String, connectionId: String, seq: Long, id: String, kind: String, index: Int,
        consume: suspend (java.io.File, String) -> Unit,
    ): Boolean {
        val session = connections[connectionId]?.takeIf { it.first == login }?.second ?: return false
        return session.previewAttachment(seq, id, kind, index, consume)
    }
    /**
     * Serves one connection until [incoming] closes. Commands arrive as JSON text; every event
     * is handed to [send] from a single coroutine, so [send] needs no locking of its own.
     */
    suspend fun serve(login: String, incoming: ReceiveChannel<String>, send: suspend (String) -> Unit) =
        coroutineScope {
            // Rendezvous: a producer waits until the sender takes its event, so a slow browser
            // slows the producers instead of growing a queue.
            val outbound = Channel<WebSyncEvent>()
            launch { for (event in outbound) send(json.encodeToString(WebSyncEvent.serializer(), event)) }
            val listLimit = MutableStateFlow(DRAWER_PAGE_SIZE)
            val list = combine(
                listLimit.flatMapLatest { limit ->
                    conversations.observeDrawerConversations(limit + 1).map { limit to it }
                },
                conversations.observeDrawerGeneratingConversationIds(
                    foregroundIds = registry.activeConversationIds,
                    automationIds = executionCoordinator.activeAutomationConversationIds,
                ),
                conversations.observeDrawerInteractions(askUser.requests, shellConfirmation.pendingShellCommand),
                peerSync?.invoke()?.chatStatuses ?: flowOf(emptyMap<String, String>()),
            ) { (limit, items), active, interactions, syncStatuses ->
                WebSyncEvent.Conversations(items.take(limit).map {
                    it.toWeb(it.id in active).copy(
                        interaction = interactions.drawerInteraction(it.id)?.name?.lowercase(),
                        syncStatus = syncStatuses[it.id],
                    )
                }, items.size > limit, limit)
            }
            val displayContext = display.distinctUntilChanged()
                .shareIn(this, SharingStarted.Eagerly, replay = 1)
            launch { displayContext.collect { outbound.send(it.toEvent()) } }
            launch {
                list.distinctUntilChanged().collect { outbound.send(it) }
            }
            val watched = MutableStateFlow<Set<String>>(emptySet())
            val session = openChatSession(this)
            val contextNewChatPrompt = MutableStateFlow<String?>(null)
            val contextNewChatSettings = MutableStateFlow<ConversationSettings?>(null)
            val contextProjector = contextAccounting.open({ contextNewChatPrompt.value }, { contextNewChatSettings.value })
            val contextRequest = MutableStateFlow<WebContextAccountingRequest?>(null)
            val contextRevision = MutableStateFlow(0L)
            var contextSettled: String? = null
            val connectionId = java.util.UUID.randomUUID().toString()
            val connectionJob = coroutineContext[Job]!!
            val pendingPageAction = java.util.concurrent.atomic.AtomicReference<WebSyncCommand?>(null)
            var lastPageActionId = 0L
            val interactionActionId = MutableStateFlow(0L)
            val searchRevision = MutableStateFlow(0L)
            var searchJob: Job? = null
            val conversationQuery = MutableStateFlow<WebSyncCommand?>(null)
            // Row commands resolve inside the rows this connection is showing, not the phone's own view.
            val visiblePath = MutableStateFlow<List<ChatMessage>>(emptyList())
            try {
                session.start()
                connections[connectionId] = login to session
                outbound.send(WebSyncEvent.Connection(connectionId))
                // Each connection projects on its own, so a browser prices the conversation it shows
                // and never the phone's figure or another browser's. A request is raised by the
                // composer (model, window, New Chat workspace) and by this connection's own path.
                launch {
                    combine(contextRequest, contextRevision) { request, revision -> request to revision }
                        .filter { it.first != null }.distinctUntilChanged()
                        .collect { (request, _) ->
                            request?.let {
                                contextProjector.request(this, it.conversationId, null, it.selectedModelId, it.tokenBudget)
                            }
                        }
                }
                launch {
                    combine(
                        contextRequest, contextProjector.projection,
                        contextAccounting.compactThresholdPercent, contextAccounting.compactEnabled,
                    ) { request, projection, threshold, enabled ->
                        request?.let {
                            val event = contextAccountingEvent(it, projection, contextSettled, threshold, enabled)
                            if (projection.completed && projection.conversationId == it.conversationId) {
                                contextSettled = if (projection.failed) null else it.conversationId
                            }
                            event
                        }
                    }.filterNotNull().distinctUntilChanged().collect { outbound.send(it) }
                }
                launch {
                    combine(session.openTarget, askUser.requests, shellConfirmation.pendingShellCommand, interactionActionId) {
                        target, questions, shell, actionId ->
                        val visible = com.newoether.agora.ui.chat.interaction.userInteractions(target.conversationId, questions, shell)
                        WebSyncEvent.Interactions(target.conversationId, target.browserSeq, actionId,
                            visible.flatMap { request -> when (request) {
                                is com.newoether.agora.ui.chat.interaction.UserInteraction.Question -> request.requests.map { question ->
                                    buildJsonObject {
                                        put("kind", "question")
                                        put("id", question.id.toString())
                                        put("question", question.question)
                                        put("options", JsonArray(question.options.map(::JsonPrimitive)))
                                        put("allowMultiple", question.allowMultiple)
                                        put("blocking", question.blocking)
                                    }
                                }
                                is com.newoether.agora.ui.chat.interaction.UserInteraction.ShellCommand ->
                                    listOf(webShellInteraction(request.pending))
                            } })
                    }.distinctUntilChanged().collect { outbound.send(it) }
                }
                launch { session.snackbars.collect { outbound.send(WebSyncEvent.Snackbar(it)) } }
                launch { session.scrollRequests.collect { outbound.send(it) } }
                // The session decides what is open; a runtime move (New Chat send, deletion) is
                // announced before any event of the new target so the browser can follow it.
                launch {
                    session.openTarget.collectLatest { target ->
                        conversationQuery.value = null
                        if (target.movedByServer) {
                            outbound.send(WebSyncEvent.Opened(target.conversationId, target.browserSeq))
                        }
                        coroutineScope {
                            launch { conversations.forwardTargetTools(session, target, connectionId, outbound) }
                            launch {
                                session.composerState
                                    .combine(customProviders) { state, _ -> state }
                                    .filter { it.conversationId == target.conversationId && it.seq == target.browserSeq }
                                    // The composer frame this connection just showed is also what its projector
                                    // has to follow: the model and window set the request, and the New Chat
                                    // workspace it carries belongs to this connection alone.
                                    .onEach { state ->
                                        contextNewChatPrompt.value = state.systemPromptId
                                        contextNewChatSettings.value = state.generationParameters
                                            .takeUnless { settings -> settings.isAllNull() }
                                        state.controls?.let { controls ->
                                            contextRequest.value = WebContextAccountingRequest(
                                                state.conversationId, state.seq, state.modelId, controls.contextWindow,
                                                state.systemPromptId,
                                            )
                                        }
                                    }
                                    .map {
                                        WebSyncEvent.Composer(
                                            it.conversationId, it.snapshot.phase.name, it.snapshot.acceptedVersion,
                                            it.seq, it.text, it.editRevision, it.actionId, it.modelValid,
                                            it.generating, it.stopping,
                                            it.modelId, it.models, it.queue.map { queued ->
                                                buildJsonObject {
                                                    put("id", queued.id)
                                                    put("text", queued.text)
                                                    put("attachmentCount", queued.attachments.size)
                                                }
                                            },
                                            it.attachments.map { attachment ->
                                                buildJsonObject {
                                                    val mode = it.delivery
                                                    put("canChange", mode != null && attachment.canReconfigure())
                                                    put("canLink", mode?.links == true)
                                                    put("canEmbed", attachment.canEmbed() && (attachment.type == "file" || mode?.vision != false))
                                                    put("blocked", mode?.conflict(attachment) == true)
                                                    if (mode != null && mode.vision && attachment.type != "file" && attachment.canReconfigure()) {
                                                        put("tokensPerImage", mode.imageCost(item = null, count = 1))
                                                        val prepared = attachment.imageArtifacts.size
                                                        if (prepared > 0 && !attachment.storage.isLocalSandbox) {
                                                            put("preparedImageCount", prepared)
                                                            put("preparedImageTokens", mode.imageCost(attachment, prepared))
                                                        }
                                                    }
                                                    put("lazyPages", (attachment.pageCount ?: 0) > com.newoether.agora.viewmodel.PDF_EAGER_PAGES)
                                                    attachment.originalPages?.let { selected ->
                                                        put("originalPages", JsonArray(selected.sorted().map(::JsonPrimitive)))
                                                    }
                                                    put("id", attachment.localId)
                                                    put("type", attachment.type)
                                                    put("name", attachment.fileName)
                                                    put("state", attachment.importState.name)
                                                    put("storage", attachment.storage.name)
                                                    put("unavailable", attachment.unavailable)
                                                    put("pageCount", attachment.pageCount)
                                                    put("durationMs", attachment.videoDurationMs)
                                                    put("frameCount", attachment.frameCount)
                                                    put("intervalMs", attachment.sliceIntervalMs)
                                                    put("staged", attachment.localPath != null)
                                                    if (attachment.type == "file" && attachment.importState == com.newoether.agora.model.AttachmentImportState.READY &&
                                                        !attachment.unavailable) {
                                                        put("text", attachment.preparedText)
                                                    }
                                                    attachment.selectedPages?.let { pages ->
                                                        put("selectedPages", JsonArray(pages.sorted().map(::JsonPrimitive)))
                                                    }
                                                    put("pagePreviewCount", attachment.preRenderedPaths?.size ?: 0)
                                                    put("framePreviewCount", attachment.processedFrames?.size ?: 0)
                                                    attachment.videoDurationMs?.let { duration ->
                                                        put("defaultFrameCount", com.newoether.agora.ui.chat.VideoSliceDefaults.defaultFrameCount(duration))
                                                    }
                                                    it.pdfProgress[attachment.localId]?.let { (done, total) ->
                                                        put("previewDone", done)
                                                        put("previewTotal", total)
                                                    }
                                                }
                                            },
                                            it.controls?.let { controls ->
                                                val model = ModelId.parse(it.modelId)
                                                val capability = thinkingCapabilityForSelectedModel(it.modelId, customProviders.value, controls.openAiServiceTierState.available)
                                                val thinking = ThinkingResolution.resolve(capability, controls.thinkingEnabled,
                                                    controls.thinkingLevel, controls.thinkingBudgetEnabled, controls.thinkingBudgetTokens)
                                                buildJsonObject {
                                                    put("isGemini", it.modelValid && providerDisplayName(model.providerName, customProviders.value).equals("google", ignoreCase = true))
                                                    put("thinkingCanDisable", capability.canDisableThinking)
                                                    put("thinkingSupportsBudget", capability.supportsThinkingBudget)
                                                    put("thinkingEfforts", JsonArray(capability.supportedEfforts.map(::JsonPrimitive)))
                                                    put("thinkingBudgetPresets", JsonArray(ThinkingLevels.budgetPresets.map(::JsonPrimitive)))
                                                    put("displayedThinkingEnabled", thinking.enabled)
                                                    put("displayedThinkingLevel", thinking.effort ?: capability.nearestEffort(controls.thinkingLevel) ?: controls.thinkingLevel)
                                                    put("displayedThinkingBudgetEnabled", thinking.budgetTokens != null)
                                                    put("displayedThinkingBudgetTokens", thinking.budgetTokens ?: controls.thinkingBudgetTokens)
                                                    put("serviceTiers", JsonArray(OpenAiServiceTiers.availableTiers(model.modelName, model.providerName == Constants.PROVIDER_OPENAI).map(::JsonPrimitive)))
                                                    put("displayedServiceTier", OpenAiServiceTiers.mappedTier(controls.openAiServiceTierState.tier, model.modelName, model.providerName == Constants.PROVIDER_OPENAI))
                                                    put("codeExecutionEnabled", controls.codeExecutionEnabled)
                                                    put("googleSearchEnabled", controls.googleSearchEnabled)
                                                    put("thinkingEnabled", controls.thinkingEnabled)
                                                    put("thinkingLevel", controls.thinkingLevel)
                                                    put("thinkingBudgetEnabled", controls.thinkingBudgetEnabled)
                                                    put("thinkingBudgetTokens", controls.thinkingBudgetTokens)
                                                    put("openAiWebSearchAvailable", controls.openAiWebSearchAvailable)
                                                    put("openAiWebSearchEnabled", controls.openAiWebSearchEnabled)
                                                    put("openAiServiceTierAvailable", controls.openAiServiceTierState.available)
                                                    put("openAiServiceTierEnabled", controls.openAiServiceTierState.enabled)
                                                    put("openAiServiceTier", controls.openAiServiceTierState.tier)
                                                    put("webSearchAvailable", controls.webSearchAvailable)
                                                    put("webSearchEnabled", controls.webSearchEnabled)
                                                    put("shellAvailable", controls.shellAvailable)
                                                    put("shellEnabled", controls.shellEnabled)
                                                    put("showLowContextMode", controls.showLowContextMode)
                                                    put("lowContextModeEnabled", controls.lowContextModeEnabled)
                                                    put("contextWindow", controls.contextWindow)
                                                }
                                            },
                                            buildJsonObject {
                                                put("overrides", json.encodeToJsonElement(com.newoether.agora.data.ConversationSettings.serializer(), it.generationParameters.copy(contextWindow = it.generationParameters.contextWindow?.let(com.newoether.agora.model.ContextBudget::normalize))))
                                                // Defaults already carry the effective budget for this
                                                // model; only raw user overrides need normalization.
                                                put("defaults", json.encodeToJsonElement(com.newoether.agora.data.ConversationSettings.serializer(), it.generationDefaults))
                                                // The slider follows the conversation model: its exact
                                                // native maximum is selectable, nothing above it.
                                                val contextPresets = com.newoether.agora.model.ContextBudget
                                                    .presetsFor(contextWindowForModel(it.modelId))
                                                put("contextPresets", JsonArray(contextPresets.map(::JsonPrimitive)))
                                                put("contextLabels", JsonArray(contextPresets.map { value -> JsonPrimitive(com.newoether.agora.model.ContextBudget.compactLabel(value)) }))
                                                put("contextOverrideLabel", it.generationParameters.contextWindow?.let { value -> com.newoether.agora.model.ContextBudget.compactLabel(com.newoether.agora.model.ContextBudget.normalize(value)) })
                                                put("contextDefaultLabel", it.generationDefaults.contextWindow?.let(com.newoether.agora.model.ContextBudget::compactLabel))
                                                put("maxTokensPresets", JsonArray(com.newoether.agora.presentation.advancedMaxTokensPresets.map(::JsonPrimitive)))
                                            },
                                            it.compactDefaults?.let { request -> buildJsonObject {
                                                put("modelId", request.model)
                                                put("prompt", request.prompt)
                                                put("retainCount", request.retainLogicalMessages)
                                                put("compacting", it.compacting)
                                                put("preserveContext", request.preserveSystemPrompt)
                                            } },
                                            buildJsonObject {
                                                put("selectedId", it.systemPromptId)
                                                put("activeId", it.activeSystemPromptId)
                                                put("items", JsonArray(it.systemPrompts.map { prompt -> buildJsonObject {
                                                    put("id", prompt.id)
                                                    put("title", prompt.title)
                                                } }))
                                            },
                                            sandboxAttachments = it.sandboxAttachments,
                                            newChatSync = it.newChatSync,
                                        )
                                    }.distinctUntilChanged().collect { outbound.send(it) }
                            }
                            target.conversationId?.let { id ->
                                openConversation(id, session, watched, contextRevision, displayContext, outbound, connectionId, target.browserSeq, conversationQuery, visiblePath)
                            }
                        }
                    }
                }
                val deletes = WebConversationDeletes(connectionId, session, conversations, conversationLifecycle, peerSync)
                for (text in incoming) {
                    val command = runCatching {
                        json.decodeFromString(WebSyncCommand.serializer(), text)
                    }.getOrNull() ?: continue
                    when (command.type) {
                        "conversation_search" -> {
                            val target = session.openTarget.value
                            if (command.connectionId != connectionId || command.conversationId == null ||
                                command.conversationId != target.conversationId || command.seq != target.browserSeq ||
                                command.revision <= (conversationQuery.value?.revision ?: 0L)) continue
                            conversationQuery.value = command
                        }
                        "search" -> {
                            if (command.connectionId != connectionId || command.revision <= searchRevision.value) continue
                            searchRevision.value = command.revision
                            searchJob?.cancel()
                            val query = command.text.orEmpty()
                            searchJob = launch(projectionDispatcher) {
                                if (query.isBlank()) {
                                    outbound.send(WebSyncEvent.Search(connectionId, command.revision, query, false))
                                    return@launch
                                }
                                outbound.send(WebSyncEvent.Search(connectionId, command.revision, query, true))
                                try {
                                    delay(200)
                                    val matches = search(query).take(20)
                                    currentCoroutineContext().ensureActive()
                                    val titles = conversations.getDrawerConversations(matches.map { it.first.conversationId }.distinct())
                                        .associate { it.id to it.title }
                                    val providers = customProviders.value
                                    val items = matches.groupBy { it.first.conversationId }.mapNotNull { (id, entries) ->
                                        val title = titles[id] ?: return@mapNotNull null
                                        buildJsonObject {
                                            put("id", id)
                                            put("title", replaceCustomProviderIdsForDisplay(title, providers))
                                            put("score", entries.maxOf { it.second })
                                            put("snippets", JsonArray(entries.take(2).map { (message, _) ->
                                                val text = replaceCustomProviderIdsForDisplay(message.text, providers)
                                                val index = text.indexOf(query, ignoreCase = true)
                                                val start = if (index < 0) 0 else (index - 20).coerceAtLeast(0)
                                                val end = if (index < 0) text.length else (index + query.length + 20).coerceAtMost(text.length)
                                                buildJsonObject {
                                                    put("role", message.participant.name)
                                                    put("text", (if (start > 0) "…" else "") + text.substring(start, end) +
                                                        (if (end < text.length) "…" else ""))
                                                }
                                            }))
                                        }
                                    }
                                    if (searchRevision.value == command.revision) {
                                        outbound.send(WebSyncEvent.Search(connectionId, command.revision, query, false, items))
                                    }
                                } catch (cancelled: CancellationException) {
                                    throw cancelled
                                } catch (_: Exception) {
                                    if (searchRevision.value == command.revision) {
                                        outbound.send(WebSyncEvent.Search(connectionId, command.revision, query, false, failed = true))
                                    }
                                }
                            }
                        }
                        "question_submit", "question_skip", "shell_decision" -> {
                            val target = session.openTarget.value
                            if (command.connectionId != connectionId || command.seq != target.browserSeq ||
                                command.conversationId != target.conversationId || command.actionId <= interactionActionId.value) continue
                            // Consume identified actions even if the request disappeared on another client.
                            interactionActionId.value = command.actionId
                            val visibleQuestions = askUser.requests.value.filter { it.conversationId == null || it.conversationId == target.conversationId }
                            when (command.type) {
                                "question_submit" -> {
                                    val answers = command.answers ?: continue
                                    if (answers.isEmpty()) continue
                                    val waiting = visibleQuestions.associateBy { it.id.toString() }
                                    if (answers.any { (id, answer) ->
                                        val request = waiting[id]
                                        request == null || answer.choices.distinct().size != answer.choices.size ||
                                            answer.choices.any { it !in request.options } || (!request.allowMultiple && answer.choices.size > 1)
                                    }) continue
                                    askUser.submitAll(answers.map { (id, answer) -> id.toLong() to
                                        com.newoether.agora.viewmodel.AskUserController.Answer(answer.choices, answer.text, answer.answered) })
                                }
                                "question_skip" -> {
                                    val request = visibleQuestions.firstOrNull { it.id.toString() == command.requestId } ?: continue
                                    askUser.dismiss(request.id)
                                }
                                "shell_decision" -> {
                                    val pending = shellConfirmation.pendingShellCommand.value ?: continue
                                    if (pending.id.toString() != command.requestId ||
                                        (pending.conversationId != null && pending.conversationId != target.conversationId)) continue
                                    shellConfirmation.resolve(pending.id, command.enabled ?: continue, command.alwaysAllow == true)
                                }
                            }
                        }
                        "list_more" -> if (command.tokens == listLimit.value) listLimit.value += DRAWER_PAGE_SIZE
                        "pin", "conversation_title", "conversation_rename" ->
                            routeConversationMenu(command, session, conversationLifecycle, generation)
                        "conversation_delete_preview", "conversation_delete" ->
                            deletes.handle(command) { event ->
                                if (connectionJob.isActive) launch { outbound.send(event) }
                            }
                        COMMAND_OPEN -> {
                            watched.value = emptySet()
                            session.open(command.conversationId, command.seq)
                        }
                        COMMAND_WATCH -> watched.value = command.messageIds.toSet()
                        COMMAND_DRAFT -> session.edit(command.text.orEmpty(), command.revision, command.seq, command.takeIf { it.syncEnabled != null })
                        COMMAND_SEND -> session.send(command.text.orEmpty(), command.seq, command.actionId, command.takeIf { it.syncEnabled != null })
                        COMMAND_CANCEL_WAITING -> session.cancelWaiting(command.seq, command.actionId)
                        COMMAND_STOP -> session.stop(command.seq)
                        "new_chat_sync" -> session.selectNewChatSync(command.enabled ?: continue, command.device, command.seq, command.actionId)
                        COMMAND_MODEL -> session.selectModel(command.modelId.orEmpty(), command.seq, command.actionId)
                        COMMAND_REMOVE_QUEUED -> session.removeQueued(command.queuedId.orEmpty(), command.seq)
                        COMMAND_SEND_QUEUED -> session.sendQueued(command.seq, command.actionId)
                        "branch_fade", "branch_scroll", "branch_complete" -> acknowledgeBranchReplacement(session, command, connectionId, visiblePath.value)
                        "branch", "delete" -> {
                            if (command.connectionId != connectionId) continue
                            if (command.type == "delete" &&
                                command.messageId?.startsWith(com.newoether.agora.util.Constants.COMPACT_MSG_PREFIX) != true &&
                                !deletes.authorizeBranch(command)
                            ) {
                                outbound.send(WebSyncEvent.RowAction(command.conversationId ?: continue, command.seq,
                                    command.actionId, emptyList(), false))
                                continue
                            }
                            launch { session.rowCommand(command, visiblePath.value) { outbound.send(it) } }
                        }
                        "edit", "regenerate", "recompact" -> launch { session.rowCommand(command, visiblePath.value) }
                        "session_tools", "session_tool_toggle" ->
                            dispatchWebUiSessionToolsCommand(command, connectionId, session, connectionJob, outbound)
                        "attachment_remove", "attachment_retry", "attachment_pdf", "attachment_video", "attachment_embed", "attachment_link" ->
                            session.attachmentCommand(command)
                        "setting" -> session.settingCommand(command)
                        "advanced", "compact", "system_prompt" -> session.editorCommand(command)
                        "fork", "share" -> {
                            val target = session.openTarget.value
                            if (target.conversationId == null || target.conversationId != command.conversationId ||
                                target.browserSeq != command.seq || command.actionId <= lastPageActionId) continue
                            val pending = pendingPageAction.get()
                            if (pending != null && pending.seq == target.browserSeq && pending.conversationId == target.conversationId) continue
                            lastPageActionId = command.actionId
                            pendingPageAction.set(command)
                            val isCurrent = { connectionJob.isActive && session.openTarget.value == target }
                            val complete: (Boolean, String?) -> Unit = { success, shared ->
                                if (pendingPageAction.compareAndSet(command, null) && connectionJob.isActive) launch {
                                    outbound.send(WebSyncEvent.PageAction(command.conversationId!!, command.seq,
                                        command.actionId, command.type, success, shared))
                                }
                            }
                            // A row's Fork and Share name their own message; the top bar sends neither,
                            // so it keeps forking and sharing the whole conversation.
                            val started = when {
                                command.type == "fork" -> forkShare.fork(session, command.messageId,
                                    isCurrent = isCurrent, openFork = { session.openForkIfCurrent(it, target) },
                                    onResult = { complete(it, null) })
                                command.messageId != null -> forkShare.shareGeneration(session,
                                    command.messageId, isCurrent) { complete(it != null, it) }
                                else -> forkShare.shareConversation(session, isCurrent) { complete(it != null, it) }
                            }
                            if (!started) complete(false, null)
                        }
                    }
                }
            } finally {
                connections.remove(connectionId)
                withContext(kotlinx.coroutines.NonCancellable) {
                    session.endUploads()
                    val children = connectionJob.children.toList()
                    children.forEach { it.cancel() }
                    children.forEach { it.join() }
                    session.close()
                }
            }
            coroutineContext.cancelChildren()
        }

    private suspend fun openConversation(
        id: String,
        session: WebUiChatSession,
        watched: StateFlow<Set<String>>,
        contextRevision: MutableStateFlow<Long>,
        display: Flow<WebDisplayContext>,
        outbound: SendChannel<WebSyncEvent>,
        connectionId: String,
        seq: Long,
        query: StateFlow<WebSyncCommand?>,
        visiblePath: MutableStateFlow<List<ChatMessage>>,
    ) {
        val selected = conversations.observeConversation(id)
        val row = selected.first()
        if (row == null || row.taskId != null) {
            outbound.send(WebSyncEvent.Deleted(id, seq))
            return
        }
        // A failure in any collector ends this conversation only, never the connection.
        try {
            coroutineScope { observeConversation(session, id, selected, visiblePath, watched, contextRevision, display, outbound, connectionId, seq, query) }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            DebugLog.e(TAG, "WebUI failed to load a conversation", error)
            outbound.send(WebSyncEvent.LoadFailed(id, seq))
        }
    }

    private suspend fun CoroutineScope.observeConversation(
        session: WebUiChatSession,
        id: String,
        selected: Flow<ChatConversation?>,
        visiblePath: MutableStateFlow<List<ChatMessage>>,
        watched: StateFlow<Set<String>>,
        contextRevision: MutableStateFlow<Long>,
        display: Flow<WebDisplayContext>,
        outbound: SendChannel<WebSyncEvent>,
        connectionId: String,
        seq: Long,
        query: StateFlow<WebSyncCommand?>,
    ) {
        conversations.recoverOpenedConversationFamily(id, executionCoordinator)
        val state = registry.getOrCreate(id)
        val selectedChildren = selected.map { row ->
            if (row == null) {
                outbound.send(WebSyncEvent.Deleted(id, seq))
                this@observeConversation.cancel()
            }
            decodeSelectedChildren(row?.selectedBranchesJson)
        }.distinctUntilChanged()
        val payloadRevision = MutableStateFlow(0L)
        val stubs = conversations.observeMessageTopology(id)
            .map { topology ->
                payloadRevision.value += 1
                topology.map { it.toUiChatMessageStub().copy(tokenCount = 0) }
            }.distinctUntilChanged()
        // Text and timing are not branch inputs. Deduplicate before walking the graph.
        val pathSnapshots = state.generationSnapshot.map { snapshot ->
            snapshot.copy(streamingMessage = snapshot.streamingMessage?.let { message ->
                ChatMessage(id = message.id, parentId = message.parentId, text = "",
                    participant = message.participant, status = message.status, timestamp = message.timestamp,
                    modelName = message.modelName, runId = message.runId, runSequence = message.runSequence,
                    consumedAtPass = message.consumedAtPass)
            })
        }.distinctUntilChanged()
        val liveMessageId = state.generationSnapshot.map { snapshot ->
            snapshot.streamingMessage?.takeUnless { it.status in
                setOf(MessageStatus.SUCCESS, MessageStatus.STOPPED, MessageStatus.ERROR) }?.id
        }.distinctUntilChanged()
        val pathIds = MutableStateFlow<Set<String>>(emptySet())
        val searchIds = MutableStateFlow<List<String>>(emptyList())
        launch {
            combine(stubs, selectedChildren, pathSnapshots) { all, selected, snapshot ->
                val path = withContext(projectionDispatcher) {
                    ConversationUiState.resolvePath(all, snapshot.streamingMessage, selected)
                }
                // Row commands resolve the phone's generation boundary inside the path this browser shows.
                visiblePath.value = path
                val branches = com.newoether.agora.model.RunUiProjection.project(path, all)
                WebSyncEvent.Path(
                    conversationId = id,
                    messages = path.map { it.toWebPathEntry(branches[it.id]) },
                    generating = snapshot.isGenerating,
                    seq = seq,
                )
            }
                .distinctUntilChanged()
                .collect { event ->
                    // The row set and the generating flag are what move the priced context, so this
                    // connection re-prices here instead of on every streamed character.
                    contextRevision.value += 1
                    pathIds.value = event.messages.mapTo(mutableSetOf()) { it.id }
                    searchIds.value = event.messages.filter {
                        (it.participant == "USER" || it.participant == "MODEL") &&
                            !it.id.startsWith(Constants.TOOL_MSG_PREFIX) && !it.id.startsWith(Constants.RESULT_MSG_PREFIX) &&
                            !it.id.startsWith(Constants.COMPACT_MSG_PREFIX)
                    }.map { it.id }
                    outbound.send(event)
                }
        }
        launch {
            // The frame this browser holds for the in-flight message; later frames of the same
            // message travel as patches against it, so a long reply is not resent whole per snapshot.
            var sentFrame: JsonObject? = null
            state.generationSnapshot
                .map { it.streamingMessage }
                .distinctUntilChanged()
                .combine(display) { message, context -> message to context }
                .mapLatest { (message, context) ->
                    message?.let { project(it, isStreaming = true, context) }
                }
                .collect { message ->
                    val frame = message?.let { json.encodeToJsonElement(WebMessage.serializer(), it).jsonObject }
                    val base = sentFrame
                    if (frame != null && base != null && base["id"] == frame["id"]) {
                        val patch = webJsonPatch(base, frame) ?: return@collect
                        outbound.send(WebSyncEvent.StreamingPatch(id, message.id, patch, seq))
                    } else {
                        outbound.send(WebSyncEvent.Streaming(id, message, seq))
                    }
                    sentFrame = frame
                }
        }
        launch { servePayloads(id, seq, watched, pathIds, liveMessageId, display, outbound) }
        launch(projectionDispatcher) {
            serveConversationSearch(
                conversationId = id, seq = seq, connectionId = connectionId,
                searchIds = searchIds, query = query, customProviders = customProviders,
                payloadRevision = payloadRevision,
                streamingMessage = state.generationSnapshot.map { it.streamingMessage },
                loadPage = { page, providers -> hydration.loadMessages(id, page) { it.forDisplay(providers) } },
                send = { outbound.send(it) },
            )
        }
    }

    /** One Room observer per bounded page batch, with unchanged rows suppressed before sending. */
    private suspend fun servePayloads(
        conversationId: String, seq: Long,
        watched: StateFlow<Set<String>>,
        pathIds: StateFlow<Set<String>>,
        liveMessageId: Flow<String?>,
        display: Flow<WebDisplayContext>,
        outbound: SendChannel<WebSyncEvent>,
    ) = coroutineScope {
        val jobs = mutableMapOf<List<String>, Job>()
        val previous = java.util.concurrent.ConcurrentHashMap<String, Pair<ChatMessage, WebDisplayContext>>()
        combine(watched, pathIds, liveMessageId) { ids, path, live ->
            (ids intersect path) - setOfNotNull(live)
        }.distinctUntilChanged().collect { selected ->
            // Growing a watch must not regroup existing batches or replay their initial bodies.
            jobs.keys.filter { batch -> batch.any { it !in selected } }.forEach { batch ->
                jobs.remove(batch)?.cancelAndJoin()
            }
            previous.keys.retainAll(selected)
            val subscribed = jobs.keys.flatten().toSet()
            (selected - subscribed).sorted().chunked(MAX_WATCHED).forEach { messageIds ->
                jobs[messageIds] = launch {
                    hydration.observeMessages(conversationId, messageIds) { it.forDisplay(customProviders.value) }
                        .combine(display) { messages, context -> messages to context }
                        .collect { (messages, context) ->
                            for (message in messages) {
                                if (previous[message.id] != (message to context)) {
                                    outbound.send(WebSyncEvent.Payload(
                                        conversationId, project(message, isStreaming = false, context), seq,
                                    ))
                                    previous[message.id] = message to context
                                }
                            }
                        }
                }
            }
        }
    }

    private suspend fun project(
        message: ChatMessage,
        isStreaming: Boolean,
        display: WebDisplayContext,
    ): WebMessage = withContext(projectionDispatcher) {
        val providers = customProviders.value
        val shown = message.forDisplay(providers)
        // MessageInfoDialog: modelDisplayName(modelName, aliases, providers, modelProviderNameShown(...)).
        val modelDisplay = message.modelName?.let {
            com.newoether.agora.data.modelDisplayName(it, display.modelAliases, providers, modelProviderNameShown(it, display.modelProviderNames))
        }
        shown.toWeb(webPresentation(shown, isStreaming, display), modelDisplay)
    }

    companion object {
        private const val TAG = "WebUiSync"
        const val COMMAND_OPEN = "open"
        const val COMMAND_WATCH = "watch"
        const val COMMAND_SEND = "send"
        const val COMMAND_STOP = "stop"
        const val COMMAND_DRAFT = "draft"
        const val COMMAND_CANCEL_WAITING = "cancel_waiting"
        const val COMMAND_MODEL = "model"
        const val COMMAND_REMOVE_QUEUED = "remove_queued"
        const val COMMAND_SEND_QUEUED = "send_queued"
        const val DRAWER_PAGE_SIZE = 80

        /** Maximum rows in one selected-page Room subscription batch, not a page-size limit. */
        const val MAX_WATCHED = 48

        internal val json = Json {
            ignoreUnknownKeys = true
            explicitNulls = false
            classDiscriminator = "type"
        }

        /** Same decoding as the app's assembler: the key `"null"` is the root. */
        internal fun decodeSelectedChildren(raw: String?): Map<String?, String> =
            raw?.let {
                runCatching {
                    json.decodeFromString<Map<String, String>>(it)
                        .mapKeys { (key, _) -> if (key == "null") null else key }
                }.getOrNull()
            }.orEmpty()
    }
}
