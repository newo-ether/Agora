package com.newoether.agora.webui

import com.newoether.agora.data.deletionTarget
import com.newoether.agora.data.ConversationDeletionTarget
import com.newoether.agora.data.repository.ConversationRepository
import com.newoether.agora.sync.PeerRecord
import com.newoether.agora.sync.PeerSyncService
import com.newoether.agora.viewmodel.ConversationLifecycleController
import java.util.UUID
import kotlinx.coroutines.CancellationException

/** One outstanding confirmation per socket. Never infer local deletion from a failed peer lookup. */
internal class WebConversationDeletes(
    private val connectionId: String,
    private val session: WebUiChatSession,
    private val conversations: ConversationRepository,
    private val lifecycle: ConversationLifecycleController,
    private val peerSync: (() -> PeerSyncService)?,
) {
    private data class Target(
        val owner: ConversationDeletionTarget,
        val open: WebUiChatSession.OpenTarget,
        val title: String,
        val messageId: String?,
        val pair: String? = null,
        val item: PeerRecord? = null,
        val device: String? = null,
    )

    private var pending: Pair<String, Target>? = null

    private suspend fun resolve(command: WebSyncCommand, id: String): Target {
        val open = session.openTarget.value
        check(command.connectionId == connectionId && command.seq == open.browserSeq)
        val chat = checkNotNull(conversations.getConversation(id))
        check(chat.taskId == null && !conversations.isHiddenBySync(id))
        if (command.messageId != null) check(open.conversationId == id && command.messageId.isNotBlank())
        val target = Target(chat.deletionTarget(), open, chat.title, command.messageId)
        val binding = conversations.database?.syncHistoryDao()?.local(id) ?: return target
        val peer = checkNotNull(peerSync).invoke()
        check(peer.pairId == binding.pair)
        val item = peer.managedChats().single {
            it.conversationId == id && it.root == binding.root && !it.recovery && !it.removed && !it.purged && it.deleted == 0L
        }
        val device = peer.audience
        check(peer.pairId == binding.pair)
        return target.copy(pair = binding.pair, item = item, device = "Android · $device")
    }

    suspend fun authorizeBranch(command: WebSyncCommand): Boolean {
        val offered = pending ?: return false
        pending = null
        if (command.messageId == null || offered.first != command.requestId ||
            offered.second.owner.id != command.conversationId || offered.second.messageId != command.messageId) return false
        return try {
            offered.second == resolve(command, offered.second.owner.id) && session.openTarget.value == offered.second.open
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            false
        }
    }

    suspend fun handle(command: WebSyncCommand, emit: (WebSyncEvent) -> Unit) {
        val id = command.conversationId?.takeIf(String::isNotBlank) ?: return
        if (command.actionId <= 0) return
        val offered = pending
        pending = null
        val preview = command.type == "conversation_delete_preview"
        fun result(success: Boolean) = emit(WebSyncEvent.ConversationDelete(id, command.actionId, success))
        try {
            if (!preview) check(command.messageId == null && offered != null && command.requestId == offered.first && offered.second.owner.id == id)
            val target = resolve(command, id)
            check(session.openTarget.value == target.open)
            if (preview) {
                val token = UUID.randomUUID().toString()
                pending = token to target
                emit(WebSyncEvent.ConversationDeletePreview(connectionId, id, command.seq, command.actionId, token, target.device))
                return
            }
            check(offered?.second == target)
            if (target.item == null) {
                if (!lifecycle.deleteLocal(session, target.owner, ::result)) result(false)
            } else {
                check(!session.isSubmissionFrozen(id))
                checkNotNull(peerSync).invoke().manage(target.item.root, "trash", target.pair)
                result(true)
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            if (preview) emit(WebSyncEvent.ConversationDeletePreview(connectionId, id, command.seq, command.actionId, null, null))
            else result(false)
        }
    }
}
