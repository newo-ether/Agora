package com.newoether.agora.viewmodel

import android.app.Application
import android.content.Context
import android.os.SystemClock
import com.newoether.agora.R
import com.newoether.agora.api.HttpClient
import com.newoether.agora.api.StreamEvent
import com.newoether.agora.data.repository.ConversationRepository
import com.newoether.agora.model.ChatMessage
import com.newoether.agora.model.MessageStatus
import com.newoether.agora.model.Participant
import com.newoether.agora.model.RunEffectIdentity
import com.newoether.agora.model.ToolCallData
import com.newoether.agora.service.AgoraForegroundService
import com.newoether.agora.util.Constants
import com.newoether.agora.util.DebugLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

/** One bound run owns its output, checkpoint fence and terminal projection until the lease closes. */
internal class GenerationExecution(
    val request: BoundRunGenerationRequest,
    val generationJob: Job?,
    val callbacks: GenerationCallbacks,
    val requestTrace: HttpClient.RequestTrace?,
    val conversations: ConversationRepository,
    val toolExecutor: GenerationToolExecutor,
    val context: Context,
    scope: CoroutineScope,
) {
    private val modelMessageId = request.modelMessageId
    private val conversationId = request.conversationId
    private val runId = request.runId
    private val pass = request.pass
    private val ownerToken = request.uiToken
    private val startTime = request.startTime
    private val config = request.snapshot.config
    private val modelName = request.snapshot.selectedModelId
    private val providerInstances = request.snapshot.providerInstances
    private val onStreamUpdate = callbacks.onStreamUpdate
    private val foregroundLease = GenerationForegroundLease { AgoraForegroundService.release(modelMessageId) }
    val output = GenerationOutputAccumulator(toolExecutor, config.providerName)
    private var parentId: String? = null
    private var modelRunSequence = -1L
    val transcriptionManager = TranscriptionManager(providerInstances, conversations, context, config.retries)
    private val transcriptionExecution = GenerationTranscriptionStage(transcriptionManager).newExecution()
    private val checkpoints = StreamingMessageCheckpoints(
        scope = scope,
        isLatestPersist = callbacks.isLatestPersist,
        persist = { message ->
            conversations.updateStreamingMessageCheckpoint(message)
        },
        onFailure = { error ->
            DebugLog.e("AgoraVM", "Failed to persist streaming checkpoint", error)
        },
    )
    private var terminalPersisted = false
    private var terminalConversationVisible: Boolean? = null
    private var terminalOutputText = ""
    private var firstUiPublishPending = true
    private var endedAtGuidanceBoundary = false
    private var followUpParentMessageId: String? = null
    private val endedForFollowUp get() = followUpParentMessageId != null

    fun finishForFollowUp(parent: String) {
        followUpParentMessageId = parent
    }

    fun finishForGuidance() {
        endedAtGuidanceBoundary = true
    }

    suspend fun execute(
        app: Application,
        apiPathBuilder: GenerationApiPathBuilder,
        runFinalizationExecutor: GenerationRunFinalizationExecutor,
        completionEffects: GenerationCompletionEffectsExecutor,
        messageObserver: () -> ((String, String) -> Unit)?,
    ): GenerationExecutionResult {
        try {
            val provider = requireRegisteredProvider(providerInstances, config.providerName)
            prepare(app)
            transcribe()
            if (output.currentStatus != MessageStatus.ERROR) {
                GenerationAgentLoop(this, provider, apiPathBuilder).dispatch(parentId)
                closeProviderOutput()
            }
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
                    settle(runFinalizationExecutor)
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
                    callbacks = callbacks.completionEffectsCallbacks(messageObserver()),
                )
            }
        }
        return GenerationExecutionResult(followUpParentMessageId)
    }

    private suspend fun prepare(app: Application) {
        callbacks.onLoadingChange(true)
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
        foregroundLease.acquire(request.snapshot.managedExternally) {
            AgoraForegroundService.acquire(app, modelMessageId, conversationId)
        }
    }

    private suspend fun transcribe() {
        val transcription = transcriptionExecution.execute(
            request = GenerationTranscriptionStageRequest(
                conversationId = conversationId,
                runId = runId,
                pass = pass,
                parentId = parentId,
                context = request.snapshot.transcription,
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
    }

    private fun adoptIncompleteTranscriptionSnapshot() {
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

    private fun projectOutput(message: ChatMessage): ChatMessage =
        message.withBoundedOutputTextTransform(callbacks.transformFinalText)

    private fun modelMessage(toolCallData: ToolCallData?) = ChatMessage(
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

    suspend fun publishStreamUpdate(toolCallData: ToolCallData?, forceCheckpoint: Boolean) {
        val snapshot = projectOutput(modelMessage(toolCallData))
        onStreamUpdate(snapshot)
        if (firstUiPublishPending) {
            firstUiPublishPending = false
            requestTrace?.mark("first_ui_publish")
        }
        checkpoints.persist(snapshot, force = forceCheckpoint)
    }

    suspend fun publishRetrySnapshot(toolCallData: ToolCallData?, event: StreamEvent) {
        val projected = projectOutput(modelMessage(toolCallData))
        onStreamUpdate(projected)
        if (event is StreamEvent.Retrying && (event.resetCurrentAttempt || event.error != null)) {
            checkpoints.persist(projected, force = true)
        }
    }

    private suspend fun closeProviderOutput() {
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
    }

    private suspend fun settle(runFinalizationExecutor: GenerationRunFinalizationExecutor) {
        try {
            val conversationExists = conversations.getConversation(conversationId) != null
            if (conversationExists) {
                output.thoughtTiming.finishCurrent()
                // Bound the row's toolCallJson aggregate (#51) and the unbounded answer
                // text column — together they can exceed the 2MB CursorWindow otherwise.
                val generatedMessage = GenerationFinalSnapshot(
                    messageId = modelMessageId,
                    parentId = parentId,
                    content = FinalGenerationContent(
                        text = output.totalText.toString(),
                        images = output.generatedImages.toList(),
                        thoughts = output.totalThoughts,
                        thoughtTitle = output.totalThoughtTitle,
                        tokenCount = output.totalTokenCount,
                        tokenUsage = output.totalTokenUsage,
                        thoughtTimeMs = output.thoughtTiming.totalDurationMs,
                    ),
                    status = output.currentStatus,
                    timestamp = startTime,
                    modelName = modelName,
                    tail = PendingGenerationSegments(
                        flushedSegments = output.toolOverlay.snapshot(),
                        answerBuffer = output.currentAnswerBuf.toString(),
                        thoughtBuffer = output.currentThoughtBuf.toString(),
                        thoughtSignature = output.currentThoughtSignature,
                        thoughtSignatureProvider = output.currentThoughtSignatureProvider,
                        thoughtDurationMs = output.thoughtTiming.currentDurationMs.takeIf { it > 0L },
                        errorMessage = output.generationErrorMessage,
                        errorCode = output.generationErrorCode,
                        answerDeltas = output.currentAnswerDeltas.toList(),
                    ),
                    runId = runId,
                    runSequence = modelRunSequence,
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
}
