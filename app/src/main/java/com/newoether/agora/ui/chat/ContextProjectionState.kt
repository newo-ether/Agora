package com.newoether.agora.ui.chat

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.newoether.agora.viewmodel.ChatViewModel

/** Values capable of changing the request's image projection, prompt or tool-definition token cost. */
@Composable
internal fun rememberContextProjectionInvalidationKey(
    viewModel: ChatViewModel,
    requestConfiguration: List<Any?>,
): List<Any?> {
    val settings = viewModel.settings
    val activePromptId by settings.activeSystemPromptId.collectAsState()
    val pendingPromptId by viewModel.pendingSystemPromptId.collectAsState()
    val systemPrompts by settings.systemPrompts.collectAsState()
    val accessSavedMemories by settings.tools.accessSavedMemories.state.collectAsState()
    val accessActiveMemory by settings.tools.accessActiveMemory.state.collectAsState()
    val accessSkills by settings.tools.accessSkills.state.collectAsState()
    val accessSkillsModify by settings.tools.accessSkillsModify.collectAsState()
    val accessPastConversations by settings.tools.accessPastConversations.state.collectAsState()
    val imageGenEnabled by settings.images.imageGenEnabled.state.collectAsState()
    val imageGenModel by settings.images.imageGenModel.state.collectAsState()
    val automationToolsEnabled by settings.automation.automationToolsEnabled.state.collectAsState()
    val todoEnabled by settings.tools.todoEnabled.state.collectAsState()
    val goalEnabled by settings.plan.goalEnabled.collectAsState()
    val planAfterCompact by settings.plan.planAfterCompact.collectAsState()
    val subagentToolsEnabled by settings.automation.subagentToolsEnabled.state.collectAsState()
    val subagentDeleteEnabled by settings.automation.subagentDeleteEnabled.state.collectAsState()
    val enabledModels by settings.models.enabled.collectAsState()
    val subagentEnabledModels by settings.models.subagentEnabled.collectAsState()
    val subagentRecommendedModel by settings.models.subagentRecommended.collectAsState()
    val phoneUse by settings.phoneUse.collectAsState()
    val sandboxEnabled by settings.tools.sandboxEnabled.state.collectAsState()
    val sandboxSharedStorageEnabled by settings.sandboxSharedStorageEnabled.collectAsState()
    val mcpToolsEnabled by settings.mcp.enabled.state.collectAsState()
    val mcpServers by viewModel.mcpServerSnapshots.collectAsState()
    val activeMemoryRevision by viewModel.memoryManager.activeMemoryRevision.collectAsState()
    val memoryCatalogRevision by viewModel.memoryManager.catalogRevision.collectAsState()
    val selectedPlan by viewModel.currentPlan.collectAsState()
    val skillCatalogRevision by viewModel.skillManager.catalogRevision.collectAsState()
    return requestConfiguration + listOf(
        activePromptId,
        pendingPromptId,
        systemPrompts,
        accessSavedMemories,
        accessActiveMemory,
        accessSkills,
        accessSkillsModify,
        accessPastConversations,
        imageGenEnabled,
        imageGenModel,
        automationToolsEnabled,
        todoEnabled,
        goalEnabled,
        planAfterCompact,
        subagentToolsEnabled,
        subagentDeleteEnabled,
        enabledModels,
        subagentEnabledModels,
        subagentRecommendedModel,
        phoneUse,
        sandboxEnabled,
        sandboxSharedStorageEnabled,
        mcpToolsEnabled,
        mcpServers,
        activeMemoryRevision,
        memoryCatalogRevision,
        selectedPlan,
        skillCatalogRevision,
    )
}
