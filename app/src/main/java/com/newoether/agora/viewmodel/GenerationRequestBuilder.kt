package com.newoether.agora.viewmodel

import android.content.Context
import com.newoether.agora.PHONE_USE_SUPPORTED
import com.newoether.agora.R
import com.newoether.agora.api.ProviderRequestInput
import com.newoether.agora.api.ProviderRequestResolver
import com.newoether.agora.api.util.prepareMessages
import com.newoether.agora.api.util.tokens.ContextCostModels
import com.newoether.agora.api.util.tokens.CostModelContextEstimator
import com.newoether.agora.data.ConversationSettings
import com.newoether.agora.data.HindsightMemoryBackend
import com.newoether.agora.data.MemoryManager
import com.newoether.agora.data.SkillManager
import com.newoether.agora.data.PredefinedVariables
import com.newoether.agora.data.SystemPromptEntry
import com.newoether.agora.data.providerDisplayName
import com.newoether.agora.data.isResponsesApiEnabledForProvider
import com.newoether.agora.data.supportsDeepSeekSearch
import com.newoether.agora.data.isAnthropicCacheEnabledForProvider
import com.newoether.agora.data.anthropicCacheTtlForProvider
import com.newoether.agora.data.isPromptCacheKeyEnabledForProvider
import com.newoether.agora.data.local.ChatEntity
import com.newoether.agora.data.local.NewChatPersistEntity
import com.newoether.agora.data.repository.ConversationRepository
import com.newoether.agora.data.repository.SettingsRepository
import com.newoether.agora.model.ModelId
import com.newoether.agora.model.ModelThinkingCapabilities
import com.newoether.agora.model.ContextBudget
import com.newoether.agora.model.OpenAiServiceTiers
import com.newoether.agora.model.apiModelName
import com.newoether.agora.util.Constants
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

/**
 * Stateless builder for the LLM generation request. Extracted from ChatViewModel.
 * Reads configuration singletons only; holds NO mutable UI state.
 */
