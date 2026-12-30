package com.newoether.agora.data.repository

import com.newoether.agora.data.local.ChatEntity
import com.newoether.agora.data.local.MessageContextTopology
import com.newoether.agora.model.MessageStatus
import com.newoether.agora.model.Participant

/** A task title can outlive its execution lease. Bind both title paths to the completed turn. */
class TaskTitleTarget internal constructor(execution: ChatEntity, internal val modelMessageId: String) {
    internal val conversationId = execution.id
    internal val taskId = requireNotNull(execution.taskId)
    internal val createdAt = execution.createdAt
    internal val initialTitle = execution.title
    internal val parentId = execution.parentConversationId

    internal fun matches(row: ChatEntity, topology: List<MessageContextTopology>): Boolean =
        row.id == conversationId && row.taskId == taskId && row.createdAt == createdAt &&
            row.parentConversationId == parentId && row.title == initialTitle && topology.any {
                it.id == modelMessageId && it.conversationId == conversationId &&
                    it.participant == Participant.MODEL && it.status == MessageStatus.SUCCESS
            }
}

internal suspend fun ConversationRepository.updateTaskTitleIfCurrent(
    target: TaskTitleTarget,
    title: String,
): Boolean = chatDao.updateConversationTitleIfUnchanged(
    conversationId = target.conversationId,
    taskId = target.taskId,
    createdAt = target.createdAt,
    expectedTitle = target.initialTitle,
    parentId = target.parentId,
    promptId = null,
    replyId = target.modelMessageId,
    newTitle = title,
    at = System.currentTimeMillis(),
) == 1

internal suspend fun ConversationRepository.updateConversationTitleIfUnchanged(
    conversation: ChatEntity,
    promptId: String?,
    replyId: String?,
    title: String,
): Boolean = chatDao.updateConversationTitleIfUnchanged(
    conversationId = conversation.id,
    createdAt = conversation.createdAt,
    expectedTitle = conversation.title,
    taskId = conversation.taskId,
    parentId = conversation.parentConversationId,
    promptId = promptId,
    replyId = replyId,
    newTitle = title,
    at = System.currentTimeMillis(),
) == 1
