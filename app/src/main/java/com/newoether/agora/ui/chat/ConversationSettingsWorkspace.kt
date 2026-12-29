package com.newoether.agora.ui.chat

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.newoether.agora.data.ConversationSettings
import com.newoether.agora.data.CustomProviderConfig
import com.newoether.agora.data.ModelContextDefaults
import com.newoether.agora.data.repository.SettingsRepository
import com.newoether.agora.presentation.EffectiveConversationControls
import com.newoether.agora.presentation.conversationSettingsOwnerId
import com.newoether.agora.presentation.resolveEffectiveConversationControls
import com.newoether.agora.viewmodel.ChatViewModel

@Composable
internal fun effectiveConversationControls(
    viewModel: ChatViewModel,
    isNewChatMode: Boolean,
    currentConversationId: String?,
    selectedModel: String,
    customProviders: List<CustomProviderConfig>,
): EffectiveConversationControls {
    val conversationSettings by viewModel.settings.conversationSettings.collectAsState()
    val pendingSettings by viewModel.pendingConversationSettings.collectAsState()
    val settingsOwnerId = conversationSettingsOwnerId(isNewChatMode, currentConversationId)
    val conversationOverride: ConversationSettings? =
        if (isNewChatMode) pendingSettings else settingsOwnerId?.let(conversationSettings::get)
    val globalCodeExecution by viewModel.settings.generation.codeExecutionEnabled.collectAsState()
    val globalGoogleSearch by viewModel.settings.generation.googleSearchEnabled.collectAsState()
    val globalThinkingEnabled by viewModel.settings.generation.thinkingEnabled.state.collectAsState()
    val globalThinkingLevel by viewModel.settings.generation.thinkingLevel.state.collectAsState()
    val globalThinkingBudgetEnabled by viewModel.settings.generation.thinkingBudgetEnabled.state.collectAsState()
    val globalThinkingBudgetTokens by viewModel.settings.generation.thinkingBudgetTokens.state.collectAsState()
    val globalLocalLowContextModeEnabled by
        viewModel.settings.localLowContextModeEnabled.collectAsState()
    val openAiResponsesApiEnabled by viewModel.settings.generation.openAiResponsesApiEnabled.collectAsState()
    val globalWebSearch by viewModel.settings.webSearch.webSearchEnabled.state.collectAsState()
    val globalShell by viewModel.settings.tools.shellEnabled.state.collectAsState()
    val defaultContext = viewModel.settings.modelContextDefault(selectedModel)
    val selectedProviderName = viewModel.getProviderForModel(selectedModel)
    val globalTierEnabled by viewModel.settings.generation.openAiServiceTierEnabled.state.collectAsState()
    val globalTier by viewModel.settings.generation.openAiServiceTier.state.collectAsState()
    return resolveEffectiveConversationControls(
        settingsOwnerId, conversationOverride,
        ConversationSettings(
            contextWindow = defaultContext, codeExecutionEnabled = globalCodeExecution,
            googleSearchEnabled = globalGoogleSearch, thinkingEnabled = globalThinkingEnabled,
            thinkingLevel = globalThinkingLevel, thinkingBudgetEnabled = globalThinkingBudgetEnabled,
            thinkingBudgetTokens = globalThinkingBudgetTokens, webSearchEnabled = globalWebSearch,
            shellEnabled = globalShell, lowContextModeEnabled = globalLocalLowContextModeEnabled,
            openAiServiceTierEnabled = globalTierEnabled, openAiServiceTier = globalTier,
        ),
        selectedProviderName, openAiResponsesApiEnabled, customProviders, selectedModel,
    )
}

@Composable
internal fun SettingsRepository.modelContextDefault(modelId: String): Int {
    val global by generation.maxContextWindow.state.collectAsState()
    val overrides by modelContextWindows.collectAsState()
    val local by localChatModels.collectAsState()
    return ModelContextDefaults.resolve(modelId, overrides, global, local)
}
