package com.newoether.agora.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** A missing field carries no information. An empty list or clearGoal records an explicit clear. */
@Serializable
data class PlanSnapshot(
    val todos: List<ConversationTodoItem>? = null,
    val goal: PlanGoal? = null,
    val clearGoal: Boolean = false,
) {
    init {
        require(!clearGoal || goal == null)
        require(todos == null || todos.all { it.content.isNotBlank() && it.status in ConversationTodo.statuses })
    }

    fun encode(): String = Json.encodeToString(this)

    companion object {
        fun decode(raw: String): PlanSnapshot = Json.decodeFromString(raw)
    }
}
