package com.newoether.agora.viewmodel

import com.newoether.agora.model.ChatMessage
import com.newoether.agora.model.MessageStatus
import com.newoether.agora.model.Participant
import com.newoether.agora.model.isContextCompact
import com.newoether.agora.util.DebugLog
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job

/**
 * Adapts a client's Stop intent for one conversation to that conversation's runtime and its
 * authorized durable finalization effect. It owns no Run state, Job, scope, barrier, or effect
 * identity. Render corrections go to every client showing the conversation; a persistence failure
 * is reported to the client that asked to stop.
 */
internal class GenerationStopAdapter(
    private val registry: ConversationStateRegistry,
    private val clients: ChatClients,
    private val finalizer: GenerationFinalizer,
    private val failureText: () -> String,
) {
    fun stop(conversationId: String?, origin: ChatClient) {
        conversationId ?: return
        val state = registry.get(conversationId) ?: return
        // Snapshot the intended generation before the coroutine can queue behind a successor.
        val target = state.generationSnapshot.value.stopTarget ?: return
        requestStop(state, origin, target.ownerToken)
    }

    /** The browser echoes only the opaque request seen in its own composer projection. */
    fun stopExpected(conversationId: String, origin: ChatClient, requestId: String) {
        val state = registry.get(conversationId) ?: return
        val target = state.generationSnapshot.value.stopTarget?.takeIf { it.requestId == requestId } ?: return
        requestStop(state, origin, target.ownerToken)
    }

    /** Waits for the existing reducer-owned durable and coroutine Stop barriers. */
    suspend fun stopAndAwait(conversationId: String, origin: ChatClient) {
        val state = registry.get(conversationId) ?: return
        val persisted = CompletableDeferred<Boolean>()
        val request = requestStop(state, origin) { persisted.complete(it) }
        request.invokeOnCompletion { error ->
            if (error != null) persisted.completeExceptionally(error)
        }
        request.join()
        check(persisted.await()) { "Failed to settle stopped conversation $conversationId" }
        state.awaitSendAvailable()
    }

    private fun requestStop(
        state: ConversationGenerationState,
        origin: ChatClient,
        expectedOwner: Long? = null,
        onPersisted: (Boolean) -> Unit = {},
    ): Job = state.requestStop(expectedOwner) { result ->
            val effect = result.finalizationEffect ?: run {
                // A duplicate bound Stop owns no persistence result. Fail closed rather than
                // waiting forever if the original finalizer fails and keeps STOPPING occupied.
                onPersisted(result.runId == null || !state.stopping.value)
                return@requestStop
            }
            if (effect.identity.conversationId != result.conversationId || effect.identity.runId != result.runId) {
                onPersisted(false)
                return@requestStop
            }
            val stoppedMessage = result.stoppedMessage?.takeIf { it.runId == effect.identity.runId }
            val commitTerminal = stoppedMessage?.let { clients.terminalCommit(result.conversationId, it) }
            val messages = stoppedMessage?.let(::listOf)
                ?: snapshotStoppedRows(clients.stopSnapshots(result.conversationId), effect.identity.runId)
            // The finalizer receives exactly the reducer-emitted identity and returns an identified
            // persistence result to this same runtime host. It cannot release the slot itself.
            finalizer.launchStopFinalization(
                scope = state.scope,
                identity = effect.identity,
                messages = messages,
                onFinalized = { completion ->
                    val outcome = state.finishStopFinalization(completion)
                    // Delayed/duplicate/stale completions cannot change runtime or presentation.
                    if (!outcome.accepted) {
                        onPersisted(false)
                        return@launchStopFinalization
                    }
                    if (completion.success) {
                        // Room invalidation and the runtime projection settle asynchronously. Keep
                        // the exact terminal overlay visible until the durable result is accepted.
                        commitTerminal?.invoke()
                        state.clearStoppedOverlay(completion.identity)
                    } else {
                        origin.showSnackbar(failureText())
                    }
                    onPersisted(completion.success)
                },
            ).invokeOnCompletion { error ->
                // A disposed conversation can cancel the finalizer before its callback runs.
                if (error != null) onPersisted(false)
            }
        }

    /**
     * Without a streaming overlay, the stopped rows are the in-flight rows the clients render.
     * Read the captured graph that actually contains this run. A new client may still be empty.
     * Bound and unbound projections each have an identity that changes on clear or replacement.
     */
    private fun snapshotStoppedRows(
        stores: List<Pair<ConversationRenderStore, ConversationRenderSnapshot>>,
        runId: String,
    ): List<ChatMessage> = runCatching {
        val source = stores.firstOrNull { (_, snapshot) -> snapshot.allMessages.any { it.runId == runId } }
            ?.second ?: return@runCatching emptyList()
        source.allMessages.mapNotNull { message ->
            if (
                message.runId == runId && (message.participant == Participant.MODEL || message.isContextCompact()) &&
                message.status.isInFlight()
            ) {
                message.copy(status = MessageStatus.STOPPED, retryText = null)
            } else {
                null
            }
        }.also { stopped ->
            val ids = stopped.mapTo(hashSetOf(), ChatMessage::id)
            if (ids.isNotEmpty()) {
                stores.forEach { (store, captured) ->
                    store.updateAllMessages(captured.owner) { rows ->
                        rows.map { row ->
                            if (row.runId == runId && row.id in ids && row.status.isInFlight()) {
                                row.copy(status = MessageStatus.STOPPED, retryText = null)
                            } else row
                        }
                    }
                }
            }
        }
    }.getOrElse { error ->
        DebugLog.e("GenerationStopAdapter", "Failed to snapshot stopped render rows", error)
        emptyList()
    }
}

private fun MessageStatus.isInFlight(): Boolean =
    this == MessageStatus.SENDING ||
        this == MessageStatus.THINKING ||
        this == MessageStatus.TOOL_CALLING ||
        this == MessageStatus.TRANSCRIBING
