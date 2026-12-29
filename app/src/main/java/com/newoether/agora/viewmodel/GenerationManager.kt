package com.newoether.agora.viewmodel

import android.app.Application
import android.os.SystemClock
import com.newoether.agora.util.DebugLog
import com.newoether.agora.api.LlmProvider
import com.newoether.agora.api.StreamEvent
import com.newoether.agora.data.CustomProviderConfig
import com.newoether.agora.data.MemoryManager
import com.newoether.agora.data.SkillManager
import com.newoether.agora.data.replaceCustomProviderIdsForDisplay

import com.newoether.agora.data.local.MessageEntity
import com.newoether.agora.model.ChatMessage
import com.newoether.agora.model.MessageSegment
import com.newoether.agora.model.MessageStatus
import com.newoether.agora.model.Participant
import com.newoether.agora.model.RunEffectIdentity
import com.newoether.agora.model.ToolCallData
import com.newoether.agora.R
import com.newoether.agora.service.AgoraForegroundService
import com.newoether.agora.service.AppForegroundTracker
import com.newoether.agora.speech.VoiceCallService
import com.newoether.agora.api.util.tokens.FixedContextComposition
import com.newoether.agora.tool.ScopedToolProvider
import com.newoether.agora.util.Constants
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

/** Preserve-Context Compact refuses tool rounds without persisting them; bound the retries. */
internal const val MAX_REFUSED_TOOL_ROUNDS = 4

