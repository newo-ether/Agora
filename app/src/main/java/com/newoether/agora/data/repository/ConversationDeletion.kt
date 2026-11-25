package com.newoether.agora.data.repository

internal suspend fun ConversationRepository.deleteConversationWithChildren(id: String) {
    prepareConversationDeletion(id)
    val ownedIds = chatDao.getSubagentIds(id) + id
    val scheduled = withSemanticTransaction(updatedAt = System.currentTimeMillis()) {
        var scheduled = false
        for (ownedId in ownedIds) {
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
    // Recorded only after the rows are durably gone: a tombstone for a failed deletion would
    // remove the conversation on every other synced device while it survives here.
    runCatching { recordSyncedDeletions(ownedIds) }
    if (scheduled) scheduleMaintenance()
}
