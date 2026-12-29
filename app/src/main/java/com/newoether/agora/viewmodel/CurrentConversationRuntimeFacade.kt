package com.newoether.agora.viewmodel

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock

/** Read-only current-runtime projection plus queued-guidance removal intent. */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
internal class CurrentConversationRuntimeFacade(
    private val currentConversationId: StateFlow<String?>,
    private val registry: ConversationStateRegistry,
    private val scope: CoroutineScope,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    val queuedSends: StateFlow<List<QueuedSend>> = currentConversationId
        .flatMapLatest { conversationId ->
            conversationId?.let { registry.getOrCreate(it).queuedSends } ?: flowOf(emptyList())
        }
        .stateIn(scope, SharingStarted.Eagerly, emptyList())

    val isStopping: StateFlow<Boolean> = currentConversationId
        .flatMapLatest { conversationId ->
            conversationId?.let { registry.getOrCreate(it).stopping } ?: flowOf(false)
        }
        .stateIn(scope, SharingStarted.Eagerly, false)

    fun requestQueueDrain() {
        currentConversationId.value?.let { registry.getOrCreate(it).requestManualQueueDrain() }
    }

    fun removeQueuedSend(queuedSendId: String) {
        currentConversationId.value?.let { registry.getOrCreate(it).removeQueuedSendAsync(scope, queuedSendId, ioDispatcher) }
    }
}

/** Manual retry reuses the normal settlement drain for a batch left by failed compact or delivery. */
internal fun ConversationGenerationState.requestManualQueueDrain() {
    if (generating.value || queuedSends.value.isEmpty()) return
    onQueueDrainRequested?.invoke(this)
}

/** Capture the exact runtime before dispatch. Navigation cannot redirect a pending dismissal. */
internal fun ConversationGenerationState.removeQueuedSendAsync(
    scope: CoroutineScope, queuedSendId: String, ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    scope.launch(ioDispatcher) {
        queueMutationMutex.withLock { dismissQueuedSend(queuedSendId) }
    }
}
