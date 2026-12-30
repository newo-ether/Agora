package com.newoether.agora.viewmodel

import com.newoether.agora.api.LlmProvider
import com.newoether.agora.api.ProviderRequestResolver
import com.newoether.agora.data.PromptTemplateItem
import com.newoether.agora.model.ContextBudget
import com.newoether.agora.model.ProviderPassResult
import com.newoether.agora.model.RunEffect
import com.newoether.agora.model.RunEffectIdentity
import com.newoether.agora.model.RunEndReason
import com.newoether.agora.model.RunStatus

data class GenerationPrompt(
    val effectiveSystemPrompt: String?,
    /** Optional API-only USER invocation appended to the initial Provider request. */
    val initialUserPrompt: String? = null,
    val userPrepend: String? = null,
    val userPostpend: String? = null,
    val assistantPrepend: String? = null,
    val assistantPostpend: String? = null,
    /** Frozen template structure with values resolved independently for every dispatch attempt. */
    val promptTemplate: GenerationPromptTemplate? = null,
    val requestResolver: ProviderRequestResolver? = null,
)

data class GenerationReasoning(
    val thinkingEnabled: Boolean,
    val thinkingLevel: String = "medium",
    val thinkingBudgetEnabled: Boolean = false,
    val thinkingBudgetTokens: Int = 4096,
    /** Send `reasoning_content` on every assistant turn, empty when none was stored (#198). */
    val replayReasoningInHistory: Boolean = false,
)

data class GenerationSampling(
    val temperature: Float? = null,
    val maxTokens: Int? = null,
    val topP: Float? = null,
    val frequencyPenalty: Float? = null,
    val presencePenalty: Float? = null,
)

data class GenerationProviderOptions(
    val codeExecutionEnabled: Boolean,
    val googleSearchEnabled: Boolean,
    val openAiServiceTier: String? = null,
    val responsesApiEnabled: Boolean = false,
    val anthropicCacheEnabled: Boolean = true,
    val anthropicCacheTtl: String = "1h",
    /** Send the conversation ID as prompt_cache_key on OpenAI-protocol requests. */
    val promptCacheKeyEnabled: Boolean = false,
    val openAiWebSearchEnabled: Boolean = false,
)

data class GenerationEndpoint(
    val apiKey: String,
    val baseUrl: String?,
    val userCa: com.newoether.agora.api.ProviderUserCa? = null,
) {
    override fun toString() = "GenerationEndpoint(configured=${apiKey.isNotBlank()})"
}

internal data class CompactAccounting(
    /** Frozen API-only USER templates included in the exact Auto Compact threshold projection. */
    val userPrepend: String? = null,
    val userPostpend: String? = null,
    val assistantPrepend: String? = null,
    val assistantPostpend: String? = null,
    /** Main-request templates resolve at the same accounting boundary, independently of Compact. */
    val mainPromptTemplate: GenerationPromptTemplate? = null,
    /** Main-request transcription policy. Compact's policy applies only to its summary request. */
    val mainImageTranscriptionEnabled: Boolean = false,
    /** Main-request Phone image budget, captured independently from Compact's configuration. */
    val mainPhoneMaxScreenshots: Int = com.newoether.agora.phone.PHONE_MAX_SCREENSHOTS_DEFAULT,
    /** Filled by the effect owner that has the exact frozen tool-definition set. */
    val fixedTokenCost: Int = 0,
    /**
     * Main request model, not the Compact model. The threshold measures the main request's context,
     * so it must be priced with the main model's cost model.
     */
    val mainModelId: String? = null,
    /** Main request, not Compact-model, replay policy for ordinary assistant reasoning. */
    val includeAssistantReasoning: Boolean = false,
)

