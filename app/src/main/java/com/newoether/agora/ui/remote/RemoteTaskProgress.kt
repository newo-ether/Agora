package com.newoether.agora.ui.remote

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Flag
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.newoether.agora.R
import com.newoether.agora.remote.RemoteGoal
import com.newoether.agora.remote.RemoteState
import com.newoether.agora.ui.chat.interaction.ConversationTodoBar
import com.newoether.agora.ui.components.SmoothBottomSheet

@Composable
internal fun RemoteTaskProgress(state: RemoteState) {
    val owner = state.accessOwner ?: return
    val runtime = state.runtime ?: return
    if (!state.verifiedSessionAccess) return
    val goal = runtime.goal?.takeIf { it.objective.isNotBlank() }
    if (runtime.plan.isEmpty() && goal == null) return
    key(owner) {
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.Top,
        ) {
            if (runtime.plan.isNotEmpty()) {
                ConversationTodoBar(owner, runtime.plan, {}, inSharedRow = true)
            }
            if (goal != null) GoalPill(goal)
        }
    }
}

@Composable
private fun GoalPill(goal: RemoteGoal) {
    var open by remember(goal.objective) { mutableStateOf(false) }
    val title = stringResource(R.string.remote_goal)
    val status = when (goal.status) {
        "active" -> stringResource(R.string.todo_in_progress)
        "complete" -> stringResource(R.string.todo_completed)
        "paused" -> stringResource(R.string.remote_goal_paused)
        "blocked" -> stringResource(R.string.remote_goal_blocked)
        "usageLimited" -> stringResource(R.string.remote_goal_usage)
        "budgetLimited" -> stringResource(R.string.remote_goal_budget)
        else -> goal.status
    }
    Surface(
        onClick = { open = true },
        modifier = Modifier.padding(bottom = 8.dp).height(48.dp),
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shadowElevation = 4.dp,
    ) {
        Row(
            Modifier.padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Rounded.Flag, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            Text(status, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    if (open) {
        val scroll = rememberScrollState()
        SmoothBottomSheet(
            onDismissRequest = { open = false },
            contentAtTop = { !scroll.canScrollBackward },
            header = {
                Text("$title · $status", Modifier.padding(horizontal = 24.dp, vertical = 12.dp),
                    style = MaterialTheme.typography.titleMedium)
            },
        ) {
            Text(goal.objective, Modifier.fillMaxWidth().verticalScroll(scroll).padding(24.dp))
        }
    }
}
