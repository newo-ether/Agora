package com.newoether.agora.viewmodel

import com.newoether.agora.model.RunEffectIdentity

data class GenerationContext(
    val phoneEnabled: Boolean = false,
    val phoneMode: String = "accessibility",
    val phoneAllowAutomation: Boolean = false,
    val phoneReady: Boolean = false,
    val automationCaller: Boolean = false,
    val conversationId: String? = null,
    val subagentToolsEnabled: Boolean = false,
    /** Exposes agent_delete; effective only together with [subagentToolsEnabled]. */
    val subagentDeleteEnabled: Boolean = false,
    val enabledModelIds: List<String> = emptyList(),
    /** Null and empty both allow no new subagents; global enabled IDs are not a fallback. */
    val subagentModelIds: List<String>? = null,
    val subagentRecommendedModel: String? = null,
    val todoEnabled: Boolean = true,
    val goalEnabled: Boolean = false,
    val planAfterCompact: Boolean = false,
    val plan: com.newoether.agora.model.ConversationPlan? = null,
    /** Tool groups this session does not expose; ids match [com.newoether.agora.tool.SessionToolGroup.id]. */
    val disabledToolGroups: Set<String> = emptySet(),
    /** Supplied only by the authorized executor, never by Provider arguments. */
    val toolEffectIdentity: RunEffectIdentity? = null,
    val accessSavedMemories: Boolean = true,
    val accessActiveMemory: Boolean = true,
    val skillReadAccess: Boolean = true,
    val skillModifyAccess: Boolean = true,
    val skillCatalog: String = "",
    val accessPastConversations: Boolean = true,
    val modelSearchMethod: String = "keyword",
    val activeEmbeddingConfig: com.newoether.agora.data.EmbeddingModelConfig? = null,
    val embeddingApiKey: String = "",
    val ragThreshold: Float = 0.5f,
    val searchMatchLimit: Int = 10,
    val searchContextWindow: Int = 8,
    val webSearchEnabled: Boolean = false,
    val webSearchApiKeys: Map<String, String> = emptyMap(),
    val webSearchProvider: String = "duckduckgo",
    val webSearchNumResults: Int = 5,
    val webSearchBaseUrl: String = "",
    val imageGenEnabled: Boolean = false,
    val askUserEnabled: Boolean = false,
    val askUserTimeoutMinutes: Int = com.newoether.agora.data.DEFAULT_ASK_USER_TIMEOUT_MINUTES,
    val imageGenApiKey: String = "",
    val imageGenBaseUrl: String = "",
    /** Display identity of the selected image provider, used for endpoint quirks. */
    val imageGenProviderName: String = "",
    val imageGenUserCa: com.newoether.agora.api.ProviderUserCa? = null,
    /** Wire protocol of the selected image provider, captured at Run admission. */
    val imageGenProtocol: String = "openai",
    val imageGenModel: String = "gpt-image-1",
    val imageGenSize: String = "1024x1024",
    val automationToolsEnabled: Boolean = false,
    /** Workers use WorkManager's foreground execution instead of starting our service. */
    val foregroundServiceManagedExternally: Boolean = false,
    val shellEnabled: Boolean = false,
    val mcpToolsEnabled: Boolean = false,
    val shellDevices: List<com.newoether.agora.data.ShellDeviceConfig> = emptyList(),
    val sandboxEnabled: Boolean = false,
    val sandboxSharedStorageEnabled: Boolean = false,
    val imageTranscriptionEnabled: Boolean = false,
    val imageTranscriptionModel: String? = null,
    val imageTranscriptionBatchSize: Int = 3,
    val imageTranscriptionPrompt: String = GenerationDefaults.IMAGE_TRANSCRIPTION_USER,
    val transcriptionProviderName: String = "",
    val transcriptionUserCa: com.newoether.agora.api.ProviderUserCa? = null,
    val transcriptionModelId: String = "",
    val transcriptionApiKey: String = "",
    val transcriptionBaseUrl: String? = null,
    val transcriptionAnthropicCacheEnabled: Boolean = true,
    val transcriptionAnthropicCacheTtl: String = "1h",
    /** Wall-clock budget for a single tool execution; downgrades a blocking tool from a
     *  permanent generation hang to a recoverable tool error (#49). */
    val toolTimeoutMs: Long = GenerationDefaults.TOOL_EXECUTION_TIMEOUT_MS,
    /** Recheck the settings after approval as well as at dispatch, including for queued runs. */
    val currentShellDevices: (() -> List<com.newoether.agora.data.ShellDeviceConfig>)? = null,
) {
    val shellAccess: ShellToolAccess get() = ShellToolAccess(this)
}

/** Capture the admitted targets but re-evaluate revocation before each privileged operation. */
class ShellToolAccess internal constructor(context: GenerationContext) {
    val conversationId = context.conversationId
    val shellEnabled = context.shellEnabled
    val sandboxEnabled = context.sandboxEnabled
    val toolTimeoutMs = context.toolTimeoutMs
    private val shellDevices = context.shellDevices
    private val currentShellDevices = context.currentShellDevices

    val enabledShellDevices: List<com.newoether.agora.data.ShellDeviceConfig>
        get() {
            val current = currentShellDevices?.invoke()
            return shellDevices.filter { device ->
                device.enabled && (current == null || current.singleOrNull { it.id == device.id } == device)
            }
        }
}