class GenerationRequestBuilder(
    private val settings: SettingsRepository,
    private val convRepo: ConversationRepository,
    private val memoryManager: MemoryManager,
    private val skillManager: SkillManager,
    private val providerRegistry: ProviderRegistry,
    private val ragManager: RagManager,
    private val appContext: Context,
    private val phoneReady: suspend (String) -> Boolean = { false },
    /** Null in tests; without it first-turn recall stays off. */
    private val hindsightBackend: HindsightMemoryBackend? = null,
) {
    private val hindsightAutoRecall = HindsightAutoRecall(
        hindsightBackend,
        hindsightBackend?.let { HindsightAutoRecall.dirFor(appContext.filesDir) },
    )
    /** Optional runtime-only system prompt addendum (e.g. live Voice Chat guidance & cutNote). */
    @Volatile
    internal var extraSystemPromptProvider: ((conversationId: String) -> String?)? = null

    data class ProviderKey(val providerName: String, val apiKey: String)

    /** Resolves the active provider+key for [modelId] and verifies configuration.
     *  Reports the problem through [report] and returns null when the provider is not configured. */
    internal fun resolveProviderKey(modelId: String, report: (String) -> Unit): ProviderKey? {
        val providerName = providerRegistry.providerForModel(modelId)
        val activeKey = settings.resolveActiveKey(providerName) ?: ""
        if (!providerRegistry.isConfigured(providerName, activeKey)) {
            val displayProviderName = providerDisplayName(
                providerName,
                settings.customProviders.value,
            )
            report(
                appContext.getString(
                    R.string.no_api_key_for_provider,
                    displayProviderName,
                )
            )
            return null
        }
        return ProviderKey(providerName, activeKey)
    }

    internal suspend fun prepareForegroundSend(
        target: ForegroundSendTarget,
        composer: ConversationComposerSnapshot,
        validationContext: Context,
        report: (String) -> Unit,
    ): ForegroundSendAdmission? {
        val startedNs = System.nanoTime()
        fun markStage(name: String) {
            com.newoether.agora.util.DebugLog.sendStage(
                runId = target.runId,
                component = "prepare",
                stage = name,
                elapsedMs = (System.nanoTime() - startedNs) / 1_000_000L,
            )
        }
        markStage("await-settings")
        settings.awaitInitialLoad()
        if (target.modelId.isBlank()) {
            report(validationContext.getString(R.string.no_model_selected))
            return null
        }
        markStage("await-provider")
        val selectedProvider = awaitProviderKey(target.modelId, report) ?: return null
        markStage("validate-provider")
        if (selectedProvider.providerName == Constants.PROVIDER_LOCAL) {
            val localModelId = target.modelId.substringAfter("${Constants.PROVIDER_LOCAL}:")
            val localConfig = settings.localChatModels.value.find { it.modelId == localModelId }
            if (localConfig == null || !java.io.File(localConfig.localFilePath).exists()) {
                report(validationContext.getString(R.string.local_model_not_found))
                return null
            }
        }
        markStage("await-workspace")
        val workspace = target.newChatWorkspace?.awaitCaptured()
        markStage(if (target.wasNewChat) "new-conversation-snapshot" else "read-conversation")
        val conversationSnapshot = if (target.wasNewChat) {
            ChatEntity(
                id = target.conversationId,
                title = initialConversationTitle(
                    prompt = composer.text,
                    fallback = appContext.getString(R.string.new_chat),
                ),
                modelId = target.modelId,
                systemPromptId = workspace?.systemPromptId,
            )
        } else {
            convRepo.getConversation(target.conversationId) ?: return null
        }
        val settingsOverride = if (target.wasNewChat) {
            workspace?.conversationSettings
        } else {
            settings.conversationSettings.value[target.ownerId]
        }
        markStage("capture-generation-snapshot")
        val generationSnapshot = captureAdmissionSnapshot(
            conversationId = target.conversationId,
            runId = target.runId,
            modelId = target.modelId,
            conversationOverride = conversationSnapshot,
            conversationSettingsOverride = settingsOverride,
        )
        markStage("serialize-admission")
        return ForegroundSendAdmission(
            target = target,
            generationSnapshot = generationSnapshot,
            newConversation = conversationSnapshot.takeIf { target.wasNewChat },
            newConversationSettings = workspace?.conversationSettings,
            newChatPersistSnapshot = if (target.wasNewChat && workspace?.sessionLocal != true) {
                (workspace?.persisted ?: NewChatPersistEntity()).copy(
                    draftText = composer.text,
                    draftAttachments = composer.attachments
                        .takeIf(List<*>::isNotEmpty)
                        ?.let(Json::encodeToString),
                )
            } else {
                null
            },
        )
    }

    internal suspend fun awaitProviderKey(modelId: String, report: (String) -> Unit): ProviderKey? {
        providerRegistry.awaitInitialSync()
        return resolveProviderKey(modelId, report)
    }

    private fun resolveTranscriptionProviderName(model: String?): String =
        model?.let { providerRegistry.providerForModel(it) } ?: ""

    private fun resolveTranscriptionModelId(model: String?): String =
        model?.let {
            ModelId.parse(providerRegistry.canonicalModelId(it)).modelName
        } ?: ""

    private fun resolveTranscriptionApiKey(model: String?): String {
        model ?: return ""
        val providerName = providerRegistry.providerForModel(model)
        if (providerName == Constants.PROVIDER_LOCAL) return ""
        return settings.resolveActiveKey(providerName) ?: ""
    }

    private fun resolveTranscriptionBaseUrl(model: String?): String? {
        model ?: return null
        return providerRegistry.getEffectiveBaseUrl(providerRegistry.providerForModel(model))
    }

    // Image generation reuses the selected model's provider credentials (mirrors transcription).
    private fun resolveImageGenModelId(model: String?): String =
        model?.let {
            ModelId.parse(providerRegistry.canonicalModelId(it)).apiModelName
        } ?: ""

    private fun resolveImageGenApiKey(model: String?): String {
        model ?: return ""
        val providerName = providerRegistry.providerForModel(model)
        if (providerName == Constants.PROVIDER_LOCAL) return ""
        return settings.resolveActiveKey(providerName) ?: ""
    }

    private fun resolveImageGenBaseUrl(model: String?): String {
        model ?: return ""
        val provider = providerRegistry.providerForModel(model)
        return providerRegistry.getEffectiveBaseUrl(provider)
            ?: providerRegistry.getInstanceOrNull(provider)?.defaultBaseUrl.orEmpty()
    }

    fun buildEffectiveConversationSettings(conversationId: String): ConversationSettings {
        val overrides = settings.conversationSettings.value[conversationId]
            ?: ConversationSettings()
        return resolveEffectiveConversationSettings(overrides)
    }
    private fun resolveEffectiveConversationSettings(
        overrides: ConversationSettings,
    ): ConversationSettings {
        return ConversationSettings(
            contextWindow = ContextBudget.normalize(
                overrides.contextWindow ?: settings.maxContextWindow.value
            ),
            temperature = overrides.temperature ?: settings.defaultTemperature.value,
            maxTokens = overrides.maxTokens ?: settings.defaultMaxTokens.value,
            topP = overrides.topP ?: settings.defaultTopP.value,
            frequencyPenalty = overrides.frequencyPenalty ?: settings.defaultFrequencyPenalty.value,
            presencePenalty = overrides.presencePenalty ?: settings.defaultPresencePenalty.value,
            codeExecutionEnabled = overrides.codeExecutionEnabled ?: settings.codeExecutionEnabled.value,
            googleSearchEnabled = overrides.googleSearchEnabled ?: settings.googleSearchEnabled.value,
            openAiWebSearchEnabled = overrides.openAiWebSearchEnabled ?: true,
            thinkingEnabled = overrides.thinkingEnabled ?: settings.thinkingEnabled.value,
            thinkingLevel = overrides.thinkingLevel ?: settings.thinkingLevel.value,
            thinkingBudgetEnabled = overrides.thinkingBudgetEnabled ?: settings.thinkingBudgetEnabled.value,
            thinkingBudgetTokens = overrides.thinkingBudgetTokens ?: settings.thinkingBudgetTokens.value,
            openAiServiceTierEnabled =
                overrides.openAiServiceTierEnabled ?: settings.openAiServiceTierEnabled.value,
            openAiServiceTier = OpenAiServiceTiers.normalize(
                overrides.openAiServiceTier ?: settings.openAiServiceTier.value,
            ),
            webSearchEnabled = if (settings.webSearchEnabled.value) (overrides.webSearchEnabled ?: true) else false,
            shellEnabled = if (settings.shellEnabled.value) (overrides.shellEnabled ?: true) else false,
            lowContextModeEnabled =
                overrides.lowContextModeEnabled ?: settings.localLowContextModeEnabled.value,
            disabledToolGroups = overrides.disabledToolGroups,
        )
    }

    /**
     * Captures every setting owned by one generation before its Room graph is admitted.
     *
     * The returned value contains only immutable/copy-on-capture data. Later settings edits can
     * affect the next Run, but not Compact preflight, Provider passes, or tool continuation for
     * this Run.
     */
    internal suspend fun captureAdmissionSnapshot(
        conversationId: String,
        runId: String,
        modelId: String,
        conversationOverride: ChatEntity? = null,
        resolvedPromptOverride: ResolvedPrompt? = null,
        conversationSettingsOverride: ConversationSettings? = null,
        automationCaller: Boolean = false,
    ): GenerationAdmissionSnapshot {
        settings.awaitInitialLoad()
        providerRegistry.awaitInitialSync()
        val selectedModelId = providerRegistry.canonicalModelId(modelId)
        val providerName = providerRegistry.providerForModel(selectedModelId)
        val conversation = conversationOverride ?: convRepo.getConversation(conversationId)
        val isSubagent = conversation?.parentConversationId != null
        val effectiveSettings = if (conversationOverride != null) {
            resolveEffectiveConversationSettings(
                conversationSettingsOverride ?: ConversationSettings(),
            )
        } else {
            buildEffectiveConversationSettings(conversationId)
        }
        val frozenKey = settings.awaitActiveKey(providerName).orEmpty()
        check(providerRegistry.isConfigured(providerName, frozenKey)) {
            "Provider is no longer configured: $providerName"
        }
        val (baseConfig, context) = buildGenerationPair(
            providerName = providerName,
            modelId = selectedModelId,
            activeKey = frozenKey,
            resolvedSystemPrompt = null,
            resolvedUserPrepend = null,
            resolvedUserPostpend = null,
            effectiveSettings = effectiveSettings,
            currentId = conversationId,
            applyLowContextMode = true,
            automationCaller = automationCaller,
            includeSkillCatalog =
                settings.accessSkills.value &&
                    !(
                        providerName == Constants.PROVIDER_LOCAL &&
                            effectiveSettings.lowContextModeEnabled == true
                        ),
        )
        val compactPreserveSystemPrompt = settings.contextCompactPreserveSystemPrompt.value
        // Preserve Context reuses the ordinary model so the request prefix can hit the prompt
        // cache; a separate Compact model only applies to the legacy replace-the-prompt mode.
        val compactModel = if (compactPreserveSystemPrompt) {
            selectedModelId
        } else {
            settings.contextCompactModel.value
                ?.takeIf(String::isNotBlank)
                ?.let(providerRegistry::canonicalModelId)
                ?: selectedModelId
        }
        val compactProviderName = providerRegistry.providerForModel(compactModel)
        val providerInstances = providerRegistry.generationSnapshot()
        val compactKey = if (compactProviderName == providerName) {
            frozenKey
        } else {
            settings.resolveActiveKey(compactProviderName).orEmpty()
        }
        val ordinaryConfig = if (baseConfig.lowContextModeEnabled) {
            baseConfig.copy(
                effectiveSystemPrompt = null,
                userPrepend = null,
                userPostpend = null,
                assistantPrepend = null,
                assistantPostpend = null,
                promptTemplate = null,
                requestResolver = null,
            )
        } else resolvedPromptOverride?.let { override ->
            baseConfig.copy(
                effectiveSystemPrompt = override.systemPrompt,
                userPrepend = override.userPrepend,
                userPostpend = override.userPostpend,
                assistantPrepend = override.assistantPrepend,
                assistantPostpend = override.assistantPostpend,
            )
        } ?: run {
            val promptTemplate = capturePromptTemplate(
                currentId = conversationId,
                conversationOverride = conversation,
                promptSettings = capturePromptSettings(),
            )
            baseConfig.copy(
                effectiveSystemPrompt = null,
                userPrepend = null,
                userPostpend = null,
                assistantPrepend = null,
                assistantPostpend = null,
                promptTemplate = promptTemplate,
                requestResolver = createRequestResolver(
                    conversationId, promptTemplate, selectedModelId, baseConfig.phoneMaxScreenshots,
                    autoRecallAllowed = !isSubagent,
                ),
            )
        }
        val titleGenerationEnabled = settings.titleGenerationEnabled.value
        val (compactGenerationConfig, compactGenerationContext) = if (compactPreserveSystemPrompt) {
            // Identical to an ordinary turn: system prompt, templates, tools, sampling, history.
            ordinaryConfig to context
        } else {
            buildGenerationPair(
                providerName = compactProviderName,
                modelId = compactModel,
                activeKey = compactKey,
                resolvedSystemPrompt = settings.contextCompactPrompt.value,
                resolvedUserPrepend = null,
                resolvedUserPostpend = null,
                effectiveSettings = effectiveSettings,
                currentId = conversationId,
                applyLowContextMode = false,
                includeSkillCatalog = false,
                phoneToolsEnabled = false,
            )
        }
        val automaticCompact = AutomaticCompactConfig(
            enabled = settings.contextCompactEnabled.value,
            thresholdPercent = settings.contextCompactThresholdPercent.value,
            request = CompactRequest(
                model = compactModel,
                prompt = settings.contextCompactPrompt.value,
                retainLogicalMessages = settings.contextCompactRetainCount.value,
                preserveSystemPrompt = compactPreserveSystemPrompt,
            ),
            providerName = compactProviderName,
            apiKey = compactKey,
            baseUrl = providerRegistry.getEffectiveBaseUrl(compactProviderName),
            responsesApiEnabled = isResponsesApiEnabledForProvider(
                providerName = compactProviderName,
                builtInOpenAiEnabled = settings.openAiResponsesApiEnabled.value,
                customProviders = settings.customProviders.value,
            ),
            provider = providerInstances[compactProviderName],
            configured = providerRegistry.isConfigured(compactProviderName, compactKey),
            generationConfig = compactGenerationConfig,
            providerInstances = providerInstances,
            generationContext = compactGenerationContext.copy(
                planAfterCompact = context.planAfterCompact,
                plan = conversation?.planSnapshot(),
                webSearchApiKeys = context.webSearchApiKeys.toMap(),
                shellDevices = context.shellDevices.toList(),
            ),
        )
        return GenerationAdmissionSnapshot(
            conversationId = conversationId,
            runId = runId,
            selectedModelId = selectedModelId,
            config = ordinaryConfig,
            context = context.copy(
                plan = conversation?.planSnapshot(),
                automationCaller = automationCaller,
                subagentToolsEnabled = context.subagentToolsEnabled && !isSubagent,
                accessPastConversations = context.accessPastConversations && !isSubagent,
                webSearchApiKeys = context.webSearchApiKeys.toMap(),
                shellDevices = context.shellDevices.toList(),
            ),
            providerInstances = providerInstances,
            automaticCompact = automaticCompact.copy(
                mainModelId = ordinaryConfig.modelId,
                mainImageTranscriptionEnabled = context.imageTranscriptionEnabled,
                mainPhoneMaxScreenshots = ordinaryConfig.phoneMaxScreenshots,
                userPrepend = ordinaryConfig.userPrepend,
                userPostpend = ordinaryConfig.userPostpend,
                assistantPrepend = ordinaryConfig.assistantPrepend,
                assistantPostpend = ordinaryConfig.assistantPostpend,
                mainPromptTemplate = ordinaryConfig.promptTemplate,
            ),
            titleGenerationEnabled = titleGenerationEnabled,
        )
    }

    /**
     * Captures only the system-prompt and tool-definition inputs needed by the context indicator.
     * Unlike Run admission this must work before a Provider has a usable key or endpoint.
     */
    internal suspend fun captureContextProjectionSnapshot(
        conversationId: String,
        modelId: String,
        systemPromptIdOverride: String? = null,
        // New Chat preview: the settings of the client's New Chat page, which has no saved entry.
        conversationSettingsOverride: ConversationSettings? = null,
    ): GenerationContextProjectionSnapshot {
        val selectedModelId = providerRegistry.canonicalModelId(modelId)
        val providerName = providerRegistry.providerForModel(selectedModelId)
        val effectiveSettings = conversationSettingsOverride
            ?.let(::resolveEffectiveConversationSettings)
            ?: buildEffectiveConversationSettings(conversationId)
        val (baseConfig, context) = buildGenerationPair(
            providerName = providerName,
            modelId = selectedModelId,
            activeKey = "",
            resolvedSystemPrompt = null,
            resolvedUserPrepend = null,
            resolvedUserPostpend = null,
            effectiveSettings = effectiveSettings,
            currentId = conversationId,
            applyLowContextMode = true,
            includeSkillCatalog =
                settings.accessSkills.value &&
                    !(
                        providerName == Constants.PROVIDER_LOCAL &&
                            effectiveSettings.lowContextModeEnabled == true
                        ),
        )
        val conversation = convRepo.getConversation(conversationId)
        val isSubagent = conversation?.parentConversationId != null
        val projectionContext = context.copy(
            plan = conversation?.planSnapshot(),
            subagentToolsEnabled = context.subagentToolsEnabled && !isSubagent,
            accessPastConversations = context.accessPastConversations && !isSubagent,
            webSearchApiKeys = context.webSearchApiKeys.toMap(),
            shellDevices = context.shellDevices.toList(),
        )
        if (baseConfig.lowContextModeEnabled) {
            return GenerationContextProjectionSnapshot(config = baseConfig, context = projectionContext)
        }
        val promptTemplate = capturePromptTemplate(
            currentId = conversationId,
            conversationOverride = conversation,
            promptSettings = capturePromptSettings(),
            systemPromptIdOverride = systemPromptIdOverride,
        )
        val resolved = resolvePromptTemplate(promptTemplate, selectedModelId)
        return GenerationContextProjectionSnapshot(
            config = baseConfig.copy(
                effectiveSystemPrompt = resolved.systemPrompt,
                userPrepend = resolved.userPrepend,
                userPostpend = resolved.userPostpend,
                assistantPrepend = resolved.assistantPrepend,
                assistantPostpend = resolved.assistantPostpend,
                promptTemplate = promptTemplate,
            ),
            context = projectionContext,
        )
    }

    private suspend fun buildGenerationPair(
        providerName: String,
        modelId: String,
        activeKey: String,
        resolvedSystemPrompt: String?,
        resolvedUserPrepend: String?,
        resolvedUserPostpend: String?,
        effectiveSettings: ConversationSettings,
        currentId: String,
        applyLowContextMode: Boolean,
        includeSkillCatalog: Boolean,
        automationCaller: Boolean = false,
        phoneToolsEnabled: Boolean = true,
    ): Pair<GenerationConfig, GenerationContext> {
        val lowContextModeEnabled =
            applyLowContextMode &&
                providerName == Constants.PROVIDER_LOCAL &&
                effectiveSettings.lowContextModeEnabled == true
        val imageGenModel = settings.imageGenModel.value
        val imageGenProvider = imageGenModel?.let { providerRegistry.providerForModel(it) }.orEmpty()
        val transcriptionModel = settings.imageTranscriptionModel.value
        val cacheProviders = settings.customProviders.value
        val cacheEnabled = settings.anthropicCacheEnabled.value
        val cacheTtl = settings.anthropicCacheTtl.value
        val transcriptionProviderName = resolveTranscriptionProviderName(transcriptionModel)
        val configuredSkillReadAccess = settings.accessSkills.value
        val skillReadAccess = configuredSkillReadAccess && includeSkillCatalog
        val skillModifyAccess = skillReadAccess && settings.accessSkillsModify.value
        val skillCatalog = if (skillReadAccess) skillManager.catalog() else ""
        val responsesApiEnabled = isResponsesApiEnabledForProvider(
            providerName = providerName,
            builtInOpenAiEnabled = settings.openAiResponsesApiEnabled.value,
            customProviders = settings.customProviders.value,
        )
        val apiModelId = ModelId.parse(providerRegistry.canonicalModelId(modelId)).modelName
        val phoneConfig = settings.phoneUse.value
        val thinking = effectiveSettings.thinkingEnabled ?: settings.thinkingEnabled.value
        val deepSeekSearch = supportsDeepSeekSearch(providerName) && thinking &&
            com.newoether.agora.api.openai.supportsDeepSeekWebSearch(apiModelId)
        val config = GenerationConfig(
            anthropicCacheEnabled = isAnthropicCacheEnabledForProvider(providerName, cacheEnabled, cacheProviders),
            anthropicCacheTtl = anthropicCacheTtlForProvider(providerName, cacheTtl, cacheProviders),
            promptCacheKeyEnabled = isPromptCacheKeyEnabledForProvider(providerName, cacheProviders),
            providerName = providerName,
            modelId = apiModelId,
            apiKey = activeKey,
            effectiveSystemPrompt = resolvedSystemPrompt,
            maxContextWindow = ContextBudget.normalize(
                effectiveSettings.contextWindow ?: settings.maxContextWindow.value
            ),
            codeExecutionEnabled = if (lowContextModeEnabled) false
            else effectiveSettings.codeExecutionEnabled ?: settings.codeExecutionEnabled.value,
            googleSearchEnabled = if (lowContextModeEnabled) false
            else effectiveSettings.googleSearchEnabled ?: settings.googleSearchEnabled.value,
            thinkingEnabled = thinking,
            thinkingLevel = effectiveSettings.thinkingLevel ?: settings.thinkingLevel.value,
            thinkingBudgetEnabled = effectiveSettings.thinkingBudgetEnabled ?: settings.thinkingBudgetEnabled.value,
            thinkingBudgetTokens = effectiveSettings.thinkingBudgetTokens ?: settings.thinkingBudgetTokens.value,
            openAiServiceTier = OpenAiServiceTiers.requestValue(
                enabled = effectiveSettings.openAiServiceTierEnabled == true,
                value = effectiveSettings.openAiServiceTier,
                responsesApiEnabled = responsesApiEnabled,
                modelId = apiModelId,
                officialProvider = providerName in setOf(Constants.PROVIDER_OPENAI, Constants.PROVIDER_CHATGPT),
            ),
            responsesApiEnabled = responsesApiEnabled,
            openAiWebSearchEnabled =
                !lowContextModeEnabled &&
                    effectiveSettings.openAiWebSearchEnabled == true && (responsesApiEnabled || deepSeekSearch),
            baseUrl = providerRegistry.getEffectiveBaseUrl(providerName),
            userPrepend = resolvedUserPrepend,
            userPostpend = resolvedUserPostpend,
            lowContextModeEnabled = lowContextModeEnabled,
            replayReasoningInHistory = settings.replayReasoningInHistory.value,
            temperature = effectiveSettings.temperature,
            maxTokens = effectiveSettings.maxTokens,
            topP = effectiveSettings.topP,
            frequencyPenalty = effectiveSettings.frequencyPenalty,
            presencePenalty = effectiveSettings.presencePenalty,
            phoneMaxScreenshots = phoneConfig.maxScreenshots,
        )
        val enabledModelIds = settings.enabledModels.value.toSet()
        val subagentModelIds = settings.subagentEnabledModels.value.orEmpty()
            .intersect(enabledModelIds).sorted()
        val hindsightSettings = settings.hindsightMemory.value
        val genCtx = GenerationContext(
            phoneEnabled = PHONE_USE_SUPPORTED && phoneToolsEnabled && phoneConfig.enabled,
            phoneMode = phoneConfig.mode,
            phoneAllowAutomation = phoneConfig.allowAutomation,
            phoneReady = PHONE_USE_SUPPORTED && phoneToolsEnabled && phoneConfig.enabled && !lowContextModeEnabled &&
                (!automationCaller || phoneConfig.allowAutomation) && phoneReady(phoneConfig.mode),
            automationCaller = automationCaller,
            conversationId = currentId,
            todoEnabled = settings.todoEnabled.value,
            goalEnabled = settings.plan.goalEnabled.value,
            planAfterCompact = settings.plan.planAfterCompact.value && !lowContextModeEnabled,
            subagentToolsEnabled = settings.subagentToolsEnabled.value,
            subagentDeleteEnabled = settings.subagentDeleteEnabled.value,
            enabledModelIds = enabledModelIds.sorted(),
            subagentModelIds = subagentModelIds,
            subagentRecommendedModel = settings.subagentRecommendedModel.value
                ?.takeIf { it in subagentModelIds },
            accessSavedMemories = settings.accessSavedMemories.value,
            accessActiveMemory = settings.accessActiveMemory.value,
            skillReadAccess = skillReadAccess,
            skillModifyAccess = skillModifyAccess,
            skillCatalog = skillCatalog,
            accessPastConversations = settings.accessPastConversations.value,
            modelSearchMethod = settings.modelSearchMethod.value,
            activeEmbeddingConfig = ragManager.activeEmbeddingModel.value,
            embeddingApiKey = ragManager.resolveEmbeddingApiKey() ?: "",
            ragThreshold = settings.ragThreshold.value,
            searchMatchLimit = settings.searchMatchLimit.value,
            searchContextWindow = settings.searchContextWindow.value,
            webSearchEnabled = effectiveSettings.webSearchEnabled ?: settings.webSearchEnabled.value,
            webSearchApiKeys = settings.webSearchApiKeys.value,
            webSearchProvider = settings.webSearchProvider.value,
            webSearchNumResults = settings.webSearchNumResults.value,
            webSearchBaseUrl = settings.webSearchBaseUrl.value,
            imageGenEnabled = settings.imageGenEnabled.value && imageGenModel?.contains(":") == true,
            askUserEnabled = settings.askUserEnabled.value,
            askUserTimeoutMinutes = settings.askUserTimeoutMinutes.value,
            imageGenApiKey = resolveImageGenApiKey(imageGenModel),
            imageGenBaseUrl = resolveImageGenBaseUrl(imageGenModel),
            imageGenProviderName = imageGenProvider,
            imageGenProtocol = imageGenModel?.let {
                settings.customProviders.value.firstOrNull { it.name == imageGenProvider || it.ownsIdentity(imageGenProvider) }?.protocol?.wireValue
                    ?: when (imageGenProvider) {
                        Constants.PROVIDER_GOOGLE -> "google"
                        Constants.PROVIDER_LOCAL, Constants.PROVIDER_ANTHROPIC -> "unsupported"
                        else -> "openai"
                    }
            } ?: "openai",
            imageGenModel = resolveImageGenModelId(imageGenModel),
            imageGenSize = settings.imageGenSize.value,
            automationToolsEnabled = settings.automationToolsEnabled.value,
            mcpToolsEnabled = settings.mcpToolsEnabled.value,
            hindsightMemoryEnabled = hindsightSettings.enabled,
            hindsightMemoryBaseUrl = hindsightSettings.config.baseUrl,
            hindsightMemoryBankId = hindsightSettings.config.bankId,
            hindsightMemoryApiKey = hindsightSettings.config.apiKey,
            hindsightMemoryProjectName = hindsightSettings.projectName,
            hindsightMemoryScoping = hindsightSettings.scoping,
            hindsightMemoryGlobalScopeEnabled = hindsightSettings.globalScopeEnabled,
            hindsightMemoryRecallBudget = hindsightSettings.recallBudget,
            hindsightMemoryRecallMaxTokens = hindsightSettings.recallMaxTokens,
            hindsightMemoryRecallTimeoutMs = hindsightSettings.recallTimeoutMs,
            hindsightMemoryRetainTimeoutMs = hindsightSettings.retainTimeoutMs,
            hindsightMemoryReflectTimeoutMs = hindsightSettings.reflectTimeoutMs,
            hindsightMemoryMentalModelsEnabled = hindsightSettings.mentalModelsEnabled,
            shellEnabled = effectiveSettings.shellEnabled ?: settings.shellEnabled.value,
            disabledToolGroups = effectiveSettings.disabledToolGroups.orEmpty(),
            shellDevices = settings.shellDevices.value,
            sandboxEnabled = settings.sandboxEnabled.value,
            sandboxSharedStorageEnabled = settings.sandboxSharedStorageEnabled.value,
            // Keyed on THIS generation's model, not the UI's currently-selected one — a queued
            // or parallel-conversation generation must not inherit another conversation's model.
            imageTranscriptionEnabled =
                settings.imageTranscriptionEnabled.value &&
                    settings.imageTranscriptionEnabledModels.value.contains(modelId),
            imageTranscriptionModel = transcriptionModel,
            imageTranscriptionBatchSize = settings.imageTranscriptionBatchSize.value,
            imageTranscriptionPrompt = settings.imageTranscriptionPrompt.value,
            transcriptionProviderName = transcriptionProviderName,
            transcriptionAnthropicCacheEnabled = isAnthropicCacheEnabledForProvider(
                transcriptionProviderName, cacheEnabled, cacheProviders,
            ),
            transcriptionAnthropicCacheTtl = anthropicCacheTtlForProvider(
                transcriptionProviderName, cacheTtl, cacheProviders,
            ),
            transcriptionModelId = resolveTranscriptionModelId(transcriptionModel),
            transcriptionApiKey = resolveTranscriptionApiKey(transcriptionModel),
            transcriptionBaseUrl = resolveTranscriptionBaseUrl(transcriptionModel)
        )
        return Pair(config, genCtx)
    }

    private data class PromptSettingsSnapshot(
        val activeSystemPromptId: String?,
        val systemPrompts: List<SystemPromptEntry>,
    )

    private fun capturePromptSettings() = PromptSettingsSnapshot(
        activeSystemPromptId = settings.activeSystemPromptId.value,
        systemPrompts = settings.systemPrompts.value.toList(),
    )

    data class ResolvedPrompt(
        val systemPrompt: String?,
        val userPrepend: String?,
        val userPostpend: String?,
        val assistantPrepend: String? = null,
        val assistantPostpend: String? = null,
    )

    private suspend fun capturePromptTemplate(
        currentId: String,
        conversationOverride: ChatEntity?,
        promptSettings: PromptSettingsSnapshot,
        systemPromptIdOverride: String? = null,
    ): GenerationPromptTemplate = withContext(Dispatchers.Default) {
        val conversation = conversationOverride ?: convRepo.getConversation(currentId)
        val targetPromptId = systemPromptIdOverride
            ?: conversation?.systemPromptId
            ?: promptSettings.activeSystemPromptId
        val entry = promptSettings.systemPrompts.find { it.id == targetPromptId }
        // The active-memory access switch only governs the tools. The prompt always carries the
        // stored active memory so turning the tools off cannot erase context. It is frozen here,
        // once per Run, rather than re-read on every Provider pass.
        val activeMemory = withContext(Dispatchers.IO) { memoryManager.getActiveMemory() }
        // The skill catalog is frozen with it, once per Run.
        val usesMemoryCatalog = entry != null && sequenceOf(
            entry.resolvedSystemItems, entry.resolvedUserItems, entry.resolvedAssistantItems,
        ).any { items -> items.any {
            it.type == com.newoether.agora.data.PromptItemType.PREDEFINED &&
                it.value == PredefinedVariables.MEMORY_CATALOG
        } }
        val memoryCatalog = if (usesMemoryCatalog && settings.accessSavedMemories.value &&
            "memory" !in buildEffectiveConversationSettings(currentId).disabledToolGroups.orEmpty()
        ) withContext(Dispatchers.IO) { memoryManager.catalog() } else ""
        val skillCatalog = if (settings.accessSkills.value) skillManager.catalog() else ""
        GenerationPromptTemplate(
            systemItems = entry?.resolvedSystemItems?.toList().orEmpty(),
            userItems = entry?.resolvedUserItems?.toList()
                ?: PredefinedVariables.normalizeMessageTemplate(emptyList()),
            assistantItems = entry?.resolvedAssistantItems?.toList()
                ?: PredefinedVariables.normalizeMessageTemplate(emptyList()),
            activeMemory = activeMemory,
            memoryCatalog = memoryCatalog,
            skillCatalog = skillCatalog,
        )
    }

    private fun createRequestResolver(
        conversationId: String,
        promptTemplate: GenerationPromptTemplate,
        activeModel: String,
        phoneMaxScreenshots: Int,
        autoRecallAllowed: Boolean = true,
    ): ProviderRequestResolver = ProviderRequestResolver { messages, providerConfig ->
        val resolved = resolvePromptTemplate(promptTemplate, activeModel)
        val extraPrompt = extraSystemPromptProvider?.invoke(conversationId)?.trim().orEmpty()
        // First-turn Hindsight recall lands only when an ordinary Run opens the conversation;
        // Compact and subagent requests never see it.
        val hindsightBlock = if (autoRecallAllowed) {
            hindsightAutoRecall.firstTurnBlock(conversationId, messages, settings.hindsightMemory.value)
        } else {
            ""
        }
        val promptParts = listOfNotNull(
            resolved.systemPrompt?.takeIf(String::isNotBlank),
            extraPrompt.takeIf(String::isNotEmpty),
            hindsightBlock.takeIf(String::isNotEmpty),
        )
        val effectiveSystemPrompt = when {
            promptParts.isEmpty() -> resolved.systemPrompt
            else -> promptParts.joinToString("\n\n")
        }
        // One cost model per request: the fixed cost, the trimming and the indicator must agree.
        val costs = ContextCostModels.forModel(
            providerConfig.modelId, com.newoether.agora.api.LocalModelRuntime::exactTokenCountOrNull,
        )
        val fixedTokenCost = CostModelContextEstimator(costs).estimateFixed(
            systemPrompt = effectiveSystemPrompt,
            tools = providerConfig.tools.orEmpty(),
            initialUserPrompt = null,
            codeExecutionEnabled = providerConfig.codeExecutionEnabled,
            googleSearchEnabled = providerConfig.googleSearchEnabled,
            openAiWebSearchEnabled = providerConfig.openAiWebSearchEnabled,
        )
        val providerTokenBudget =
            (providerConfig.maxContextWindow - fixedTokenCost).coerceAtLeast(1)
        val projectedMessages = projectGenerationInputMessages(
            messages = messages,
            includeImages = providerConfig.includeImages,
            userPrepend = resolved.userPrepend,
            userPostpend = resolved.userPostpend,
            assistantPrepend = resolved.assistantPrepend,
            assistantPostpend = resolved.assistantPostpend,
            phoneMaxScreenshots = phoneMaxScreenshots,
        )
        ProviderRequestInput(
            messages = prepareMessages(
                projectedMessages,
                providerTokenBudget,
                includeAssistantReasoning = providerConfig.includeAssistantReasoning,
                costs = costs,
            ),
            systemPrompt = effectiveSystemPrompt,
        )
    }

    private suspend fun resolvePromptTemplate(
        promptTemplate: GenerationPromptTemplate,
        activeModel: String,
    ): ResolvedPrompt = resolveGenerationPromptTemplate(
        promptTemplate = promptTemplate,
        modelId = providerRegistry.canonicalModelId(activeModel),
    )
}
