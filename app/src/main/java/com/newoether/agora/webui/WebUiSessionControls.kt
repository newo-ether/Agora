package com.newoether.agora.webui

import com.newoether.agora.data.ConversationSettings
import com.newoether.agora.data.providerDisplayName
import com.newoether.agora.model.ContextBudget
import com.newoether.agora.model.ModelId
import com.newoether.agora.presentation.EffectiveConversationControls
import com.newoether.agora.presentation.resolveEffectiveConversationControls

/**
 * Conversation-controls resolution for one browser session, split from the session's command
 * routing. Same-package extensions keep the wiring beside the pure policy in
 * [resolveEffectiveConversationControls] without widening the session's API surface.
 */

/** Provider display name for the session's active model. */
internal fun WebUiChatSession.selectedProvider(id: String?): String {
    val model = activeModel.value?.takeIf { it.first == id }?.second.orEmpty()
    val reference = ModelId.parse(model).providerName
    return providerDisplayName(reference, settings.customProviders.value)
}

/** The effective per-conversation controls the browser composer renders. */
internal fun WebUiChatSession.effectiveControls(id: String?): EffectiveConversationControls {
    val model = activeModel.value?.takeIf { it.first == id }?.second.orEmpty()
    return resolveEffectiveConversationControls(
        id, if (id == null) newChatSettings.value else settings.conversationSettings.value[id],
        ConversationSettings(
            contextWindow = settings.contextBudgetSetting.value, codeExecutionEnabled = settings.codeExecutionEnabled.value,
            googleSearchEnabled = settings.googleSearchEnabled.value, thinkingEnabled = settings.thinkingEnabled.value,
            thinkingLevel = settings.thinkingLevel.value, thinkingBudgetEnabled = settings.thinkingBudgetEnabled.value,
            thinkingBudgetTokens = settings.thinkingBudgetTokens.value, webSearchEnabled = settings.webSearchEnabled.value,
            shellEnabled = settings.shellEnabled.value, lowContextModeEnabled = settings.localLowContextModeEnabled.value,
            openAiServiceTierEnabled = settings.openAiServiceTierEnabled.value, openAiServiceTier = settings.openAiServiceTier.value,
        ),
        selectedProvider(id),
        settings.openAiResponsesApiEnabled.value, settings.customProviders.value,
        selectedModel = model,
        nativeContextWindow = contextWindowForModel(model),
    )
}

/** The composer's effective default budget: automatic follows the selected model's window. */
internal fun WebUiChatSession.effectiveGlobalContextBudget(model: String): Int =
    ContextBudget.effectiveTokens(settings.contextBudgetSetting.value, contextWindowForModel(model))
