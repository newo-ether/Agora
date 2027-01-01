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
    private var pageOpen = false
    private var polling: Job? = null

    fun changeSelection() {
        selection++
    }

    fun changeVisibility(value: Boolean, pageOpen: Boolean = value): Boolean {
        if (visible == value && this.pageOpen == pageOpen) return false
        this.pageOpen = pageOpen
        visible = value
        return true
    }

    fun invalidate() {
        // A cancellation handler can run immediately. Reject stale results before cancelling.
        generation++
        polling?.cancel()
    }

    fun poll(block: suspend CoroutineScope.() -> Unit) {
        // An immediate discovery result can reselect the source and start its own reader.
        val job = scope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY, block = block)
        polling = job
        job.start()
    }
}
