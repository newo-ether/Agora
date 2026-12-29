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
        contextWindow = settings.defaultContextFor(model), codeExecutionEnabled = settings.generation.codeExecutionEnabled.value,
        googleSearchEnabled = settings.generation.googleSearchEnabled.value, thinkingEnabled = settings.generation.thinkingEnabled.state.value,
        thinkingLevel = settings.generation.thinkingLevel.state.value, thinkingBudgetEnabled = settings.generation.thinkingBudgetEnabled.state.value,
        thinkingBudgetTokens = settings.generation.thinkingBudgetTokens.state.value, webSearchEnabled = settings.webSearch.webSearchEnabled.state.value,
        shellEnabled = settings.tools.shellEnabled.state.value, lowContextModeEnabled = settings.localModels.lowContextMode.state.value,
        openAiServiceTierEnabled = settings.generation.openAiServiceTierEnabled.state.value, openAiServiceTier = settings.generation.openAiServiceTier.state.value,
    ),
    provider,
    settings.providers.defaults.value.responsesApi, settings.providers.customProviders.value,
    selectedModel = model,
)

internal fun SettingsRepository.webGenerationDefaults(model: String) = ConversationSettings(
    contextWindow = defaultContextFor(model),
    temperature = generation.defaultTemperature.state.value,
    maxTokens = generation.defaultMaxTokens.state.value,
    topP = generation.defaultTopP.state.value,
    frequencyPenalty = generation.defaultFrequencyPenalty.state.value,
    presencePenalty = generation.defaultPresencePenalty.state.value,
)

/** Preserve Context pins the compact model to the conversation model, matching ChatManualCompactDialog. */
internal fun SettingsRepository.webCompactDefaults(model: String): CompactRequest {
    val preserve = compaction.contextCompactPreserveSystemPrompt.state.value
    return CompactRequest(
        if (preserve) model else compaction.contextCompactModel.state.value ?: model,
        compaction.contextCompactPrompt.state.value,
        compaction.contextCompactRetainCount.state.value,
        preserveSystemPrompt = preserve,
    )
}
