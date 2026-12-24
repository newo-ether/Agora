package com.newoether.agora.webui

import com.newoether.agora.data.providerDisplayName
import com.newoether.agora.model.ContextBudget
import com.newoether.agora.model.ModelId
import com.newoether.agora.presentation.EffectiveConversationControls

/**
 * Conversation-controls resolution for one browser session, split from the session's command
 * routing. Same-package extensions keep the wiring beside [webComposerControls] without
 * widening the session's API surface.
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
    return webComposerControls(
        settings, id, newChatSettings.value, selectedProvider(id), model,
        nativeContextWindow = contextWindowForModel(model),
    )
}

/** The composer's effective default budget: automatic follows the selected model's window. */
internal fun WebUiChatSession.effectiveGlobalContextBudget(model: String): Int =
    ContextBudget.effectiveTokens(settings.contextBudgetSetting.value, contextWindowForModel(model))
