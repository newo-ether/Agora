package com.newoether.agora.viewmodel

import com.newoether.agora.api.LlmProvider
import com.newoether.agora.api.ProviderConfig
import com.newoether.agora.api.StreamEvent
import com.newoether.agora.model.ChatMessage
import com.newoether.agora.model.MessageSegment
import com.newoether.agora.model.MessageStatus
import com.newoether.agora.model.RunEffectIdentity
import com.newoether.agora.model.ToolCallData
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive

/** One loop per bound execution. Only closed and accepted provider outcomes can reach the tool executor. */
internal class GenerationAgentLoop(
    private val execution: GenerationExecution,
    private val provider: LlmProvider,
    private val apiPathBuilder: GenerationApiPathBuilder,
) {
    private val config = execution.request.snapshot.config
    private val callbacks = execution.callbacks
    private val modelName = execution.request.snapshot.selectedModelId
    private val modelMessageId = execution.request.modelMessageId
    private val ownerToken = execution.request.uiToken
    private val conversationId = execution.request.conversationId
    private val runId = execution.request.runId
    private val pass = execution.request.pass
    private val ctx = execution.request.snapshot.context
    private val imageTranscription = execution.request.snapshot.transcription
    private val output = execution.output
    private val toolExecutor = execution.toolExecutor
    private val providerPassEffects = ProviderPassEffectExecutor()
    private val toolBatchEffects = GenerationToolBatchEffectExecutor(toolExecutor)
    private val toolRoundBuilder = GenerationToolRoundBuilder()
    private val requestTrace = execution.requestTrace
    private val generationJob = execution.generationJob
    private val rejectToolCalls = config.rejectToolCalls
    private lateinit var providerConfig: ProviderConfig
    private var toolPath = emptyList<ChatMessage>()
    private var toolCallData: ToolCallData? = null
    private var toolCallDataList: List<ToolCallData> = emptyList()
    private val roundToolSegments = mutableListOf<MessageSegment>()
    private val completedToolCalls = linkedMapOf<String, StreamEvent.ToolCallRequest>()
    private var toolRoundSegmentCursor = 0
    private var providerRequestOrdinal = 0
    private val toolRoundEffects = ToolRoundEffectCoordinator(callbacks)

    private val uiUpdateGate = StreamingUiUpdateGate()

    suspend fun dispatch(parentId: String?) {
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
        providerConfig = rawProviderConfig
        // The API-only invocation is part of the raw path so tool continuations (refused
        // rounds of a Preserve-Context Compact) keep it before their tool rows.
        val dispatchPath = config.prompt.initialUserPrompt?.takeIf(String::isNotBlank)
            ?.let { prompt -> currentPath + initialUserMessage(currentPath.lastOrNull(), prompt) }
            ?: currentPath
        val apiPath = project(dispatchPath)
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
        toolPath = dispatchPath
        var toolRound = 0
        while (toolCallDataList.isNotEmpty() && output.currentStatus != MessageStatus.ERROR &&
            currentCoroutineContext().isActive
        ) {
            if (!commitToolRound(++toolRound)) break
            uiUpdateGate.reset()
            acceptProviderPass(collectProviderRequest(project(toolPath)))
            output.thoughtTiming.finishCurrent()
            output.currentStatus = statusAfterThoughtPhaseFinished(output.currentStatus)
            if (output.currentStatus != MessageStatus.ERROR) executeAcceptedToolBatch()
            // Publish the round's final UI state immediately. The next loop boundary or the
            // terminal transaction supplies durability, so blocking here would only duplicate
            // I/O and visibly delay the transition out of generating.
            publishStreamUpdate()
        }
    }

    private fun project(messages: List<ChatMessage>): List<ChatMessage> =
        if (providerConfig.requestResolver != null) {
            messages
        } else {
            projectGenerationInputMessages(
                messages = messages,
                includeImages = providerConfig.includeImages,
                userPrepend = config.prompt.userPrepend,
                userPostpend = config.prompt.userPostpend,
                assistantPrepend = config.prompt.assistantPrepend,
                assistantPostpend = config.prompt.assistantPostpend,
                phoneMaxScreenshots = config.phoneMaxScreenshots,
            )
        }

    private suspend fun publishStreamUpdate(forceCheckpoint: Boolean = false) {
        execution.publishStreamUpdate(toolCallData, forceCheckpoint)
    }

    private suspend fun executeAcceptedToolBatch() {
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
                            execution.transcriptionManager.describeImageWithProgress(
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

    private suspend fun collectProviderRequest(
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
                    requestEffect = callbacks.effects.onProviderPassRequested,
                    returnConsumerFailure = { identity, result ->
                        callbacks.effects.onProviderPassCompleted(identity, result)
                    },
                    onFirstEvent = onFirstEvent,
                    onEvent = { event ->
                        providerResponded = true
                        output.handleStreamEvent(
                            event = event,
                            providerAnswerStart = providerAnswerStart,
                            provider = provider,
                            context = execution.context,
                            completedToolCalls = completedToolCalls,
                            uiUpdateGate = uiUpdateGate,
                            publishStreamUpdate = ::publishStreamUpdate,
                            publishRetrySnapshot = { execution.publishRetrySnapshot(toolCallData, event) },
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

    private suspend fun acceptProviderPass(outcome: ProviderPassOutcome) {
        val result = outcome.resultType()
        callbacks.effects.onProviderPassCompleted(outcome.identity, result)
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

    /** Returns true only when the current run still owns the next provider dispatch. */
    private suspend fun commitToolRound(toolRound: Int): Boolean {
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
                execution.conversations.appendToolRoundToRun(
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
            return toolRound < MAX_REFUSED_TOOL_ROUNDS
        }
        toolExecutor.acknowledgeCommittedShellJobs(tcds, ctx)
        val boundaryDecision = callbacks.onToolRoundPersisted()
        val followUp = boundaryDecision is ToolRoundBoundaryDecision.CompleteForFollowUp
        if (followUp) {
            execution.finishForFollowUp(round.lastResultId)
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
        if (followUp) return false
        // A send queued mid-generation starts a fresh Run at this round boundary.
        // Its committed tool/results stay in history; the drain persists separate FIFO
        // messages in one fresh Run that continues from those durable results.
        if (callbacks.hasQueuedSends()) {
            execution.finishForGuidance()
            return false
        }
        return true
    }
}
