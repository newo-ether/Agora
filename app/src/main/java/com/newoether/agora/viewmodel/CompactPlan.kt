package com.newoether.agora.viewmodel

import com.newoether.agora.data.local.ChatEntity
import com.newoether.agora.model.ChatMessage
import com.newoether.agora.model.ConversationPlan
import com.newoether.agora.model.ConversationTodo
import com.newoether.agora.model.PlanGoal
import com.newoether.agora.model.isSuccessfulContextCompact
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject

internal fun ChatEntity.planSnapshot() = ConversationPlan(
    ConversationTodo.decode(todoJson), PlanGoal.decode(goalJson),
)

/** Capture once per admission so tool passes do not keep rewriting the prompt prefix. */
internal fun GenerationContext.withCompactPlan(messages: List<ChatMessage>): List<ChatMessage> {
    val snapshot = plan ?: return messages
    if (!planAfterCompact || "todo" in disabledToolGroups) return messages
    val index = messages.indexOfLast(ChatMessage::isSuccessfulContextCompact)
    if (index < 0) return messages
    val data = buildJsonObject {
        if (todoEnabled && snapshot.todos.isNotEmpty()) {
            put("todos", Json.encodeToJsonElement(snapshot.todos))
        }
        if (goalEnabled) snapshot.goal?.let { put("goal", Json.encodeToJsonElement(PlanGoal.serializer(), it)) }
    }
    if (data.isEmpty()) return messages
    val json = data.toString().replace("<", "\\u003c").replace(">", "\\u003e")
    return messages.toMutableList().apply {
        this[index] = this[index].copy(compactPlan = "<conversation_plan>\n$json\n</conversation_plan>")
    }
}
