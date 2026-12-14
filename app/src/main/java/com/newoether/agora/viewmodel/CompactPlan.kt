package com.newoether.agora.viewmodel

import com.newoether.agora.data.local.ChatEntity
import com.newoether.agora.model.ChatMessage
import com.newoether.agora.model.ConversationPlan
import com.newoether.agora.model.ConversationTodo
import com.newoether.agora.model.MessageGenerationBoundaryResolver
import com.newoether.agora.model.ModelConstants
import com.newoether.agora.model.PlanGoal
import com.newoether.agora.model.PlanSnapshot
import com.newoether.agora.model.isSuccessfulContextCompact
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject

internal fun ChatEntity.planSnapshot() = ConversationPlan(
    ConversationTodo.decode(todoJson), PlanGoal.decode(goalJson),
)

private val GenerationContext.includesPlan: Boolean
    get() = planAfterCompact && "todo" !in disabledToolGroups && (todoEnabled || goalEnabled)

/** Use the original admission permissions, before the summary request disables ordinary tools. */
internal fun GenerationContext.compactSnapshot(): PlanSnapshot? {
    val current = plan ?: return null
    if (!includesPlan) return null
    return PlanSnapshot(
        todos = current.todos.takeIf { todoEnabled && it.isNotEmpty() },
        goal = current.goal.takeIf { goalEnabled },
    ).takeIf { it.todos != null || it.goal != null }
}

private fun GenerationContext.renderPlan(snapshot: PlanSnapshot): String? {
    val data = buildJsonObject {
        if (todoEnabled) snapshot.todos?.let {
            put("todos", Json.encodeToJsonElement(it))
        }
        if (goalEnabled) {
            snapshot.goal?.let { put("goal", Json.encodeToJsonElement(PlanGoal.serializer(), it)) }
            if (snapshot.clearGoal) put("goal", JsonNull)
        }
    }
    if (data.isEmpty()) return null
    val json = data.toString().replace("<", "\\u003c").replace(">", "\\u003e")
    return "<conversation_plan>\n$json\n</conversation_plan>"
}

/** Project only immutable, selected-path records. Never interpolate the live plan into history. */
internal fun GenerationContext.withCompactPlan(messages: List<ChatMessage>): List<ChatMessage> {
    if (!includesPlan) return messages
    val index = messages.indexOfLast(ChatMessage::isSuccessfulContextCompact)
    if (index < 0) return messages
    var projected: MutableList<ChatMessage>? = null
    for (i in index..messages.lastIndex) {
        val message = messages[i]
        val raw = message.planSnapshotJson ?: continue
        if (i != index && !MessageGenerationBoundaryResolver.isRealUser(message)) continue
        val block = renderPlan(PlanSnapshot.decode(raw)) ?: continue
        if (projected == null) projected = messages.toMutableList()
        projected[i] = message.copy(compactPlan = block)
    }
    return projected ?: messages
}

/**
 * Compare against what the selected branch has already conveyed, never against modification
 * timestamps. Successful tool results contain the full replacement, including [] and null.
 * They are evidence for deduplication only. The conversation still owns the actual plan.
 */
internal fun GenerationContext.newPlanUpdate(messages: List<ChatMessage>, runId: String): PlanSnapshot? {
    if (!includesPlan) return null
    val current = plan ?: return null
    val tail = messages.lastOrNull() ?: return null
    if (tail.runId != runId || tail.planSnapshotJson != null ||
        !MessageGenerationBoundaryResolver.isRealUser(tail)
    ) return null
    val index = messages.indexOfLast(ChatMessage::isSuccessfulContextCompact)
    if (index < 0) return null
    var known = ConversationPlan()
    for (i in index until messages.lastIndex) {
        val message = messages[i]
        if (message.planSnapshotJson != null &&
            (i == index || MessageGenerationBoundaryResolver.isRealUser(message))
        ) {
            val saved = PlanSnapshot.decode(requireNotNull(message.planSnapshotJson))
            known = ConversationPlan(
                saved.todos ?: known.todos,
                if (saved.clearGoal) null else saved.goal ?: known.goal,
            )
        }
        if (!message.id.startsWith(ModelConstants.RESULT_MSG_PREFIX)) continue
        val call = message.toolCall ?: continue
        // A failed call or truncated payload is not evidence of a successful change.
        known = runCatching {
            when (call.toolName) {
                "todo_read", "todo_update" -> known.copy(todos = ConversationTodo.decode(message.text))
                "goal_read", "goal_update" -> known.copy(
                    goal = if (message.text.trim() == "null") null else PlanGoal.decode(message.text),
                )
                else -> known
            }
        }.getOrDefault(known)
    }
    val goalChanged = goalEnabled && current.goal != known.goal
    return PlanSnapshot(
        todos = current.todos.takeIf { todoEnabled && it != known.todos },
        goal = current.goal.takeIf { goalChanged },
        clearGoal = goalChanged && current.goal == null,
    ).takeIf { it.todos != null || goalChanged }
}

/** Only the live first dispatch can save a new record. Preview and tool replay stay read-only. */
internal suspend fun GenerationContext.reconcileInputPlan(
    projected: List<ChatMessage>,
    runId: String,
    record: suspend (messageId: String, snapshot: String) -> Boolean,
): List<ChatMessage> {
    val delta = newPlanUpdate(projected, runId) ?: return projected
    val block = renderPlan(delta) ?: return projected
    val tail = projected.last()
    val raw = delta.encode()
    if (!record(tail.id, raw)) throw kotlinx.coroutines.CancellationException("Input no longer owned by this pass")
    return projected.toMutableList().apply {
        this[lastIndex] = tail.copy(planSnapshotJson = raw, compactPlan = block)
    }
}