internal data class RunEffectCallbacks(
    /** The conversation mailbox must authorize every Provider pass before network execution. */
    val onProviderPassRequested: suspend (RunEffectIdentity) -> RunEffect.StartProviderPass?,
    /** The mailbox accepts the closed outcome before any text/tool continuation is consumed. */
    val onProviderPassCompleted: suspend (
        RunEffectIdentity,
        ProviderPassResult,
    ) -> RunEffect.ProviderPassAccepted?,
    /** The mailbox chooses the one normal terminal effect that may mutate Room. */
    val onRunFinalizationRequested: suspend (
        RunEffectIdentity,
        RunStatus,
        RunEndReason,
        Boolean,
    ) -> RunEffect.FinalizeRun?,
    /** Echo the exact Room result; true means the current mailbox state accepted it. */
    val onRunFinalizationCompleted: suspend (RunEffectIdentity, Boolean) -> Boolean,
    /** A validated Provider outcome is necessary but not sufficient: runtime identity must accept
     * the exact batch before any tool can execute. Defaults preserve the isolated headless test
     * adapter until Task ownership migrates fully in Phase 7. */
    val onToolBatchRequested: suspend (RunEffectIdentity) -> RunEffect.ExecuteToolBatch? = {
        RunEffect.ExecuteToolBatch(it.copy(effectId = "tool-batch-${it.effectId}"))
    },
    /** Authoritative results exist only after every call in the accepted batch completed. */
    val onToolBatchCompleted: suspend (RunEffectIdentity) -> RunEffect.CommitToolRound? = {
        RunEffect.CommitToolRound(it.copy(effectId = "tool-round-${it.effectId}"))
    },
    /** Only an accepted durable success result authorizes the next Provider pass. */
    val onToolRoundCommitted: suspend (RunEffectIdentity, Boolean) -> RunEffect? =
        { identity, success ->
            if (success) RunEffect.ContinueProviderPass(identity)
            else RunEffect.ToolRoundCommitFailed(identity)
        },
)

data class GenerationPromptTemplate(
    val systemItems: List<PromptTemplateItem>,
    val userItems: List<PromptTemplateItem>,
    val assistantItems: List<PromptTemplateItem>,
    /**
     * Active memory read once when the template is captured, so every Provider pass of one Run
     * (initial request, tool continuations, retries) sees the same text and keeps the prompt
     * cache stable. Mid-Run edits become visible through active_memory_read and land next Run.
     */
    val activeMemory: String = "",
    /**
     * Skill catalog frozen with the template for the same reason as [activeMemory]: mid-Run
     * skill edits must not rewrite the system prompt between Provider passes. Empty when skill
     * access was off at capture time. Edits land next Run.
     */
    val skillCatalog: String = "",
    val memoryCatalog: String = "",
)

data class GenerationConfig(
    val providerName: String,
    val modelId: String,
    /**
     * Preserve-Context Compact: tools stay declared so the request prefix matches an ordinary
     * turn, but every client tool call is answered with a refusal instead of being executed.
     * Refused rounds live only in memory and never reach Room.
     */
    val rejectToolCalls: Boolean = false,
    val maxContextWindow: Int = ContextBudget.DEFAULT_TOKENS,
    /** Omits the selected structured prompt and every tool definition for embedded Local requests. */
    val lowContextModeEnabled: Boolean = false,
    /** Phone tool image budget frozen at Run admission; other image sources are unaffected. */
    val phoneMaxScreenshots: Int = com.newoether.agora.phone.PHONE_MAX_SCREENSHOTS_DEFAULT,
    val retries: com.newoether.agora.api.GenerationRetries = com.newoether.agora.api.GenerationRetries(),
    val prompt: GenerationPrompt,
    val reasoning: GenerationReasoning,
    val sampling: GenerationSampling = GenerationSampling(),
    val providerOptions: GenerationProviderOptions,
    val endpoint: GenerationEndpoint,
)

