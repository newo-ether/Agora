package com.newoether.agora.speech

import java.io.File
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Response

/** A cancelled transfer still owns its files and status until it exits the per-model lock. */
internal class ModelInstallJobs(private val scope: CoroutineScope) {
    private class Slot {
        val files = Mutex()
        var download: Job? = null
        var deletes = 0
    }

    private val slots = mutableMapOf<String, Slot>()
    private fun slot(id: String) = synchronized(slots) { slots.getOrPut(id) { Slot() } }

    fun start(id: String, block: suspend () -> Unit) {
        val slot = slot(id)
        synchronized(slot) {
            if (slot.deletes > 0 || slot.download?.isActive == true) return
            val job = scope.launch(Dispatchers.IO, start = CoroutineStart.LAZY) {
                slot.files.withLock { block() }
            }
            slot.download = job
            job.invokeOnCompletion {
                synchronized(slot) { if (slot.download === job) slot.download = null }
            }
            job.start()
        }
    }

    fun cancel(id: String) {
        val slot = slot(id)
        synchronized(slot) { slot.download?.cancel() }
    }

    suspend fun delete(id: String, remove: () -> Unit) {
        val slot = slot(id)
        synchronized(slot) {
            slot.deletes++
            slot.download?.cancel()
        }
        try {
            withContext(Dispatchers.IO) { slot.files.withLock { remove() } }
        } finally {
            synchronized(slot) { slot.deletes-- }
        }
    }
}

internal suspend fun verifiedModelFile(target: File, size: Long, digest: String): Boolean {
    if (!target.isFile) return false
    if (target.length() == size && sha256(target).equals(digest, ignoreCase = true)) return true
    if (!target.delete()) throw IOException("Cannot replace invalid model file")
    return false
}

internal suspend fun Call.consumeModelResponse(read: suspend (Response) -> Unit) = coroutineScope {
    val call = this@consumeModelResponse
    val watcher = launch(start = CoroutineStart.UNDISPATCHED) {
        try {
            awaitCancellation()
        } finally {
            call.cancel()
        }
    }
    try {
        call.execute().use { read(it) }
    } finally {
        watcher.cancel()
    }
}
