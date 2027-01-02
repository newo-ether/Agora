package com.newoether.agora.viewmodel

import com.newoether.agora.model.ConversationPlan
import com.newoether.agora.tool.AskUserGrant
import com.newoether.agora.tool.AutomationScope
import com.newoether.agora.tool.HistorySearchAccess
import com.newoether.agora.tool.ImageGenerationSettings
import com.newoether.agora.tool.MemoryAccess
import com.newoether.agora.tool.PhoneGrant
import com.newoether.agora.tool.SkillAccess
import com.newoether.agora.tool.SubagentGrant
import com.newoether.agora.tool.WebSearchAccess

internal data class InteractiveToolGrants(
    val phone: PhoneGrant = PhoneGrant(),
    val subagents: SubagentGrant = SubagentGrant(),
    val ask: AskUserGrant = AskUserGrant(),
    val automationScope: AutomationScope = AutomationScope.NONE,
    val mcpToolsEnabled: Boolean = false,
    val remoteRevision: String? = null,
) {
    val automationToolsEnabled get() = automationScope != AutomationScope.NONE

    fun forAutomation(kind: String) = copy(
        automationScope = if (automationToolsEnabled && kind == "loop") AutomationScope.LOOP_ONLY else AutomationScope.NONE,
        remoteRevision = null,
    )
}

/** Plan replay is frozen at admission and can be suppressed independently from tool dispatch. */
internal data class PlanAccess(
    val todoEnabled: Boolean = true,
    val goalEnabled: Boolean = false,
    val planAfterCompact: Boolean = false,
    val plan: ConversationPlan? = null,
)

/** The catalog and dispatcher own these grants. A provider receives only its typed projection. */
internal data class ToolAdmission(
    val conversationId: String? = null,
    val disabledToolGroups: Set<String> = emptySet(),
    val plans: PlanAccess = PlanAccess(),
    val memory: MemoryAccess = MemoryAccess(),
    val skills: SkillAccess = SkillAccess(),
    val history: HistorySearchAccess = HistorySearchAccess(conversationId),
    val web: WebSearchAccess = WebSearchAccess(),
    val image: ImageGenerationSettings? = null,
    val imageEnabled: Boolean = image != null,
    val shell: ShellGrant = ShellGrant(),
    val toolTimeoutMs: Long = GenerationDefaults.TOOL_EXECUTION_TIMEOUT_MS,
    val actions: InteractiveToolGrants = InteractiveToolGrants(),
) {
    val shellAccess get() = ShellToolAccess(shell, conversationId, toolTimeoutMs)
    val planInput get() = if ("todo" in disabledToolGroups) plans.copy(planAfterCompact = false) else plans

    fun forConversation(plan: ConversationPlan?, isSubagent: Boolean) = copy(
        plans = plans.copy(plan = plan),
        actions = if (isSubagent) actions.copy(subagents = SubagentGrant(), remoteRevision = null) else actions,
        history = if (isSubagent) HistorySearchAccess(conversationId, accessPastConversations = false) else history,
    )

    /** Summary-only requests must not retain credentials, live device callbacks or active grants. */
    fun withoutTools() = ToolAdmission(
        conversationId = conversationId,
        plans = PlanAccess(todoEnabled = false, plan = plans.plan),
        memory = MemoryAccess(false, false),
        skills = SkillAccess(false, false),
        history = HistorySearchAccess(conversationId, accessPastConversations = false),
        disabledToolGroups = disabledToolGroups,
        toolTimeoutMs = toolTimeoutMs,
    )
}

/** The tool implementation can delegate a child run but cannot inspect inherited credentials. */
internal class ChildAdmission(
    private val parent: ToolAdmission,
    private val transcription: ImageTranscription,
) {
    fun applyTo(captured: GenerationAdmissionSnapshot, managedExternally: Boolean = false): GenerationAdmissionSnapshot {
        val child = captured.context
        val tools = parent.copy(
            conversationId = child.conversationId,
            plans = child.plans.copy(
                todoEnabled = parent.plans.todoEnabled && child.plans.todoEnabled,
                goalEnabled = parent.plans.goalEnabled && child.plans.goalEnabled,
                planAfterCompact = parent.plans.planAfterCompact && child.plans.planAfterCompact,
            ),
            actions = parent.actions.copy(
                subagents = SubagentGrant(), remoteRevision = null,
                automationScope = if (parent.actions.automationScope == AutomationScope.LOOP_ONLY) AutomationScope.NONE
                    else parent.actions.automationScope,
            ),
            history = HistorySearchAccess(child.conversationId, accessPastConversations = false),
        )
        return captured.withExecutionInputs(tools, transcription, managedExternally)
    }
}

// Scheduled input always takes the direct route, with or without a foreground client.
internal fun scopeScheduledTurn(snapshot: GenerationAdmissionSnapshot, kind: String): GenerationAdmissionSnapshot {
    if (kind != "loop" && kind != "task") return snapshot
    val tools = snapshot.context
    val compact = snapshot.automaticCompact
    val compactTools = compact.generationContext
    return snapshot.copy(
        context = tools.copy(actions = tools.actions.forAutomation(kind)),
        automaticCompact = compact.copy(
            generationContext = compactTools.copy(actions = compactTools.actions.forAutomation(kind)),
        ),
    )
}

internal fun GenerationAdmissionSnapshot.withExecutionInputs(
    tools: ToolAdmission,
    transcription: ImageTranscription,
    managedExternally: Boolean = false,
): GenerationAdmissionSnapshot = copy(
    context = tools,
    transcription = transcription,
    managedExternally = managedExternally,
    automaticCompact = automaticCompact.copy(
        generationContext = tools,
        transcription = transcription,
        managedExternally = managedExternally,
    ),
)
