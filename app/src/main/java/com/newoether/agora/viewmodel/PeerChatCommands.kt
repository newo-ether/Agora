package com.newoether.agora.viewmodel

import com.newoether.agora.sync.PeerRecord
import com.newoether.agora.sync.PeerSyncService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

internal fun PeerRecord.managementActions(): List<String> = when {
    purged -> emptyList()
    recovery -> listOf("recover")
    deleted > 0 && conversationId == null -> emptyList()
    deleted > 0 -> listOf("restore", "purge")
    removed -> listOf("reopen")
    conversationId == null -> emptyList()
    else -> buildList {
        if (other != null) {
            add("keep")
            add("alternate")
        }
        add(if (paused) "resume" else "pause")
        add("copy")
        add("remove")
        add("trash")
    }
}

private fun PeerRecord.isAvailableFor(action: String, latest: PeerRecord): Boolean =
    conversationId == latest.conversationId && action in latest.managementActions() &&
        (action !in listOf("keep", "alternate") || title == latest.title && other == latest.other)

/** The phone owns the mutation. Only the originating sheet awaits its outcome. */
internal class PeerChatCommands(
    private val owner: CoroutineScope,
    private val submissionFrozen: (String) -> Boolean,
    val reportError: (String) -> Unit,
) {
    fun changeSync(
        peer: PeerSyncService,
        id: String,
        shared: Boolean,
        audience: String?,
        error: String,
        stop: Boolean = false,
    ) {
        owner.launch {
            try {
                if (stop) peer.unshare(id, audience) else peer.setChatSync(id, !shared, audience)
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { ensureActive(); reportError(error) }
        }
    }

    fun manage(peer: PeerSyncService, audience: String?, record: PeerRecord, action: String) = owner.async {
        check(audience != null && peer.pairId == audience)
        val current = peer.managedChats().single { it.root == record.root }
        ensureActive()
        check(peer.pairId == audience && record.isAvailableFor(action, current))
        record.conversationId?.let { check(!submissionFrozen(it)) }
        peer.manage(record.root, action, audience)
    }
}
