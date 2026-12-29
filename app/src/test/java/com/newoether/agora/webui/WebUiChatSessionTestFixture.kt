package com.newoether.agora.webui

import com.newoether.agora.data.ProviderRequestDefaults
import com.newoether.agora.automation.ConversationExecutionCoordinator
import com.newoether.agora.data.repository.ConversationRepository
import com.newoether.agora.viewmodel.ConversationStateRegistry
import kotlin.coroutines.ContinuationInterceptor
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import com.newoether.agora.data.repository.SettingsRepository
import io.mockk.Runs
import io.mockk.coEvery
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow

internal fun webUiChatSessionSettings(): SettingsRepository = mockk<SettingsRepository> {
    every { models.selected } returns MutableStateFlow("default-model")
    every { models.enabled } returns MutableStateFlow(setOf("default-model", "conversation-model"))
    every { application.developerOptionsEnabled.state } returns MutableStateFlow(false)
    every { application.debugModelEnabled.state } returns MutableStateFlow(false)
    every { models.aliases } returns MutableStateFlow(emptyMap())
    every { models.providerNames } returns MutableStateFlow(emptyMap())
    every { systemPrompts } returns MutableStateFlow(emptyList())
    every { activeSystemPromptId } returns MutableStateFlow(null)
    every { providers.customProviders } returns MutableStateFlow(emptyList())
    every { conversationSettings } returns MutableStateFlow(emptyMap())
    every { generation.codeExecutionEnabled } returns MutableStateFlow(false)
    every { generation.googleSearchEnabled } returns MutableStateFlow(false)
    every { generation.thinkingEnabled.state } returns MutableStateFlow(true)
    every { generation.thinkingLevel.state } returns MutableStateFlow("medium")
    every { generation.thinkingBudgetEnabled.state } returns MutableStateFlow(false)
    every { generation.thinkingBudgetTokens.state } returns MutableStateFlow(4096)
    every { generation.openAiServiceTierEnabled.state } returns MutableStateFlow(false)
    every { generation.openAiServiceTier.state } returns MutableStateFlow("auto")
    every { providers.defaults } returns MutableStateFlow(ProviderRequestDefaults())
    every { webSearch.webSearchEnabled.state } returns MutableStateFlow(true)
    every { tools.shellEnabled.state } returns MutableStateFlow(true)
    every { tools.sandboxEnabled.state } returns MutableStateFlow(false)
    every { localModels.lowContextMode.state } returns MutableStateFlow(false)
    every { generation.maxContextWindow.state } returns MutableStateFlow(32768)
    every { models.contexts } returns MutableStateFlow(emptyMap())
    every { localModels.models } returns MutableStateFlow(emptyList())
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

/** Transport fixtures mock commands but run the actual selected graph on their test scheduler. */
internal fun WebUiChatSession.withProjection(
    scope: CoroutineScope, conversations: ConversationRepository, registry: ConversationStateRegistry,
    coordinator: ConversationExecutionCoordinator,
): WebUiChatSession {
    val graph = WebUiConversationProjection(openTarget, conversations, registry, coordinator, scope,
        scope.coroutineContext[ContinuationInterceptor] as CoroutineDispatcher)
    every { projection } returns graph
    graph.start()
    return this
}
