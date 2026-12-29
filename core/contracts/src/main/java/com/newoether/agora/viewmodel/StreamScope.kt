package com.newoether.agora.viewmodel

/** One cancellable operation registered with a conversation-owned [StreamScope]. */
fun interface GenerationCancelHandle {
    fun cancel()
}

/**
 * Per-conversation collection of in-flight HTTP streaming handles. [cancelAll] severs only the
 * streams opened under this scope, so stopping one conversation cannot cancel another one.
 */
class StreamScope {
    private val handles = linkedSetOf<GenerationCancelHandle>()

    fun register(handle: GenerationCancelHandle) {
        synchronized(handles) { handles.add(handle) }
    }

    fun unregister(handle: GenerationCancelHandle) {
        synchronized(handles) { handles.remove(handle) }
    }

    fun cancelAll() {
        // Detach before invoking user code. A callback can synchronously start the next
        // request, and overlapping stops must never drain the same batch twice.
        val batch = synchronized(handles) { handles.toList().also { handles.clear() } }
        batch.forEach { runCatching { it.cancel() } }
    }
}
