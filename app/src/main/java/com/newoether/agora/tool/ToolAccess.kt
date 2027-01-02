package com.newoether.agora.tool

import com.newoether.agora.api.ProviderUserCa
import com.newoether.agora.data.DEFAULT_ASK_USER_TIMEOUT_MINUTES
import com.newoether.agora.model.RunEffectIdentity
import com.newoether.agora.viewmodel.ChildAdmission
import com.newoether.agora.viewmodel.SemanticSearchInput
import com.newoether.agora.viewmodel.ShellToolAccess
import java.io.IOException

data class MemoryAccess(val accessSavedMemories: Boolean = true, val accessActiveMemory: Boolean = true)

data class SkillAccess(val skillReadAccess: Boolean = true, val skillModifyAccess: Boolean = true)

enum class AutomationScope { NONE, LOOP_ONLY, FULL }

data class AutomationAccess(val scope: AutomationScope = AutomationScope.NONE, val conversationId: String? = null)

data class McpAccess(val mcpToolsEnabled: Boolean = false)

data class AskUserGrant(
    val askUserEnabled: Boolean = false,
    val askUserTimeoutMinutes: Int = DEFAULT_ASK_USER_TIMEOUT_MINUTES,
)

data class AskUserAccess(
    val grant: AskUserGrant,
    val conversationId: String? = null,
    val toolEffectIdentity: RunEffectIdentity? = null,
)

data class PhoneGrant(
    val phoneEnabled: Boolean = false,
    val phoneMode: String = "accessibility",
    val phoneAllowAutomation: Boolean = false,
    val phoneReady: Boolean = false,
    val automationCaller: Boolean = false,
)

data class PhoneAccess(val grant: PhoneGrant, val toolEffectIdentity: RunEffectIdentity? = null)

data class PlanToolAccess(
    val conversationId: String? = null,
    val enabled: Boolean = false,
    val toolEffectIdentity: RunEffectIdentity? = null,
)

data class SubagentGrant(
    val subagentToolsEnabled: Boolean = false,
    val subagentDeleteEnabled: Boolean = false,
    /** Only the intersection of enabled and allowed models can be selected. */
    val subagentModelIds: List<String>? = null,
    val subagentRecommendedModel: String? = null,
)

@ConsistentCopyVisibility
data class SubagentAccess internal constructor(
    val grant: SubagentGrant,
    val conversationId: String? = null,
    val toolEffectIdentity: RunEffectIdentity? = null,
    internal val childAdmission: ChildAdmission? = null,
)

internal data class HistorySearchAccess(
    val conversationId: String? = null,
    val accessPastConversations: Boolean = true,
    val modelSearchMethod: String = "keyword",
    val searchMatchLimit: Int = 10,
    val searchContextWindow: Int = 8,
    val semantic: SemanticSearchInput = SemanticSearchInput(null, 0.5f),
)

internal data class WebSearchAccess(
    val webSearchEnabled: Boolean = false,
    val webSearchNumResults: Int = 5,
    val webSearchProvider: String = "duckduckgo",
    val webSearchBaseUrl: String = "",
    val apiKey: String = "",
) {
    override fun toString() = "WebSearchAccess(provider=$webSearchProvider, enabled=$webSearchEnabled)"
}

/** Only image endpoint and encoding options reach the HTTP adapter. */
internal data class ImageGenerationSettings(
    val imageGenProviderName: String = "",
    val imageGenApiKey: String = "",
    val imageGenBaseUrl: String = "",
    val imageGenProtocol: String = "openai",
    val imageGenModel: String = "gpt-image-1",
    val imageGenSize: String = "1024x1024",
    val imageGenUserCa: ProviderUserCa? = null,
) {
    override fun toString() = "ImageGenerationSettings(provider=$imageGenProviderName, model=$imageGenModel)"
}

internal class ImageToolAccess(
    val conversationId: String?,
    val imageGenEnabled: Boolean,
    val sandboxEnabled: Boolean,
    val provider: ImageGenerationSettings,
    private val shell: ShellToolAccess,
) {
    suspend fun readReference(server: String, path: String, store: ToolImageStore): com.newoether.agora.model.ToolImageAttachment {
        require(shell.shellEnabled) { "Shell access is disabled for image references" }
        val backend = openShellBackend(server, shell, sandbox = null, standardOnly = true)
            ?: throw IOException(shellServerNotFoundMessage(server, shell, standardOnly = true))
        return try {
            backend.loadImage(path, store)
        } finally {
            backend.close()
        }
    }
}
