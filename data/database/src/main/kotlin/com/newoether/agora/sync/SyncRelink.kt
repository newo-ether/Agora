package com.newoether.agora.sync

import com.newoether.agora.data.local.SyncHistoryDao
import com.newoether.agora.data.local.SyncLifecycle
import com.newoether.agora.data.local.SyncRoot
import com.newoether.agora.data.local.SyncMembership
import java.security.MessageDigest

internal const val RENEWAL = "a607a001"

private fun relinkRoot(pair: String, old: String) = MessageDigest.getInstance("SHA-256")
    .digest("agora/1/relink/$pair/$old".toByteArray()).hexDigest()

// Same-pair grants can advance several times before the next connection.
internal fun SyncRoot.nextGrant(audience: String): String {
    if (pair != audience) return relinkRoot(audience, root)
    if (!root.startsWith(RENEWAL)) return RENEWAL + relinkRoot(pair, root).take(48) + "00000001"
    val next = root.takeLast(8).toLong(16) + 1
    check(next <= 0xffffffffL)
    return root.take(56) + next.toString(16).padStart(8, '0')
}

internal class RenewalBlocked : IllegalStateException("Inactive or stale sync grant.")

internal suspend fun SyncHistoryDao.relinkTarget(pair: String, incoming: String): SyncRoot? {
    if (incoming.startsWith(RENEWAL)) {
        val matches = renewalCandidates(pair).filter {
            val prefix = if (it.root.startsWith(RENEWAL)) it.root.take(56)
                else RENEWAL + relinkRoot(pair, it.root).take(48)
            incoming.startsWith(prefix)
        }
        if (matches.isNotEmpty()) {
            val old = matches.singleOrNull() ?: throw RenewalBlocked()
            // Never let the other device resume a local pause or undo Stop.
            if (old.conversationId == null || incoming < old.nextGrant(pair)) throw RenewalBlocked()
            val state = state(old.root)
            if (state != null && state.mode != "active") throw RenewalBlocked()
            return old
        }
    }
    val detached = detached().filter { relinkRoot(pair, it.root) == incoming }
    if (detached.isEmpty()) return null
    val member = detached.single()
    val old = checkNotNull(binding(member.root))
    check(old.pair != pair)
    return old.copy(conversationId = member.conversationId)
}

internal suspend fun SyncHistoryDao.retireForRenewal(old: SyncRoot, id: String): SyncLifecycle? {
    val previous = state(old.root)
    if (members(old.root).none { it.member == old.root }) {
        saveMember(SyncMembership(old.root, old.root, id, SyncPlan.empty.encode()))
    }
    clearState(old.root)
    retire(old.pair, id)
    return previous
}

internal suspend fun SyncHistoryDao.restoreMetadata(previous: SyncLifecycle, next: String) {
    val metadata = previous.wire?.let(PeerMetadata::decode)
    saveState(previous.copy(root = next, wire = metadata?.copy(root = next)?.encode()))
    moveRemoved(previous.root, next)
}
