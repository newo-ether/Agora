package com.newoether.agora.speech

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Holds the live voice engine of a call and tears it down on a scope that does not belong to the UI.
 *
 * [com.newoether.agora.viewmodel.VoiceChatController] dies with its ViewModel, and `viewModelScope`
 * is already cancelled by the time `onCleared()` runs. A release launched there never executes, so
 * the microphone, speaker, AEC/NS effects, and endpointing threads stay open. This slot keeps its
 * own scope and releases each engine exactly once, however often the exit path runs.
 */
internal class VoiceEngineSlot<T : Any>(
    private val releaseEngine: (T) -> Unit,
    private val teardownScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) {
    private val lock = Any()
    private val opening = Mutex()
    private var engine: T? = null
    private var teardown: Job? = null

    /**
     * A cancelled non-interruptible start can still be holding the microphone. Its finally
     * block hands the engine to discard before the next call waits for that release.
     */
    suspend fun startAfterTeardown(start: suspend () -> Unit) {
        opening.withLock {
            awaitTeardown()
            currentCoroutineContext().ensureActive()
            start()
        }
    }

    fun attach(value: T) {
        synchronized(lock) { engine = value }
    }

    fun current(): T? = synchronized(lock) { engine }

    /** Detaches the live engine and releases it off the calling thread. Repeat calls do nothing. */
    fun detachAndRelease() {
        val pending = synchronized(lock) {
            val previous = engine ?: return
            engine = null
            enqueueReleaseLocked(previous)
        }
        pending.start()
    }

    /** Releases an engine that never became live, e.g. a start that lost its session. */
    fun discard(target: T) {
        synchronized(lock) { enqueueReleaseLocked(target) }.start()
    }

    // Publish the job atomically with detach, before a new opener can observe an empty slot.
    // Start outside the monitor, since a dispatcher may run release code immediately.
    private fun enqueueReleaseLocked(target: T): Job {
        val previous = teardown
        return teardownScope.launch(start = CoroutineStart.LAZY) {
            withContext(NonCancellable) {
                previous?.join()
                runCatching { releaseEngine(target) }
            }
        }.also { teardown = it }
    }

    /** Waits for the last release, so a new call cannot race it for the microphone. */
    suspend fun awaitTeardown() {
        while (true) {
            val pending = synchronized(lock) { teardown } ?: return
            pending.join()
            synchronized(lock) {
                if (teardown === pending) {
                    teardown = null
                    return
                }
            }
        }
    }
}
