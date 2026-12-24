package com.newoether.agora.webui

import com.newoether.agora.data.repository.SettingsRepository
import com.newoether.agora.presentation.resolveEffectiveConversationControls
import com.newoether.agora.data.ConversationSettings
import com.newoether.agora.data.SystemPromptEntry
import com.newoether.agora.model.SelectedAttachment
import com.newoether.agora.presentation.EffectiveConversationControls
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
)

internal fun webComposerControls(
    settings: SettingsRepository,
    id: String?,
    newChatSettings: ConversationSettings?,
    provider: String,
    model: String,
    nativeContextWindow: Int?,
): EffectiveConversationControls = resolveEffectiveConversationControls(
    id, if (id == null) newChatSettings else settings.conversationSettings.value[id],
    ConversationSettings(
        contextWindow = settings.contextBudgetSetting.value, codeExecutionEnabled = settings.codeExecutionEnabled.value,
        googleSearchEnabled = settings.googleSearchEnabled.value, thinkingEnabled = settings.thinkingEnabled.value,
        thinkingLevel = settings.thinkingLevel.value, thinkingBudgetEnabled = settings.thinkingBudgetEnabled.value,
        thinkingBudgetTokens = settings.thinkingBudgetTokens.value, webSearchEnabled = settings.webSearchEnabled.value,
        shellEnabled = settings.shellEnabled.value, lowContextModeEnabled = settings.localLowContextModeEnabled.value,
        openAiServiceTierEnabled = settings.openAiServiceTierEnabled.value, openAiServiceTier = settings.openAiServiceTier.value,
    ),
    provider,
    settings.openAiResponsesApiEnabled.value, settings.customProviders.value,
    selectedModel = model,
    nativeContextWindow = nativeContextWindow,
)
