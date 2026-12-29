package com.newoether.agora.auth

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Keep browser waits outside the credential lock. Only the live attempt may publish a result. */
internal class BrowserLogin(private val mutex: Mutex) {
    private var pending: Job? = null

    /** Called while holding the credential lock, before clearing the durable credential. */
    fun invalidate() {
        val old = pending
        pending = null
        old?.cancel()
    }

    suspend fun <T> run(
        begin: () -> Boolean,
        authorize: suspend () -> T,
        commit: (T) -> Unit,
        failed: (Exception?) -> Unit,
    ) = coroutineScope {
        val attempt = coroutineContext.job
        mutex.withLock {
            currentCoroutineContext().ensureActive()
            if (!begin()) return@coroutineScope
            invalidate()
            pending = attempt
        }
        try {
            val next = authorize()
            mutex.withLock {
                currentCoroutineContext().ensureActive()
                if (pending === attempt) {
                    commit(next)
                    pending = null
                }
            }
        } catch (error: Exception) {
            val cancelled = error is CancellationException && error !is TimeoutCancellationException
            withContext(NonCancellable) {
                mutex.withLock {
                    if (pending === attempt) {
                        pending = null
                        failed(error.takeUnless { cancelled })
                    }
                }
            }
            if (cancelled) throw error
            currentCoroutineContext().ensureActive()
        }
    }
}
