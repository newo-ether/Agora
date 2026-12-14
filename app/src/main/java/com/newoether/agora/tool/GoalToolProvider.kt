package com.newoether.agora.tool

import com.newoether.agora.api.ToolDefinition
import com.newoether.agora.api.ToolFunction
import com.newoether.agora.api.ToolParameters
import com.newoether.agora.api.ToolProperty
import com.newoether.agora.data.repository.ConversationRepository
import com.newoether.agora.data.repository.readConversationGoal
import com.newoether.agora.data.repository.updateConversationGoal
import com.newoether.agora.model.PlanGoal
import com.newoether.agora.viewmodel.GenerationContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

class GoalToolProvider(private val conversations: ConversationRepository) : ToolProvider {
    override fun handles(name: String) = name == "goal_read" || name == "goal_update"

    override fun definitions(ctx: GenerationContext): List<ToolDefinition> {
        if (!ctx.goalEnabled || "todo" in ctx.disabledToolGroups || ctx.conversationId.isNullOrBlank()) return emptyList()
        return listOf(
            ToolDefinition(function = ToolFunction(
                name = "goal_read",
                description = "Read the single objective shared by this conversation’s branches. Null means no goal.",
                parameters = ToolParameters(properties = emptyMap()),
            )),
            ToolDefinition(function = ToolFunction(
                name = "goal_update",
                description = "Replace the conversation goal and its status. Does not schedule work.",
                parameters = ToolParameters(
                    properties = mapOf(
                        "objective" to ToolProperty("string", "Current objective. Use an empty string only to clear."),
                        "status" to ToolProperty("string", "active, paused, blocked, complete, or clear."),
                    ),
                    required = listOf("objective", "status"),
                ),
            )),
        )
    }

    override suspend fun execute(name: String, arguments: String, ctx: GenerationContext): String =
        executeOneShotResult(name, arguments, ctx).text

    override suspend fun executeOneShotResult(
        name: String, arguments: String, ctx: GenerationContext,
    ): ToolExecutionResult {
        require(handles(name) && ctx.goalEnabled && "todo" !in ctx.disabledToolGroups) { "Goal tool unavailable" }
        val id = requireNotNull(ctx.conversationId?.takeIf(String::isNotBlank))
        val goal = if (name == "goal_read") {
            conversations.readConversationGoal(id)
        } else {
            val identity = requireNotNull(ctx.toolEffectIdentity) { "Missing authorized tool identity" }
            require(identity.conversationId == id) { "Goal conversation identity mismatch" }
            val obj = Json.parseToJsonElement(arguments).jsonObject
            val updated = if (obj["status"]?.jsonPrimitive?.content == "clear") {
                require(obj.getValue("objective").jsonPrimitive.content.isEmpty()) { "Clear requires an empty objective" }
                null
            } else {
                Json.decodeFromString<PlanGoal>(arguments)
            }
            check(conversations.updateConversationGoal(identity, updated)) { "Goal update rejected: stale Run/pass" }
            updated
        }
        val result = goal?.encode() ?: "null"
        return ToolExecutionResult(text = result, structuredContent = result)
    }
}
