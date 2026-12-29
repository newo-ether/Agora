package com.newoether.agora.viewmodel

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Only the lookup and reference count are shared. Waiting and cancelled callers pin the same owner. */
internal class ComposerOwnerLocks {
    private class Entry {
        val mutex = Mutex()
        var users = 0
    }

    private val entries = mutableMapOf<String, Entry>()

    suspend fun <T> withLock(owner: String, block: suspend () -> T): T {
        val entry = synchronized(entries) {
            entries.getOrPut(owner) { Entry() }.also { it.users++ }
        }
        try {
            return entry.mutex.withLock { block() }
        } finally {
            synchronized(entries) {
                if (--entry.users == 0) entries.remove(owner)
            }
        }
    }
}
