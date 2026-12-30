package com.newoether.agora.data

import com.newoether.agora.data.local.ChatEntity
import com.newoether.agora.model.ChatConversation
import kotlinx.serialization.Serializable

/** A selection belongs to a specific creation, even if an import reuses its ID.
 * Storage additionally confirms the export watermark of the measured conversation. */
@Serializable
data class ConversationDeletionTarget(
    val id: String,
    val createdAt: Long,
    val taskId: String?,
    val parentConversationId: String?,
    val dataChangedAt: Long? = null,
) {
    internal fun matches(row: ChatEntity?): Boolean = row != null && id == row.id &&
        createdAt == row.createdAt && taskId == row.taskId && parentConversationId == row.parentConversationId &&
        (dataChangedAt == null || dataChangedAt == row.dataChangedAt)
}

internal fun ChatEntity.deletionTarget() = ConversationDeletionTarget(id, createdAt, taskId, parentConversationId)

internal fun ChatConversation.deletionTarget() = ConversationDeletionTarget(id, createdAt, taskId, parentConversationId)
