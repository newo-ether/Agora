package com.newoether.agora.remote

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Confined to the UI dispatcher. A refresh fences reads without changing the selected screen. */
internal class RemoteReadLifetime(private val scope: CoroutineScope) {
    var selection = 0L
        private set
    var generation = 0L
        private set
    var visible = false
        private set
    private var polling: Job? = null

    fun changeSelection() {
        selection++
    }

    fun changeVisibility(value: Boolean): Boolean {
        if (visible == value) return false
        visible = value
        return true
    }

    fun invalidate() {
        // A cancellation handler can run immediately. Reject stale results before cancelling.
        generation++
        polling?.cancel()
    }

    fun poll(block: suspend CoroutineScope.() -> Unit) {
        polling = scope.launch(block = block)
    }
}
