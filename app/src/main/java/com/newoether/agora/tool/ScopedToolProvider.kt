package com.newoether.agora.tool

import com.newoether.agora.model.RunEffectIdentity
import com.newoether.agora.viewmodel.ChildAdmission
import com.newoether.agora.viewmodel.ToolAdmission

/** Only this mapping knows how to derive typed inputs from the admission. */
internal class ToolProjection<C> private constructor(
    val select: (ToolAdmission, RunEffectIdentity?, ChildAdmission?) -> C,
) {
    companion object {
        val remote = ToolProjection { tools, effect, _ ->
            com.newoether.agora.remote.tools.RemoteToolAccess(tools.actions.remoteRevision, effect)
        }
        val memory = ToolProjection { tools, _, _ -> tools.memory }
        val skills = ToolProjection { tools, _, _ -> tools.skills }
        val web = ToolProjection { tools, _, _ -> tools.web }
        val history = ToolProjection { tools, _, _ -> tools.history }
        val shell = ToolProjection { tools, _, _ -> tools.shellAccess }
        val image = ToolProjection { tools, _, _ ->
            ImageToolAccess(
                tools.conversationId, tools.imageEnabled, tools.shell.sandboxEnabled,
                tools.image ?: ImageGenerationSettings(), tools.shellAccess,
            )
        }
        fun plan(goal: Boolean) = ToolProjection { tools, identity, _ ->
            val enabled = if (goal) tools.plans.goalEnabled && "todo" !in tools.disabledToolGroups
                else tools.plans.todoEnabled
            PlanToolAccess(tools.conversationId, enabled, identity)
        }
        val phone = ToolProjection { tools, identity, _ -> PhoneAccess(tools.actions.phone, identity) }
        val ask = ToolProjection { tools, identity, _ -> AskUserAccess(tools.actions.ask, tools.conversationId, identity) }
        val automation = ToolProjection { tools, _, _ ->
            AutomationAccess(tools.actions.automationScope, tools.conversationId)
        }
        val mcp = ToolProjection { tools, _, _ -> McpAccess(tools.actions.mcpToolsEnabled) }
        val subagent = ToolProjection { tools, identity, child ->
            SubagentAccess(tools.actions.subagents, tools.conversationId, identity, child)
        }
        val identity = ToolProjection { _, effect, _ -> effect }
    }
}

/**
 * The executor can handle heterogeneous providers while the implementation receives only C.
 * Definitions never receive a run effect. Each dispatch owns its projection, including retries.
 */
abstract class ScopedToolProvider<C> internal constructor(
    private val projection: ToolProjection<C>,
) : ToolProvider<C> {
    internal fun definitionsFor(tools: ToolAdmission) = definitions(projection.select(tools, null, null))

    internal fun dispatch(
        name: String,
        arguments: String,
        tools: ToolAdmission,
        identity: RunEffectIdentity,
        child: ChildAdmission?,
    ) = executeEvents(name, arguments, projection.select(tools, identity, child))
}