/** Frozen automatic-Compact policy and provider access captured with one generation. */
internal data class AutomaticCompactConfig(
    val enabled: Boolean,
    val thresholdPercent: Int,
    val request: CompactRequest,
    /** Frozen ordinary generation parameters resolved for the selected Compact model. */
    val generationConfig: GenerationConfig,
    /** Frozen provider registry snapshot used by the shared generation tail. */
    val providerInstances: Map<String, LlmProvider>,
    val generationContext: ToolAdmission,
    val transcription: ImageTranscription = ImageTranscription(),
    val managedExternally: Boolean = false,
    val accounting: CompactAccounting = CompactAccounting(),
)

/** Request-shape snapshot used only for exact context accounting; no Provider access is required. */
internal data class GenerationContextProjectionSnapshot(
    val config: GenerationConfig,
    val context: ToolAdmission,
    val imageTranscriptionEnabled: Boolean = false,
)

/**
 * Complete immutable configuration accepted for one durable Run.
 *
 * This value is constructed before the Run/message graph commits. The same instance is then used
 * by automatic Compact, the first Provider pass, and every tool continuation. Mutable settings
 * must never be consulted again for generation-owned behavior after this boundary.
 */
internal data class GenerationAdmissionSnapshot(
    val conversationId: String,
    val runId: String,
    /** Stable prefixed model identity persisted on the conversation and visible MODEL row. */
    val selectedModelId: String,
    val config: GenerationConfig,
    val context: ToolAdmission,
    /** Copy of the registry keys/instances at admission; custom-provider rename cannot revoke it. */
    val providerInstances: Map<String, LlmProvider>,
    val automaticCompact: AutomaticCompactConfig,
    val transcription: ImageTranscription = ImageTranscription(),
    val managedExternally: Boolean = false,
    val titleGenerationEnabled: Boolean,
) {
    init {
        require(conversationId.isNotBlank())
        require(runId.isNotBlank())
        require(selectedModelId.isNotBlank())
        require(context.conversationId == conversationId)
        require(config.providerName in providerInstances)
    }
}

/**
 * The token-gated UI callbacks a single generation drives. Built once per call by
 * [ConversationGenerationState.callbacksFor], so each generation entry point
 * ([MessageGenerationController]'s send / regenerate / edit) wires the per-conversation
 * ownership tokens in exactly one place instead of re-threading lambdas by hand.
 *
 * Note: the generation-slot lifecycle (generating flag / active-conversation set) is owned by
 * [ConversationGenerationState]. These callbacks project token-gated UI state and carry identified
 * tool effects/results; GenerationManager does not directly mutate the process Run state.
 */
internal data class GenerationCallbacks(
    val onStreamUpdate: (com.newoether.agora.model.ChatMessage) -> Unit,
    val onLoadingChange: (Boolean) -> Unit,
    val onStreamClear: () -> Unit,
    val isLatestPersist: () -> Boolean,
    /** True when the user queued a send behind this generation. The tool loop checks it at
     *  each round boundary and ends the generation there so the queue can flush immediately
     *  (steering) instead of waiting out the entire loop. Headless runs keep the default. */
    val hasQueuedSends: () -> Boolean = { false },
    /** An already-scheduled ordinary successor keeps successful terminalization interim. */
    val hasPendingContinuation: Boolean = false,
    /** Null for headless automation, which retains its existing foreground/background policy. */
    val isConversationVisible: (() -> Boolean)? = null,
    /** Generic output text projection applied before streaming UI, checkpoints, and terminal Room writes. */
    val transformFinalText: (String, com.newoether.agora.model.MessageStatus) -> String =
        { text, _ -> text },
    /**
     * Chooses the boundary after a durable tool round: continue the current provider loop, or
     * terminalize this Assistant so a follow-up can start as a fresh standard generation.
     */
    val onToolRoundPersisted: suspend () -> ToolRoundBoundaryDecision = {
        ToolRoundBoundaryDecision.Continue
    },
    val effects: RunEffectCallbacks,
)

internal sealed interface ToolRoundBoundaryDecision {
    data object Continue : ToolRoundBoundaryDecision
    data object CompleteForFollowUp : ToolRoundBoundaryDecision
}

internal data class GenerationExecutionResult(
    val followUpParentMessageId: String? = null,
)
