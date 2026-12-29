package com.newoether.agora.viewmodel

import com.newoether.agora.model.RunState
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

/**
 * Process-scoped registry of per-conversation generation state. Each conversation gets its own
 * [ConversationGenerationState] on first use; the entry is removed (and its scope cancelled) when
 * the conversation is deleted.
 *
 * This is the structural fix for the process-global single-slot generation state that caused
 * cross-conversation races (G2–G10): two conversations now hold independent runtime hosts,
 * resources and guidance leases, so a generation on conversation B cannot clobber conversation
 * A's UI mirror, skip A's DB persist, or get killed by A's Stop.
 *
 * The registry itself holds no generation logic — it only owns the lifecycle of the per-
 * conversation state objects. Generation entry points ([MessageGenerationController]) obtain a
 * state via [getOrCreate] and operate on it; ChatViewModel mirrors the currently-open
 * conversation's private flows into the global UI StateFlows.
 */
class ConversationStateRegistry(
    private val onRunStateChanged: (ConversationGenerationState, RunState, RunState?) -> Unit = { _, _, _ -> },
    private val onRunHandoffFinished: (ConversationGenerationState, Long) -> Unit = { _, _ -> },
    private val reclaimQueuedAttachments: (List<com.newoether.agora.model.SelectedAttachment>) -> Unit,
) {

    private val states = ConcurrentHashMap<String, ConversationGenerationState>()
    private val pendingDrainHandoffs = ConcurrentHashMap<String, Job>()
    private val uiCallbackLock = Any()
    private var uiCallbackOwner: Any? = null
    private var uiCallbackBinder: ((ConversationGenerationState) -> Unit)? = null

    private val _activeConversationIds = MutableStateFlow<Set<String>>(emptySet())
    /** Conversation ids that currently have an active generation. Drives Stop-button visibility
     *  per conversation and the multi-conversation generating indicator. */
    val activeConversationIds: StateFlow<Set<String>> = _activeConversationIds.asStateFlow()

    /** Bind once on creation. A replacement runtime rebinds the existing states in attachUiCallbacks. */
    fun getOrCreate(conversationId: String): ConversationGenerationState = synchronized(uiCallbackLock) {
        states[conversationId]?.let { return@synchronized it }
        lateinit var created: ConversationGenerationState
        created = ConversationGenerationState(
            conversationId = conversationId,
            onRegistryActive = { updateActivity(created, active = true) },
            onRegistryIdle = { updateActivity(created, active = false) },
            reclaimQueuedAttachments = reclaimQueuedAttachments,
            onRunStateChanged = onRunStateChanged,
            onRunHandoffFinished = onRunHandoffFinished,
        )
        uiCallbackBinder?.invoke(created)
        states[conversationId] = created
        created
    }

    /** A late completion of a disposed instance must not clear a successor with the same id. */
    private fun updateActivity(source: ConversationGenerationState, active: Boolean) {
        synchronized(uiCallbackLock) {
            val id = source.conversationId
            if (states[id] !== source) return
            if (active) markActive(id) else markIdle(id)
        }
    }

    fun get(conversationId: String): ConversationGenerationState? = states[conversationId]

    /**
     * Bind process-owned generation states to the currently alive ChatViewModel. Reopening the
     * Activity replaces only these UI callbacks; jobs, STOPPING ownership, queues and streams stay
     * in this registry. [owner] prevents a late onCleared from an older ViewModel detaching a newer
     * observer.
     */
    fun attachUiCallbacks(
        owner: Any,
        binder: (ConversationGenerationState) -> Unit,
    ) {
        synchronized(uiCallbackLock) {
            uiCallbackOwner = owner
            uiCallbackBinder = binder
            states.values.forEach { state ->
                binder(state)
                pendingDrainHandoffs.remove(state.conversationId)?.cancel()
                // A prior UI may have detached after a headless owner released the slot but before
                // its queue callback ran. Rebinding is a lifecycle boundary that must resume that
                // accepted memory batch; the queue mutex makes this idempotent with any old handoff.
                if (!state.generating.value && state.queuedSends.value.isNotEmpty()) {
                    state.onQueueDrainRequested?.invoke(state)
                }
            }
        }
    }

    fun detachUiCallbacks(owner: Any) {
        synchronized(uiCallbackLock) {
            if (uiCallbackOwner !== owner) return
            states.values.forEach { state ->
                val pendingDrain = state.onQueueDrainRequested
                if (pendingDrain != null && state.queuedSends.value.isNotEmpty()) {
                    // Installed Job completion requests the normal drain. This fallback is for a
                    // headless Task/Loop whose final callback would otherwise be erased here.
                    // Capture only the bounded handoff closure until the active slot settles, then
                    // release the old ViewModel graph once the batch has been claimed.
                    installPendingDrainHandoff(state, pendingDrain)
                }
                clearUiCallbacks(state)
            }
            uiCallbackOwner = null
            uiCallbackBinder = null
        }
    }

    /** Mark a conversation as actively generating. */
    fun markActive(conversationId: String) {
        _activeConversationIds.update { it + conversationId }
    }

    /** Mark a conversation as no longer generating. */
    fun markIdle(conversationId: String) {
        _activeConversationIds.update { it - conversationId }
    }

    fun isActive(conversationId: String): Boolean = conversationId in _activeConversationIds.value

    private fun installPendingDrainHandoff(
        state: ConversationGenerationState,
        pendingDrain: (ConversationGenerationState) -> Unit,
    ) {
        val conversationId = state.conversationId
        lateinit var handoff: Job
        handoff = state.scope.launch(start = CoroutineStart.LAZY) {
            try {
                state.generating.filter { active -> !active }.first()
                if (state.queuedSends.value.isNotEmpty()) pendingDrain(state)
            } finally {
                pendingDrainHandoffs.remove(conversationId, handoff)
            }
        }
        pendingDrainHandoffs.put(conversationId, handoff)?.cancel()
        handoff.start()
    }

    internal fun pendingDrainHandoffCount(): Int = pendingDrainHandoffs.size

    private fun clearUiCallbacks(state: ConversationGenerationState) {
        state.onActive = null
        state.onIdle = null
        state.onStreamCommit = null
        state.onQueueDrainRequested = null
    }

    /** Retire the registry membership before external cancellation and file cleanup can reenter. */
    fun remove(conversationId: String) {
        val retired = synchronized(uiCallbackLock) {
            pendingDrainHandoffs.remove(conversationId)?.cancel()
            val state = states.remove(conversationId)
            state?.let(::clearUiCallbacks)
            markIdle(conversationId)
            state
        } ?: return
        // Only pending guidance belongs to disposal. An in-flight lease remains with its Job
        // until it has reconciled whether the Room transaction committed.
        retired.dispose().forEach(retired::discardQueuedSend)
    }

    /** Cancel every process-owned conversation state during explicit process-runtime teardown. */
    fun cancelAll() {
        val retired = synchronized(uiCallbackLock) {
            uiCallbackOwner = null
            uiCallbackBinder = null
            pendingDrainHandoffs.values.forEach(Job::cancel)
            pendingDrainHandoffs.clear()
            val snapshot = states.values.toList()
            snapshot.forEach(::clearUiCallbacks)
            states.clear()
            _activeConversationIds.value = emptySet()
            snapshot
        }
        retired.forEach { it.dispose().forEach(it::discardQueuedSend) }
    }
}
