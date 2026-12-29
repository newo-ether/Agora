package com.newoether.agora.data.repository

import com.newoether.agora.data.local.ConversationDraftDao
import com.newoether.agora.data.local.ConversationWorkspaceDraft
import com.newoether.agora.data.local.MaintenanceDebtEntity
import com.newoether.agora.data.local.NewChatPersistEntity
import com.newoether.agora.model.SelectedAttachment
import com.newoether.agora.util.AttachmentFiles

internal class DraftChangedException : IllegalStateException("Composer draft changed during persistence")

internal fun requireCurrentDraft(current: Boolean) {
    if (!current) throw DraftChangedException()
}

/** Compute path differences outside Room. The transaction must check the same source before writing. */
internal fun removedDraftPaths(before: String?, after: String?, reclaim: Boolean): Set<String> {
    if (!reclaim || before == null || before == after) return emptySet()
    val previous = before.decodeSelectedAttachments()
    val replacement = after.decodeSelectedAttachments()
    return if (previous == null || (after != null && replacement == null)) {
        setOf(MaintenanceDebtEntity.RECONCILE_IDENTITY)
    } else {
        previous.removedReclaimablePaths(replacement)
    }
}

/** Uses the graph owner's transaction and debt queue without access to graph or Run operations. */
internal class ConversationDraftPersistence(
    private val chatDao: ConversationDraftDao,
    private val transaction: suspend (suspend () -> Boolean) -> Boolean,
    private val enqueueAttachmentDebt: suspend (Collection<String>) -> Boolean,
    private val scheduleMaintenance: () -> Unit,
) {
    fun observeNewChatPersist() = chatDao.observeNewChatPersist()
    suspend fun getNewChatPersist() = chatDao.getNewChatPersist()
    suspend fun getComposerDraft(conversationId: String) = chatDao.getComposerDraft(conversationId)

    suspend fun upsertNewChatPersist(entity: NewChatPersistEntity, expected: NewChatPersistEntity?) {
        changeNewChat(expected, entity, reclaim = true)
    }

    suspend fun deleteNewChatPersist(reclaimAttachments: Boolean, expected: NewChatPersistEntity?): Boolean =
        changeNewChat(expected, null, reclaimAttachments)

    /** A concurrent graph commit or workspace edit invalidates the entire singleton base. */
    private suspend fun changeNewChat(
        expected: NewChatPersistEntity?,
        next: NewChatPersistEntity?,
        reclaim: Boolean,
    ): Boolean {
        val removed = removedDraftPaths(expected?.draftAttachments, next?.draftAttachments, reclaim)
        return commit(removed) {
            requireCurrentDraft(chatDao.getNewChatPersist() == expected)
            if (next == null) {
                chatDao.deleteNewChatPersist() > 0
            } else {
                chatDao.upsertNewChatPersist(next)
                true
            }
        }
    }

    suspend fun updateDraft(
        conversationId: String,
        draftText: String,
        draftAttachments: String?,
        reclaimRemovedAttachments: Boolean = true,
        expected: ConversationWorkspaceDraft? = null,
    ) {
        val before = expected ?: checkNotNull(chatDao.getComposerDraft(conversationId))
        val removed = removedDraftPaths(before.attachmentsJson, draftAttachments, reclaimRemovedAttachments)
        commit(removed) {
            requireCurrentDraft(chatDao.getComposerDraft(conversationId) == before)
            chatDao.updateDraft(conversationId, draftText, draftAttachments, System.currentTimeMillis())
            true
        }
    }

    /** Enqueues exact paths whose non-draft owner has already been settled by the caller. */
    suspend fun deleteUnreferencedDraftAttachmentFiles(attachments: List<SelectedAttachment>) {
        commit(attachments.reclaimablePaths()) { true }
        AttachmentFiles.deleteEmptySandboxParents(attachments.filter { it.storage.reclaimWhenAbandoned })
    }

    /** Claim files in the same transaction as the checked write. Wake maintenance only after commit. */
    private suspend fun commit(removed: Collection<String>, write: suspend () -> Boolean): Boolean {
        var scheduled = false
        val changed = transaction {
            val written = write()
            if (written) scheduled = enqueueAttachmentDebt(removed)
            written
        }
        if (scheduled) scheduleMaintenance()
        return changed
    }
}
