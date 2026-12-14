package com.newoether.agora.ui.chat.interaction

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.newoether.agora.R
import com.newoether.agora.model.ConversationTodoItem

@Composable
internal fun conversationGoal(objective: String, status: String): ConversationGoal {
    val label = when (status) {
        "active" -> stringResource(R.string.todo_in_progress)
        "complete" -> stringResource(R.string.todo_completed)
        "paused" -> stringResource(R.string.remote_goal_paused)
        "blocked" -> stringResource(R.string.remote_goal_blocked)
        "usageLimited" -> stringResource(R.string.remote_goal_usage)
        "budgetLimited" -> stringResource(R.string.remote_goal_budget)
        else -> status
    }
    val progress = when (status) {
        "active" -> "in_progress"
        "complete" -> "completed"
        else -> "pending"
    }
    return ConversationGoal(ConversationTodoItem(objective, progress), label)
}
