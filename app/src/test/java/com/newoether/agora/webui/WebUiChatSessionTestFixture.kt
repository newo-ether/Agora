package com.newoether.agora.webui

import com.newoether.agora.data.repository.SettingsRepository
import io.mockk.Runs
import io.mockk.coEvery
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow

internal fun webUiChatSessionSettings(): SettingsRepository = mockk<SettingsRepository> {
    every { selectedModel } returns MutableStateFlow("default-model")
    every { enabledModels } returns MutableStateFlow(setOf("default-model", "conversation-model"))
    every { application.developerOptionsEnabled.state } returns MutableStateFlow(false)
    every { application.debugModelEnabled.state } returns MutableStateFlow(false)
    every { modelAliases } returns MutableStateFlow(emptyMap())
    every { modelProviderNames } returns MutableStateFlow(emptyMap())
    every { systemPrompts } returns MutableStateFlow(emptyList())
    every { activeSystemPromptId } returns MutableStateFlow(null)
    every { customProviders } returns MutableStateFlow(emptyList())
    every { conversationSettings } returns MutableStateFlow(emptyMap())
    every { generation.codeExecutionEnabled } returns MutableStateFlow(false)
    every { generation.googleSearchEnabled } returns MutableStateFlow(false)
    every { generation.thinkingEnabled.state } returns MutableStateFlow(true)
    every { generation.thinkingLevel.state } returns MutableStateFlow("medium")
    every { generation.thinkingBudgetEnabled.state } returns MutableStateFlow(false)
    every { generation.thinkingBudgetTokens.state } returns MutableStateFlow(4096)
    every { generation.openAiServiceTierEnabled.state } returns MutableStateFlow(false)
    every { generation.openAiServiceTier.state } returns MutableStateFlow("auto")
    every { generation.openAiResponsesApiEnabled } returns MutableStateFlow(false)
    every { webSearch.webSearchEnabled.state } returns MutableStateFlow(true)
    every { tools.shellEnabled.state } returns MutableStateFlow(true)
    every { tools.sandboxEnabled.state } returns MutableStateFlow(false)
    every { localLowContextModeEnabled } returns MutableStateFlow(false)
    every { generation.maxContextWindow.state } returns MutableStateFlow(32768)
    every { modelContextWindows } returns MutableStateFlow(emptyMap())
    every { localChatModels } returns MutableStateFlow(emptyList())
    every { generation.defaultTemperature.state } returns MutableStateFlow(null)
    every { generation.defaultMaxTokens.state } returns MutableStateFlow(null)
    every { generation.defaultTopP.state } returns MutableStateFlow(null)
    every { generation.defaultFrequencyPenalty.state } returns MutableStateFlow(null)
    every { generation.defaultPresencePenalty.state } returns MutableStateFlow(null)
    every { compaction.contextCompactModel.state } returns MutableStateFlow(null)
    every { compaction.contextCompactPrompt.state } returns MutableStateFlow("summary")
    every { compaction.contextCompactRetainCount.state } returns MutableStateFlow(4)
    every { compaction.contextCompactPreserveSystemPrompt.state } returns MutableStateFlow(false)
    coEvery { awaitInitialLoad() } just Runs
}
