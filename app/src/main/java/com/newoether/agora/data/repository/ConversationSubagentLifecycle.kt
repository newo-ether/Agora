package com.newoether.agora.data.repository

import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update

/** Process-local delegation ownership. A registered lazy or cancelling Job still protects the
 * child from recovery. The separate generation reservation spans the gaps between Run locks.
 * Durable results and wait receipts stay in the repository transaction. */
internal class ConversationSubagentLifecycle(val generationIds: StateFlow<Set<String>>) {
    private val active = MutableStateFlow<Map<String, Job>>(emptyMap())
    val jobs: StateFlow<Map<String, Job>> = active.asStateFlow()

    private class Manager(
        val terminal: (String) -> Unit,
        val beforeDeletion: suspend (String) -> Unit,
    )

    @Volatile private var manager: Manager? = null
    @Volatile private var onWaitCommitted: (suspend (String, Map<String, String>) -> Unit)? = null

    fun bindManager(terminal: (String) -> Unit, beforeDeletion: suspend (String) -> Unit) {
        manager = Manager(terminal, beforeDeletion)
    }

    fun bindWaitDelivery(deliver: suspend (String, Map<String, String>) -> Unit) {
        onWaitCommitted = deliver
    }

    fun terminal(id: String) {
        manager?.terminal?.invoke(id)
    }

    suspend fun beforeDeletion(id: String) {
        manager?.beforeDeletion?.invoke(id)
    }

    suspend fun waitCommitted(parentId: String, receipts: Map<String, String>) {
        onWaitCommitted?.invoke(parentId, receipts)
    }

    /** Rejected jobs and reservations remain the caller's responsibility. Register the
     * completion hook before the manager starts a lazy job, including pre-start cancellation. */
    fun tryRegister(id: String, job: Job, releaseAdmission: () -> Unit): Boolean {
        val previous = active.getAndUpdate { current ->
            if (id in current) current else current + (id to job)
        }
        if (id in previous) return false
        job.invokeOnCompletion {
            active.update { current -> if (current[id] === job) current - id else current }
            releaseAdmission()
        }
        return true
    }
}
