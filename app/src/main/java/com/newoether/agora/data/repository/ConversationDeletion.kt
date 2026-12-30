package com.newoether.agora.data.repository

import com.newoether.agora.data.ConversationDeletionTarget

internal data class ConfirmedDeletion(
    val target: ConversationDeletionTarget,
    val requireUnshared: Boolean = false,
    val messageIds: Set<String>? = null,
)

internal suspend fun ConversationRepository.deleteConversationWithChildren(id: String, confirmed: ConfirmedDeletion?) {
    subagents.beforeDeletion(id)
    val scheduled = withSemanticTransaction(updatedAt = System.currentTimeMillis()) {
        // The stop barrier and child cleanup can suspend. Verify against the same
        // transaction that cascades, before claiming any attachment directories.
        if (confirmed != null) {
            check(confirmed.target.id == id && confirmed.target.matches(chatDao.getConversation(id)))
            if (confirmed.messageIds != null) {
                check(chatDao.getMessageContextTopology(id).mapTo(hashSetOf()) { it.id } == confirmed.messageIds)
            }
        }
        val sync = database?.syncHistoryDao()
        if (sync != null) {
            var parent = sync.retained(id)?.parentConversationId
            var depth = 0
            while (parent != null) {
                check(++depth <= 16 && sync.local(parent) == null) { "Manage sharing from the main conversation." }
                parent = sync.retained(parent)?.parentConversationId
            }
        }
        // A share can start while the UI waits for a running generation to stop.
        if (confirmed?.requireUnshared == true) {
            check(database?.syncHistoryDao()?.local(id) == null && !isHiddenBySync(id))
        }
        var scheduled = false
        for (ownedId in chatDao.getSubagentIds(id) + id) {
            val owner = chatDao.getConversationDraftAttachmentReference(ownedId) ?: continue
            var afterId: String? = null
            while (true) {
                val page = chatDao.getConversationMessageAttachmentReferencesPage(ownedId, afterId, 128)
                claimLegacyDirectories(ownedId, page)
                scheduled = enqueueMessageAttachmentDebt(page) or scheduled
                if (page.size < 128) break
                afterId = page.last().id
            }
            val raw = owner.draftAttachments
            val draft = raw.decodeSelectedAttachments()
            scheduled = scheduled or when {
                raw != null && draft == null -> enqueueAttachmentReconcile()
                else -> enqueueAttachmentDebt(draft.orEmpty().reclaimablePaths())
            }
            val directories = database?.conversationAttachmentDirectoryDao()?.directories(ownedId).orEmpty()
            scheduled = enqueueDebt(
                com.newoether.agora.data.local.MaintenanceDebtEntity.KIND_ATTACHMENT_DIRECTORIES, directories,
            ) or scheduled
            // The canonical deletion removes vectors once and cascades messages and derived rows.
            chatDao.deleteConversation(ownedId)
        }
        scheduled
    }
    if (scheduled) scheduleMaintenance()
}