class GenerationManager(
    private val app: Application,
    private val conversations: com.newoether.agora.data.repository.ConversationRepository,
    private val memoryManager: MemoryManager,
    private val skillManager: SkillManager,
    private val context: android.content.Context,
    private val sandboxFactory: com.newoether.agora.sandbox.SandboxManagerFactory? = null,
    additionalToolProviders: List<ScopedToolProvider<*>> = emptyList(),
    private val customProviders: () -> List<CustomProviderConfig> = { emptyList() },
    private val notificationOptions: () -> com.newoether.agora.data.NotificationOptions = { com.newoether.agora.data.NotificationOptions() },
    generatingConversationIds: () -> Set<String> = { emptySet() },
) {
    var onMessagePersisted: ((messageId: String, text: String) -> Unit)? = null

    /** User-confirmation gate for remote shell mutations. Set by the ViewModel.
     *  Returns true to proceed, false to deny. */
    var onConfirmShellCommand: (suspend (
        server: String,
        summary: String,
        conversationId: String?,
        detail: ShellActionDetail?,
        description: String,
    ) -> Boolean)? = null

    private val toolExecutor = GenerationToolExecutor.createDefault(
        app = app,
        conversations = conversations,
        memoryManager = memoryManager,
        skillManager = skillManager,
        sandboxFactory = sandboxFactory,
        additionalProviders = additionalToolProviders,
        generatingConversationIds = generatingConversationIds,
        confirmShellCommand = { server, summary, conversationId, detail, description ->
            onConfirmShellCommand?.invoke(server, summary, conversationId, detail, description) ?: true
        },
    )
    private val contextAccounting = GenerationContextAccounting(toolExecutor)
    private val providerPassEffects = ProviderPassEffectExecutor()
    private val toolBatchEffects = GenerationToolBatchEffectExecutor(toolExecutor)
    private val toolRoundBuilder = GenerationToolRoundBuilder()
    private val runFinalizationExecutor = GenerationRunFinalizationExecutor(conversations)
    private val apiPathBuilder = GenerationApiPathBuilder(
        conversations = conversations,
        appContext = context,
        generationErrorFormatter = { raw ->
            normalizePersistedGenerationErrorText(context, raw)
        },
        toolDefinitions = toolExecutor,
    )
    private val completionEffects = GenerationCompletionEffectsExecutor(
        isAppInForeground = { AppForegroundTracker.isInForeground },
        notify = ::showTerminalNotification,
        isVoiceCallActive = { VoiceCallService.isCallActive },
    )

    /** Semantic message search — delegates to the RAG tool provider, which owns the
     *  embedding-search logic. Kept here as the entry point used by ChatViewModel's
     *  in-app conversation search. */
    internal suspend fun semanticSearch(query: String, limit: Int, ctx: SemanticSearchInput): List<Pair<MessageEntity, Float>> =
        toolExecutor.semanticSearch(query, limit, ctx)

    internal fun showTerminalNotification(
        text: String,
        conversationId: String,
        status: MessageStatus,
    ) {
        val category = com.newoether.agora.service.NotificationOrigins.category(conversationId)
        if (!notificationOptions()[category]) return
        AgoraForegroundService.showTerminalNotification(
            category = category,
            context = app,
            responseText = replaceCustomProviderIdsForDisplay(text, customProviders()),
            conversationId = conversationId,
            isError = status == MessageStatus.ERROR,
        )
    }

    internal fun fixedContextTokenCost(config: GenerationConfig, context: ToolAdmission): Int =
        contextAccounting.fixedContextTokenCost(config, context)

    internal fun fixedContextComposition(
        config: GenerationConfig,
        context: ToolAdmission,
    ): FixedContextComposition = contextAccounting.fixedContextComposition(config, context)

    internal fun includesAssistantReasoning(config: GenerationConfig, context: ToolAdmission): Boolean =
        contextAccounting.includesAssistantReasoning(config, context)

    /** Session tool selector data; [probe] is explained at [SessionToolCatalog.build]. */
    internal fun sessionToolCatalog(config: GenerationConfig, context: ToolAdmission, probe: ToolAdmission = context) =
        SessionToolCatalog.build(
            modelId = config.modelId,
            context = context,
            definitionsByGroup = toolExecutor.sessionToolGroups(probe, config.lowContextModeEnabled),
            lowContextMode = config.lowContextModeEnabled,
            probe = probe,
        )

    internal suspend fun resolvedFixedContextTokenCost(config: GenerationConfig, context: ToolAdmission): Int =
        contextAccounting.resolvedFixedContextTokenCost(config, context)

    internal suspend fun buildApiPath(request: GenerationApiPathRequest): GenerationApiPath =
        apiPathBuilder.build(request)

    internal suspend fun generate(
        conversationId: String,
        modelMessageId: String,
        startTime: Long,
        modelName: String,
        runId: String,
        pass: Int,
        ownerToken: Long,
        config: GenerationConfig,
        ctx: ToolAdmission,
        imageTranscription: ImageTranscription,
        managedExternally: Boolean,
        providerInstances: Map<String, LlmProvider>,
        generationJob: kotlinx.coroutines.Job?,
        callbacks: GenerationCallbacks,
        streamScope: StreamScope? = null,
        requestTrace: com.newoether.agora.api.HttpClient.RequestTrace? = null,
    ): GenerationExecutionResult =
        com.newoether.agora.api.HttpClient.withStreamScope(streamScope, requestTrace) {
        // The coroutine-local StreamScope keeps cancellation private to this generation.
        // Destructure into locals so the body below reads exactly as before.
        val (onStreamUpdate, onLoadingChange, onStreamClear, isLatestPersist) = callbacks

        val foregroundLease = GenerationForegroundLease { AgoraForegroundService.release(modelMessageId) }
        // Set when this Run reaches a tool-round boundary with guidance waiting for a fresh Run.
        var endedAtGuidanceBoundary = false
        var endedForFollowUp = false
        var followUpParentMessageId: String? = null
        val output = GenerationOutputAccumulator(toolExecutor, config.providerName)
        var parentId: String? = null
        var modelRunSequence = -1L
        var toolPath = emptyList<ChatMessage>()
        val transcriptionManager = TranscriptionManager(providerInstances, conversations, context, config.retries)
        val transcriptionExecution =
            GenerationTranscriptionStage(transcriptionManager).newExecution()
        val checkpoints = StreamingMessageCheckpoints(
            scope = CoroutineScope(currentCoroutineContext()),
            isLatestPersist = isLatestPersist,
            persist = { message ->
                conversations.updateStreamingMessageCheckpoint(message)
            },
            onFailure = { error ->
                DebugLog.e("AgoraVM", "Failed to persist streaming checkpoint", error)
            },
        )
        var terminalPersisted = false
        var terminalConversationVisible: Boolean? = null
        var terminalOutputText = ""

        fun projectOutput(message: ChatMessage): ChatMessage =
            message.withBoundedOutputTextTransform(callbacks.transformFinalText)

        fun adoptIncompleteTranscriptionSnapshot() {
            transcriptionExecution.incompleteSnapshot()?.let { snapshot ->
                output.totalText.clear()
                output.totalText.append(snapshot.text)
                output.totalThoughts = snapshot.thoughts.orEmpty()
                output.totalThoughtTitle = snapshot.thoughtTitle
                output.totalTokenCount = snapshot.tokenCount
                output.totalTokenUsage = snapshot.tokenUsage
                output.thoughtTiming.adoptTotalDuration(snapshot.thoughtTimeMs)
                output.generatedImages.clear()
                output.generatedImages.addAll(snapshot.images)
                output.toolOverlay.replaceAll(snapshot.segments.orEmpty())
            }
        }

        try {
            val provider = requireRegisteredProvider(providerInstances, config.providerName)
            onLoadingChange(true)
            // Slot ownership (generating flag / active set) is claimed synchronously by the
            // controller before this coroutine runs — GenerationManager no longer touches it.
            com.newoether.agora.util.CrashReporter.note("generate")
            output.thinkingPlaceholder = context.getString(R.string.thinking_ellipsis)
            val placeholder = checkNotNull(conversations.getMessage(modelMessageId)) {
                "Generation placeholder $modelMessageId does not exist"
            }
            check(placeholder.runId == runId) {
                "Generation placeholder $modelMessageId is not owned by Run $runId"
            }
            check(conversations.getRun(runId)?.currentPass == pass) {
                "Generation pass $pass is not current for Run $runId"
            }
            modelRunSequence = placeholder.runSequence
            parentId = placeholder.parentId
            requestTrace?.mark("generation_state_ready")
            foregroundLease.acquire(managedExternally) {
                AgoraForegroundService.acquire(app, modelMessageId, conversationId)
            }

            // Stage 1: Image Transcription
            val transcription = transcriptionExecution.execute(
                request = GenerationTranscriptionStageRequest(
                    conversationId = conversationId,
                    runId = runId,
                    pass = pass,
                    parentId = parentId,
                    context = imageTranscription,
                    generationJob = generationJob,
                    modelMessageId = modelMessageId,
                    startTime = startTime,
                ),
                onSnapshot = { snapshot, forceCheckpoint ->
                    val projected = projectOutput(snapshot)
                    onStreamUpdate(projected)
                    checkpoints.persist(projected, forceCheckpoint)
                },
            )
            if (transcription.segments.isNotEmpty()) {
                output.toolOverlay.prependAll(transcription.segments)
            }
            if (transcription.error != null) {
                output.generationErrorMessage = transcription.error
                output.currentStatus = MessageStatus.ERROR
            }

            if (output.currentStatus != MessageStatus.ERROR) {
            val (currentPath, rawProviderConfig) = apiPathBuilder.buildInitial(runId, pass,
                GenerationApiPathRequest(
                    parentId = parentId,
                    conversationId = conversationId,
                    config = config,
                    context = ctx,
                        imageTranscriptionEnabled = imageTranscription.imageTranscriptionEnabled,
                ),
            )
            requestTrace?.mark(
                "api_path_ready",
                "messages=${currentPath.size} tools=${rawProviderConfig.tools.orEmpty().size}",
            )
            val providerConfig = rawProviderConfig
            // The API-only invocation is part of the raw path so tool continuations (refused
            // rounds of a Preserve-Context Compact) keep it before their tool rows.
            val dispatchPath = config.initialUserPrompt?.takeIf(String::isNotBlank)
                ?.let { prompt -> currentPath + initialUserMessage(currentPath.lastOrNull(), prompt) }
                ?: currentPath
            val rejectToolCalls = config.rejectToolCalls

            var toolCallData: ToolCallData? = null
            var toolCallDataList: List<ToolCallData> = emptyList()
            val roundToolSegments = mutableListOf<MessageSegment>()
            val completedToolCalls = linkedMapOf<String, StreamEvent.ToolCallRequest>()
            var toolRoundSegmentCursor = 0
            var providerRequestOrdinal = 0
            val toolRoundEffects = ToolRoundEffectCoordinator(callbacks)

            val uiUpdateGate = StreamingUiUpdateGate()
            var firstUiPublishPending = true

            fun modelMessage() = ChatMessage(
                id = modelMessageId, parentId = parentId,
                text = output.totalText.toString(), thoughts = output.totalThoughts.ifBlank { null },
                thoughtTitle = output.totalThoughtTitle, tokenCount = output.totalTokenCount,
                tokenUsage = output.totalTokenUsage,
                status = output.currentStatus, participant = Participant.MODEL,
                timestamp = startTime, thoughtTimeMs = output.thoughtTiming.totalDurationMs,
                modelName = modelName, toolCall = toolCallData,
                images = output.generatedImages.toList(),
                segments = buildLiveSegments(
                    output.toolOverlay.snapshot(),
                    output.currentAnswerBuf,
                    output.currentThoughtBuf,
                    output.currentThoughtSignature,
                    output.currentThoughtSignatureProvider,
                    output.thoughtTiming.liveDurationMs(),
                    output.generationErrorMessage,
                    output.generationErrorCode,
                    answerDeltas = output.currentAnswerDeltas,
                    // Sampled right after liveDurationMs(): the UI resumes this timer from the
                    // generation clock instead of restarting it on every recomposition.
                    thoughtDurationSampledAtElapsedRealtimeMs = SystemClock.elapsedRealtime()
                        .takeIf { output.thoughtTiming.isRunning },
                ),
                retryText = output.retryText,
                runId = runId,
                runSequence = modelRunSequence,
            )

            suspend fun publishStreamUpdate(forceCheckpoint: Boolean = false) {
                val snapshot = projectOutput(modelMessage())
                onStreamUpdate(snapshot)
                if (firstUiPublishPending) {
                    firstUiPublishPending = false
                    requestTrace?.mark("first_ui_publish")
                }
                checkpoints.persist(snapshot, force = forceCheckpoint)
            }

            suspend fun executeAcceptedToolBatch() {
                if (completedToolCalls.isEmpty()) return
                val batchEffect = toolRoundEffects.requireBatchEffect()
                val calls = completedToolCalls.values.toList()
                completedToolCalls.clear()
                output.currentStatus = MessageStatus.TOOL_CALLING
                val outcome = toolBatchEffects.execute(
                    request = AuthorizedToolBatchRequest(
                        effect = batchEffect,
                        calls = calls,
                        context = ctx,
                        childAdmission = ChildAdmission(ctx, imageTranscription),
                        conversationId = conversationId,
                        authorizedToolNames = providerConfig.tools.orEmpty()
                            .mapTo(linkedSetOf()) { it.function.name },
                        rejectionText = COMPACT_TOOL_CALL_REJECTED.takeIf { rejectToolCalls },
                        // file_view_image results reuse this generation's transcription flow when
                        // image transcription is enabled for the current model.
                        toolImageTranscriber =
                            if (
                                imageTranscription.imageTranscriptionEnabled &&
                                imageTranscription.transcriptionModelId.isNotBlank()
                            ) {
                                { image, onProgress ->
                                    transcriptionManager.describeImageWithProgress(
                                        image = image,
                                        ctx = imageTranscription,
                                        generationJob = generationJob,
                                        conversationId = conversationId,
                                        runId = runId,
                                        pass = pass,
                                        modelMessageId = modelMessageId,
                                        onProgress = onProgress,
                                    )
                                }
                            } else {
                                null
                            },
                    ),
                    overlay = output.toolOverlay,
                    callbacks = ToolBatchProgressCallbacks(
                        publish = ::publishStreamUpdate,
                        onPublishedAt = uiUpdateGate::recordPublished,
                    ),
                )
                check(outcome.identity == batchEffect.identity)
                roundToolSegments.addAll(outcome.segments)
                toolCallData = outcome.calls.firstOrNull()
                toolCallDataList = outcome.calls
                toolRoundEffects.completeBatch(batchEffect.identity)
                output.currentStatus = MessageStatus.SENDING
                publishStreamUpdate(forceCheckpoint = true)
                uiUpdateGate.recordPublished(System.currentTimeMillis())
            }

            suspend fun collectProviderRequest(
                messages: List<ChatMessage>,
                onFirstEvent: (() -> Unit)? = null,
            ): ProviderPassOutcome {
                val providerAnswerStart = output.totalText.length
                output.beginProviderRequest()
                var providerResponded = false
                val providerRequestIndex = providerRequestOrdinal++
                val providerRequestTrace = if (providerRequestIndex == 0) {
                    requestTrace
                } else {
                    requestTrace?.child(
                        requestKind = "tool_continuation",
                        requestIdSuffix = "provider-$providerRequestIndex",
                    )
                }
                val proposedIdentity = RunEffectIdentity(
                    conversationId = conversationId,
                    ownerToken = ownerToken,
                    runId = runId,
                    pass = pass,
                    effectId = "provider-$pass-$providerRequestIndex",
                )
                try {
                    return providerPassEffects.execute(
                        request = ProviderPassExecutionRequest(
                            proposedIdentity = proposedIdentity,
                            provider = provider,
                            messages = messages,
                            config = providerConfig,
                            requestTrace = providerRequestTrace,
                        ),
                        callbacks = ProviderPassExecutionCallbacks(
                            requestEffect = callbacks.onProviderPassRequested,
                            returnConsumerFailure = { identity, result ->
                                callbacks.onProviderPassCompleted(identity, result)
                            },
                            onFirstEvent = onFirstEvent,
                            onEvent = { event ->
                                providerResponded = true
                                output.handleStreamEvent(
                                    event = event,
                                    providerAnswerStart = providerAnswerStart,
                                    provider = provider,
                                    context = context,
                                    completedToolCalls = completedToolCalls,
                                    uiUpdateGate = uiUpdateGate,
                                    publishStreamUpdate = ::publishStreamUpdate,
                                    publishRetrySnapshot = {
                                        val projected = projectOutput(modelMessage())
                                        onStreamUpdate(projected)
                                        if (event is StreamEvent.Retrying &&
                                            (event.resetCurrentAttempt || event.error != null)
                                        ) {
                                            checkpoints.persist(projected, force = true)
                                        }
                                    },
                                )
                            },
                        ),
                    )
                } finally {
                    val requestUsage = output.tokenUsageAccumulator.finishRequest()
                    // A request the provider never answered is not counted as usage.
                    if (providerResponded) {
                        com.newoether.agora.data.UsageRecorder.record(
                            provider = config.providerName,
                            model = modelName,
                            usage = requestUsage,
                            conversationId = conversationId,
                        )
                    }
                    output.totalTokenUsage = output.tokenUsageAccumulator.snapshot()
                    output.totalTokenCount = output.totalTokenUsage?.totalTokenCount ?: output.totalTokenCount
                }
            }

            suspend fun acceptProviderPass(outcome: ProviderPassOutcome) {
                val result = outcome.resultType()
                callbacks.onProviderPassCompleted(outcome.identity, result)
                    ?.takeIf { it.identity == outcome.identity && it.result == result }
                    ?: throw CancellationException(
                        "Provider pass ${outcome.identity.effectId} outcome is no longer current",
                    )
                when (outcome) {
                    is ProviderPassOutcome.CompletedText -> Unit
                    is ProviderPassOutcome.CompletedToolCalls -> {
                        check(completedToolCalls.isEmpty()) {
                            "A Provider pass cannot overlap an unconsumed tool batch"
                        }
                        toolRoundEffects.acceptValidatedBatch(outcome.identity)
                        outcome.calls.forEach { call ->
                            completedToolCalls[call.streamKey] = call
                        }
                    }
                    is ProviderPassOutcome.Truncated,
                    is ProviderPassOutcome.Failed,
                    -> check(output.currentStatus == MessageStatus.ERROR) {
                        "A failed Provider pass must publish its error before closing"
                    }
                    is ProviderPassOutcome.Cancelled -> throw CancellationException(
                        "Provider pass ${outcome.identity.effectId} was cancelled",
                    )
                }
            }

            val apiPath = if (providerConfig.requestResolver != null) {
                dispatchPath
            } else {
                projectGenerationInputMessages(
                    messages = dispatchPath,
                    includeImages = providerConfig.includeImages,
                    userPrepend = config.userPrepend,
                    userPostpend = config.userPostpend,
                    assistantPrepend = config.assistantPrepend,
                    assistantPostpend = config.assistantPostpend,
                    phoneMaxScreenshots = config.phoneMaxScreenshots,
                )
            }
            requestTrace?.mark("provider_dispatch")
            acceptProviderPass(collectProviderRequest(apiPath) {
                requestTrace?.mark("first_semantic_event")
            })
            output.thoughtTiming.finishCurrent()
            output.currentStatus = statusAfterThoughtPhaseFinished(output.currentStatus)
            if (output.currentStatus != MessageStatus.ERROR) executeAcceptedToolBatch()
            // Publish the final in-memory snapshot without waiting for another Room round trip.
            // The terminal transaction below persists this exact state after fencing the
            // checkpoint writer, while genuine tool lifecycle boundaries remain forced.
            if (generationJob?.isCancelled != true) {
                publishStreamUpdate()
            }

            // Multi-tool loop
            var toolRound = 0
            toolPath = dispatchPath

            while (toolCallDataList.isNotEmpty() && output.currentStatus != MessageStatus.ERROR && currentCoroutineContext().isActive) {
                toolRound++
                val roundToolList = roundToolSegments.toList()
                roundToolSegments.clear()
                val thoughtSegs = toolRoundThoughtSegments(
                    segments = output.toolOverlay.contentSnapshot(),
                    fromIndex = toolRoundSegmentCursor,
                )
                val txedSegments = if (thoughtSegs.isNotEmpty()) thoughtSegs + roundToolList else roundToolList
                toolRoundSegmentCursor = output.toolOverlay.size
                val prevLastId = if (toolRound == 1) modelMessageId else toolPath.lastOrNull()?.id
                val tcds = toolCallDataList
                val round = toolRoundBuilder.build(
                    previousMessageId = prevLastId,
                    conversationId = conversationId,
                    runId = runId,
                    modelName = modelName,
                    providerName = provider.name,
                    calls = tcds,
                    completedSegments = txedSegments,
                )
                toolPath = toolPath + round.pathMessages
                toolRoundEffects.commitRound { commitIdentity ->
                    // Refused rounds stay in memory: they are protocol filler for this request
                    // only and must never become history after the Compact boundary.
                    if (!rejectToolCalls) {
                        conversations.appendToolRoundToRun(
                            messages = round.entities,
                            expectedPass = commitIdentity.pass,
                        )
                    }
                }
                if (!rejectToolCalls) {
                    // A refused round never reaches Room, so its id must never be stamped onto a
                    // segment: the compact message persists those segments, and a dangling
                    // reference breaks tool-round resolution on the next cold start.
                    output.toolOverlay.markCommittedRound(
                        tcds.mapTo(linkedSetOf()) { call ->
                            checkNotNull(call.toolCallId) {
                                "Committed tool call is missing its provider call id"
                            }
                        },
                        toolRoundId = round.entities.first().id,
                    )
                }
                publishStreamUpdate(forceCheckpoint = true)
                uiUpdateGate.recordPublished(System.currentTimeMillis())
                // A terminal Conch job may be deleted only after the complete tool result is
                // durable. ACK is best-effort and cannot influence the already-authorized
                // continuation; Conch's bounded retention remains the failure fallback.
                if (rejectToolCalls) {
                    // toolPath already holds this request's history plus the refused round.
                    toolCallData = null
                    toolCallDataList = emptyList()
                    if (toolRound >= MAX_REFUSED_TOOL_ROUNDS) break
                } else {
                toolExecutor.acknowledgeCommittedShellJobs(tcds, ctx)
                val boundaryDecision = callbacks.onToolRoundPersisted()
                if (boundaryDecision is ToolRoundBoundaryDecision.CompleteForFollowUp) {
                    endedForFollowUp = true
                    followUpParentMessageId = round.lastResultId
                }
                val boundaryParentId = round.lastResultId
                toolPath = apiPathBuilder.build(
                    GenerationApiPathRequest(
                        parentId = boundaryParentId,
                        conversationId = conversationId,
                        config = config,
                        context = ctx,
                        imageTranscriptionEnabled = imageTranscription.imageTranscriptionEnabled,
                    ),
                ).messages

                toolCallData = null
                toolCallDataList = emptyList()

                if (endedForFollowUp) break

                // A send queued mid-generation starts a fresh Run at this round boundary.
                // Its committed tool/results stay in history; the drain persists separate FIFO
                // messages in one fresh Run that continues from those durable results.
                if (callbacks.hasQueuedSends()) {
                    endedAtGuidanceBoundary = true
                    break
                }
                }

                uiUpdateGate.reset()

                val apiToolPath = if (providerConfig.requestResolver != null) {
                    toolPath
                } else {
                    projectGenerationInputMessages(
                        messages = toolPath,
                        includeImages = providerConfig.includeImages,
                        userPrepend = config.userPrepend,
                        userPostpend = config.userPostpend,
                        assistantPrepend = config.assistantPrepend,
                        assistantPostpend = config.assistantPostpend,
                        phoneMaxScreenshots = config.phoneMaxScreenshots,
                    )
                }
                acceptProviderPass(collectProviderRequest(apiToolPath))
                output.thoughtTiming.finishCurrent()
                output.currentStatus = statusAfterThoughtPhaseFinished(output.currentStatus)
                if (output.currentStatus != MessageStatus.ERROR) executeAcceptedToolBatch()
                // Publish the round's final UI state immediately. The next loop boundary or the
                // terminal transaction supplies durability, so blocking here would only duplicate
                // I/O and visibly delay the transition out of generating.
                publishStreamUpdate()
            }

            if (!currentCoroutineContext().isActive) {
                output.currentStatus = MessageStatus.STOPPED
            }

            if (output.currentStatus != MessageStatus.ERROR) {
                // A queue-steered interruption is a SUCCESSFUL turn even with no answer text —
                // its value is the persisted tool activity.
                output.currentStatus = if (
                    output.totalText.isNotEmpty() ||
                    output.totalThoughts.isNotEmpty() ||
                    endedAtGuidanceBoundary ||
                    endedForFollowUp
                ) {
                    MessageStatus.SUCCESS
                } else MessageStatus.ERROR
            }
            output.generationErrorMessage = terminalGenerationErrorMessage(
                status = output.currentStatus,
                currentError = output.generationErrorMessage,
                fallbackError = context.getString(R.string.failed_to_generate),
            )
            if (generationJob?.isCancelled == true && output.currentStatus != MessageStatus.ERROR) {
                output.currentStatus = MessageStatus.STOPPED
            }
            } // else { // called buildApiPath when output.currentStatus == ERROR
        } catch (e: CancellationException) {
            // transcribe() owns its mutable segment list until it returns. If cancellation lands
            // mid-transcription, copy the latest durable/UI snapshot into the terminal accumulator
            // so the final upsert does not overwrite that checkpoint with empty content.
            adoptIncompleteTranscriptionSnapshot()
            output.toolOverlay.stopIncompleteTools()
            output.currentStatus = MessageStatus.STOPPED
            throw e
        } catch (e: Exception) {
            adoptIncompleteTranscriptionSnapshot()
            val isCancelled = generationJob?.isCancelled == true
            output.currentStatus = if (isCancelled) MessageStatus.STOPPED else MessageStatus.ERROR
            if (!isCancelled) {
                output.generationErrorMessage =
                    "Error: ${e.localizedMessage?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName}"
            }
        } finally {
            foregroundLease.use {
                // Fence the asynchronous checkpoint lane before any terminal transaction. Without
                // this join, an older SENDING snapshot could finish after SUCCESS/STOPPED and revive
                // the exact UI state the terminal write just closed.
                withContext(NonCancellable) {
                    checkpoints.close()
                }
                // The mailbox, rather than a mutable token check in this finally block, chooses the
                // one terminal effect that may write Room. A concurrent Stop wins by entering
                // Stopping first; a natural completion wins by entering Finalizing first.
                withContext(NonCancellable) {
                    try {
                        val conversationExists = conversations.getConversation(conversationId) != null
                        if (conversationExists) {
                            output.thoughtTiming.finishCurrent()
                            // Bound the row's toolCallJson aggregate (#51) and the unbounded answer
                            // text column — together they can exceed the 2MB CursorWindow otherwise.
                            val generatedMessage = GenerationFinalSnapshot(
                                messageId = modelMessageId,
                                parentId = parentId,
                                text = output.totalText.toString(),
                                images = output.generatedImages.toList(),
                                thoughts = output.totalThoughts,
                                thoughtTitle = output.totalThoughtTitle,
                                tokenCount = output.totalTokenCount,
                                tokenUsage = output.totalTokenUsage,
                                status = output.currentStatus,
                                timestamp = startTime,
                                thoughtTimeMs = output.thoughtTiming.totalDurationMs,
                                modelName = modelName,
                                flushedSegments = output.toolOverlay.snapshot(),
                                answerBuffer = output.currentAnswerBuf.toString(),
                                thoughtBuffer = output.currentThoughtBuf.toString(),
                                thoughtSignature = output.currentThoughtSignature,
                                thoughtSignatureProvider = output.currentThoughtSignatureProvider,
                                thoughtDurationMs = output.thoughtTiming.currentDurationMs.takeIf { it > 0L },
                                errorMessage = output.generationErrorMessage,
                                errorCode = output.generationErrorCode,
                                runId = runId,
                                runSequence = modelRunSequence,
                                answerDeltas = output.currentAnswerDeltas.toList(),
                            ).toMessage()
                            val finalMessage = projectOutput(generatedMessage)
                            terminalOutputText = finalMessage.text
                            terminalConversationVisible = callbacks.isConversationVisible?.invoke()
                            val terminalDisposition = generationTerminalDisposition(
                                messageStatus = output.currentStatus,
                                hasPendingGuidance =
                                    callbacks.hasQueuedSends() || callbacks.hasPendingContinuation ||
                                        endedAtGuidanceBoundary || endedForFollowUp,
                                conversationVisible = terminalConversationVisible,
                            )
                            val finalizationIdentity = RunEffectIdentity(
                                conversationId = conversationId,
                                ownerToken = ownerToken,
                                runId = runId,
                                pass = pass,
                                effectId = "finalize-$runId-$pass",
                            )
                            val outcome = runFinalizationExecutor.execute(
                                request = GenerationRunFinalizationRequest(
                                    identity = finalizationIdentity,
                                    message = finalMessage,
                                    status = terminalDisposition.runStatus,
                                    reason = terminalDisposition.endReason,
                                    markConversationUnread = terminalDisposition.markConversationUnread,
                                ),
                                callbacks = callbacks.runFinalizationCallbacks(),
                            )
                            if (outcome is GenerationRunFinalizationOutcome.Settled) {
                                terminalPersisted = outcome.terminalPersisted
                                // Keep the exact final snapshot as the overlay even when Room failed.
                                // It remains non-authoritative, but gives a later explicit Stop the
                                // complete content to persist instead of an older SENDING checkpoint.
                                onStreamUpdate(finalMessage)
                                if (!terminalPersisted) {
                                    val failure =
                                        (outcome.durableResult as? RunFinalizationEffectCoordinator.Result.Failed)
                                            ?.lastFailure
                                    val message =
                                        "Terminal generation effect failed after ${outcome.durableResult.attempts} attempts: " +
                                            "message=$modelMessageId run=$runId status=${output.currentStatus}"
                                    if (failure != null) DebugLog.e("AgoraVM", message, failure)
                                    else DebugLog.e("AgoraVM", message)
                                }
                            }
                        }
                    } catch (e: Exception) {
                        DebugLog.e("AgoraVM", "Failed to execute terminal generation effect", e)
                        throw e
                    }
                }
                completionEffects.execute(
                    request = GenerationCompletionEffectsRequest(
                        terminalPersisted = terminalPersisted,
                        status = output.currentStatus,
                        text = terminalOutputText,
                        notificationText = if (output.currentStatus == MessageStatus.ERROR) {
                            output.generationErrorMessage.orEmpty()
                        } else {
                            terminalOutputText
                        },
                        conversationId = conversationId,
                        modelMessageId = modelMessageId,
                        foregroundLease = foregroundLease,
                        isContextCompact = modelMessageId.startsWith(Constants.COMPACT_MSG_PREFIX),
                        conversationVisible = terminalConversationVisible,
                        hasPendingContinuation = endedForFollowUp || callbacks.hasPendingContinuation,
                    ),
                    callbacks = callbacks.completionEffectsCallbacks(onMessagePersisted),
                )
            }
        }
        GenerationExecutionResult(
            followUpParentMessageId = followUpParentMessageId,
        )
    }
}
