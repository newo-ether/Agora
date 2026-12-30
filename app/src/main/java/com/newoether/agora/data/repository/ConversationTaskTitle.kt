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

    internal fun matches(row: ChatEntity, topology: List<MessageContextTopology>): Boolean =
        row.id == conversationId && row.taskId == taskId && row.createdAt == createdAt &&
            row.title == initialTitle && topology.any {
                it.id == modelMessageId && it.conversationId == conversationId &&
                    it.participant == Participant.MODEL && it.status == MessageStatus.SUCCESS
            }
}

internal suspend fun ConversationRepository.updateTaskTitleIfCurrent(
    target: TaskTitleTarget,
    title: String,
): Boolean = chatDao.updateTaskTitleIfCurrent(
    conversationId = target.conversationId,
    taskId = target.taskId,
    createdAt = target.createdAt,
    expectedTitle = target.initialTitle,
    modelMessageId = target.modelMessageId,
    newTitle = title,
    at = System.currentTimeMillis(),
) == 1
