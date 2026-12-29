package com.newoether.agora.data.repository

import com.newoether.agora.data.local.MaintenanceDebtEntity
import com.newoether.agora.data.local.NewChatPersistEntity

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

/** New Chat is a single row. A concurrent graph commit or workspace edit invalidates the entire base. */
internal suspend fun ConversationRepository.persistNewChatWorkspace(
    expected: NewChatPersistEntity?,
    next: NewChatPersistEntity?,
    reclaim: Boolean,
): Boolean {
    val removed = removedDraftPaths(expected?.draftAttachments, next?.draftAttachments, reclaim)
    var scheduled = false
    val written = withDatabaseTransaction {
        requireCurrentDraft(chatDao.getNewChatPersist() == expected)
        val changed = if (next == null) {
            chatDao.deleteNewChatPersist() > 0
        } else {
            chatDao.upsertNewChatPersist(next)
            true
        }
        if (changed) scheduled = enqueueAttachmentDebt(removed)
        changed
    }
    if (scheduled) scheduleMaintenance()
    return written
}
