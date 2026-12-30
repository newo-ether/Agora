package com.newoether.agora.webui

import com.newoether.agora.data.repository.ConversationRepository
import com.newoether.agora.sync.ChatSyncChange
import com.newoether.agora.sync.PeerSyncService
import com.newoether.agora.sync.canRetrySync
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** One serial consumer per socket. Neither drawer selection nor inspection opens a chat. */
internal class WebConversationSync(
    private val connectionId: String,
    private val session: WebUiChatSession,
    private val conversations: ConversationRepository,
    private val peerSync: (() -> PeerSyncService)?,
    private val connected: () -> Boolean,
) {
    // Delivery progress can change without invalidating consent. A replacement grant cannot.
    private data class Owner(
        val id: String, val createdAt: Long, val pair: String,
        val pauseGeneration: Long, val enabled: Boolean,
    )

    private data class Grant(val owner: Owner, val root: String?, val chatPaused: Boolean) {
        val shared get() = root != null
        val paused get() = chatPaused || !owner.enabled
    }

    private data class Inspection(
        val open: WebUiChatSession.OpenTarget,
        val grant: Grant,
        val token: String = UUID.randomUUID().toString(),
    )

    private var pending: Inspection? = null

    /** Indexed lookups only. Status flows lag commits and cannot confer a grant. */
    private suspend fun resolve(id: String, peer: PeerSyncService): Grant? {
        val pair = peer.pairId ?: return null
        if (!peer.state.value.paired) return null
        val generation = peer.pauseGeneration
        val chat = conversations.getConversation(id) ?: return null
        if (chat.id != id || chat.origin != "user" || chat.taskId != null ||
            chat.parentConversationId != null || conversations.isHiddenBySync(id)) return null
        val history = checkNotNull(conversations.database).syncHistoryDao()
        val binding = history.local(id)
        if (binding != null && (binding.pair != pair || binding.conversationId != id)) return null
        val row = binding?.let { history.state(it.root) }
        if (row != null && (row.pair != pair || row.conversationId != id ||
                row.root != binding.root || row.mode !in setOf("active", "paused"))) return null
        check(peer.pairId == pair && peer.state.value.paired && generation == peer.pauseGeneration)
        val owner = Owner(id, chat.createdAt, pair, generation, peer.state.value.enabled)
        return Grant(owner, binding?.root, row?.mode == "paused")
    }

    private fun Grant.canRetry(peer: PeerSyncService) =
        shared && !paused && peer.chatStatuses.value[owner.id]?.canRetrySync() == true

    private fun Grant.allows(action: ChatSyncChange, peer: PeerSyncService) = when (action) {
        ChatSyncChange.START -> owner.enabled && (!shared || chatPaused)
        ChatSyncChange.STOP -> shared
        ChatSyncChange.RETRY -> canRetry(peer)
        ChatSyncChange.PAUSE -> false
    }

    private fun current(open: WebUiChatSession.OpenTarget) =
        connected() && session.openTarget.value === open

    private suspend fun apply(
        command: WebSyncCommand,
        open: WebUiChatSession.OpenTarget,
        offer: Inspection,
        peer: PeerSyncService,
    ): Grant {
        val grant = offer.grant
        val owner = grant.owner
        check(command.requestId == offer.token && command.conversationId == owner.id && offer.open === open)
        val action = when (command.value) {
            "start" -> ChatSyncChange.START
            "stop" -> ChatSyncChange.STOP
            "retry" -> ChatSyncChange.RETRY
            else -> error("Unknown chat sync action")
        }
        check(grant.allows(action, peer))
        peer.changeChatSync(owner.id, action, owner.pair) {
            current(open) && grant == resolve(owner.id, peer) && grant.allows(action, peer) && current(open)
        }
        val after = checkNotNull(resolve(owner.id, peer))
        check(after.owner == owner)
        check(when (action) {
            ChatSyncChange.START -> after.shared && !after.paused
            ChatSyncChange.STOP -> !after.shared
            ChatSyncChange.RETRY -> after == grant
            ChatSyncChange.PAUSE -> false
        })
        return after
    }

    suspend fun handle(command: WebSyncCommand): WebSyncEvent.ConversationSync? {
        val id = command.conversationId?.takeIf(String::isNotBlank) ?: return null
        val open = session.openTarget.value
        if (command.connectionId != connectionId || command.actionId <= 0 || command.seq != open.browserSeq ||
            !current(open)) return null
        val previous = pending
        pending = null
        fun unavailable(success: Boolean) = WebSyncEvent.ConversationSync(
            connectionId, id, command.seq, command.actionId, success, false, "", "", null, false, null, false,
        )
        return try {
            val inspect = command.value == "inspect"
            val peer = peerSync?.invoke() ?: return unavailable(inspect)
            val grant = if (inspect) resolve(id, peer) else apply(command, open, checkNotNull(previous), peer)
            currentCoroutineContext().ensureActive()
            if (!current(open)) return null
            if (grant == null) return unavailable(true)
            val device = peer.audience
            val progress = peer.chatStatuses.value[id]?.takeIf { grant.shared }
            val confirmed = peer.lastConfirmed.value[id]?.takeIf { grant.shared }
            check(peer.pairId == grant.owner.pair && peer.pauseGeneration == grant.owner.pauseGeneration)
            val inspection = Inspection(open, grant)
            pending = inspection
            WebSyncEvent.ConversationSync(
                connectionId, id, command.seq, command.actionId, true, grant.shared, device, inspection.token,
                grant.status(progress), grant.paused, confirmed, grant.canRetry(peer),
            )
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            pending = null
            if (current(open)) unavailable(false) else null
        }
    }

    private fun Grant.status(progress: String?): String? = when {
        !shared -> null
        paused -> "paused"
        progress == "Synced" -> "synced"
        progress == "Syncing" || progress == "Transferring attachments" -> "syncing"
        progress == "Waiting for desktop" -> "offline"
        progress?.canRetrySync() == true || progress == "Generation active" -> "blocked"
        else -> "pending"
    }
}
