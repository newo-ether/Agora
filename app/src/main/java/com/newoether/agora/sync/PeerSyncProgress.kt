package com.newoether.agora.sync

import android.os.SystemClock
import com.newoether.agora.data.local.ShareStamp
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withTimeoutOrNull

/** Snapshots stay in Room. Only delivery watermarks and UI state live here. */
internal class PeerSyncProgress(private val elapsed: () -> Long = { SystemClock.elapsedRealtime() }) {
    private val updated = Channel<Unit>(Channel.CONFLATED)
    private val retryNow = Channel<Unit>(Channel.CONFLATED)
    private val mutable = MutableStateFlow<Map<String, String>>(emptyMap())
    val statuses: StateFlow<Map<String, String>> = mutable
    private val enabledChats = MutableStateFlow<Set<String>>(emptySet())
    val chatSwitches: StateFlow<Set<String>> = enabledChats
    private val confirmations = MutableStateFlow<Map<String, Long>>(emptyMap())
    val lastConfirmed: StateFlow<Map<String, Long>> = confirmations
    private val states = mutableMapOf<String, String>()
    private val confirmed = mutableMapOf<String, Long>()
    private var stamps = emptyMap<String, ShareStamp>()
    private var offline: String? = null
    private var paused = emptySet<String>()
    private var metadataPending = emptySet<String>()

    @Synchronized
    fun lifecycle(pausedRoots: Set<String>, pending: Set<String>) {
        if (paused != pausedRoots) {
            paused = pausedRoots
            refreshSwitches()
        }
        metadataPending = pending
        refresh()
    }

    @Synchronized
    fun confirmedStamp(root: String): ShareStamp? = stamps[root]?.takeIf { root in confirmed }

    @Synchronized
    fun request(root: String) {
        confirmed.remove(root)
        if (root in stamps) states[root] = "Some chats pending"
        refresh()
        updated.trySend(Unit)
    }

    @Synchronized
    fun observe(rows: List<ShareStamp>) {
        val next = rows.associateBy { it.root }
        if (next == stamps) return
        states.keys.retainAll(next.keys)
        confirmed.keys.retainAll(next.keys)
        for ((root, row) in next) {
            if (stamps[root] == row) continue
            states[root] = "Some chats pending"
            confirmed.remove(root)
        }
        val retained = next.values.mapNotNull {
            it.conversationId.takeIf { id -> stamps[it.root]?.conversationId == id }
        }.toSet()
        confirmations.value = confirmations.value.filterKeys { it in retained }
        stamps = next
        refreshSwitches()
        refresh()
        updated.trySend(Unit)
    }

    @Synchronized
    fun retry(conversationId: String) {
        if (mutable.value[conversationId]?.canRetrySync() != true) return
        val stamp = stamps.values.firstOrNull { it.conversationId == conversationId } ?: return
        confirmed.remove(stamp.root)
        states[stamp.root] = "Some chats pending"
        refresh()
        if (offline != null) retryNow.trySend(Unit)
        updated.trySend(Unit)
    }

    suspend fun waitForRetry(wait: Long) {
        withTimeoutOrNull(wait) { retryNow.receive() }
    }

    suspend fun waitForChanges() {
        if (withTimeoutOrNull(7000L) { updated.receive() } != null) {
            // Coalesce rapid streaming checkpoints without starving other chats.
            kotlinx.coroutines.delay(600L)
            updated.tryReceive()
        }
    }

    @Synchronized
    fun network(status: String?) {
        offline = status
        if (status != null) {
            confirmed.clear()
            states.replaceAll { _, _ -> "Some chats pending" }
        }
        refresh()
    }

    // Device connectivity changes delivery status, never the individual switch.
    private fun refreshSwitches() {
        enabledChats.value = stamps.values.mapNotNullTo(mutableSetOf()) { stamp ->
            if (stamp.root in paused) null else stamp.conversationId
        }
    }

    private fun refresh() {
        mutable.value = stamps.values.associate {
            val status = offline ?: states[it.root] ?: "Some chats pending"
            it.conversationId to when {
                it.root in paused -> "Paused"
                status == "Synced" && it.root in metadataPending -> "Some chats pending"
                else -> status
            }
        }
    }

    @Synchronized
    fun pending(roots: Collection<String>): Map<String, ShareStamp?> = roots
        .filter { root -> root !in paused && (confirmed[root]?.let { elapsed() - it > 300000 } ?: true) }
        .associateWith { stamps[it] }

    @Synchronized
    fun report(root: String, status: String, original: ShareStamp?) {
        if (root !in stamps || original != null && original != stamps[root]) return
        when (status) {
            "Synced" -> {
                if (original != stamps[root]) return
                confirmed[root] = elapsed()
                val chat = stamps.getValue(root).conversationId
                confirmations.value = confirmations.value + (chat to System.currentTimeMillis())
                states[root] = status
            }
            "Received" -> {
                if (states[root] != "Syncing" && states[root] != "Transferring attachments") return
                states[root] = if (root in confirmed) "Synced" else "Some chats pending"
            }
            else -> {
                if (status.isBlockedSync()) confirmed.remove(root)
                states[root] = status
            }
        }
        refresh()
    }
}

internal fun String.isBlockedSync() = when (this) {
    "Peer not sharing", "Peer rejected" -> true
    "Sync blocked", "Generation active", "Missing attachment", "History limit", "Unsupported history" -> true
    else -> false
}

internal fun String.canRetrySync() =
    this == "Waiting for desktop" || (isBlockedSync() && this != "Generation active")
