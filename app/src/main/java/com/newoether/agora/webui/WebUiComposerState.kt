package com.newoether.agora.webui

import com.newoether.agora.data.ConversationSettings
import com.newoether.agora.data.SystemPromptEntry
import com.newoether.agora.data.repository.SettingsRepository
import com.newoether.agora.data.repository.defaultContextFor
import com.newoether.agora.model.SelectedAttachment
import com.newoether.agora.presentation.EffectiveConversationControls
import com.newoether.agora.presentation.resolveEffectiveConversationControls
import com.newoether.agora.viewmodel.CompactRequest
import com.newoether.agora.viewmodel.ConversationComposerSubmissionSnapshot
import com.newoether.agora.viewmodel.QueuedSend

/** The composer owner the browser shows and that owner's submission phase. */
internal data class WebUiComposerState(
    val conversationId: String?,
    val snapshot: ConversationComposerSubmissionSnapshot,
    val seq: Long = 0L,
    val text: String = "",
    val editRevision: Long = 0L,
    val actionId: Long = 0L,
    val modelValid: Boolean = false,
    val generating: Boolean = false,
    val stopping: Boolean = false,
    val modelId: String = "",
    val models: Map<String, String> = emptyMap(),
    val queue: List<QueuedSend> = emptyList(),
    val attachments: List<SelectedAttachment> = emptyList(),
    val pdfProgress: Map<String, Pair<Int, Int>> = emptyMap(),
    val controls: EffectiveConversationControls? = null,
    val generationParameters: ConversationSettings = ConversationSettings(),
    val generationDefaults: ConversationSettings = ConversationSettings(),
    val compactDefaults: CompactRequest? = null,
    val compacting: Boolean = false,
    val systemPromptId: String? = null,
    val systemPrompts: List<SystemPromptEntry> = emptyList(),
    val activeSystemPromptId: String? = null,
    val sandboxAttachments: Boolean = false,
    val newChatSync: com.newoether.agora.viewmodel.NewChatSync? = null,
    val delivery: com.newoether.agora.viewmodel.AttachmentPolicy? = null,
    val stopRequestId: String? = null,
)

internal fun webComposerControls(
    settings: SettingsRepository,
    id: String?,
    newChatSettings: ConversationSettings?,
    provider: String,
    model: String,
): EffectiveConversationControls = resolveEffectiveConversationControls(
    id, if (id == null) newChatSettings else settings.conversationSettings.value[id],
    ConversationSettings(
        contextWindow = settings.defaultContextFor(model), codeExecutionEnabled = settings.codeExecutionEnabled.value,
        googleSearchEnabled = settings.googleSearchEnabled.value, thinkingEnabled = settings.thinkingEnabled.value,
        thinkingLevel = settings.thinkingLevel.value, thinkingBudgetEnabled = settings.thinkingBudgetEnabled.value,
        thinkingBudgetTokens = settings.thinkingBudgetTokens.value, webSearchEnabled = settings.webSearchEnabled.value,
        shellEnabled = settings.shellEnabled.value, lowContextModeEnabled = settings.localLowContextModeEnabled.value,
        openAiServiceTierEnabled = settings.openAiServiceTierEnabled.value, openAiServiceTier = settings.openAiServiceTier.value,
    ),
    provider,
    settings.openAiResponsesApiEnabled.value, settings.customProviders.value,
    selectedModel = model,
)

internal fun SettingsRepository.webGenerationDefaults(model: String) = ConversationSettings(
    contextWindow = defaultContextFor(model),
    temperature = defaultTemperature.value,
    maxTokens = defaultMaxTokens.value,
    topP = defaultTopP.value,
    frequencyPenalty = defaultFrequencyPenalty.value,
    presencePenalty = defaultPresencePenalty.value,
)

/** Preserve Context pins the compact model to the conversation model, matching ChatManualCompactDialog. */
internal fun SettingsRepository.webCompactDefaults(model: String): CompactRequest {
    val preserve = contextCompactPreserveSystemPrompt.value
    return CompactRequest(
        if (preserve) model else contextCompactModel.value ?: model,
        contextCompactPrompt.value,
        contextCompactRetainCount.value,
        preserveSystemPrompt = preserve,
    )
}
