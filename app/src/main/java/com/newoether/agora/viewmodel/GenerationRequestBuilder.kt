package com.newoether.agora.viewmodel

import com.newoether.agora.data.normalizeWebSearchProvider
import com.newoether.agora.tool.PhoneGrant
import com.newoether.agora.tool.SubagentGrant
import com.newoether.agora.tool.MemoryAccess
import com.newoether.agora.tool.SkillAccess
import com.newoether.agora.tool.HistorySearchAccess
import com.newoether.agora.tool.WebSearchAccess
import com.newoether.agora.tool.AskUserGrant
import com.newoether.agora.tool.ImageGenerationSettings
import com.newoether.agora.data.userCaFor
import android.content.Context
import com.newoether.agora.PHONE_USE_SUPPORTED
import com.newoether.agora.R
import com.newoether.agora.api.ProviderRequestInput
import com.newoether.agora.api.ProviderRequestResolver
import com.newoether.agora.api.util.prepareMessages
import com.newoether.agora.api.util.tokens.ContextCostModels
import com.newoether.agora.api.util.tokens.CostModelContextEstimator
import com.newoether.agora.data.ConversationSettings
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
import com.newoether.agora.data.repository.defaultContextFor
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
) {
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
            // Keep absence until the request model is known. A separate compact model
            // must not inherit a default resolved for the conversation model.
            contextWindow = overrides.contextWindow,
            temperature = overrides.temperature ?: settings.generation.defaultTemperature.state.value,
            maxTokens = overrides.maxTokens ?: settings.generation.defaultMaxTokens.state.value,
            topP = overrides.topP ?: settings.generation.defaultTopP.state.value,
            frequencyPenalty = overrides.frequencyPenalty ?: settings.generation.defaultFrequencyPenalty.state.value,
            presencePenalty = overrides.presencePenalty ?: settings.generation.defaultPresencePenalty.state.value,
            codeExecutionEnabled = overrides.codeExecutionEnabled ?: settings.generation.codeExecutionEnabled.value,
            googleSearchEnabled = overrides.googleSearchEnabled ?: settings.generation.googleSearchEnabled.value,
            openAiWebSearchEnabled = overrides.openAiWebSearchEnabled ?: true,
            thinkingEnabled = overrides.thinkingEnabled ?: settings.generation.thinkingEnabled.state.value,
            thinkingLevel = overrides.thinkingLevel ?: settings.generation.thinkingLevel.state.value,
            thinkingBudgetEnabled = overrides.thinkingBudgetEnabled ?: settings.generation.thinkingBudgetEnabled.state.value,
            thinkingBudgetTokens = overrides.thinkingBudgetTokens ?: settings.generation.thinkingBudgetTokens.state.value,
            openAiServiceTierEnabled =
                overrides.openAiServiceTierEnabled ?: settings.generation.openAiServiceTierEnabled.state.value,
            openAiServiceTier = OpenAiServiceTiers.normalize(
                overrides.openAiServiceTier ?: settings.generation.openAiServiceTier.state.value,
            ),
            webSearchEnabled = if (settings.webSearch.webSearchEnabled.state.value) (overrides.webSearchEnabled ?: true) else false,
            shellEnabled = if (settings.tools.shellEnabled.state.value) (overrides.shellEnabled ?: true) else false,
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
        val (baseConfig, context, transcription) = prepareGenerationInputs(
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
                settings.tools.accessSkills.state.value &&
                    !(
                        providerName == Constants.PROVIDER_LOCAL &&
                            effectiveSettings.lowContextModeEnabled == true
                        ),
        )
        val compactPreserveSystemPrompt = settings.compaction.contextCompactPreserveSystemPrompt.state.value
        // Preserve Context reuses the ordinary model so the request prefix can hit the prompt
        // cache; a separate Compact model only applies to the legacy replace-the-prompt mode.
        val compactModel = if (compactPreserveSystemPrompt) {
            selectedModelId
        } else {
            settings.compaction.contextCompactModel.state.value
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
                ),
            )
        }
        val titleGenerationEnabled = settings.titles.titleGenerationEnabled.state.value
        val (compactGenerationConfig, compactTools, compactTranscription) = if (compactPreserveSystemPrompt) {
            // Identical to an ordinary turn: system prompt, templates, tools, sampling, history.
            PreparedGeneration(ordinaryConfig, context, transcription)
        } else {
            prepareGenerationInputs(
                providerName = compactProviderName,
                modelId = compactModel,
                activeKey = compactKey,
                resolvedSystemPrompt = settings.compaction.contextCompactPrompt.state.value,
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
            enabled = settings.compaction.contextCompactEnabled.state.value,
            thresholdPercent = settings.compaction.contextCompactThresholdPercent.state.value,
            request = CompactRequest(
                model = compactModel,
                prompt = settings.compaction.contextCompactPrompt.state.value,
                retainLogicalMessages = settings.compaction.contextCompactRetainCount.state.value,
                preserveSystemPrompt = compactPreserveSystemPrompt,
            ),
            providerName = compactProviderName,
            apiKey = compactKey,
            baseUrl = providerRegistry.getEffectiveBaseUrl(compactProviderName),
            responsesApiEnabled = isResponsesApiEnabledForProvider(
                providerName = compactProviderName,
                builtInOpenAiEnabled = settings.generation.openAiResponsesApiEnabled.value,
                customProviders = settings.customProviders.value,
            ),
            provider = providerInstances[compactProviderName],
            configured = providerRegistry.isConfigured(compactProviderName, compactKey),
            generationConfig = compactGenerationConfig.copy(retries = ordinaryConfig.retries),
            providerInstances = providerInstances,
            generationContext = compactTools.copy(
                plans = compactTools.plans.copy(
                    planAfterCompact = context.plans.planAfterCompact, plan = conversation?.planSnapshot(),
                ),
                shell = context.shell,
            ),
            transcription = compactTranscription,
        )
        return GenerationAdmissionSnapshot(
            conversationId = conversationId,
            runId = runId,
            selectedModelId = selectedModelId,
            config = ordinaryConfig,
            context = context.forConversation(conversation?.planSnapshot(), isSubagent),
            transcription = transcription,
            providerInstances = providerInstances,
            automaticCompact = automaticCompact.copy(
                mainModelId = ordinaryConfig.modelId,
                mainImageTranscriptionEnabled = transcription.imageTranscriptionEnabled,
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
        val (baseConfig, context, transcription) = prepareGenerationInputs(
            preview = true,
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
                settings.tools.accessSkills.state.value &&
                    !(
                        providerName == Constants.PROVIDER_LOCAL &&
                            effectiveSettings.lowContextModeEnabled == true
                        ),
        )
        val conversation = convRepo.getConversation(conversationId)
        val isSubagent = conversation?.parentConversationId != null
        val projectionContext = context.forConversation(conversation?.planSnapshot(), isSubagent)
        if (baseConfig.lowContextModeEnabled) {
            return GenerationContextProjectionSnapshot(
                baseConfig, projectionContext, transcription.imageTranscriptionEnabled,
            )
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
            imageTranscriptionEnabled = transcription.imageTranscriptionEnabled,
        )
    }

    private data class PreparedGeneration(
        val config: GenerationConfig,
        val tools: ToolAdmission,
        val transcription: ImageTranscription,
    )

    private suspend fun prepareGenerationInputs(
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
        preview: Boolean = false,
    ): PreparedGeneration {
        val lowContextModeEnabled =
            applyLowContextMode &&
                providerName == Constants.PROVIDER_LOCAL &&
                effectiveSettings.lowContextModeEnabled == true
        val imageGenModel = settings.images.imageGenModel.state.value
        val imageGenProvider = imageGenModel?.let { providerRegistry.providerForModel(it) }.orEmpty()
        val transcriptionModel = settings.images.imageTranscriptionModel.state.value
        val cacheProviders = settings.customProviders.value
        val cacheEnabled = settings.anthropicCacheEnabled.value
        val cacheTtl = settings.anthropicCacheTtl.value
        val transcriptionProviderName = resolveTranscriptionProviderName(transcriptionModel)
        val configuredSkillReadAccess = settings.tools.accessSkills.state.value
        val skillReadAccess = configuredSkillReadAccess && includeSkillCatalog
        val skillModifyAccess = skillReadAccess && settings.tools.accessSkillsModify.value
        val responsesApiEnabled = isResponsesApiEnabledForProvider(
            providerName = providerName,
            builtInOpenAiEnabled = settings.generation.openAiResponsesApiEnabled.value,
            customProviders = settings.customProviders.value,
        )
        val apiModelId = ModelId.parse(providerRegistry.canonicalModelId(modelId)).modelName
        val phoneConfig = settings.phoneUse.value
        val thinking = effectiveSettings.thinkingEnabled ?: settings.generation.thinkingEnabled.state.value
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
            maxContextWindow = ContextBudget.forConversation(
                effectiveSettings.contextWindow, settings.defaultContextFor(modelId),
            ),
            codeExecutionEnabled = if (lowContextModeEnabled) false
            else effectiveSettings.codeExecutionEnabled ?: settings.generation.codeExecutionEnabled.value,
            googleSearchEnabled = if (lowContextModeEnabled) false
            else effectiveSettings.googleSearchEnabled ?: settings.generation.googleSearchEnabled.value,
            thinkingEnabled = thinking,
            thinkingLevel = effectiveSettings.thinkingLevel ?: settings.generation.thinkingLevel.state.value,
            thinkingBudgetEnabled = effectiveSettings.thinkingBudgetEnabled ?: settings.generation.thinkingBudgetEnabled.state.value,
            thinkingBudgetTokens = effectiveSettings.thinkingBudgetTokens ?: settings.generation.thinkingBudgetTokens.state.value,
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
            baseUrl = if (preview) null else providerRegistry.getEffectiveBaseUrl(providerName),
            userPrepend = resolvedUserPrepend,
            userPostpend = resolvedUserPostpend,
            lowContextModeEnabled = lowContextModeEnabled,
            replayReasoningInHistory = settings.generation.replayReasoningInHistory.state.value,
            retries = settings.generationRetries.value,
            userCa = if (preview) null else settings.userCaFor(providerName),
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
        val webProvider = normalizeWebSearchProvider(settings.webSearch.webSearchProvider.state.value)
        val webEnabled = effectiveSettings.webSearchEnabled ?: settings.webSearch.webSearchEnabled.state.value
        val historyEnabled = settings.tools.accessPastConversations.state.value
        val tools = ToolAdmission(
            conversationId = currentId,
            phone = PhoneGrant(
                phoneEnabled = PHONE_USE_SUPPORTED && phoneToolsEnabled && phoneConfig.enabled,
                phoneMode = phoneConfig.mode,
                phoneAllowAutomation = phoneConfig.allowAutomation,
                phoneReady = PHONE_USE_SUPPORTED && phoneToolsEnabled && phoneConfig.enabled && !lowContextModeEnabled &&
                    (!automationCaller || phoneConfig.allowAutomation) && phoneReady(phoneConfig.mode),
                automationCaller = automationCaller,
            ),
            plans = PlanAccess(
                todoEnabled = settings.tools.todoEnabled.state.value,
                goalEnabled = settings.plan.goalEnabled.value,
                planAfterCompact = settings.plan.planAfterCompact.value && !lowContextModeEnabled,
            ),
            subagents = SubagentGrant(
                subagentToolsEnabled = settings.automation.subagentToolsEnabled.state.value,
                subagentDeleteEnabled = settings.automation.subagentDeleteEnabled.state.value,
                subagentModelIds = subagentModelIds,
                subagentRecommendedModel = settings.subagentRecommendedModel.value?.takeIf { it in subagentModelIds },
            ),
            memory = MemoryAccess(settings.tools.accessSavedMemories.state.value, settings.tools.accessActiveMemory.state.value),
            skills = SkillAccess(skillReadAccess, skillModifyAccess),
            history = HistorySearchAccess(
                currentId, historyEnabled, settings.search.modelSearchMethod.state.value,
                settings.search.searchMatchLimit.state.value, settings.search.searchContextWindow.state.value,
                SemanticSearchInput(
                    if (preview || !historyEnabled) null else ragManager.activeEmbeddingModel.value,
                    if (preview || !historyEnabled) "" else ragManager.resolveEmbeddingApiKey().orEmpty(),
                    settings.search.ragThreshold.state.value,
                ),
            ),
            web = WebSearchAccess(
                webEnabled, settings.webSearch.webSearchNumResults.state.value, webProvider,
                if (preview) "" else settings.webSearch.webSearchBaseUrl.state.value,
                if (preview || !webEnabled) "" else settings.webSearchApiKeys.value[webProvider].orEmpty(),
            ),
            ask = AskUserGrant(settings.tools.askUserEnabled.state.value, settings.tools.askUserTimeoutMinutes.state.value),
            image = if (settings.images.imageGenEnabled.state.value && imageGenModel?.contains(":") == true) ImageGenerationSettings(
                imageGenApiKey = if (preview) "" else resolveImageGenApiKey(imageGenModel),
                imageGenBaseUrl = if (preview) "" else resolveImageGenBaseUrl(imageGenModel),
                imageGenProviderName = imageGenProvider,
                imageGenUserCa = if (preview) null else settings.userCaFor(imageGenProvider),
                imageGenProtocol = settings.customProviders.value.firstOrNull {
                    it.name == imageGenProvider || it.ownsIdentity(imageGenProvider)
                }?.protocol?.wireValue ?: when (imageGenProvider) {
                    Constants.PROVIDER_GOOGLE -> "google"
                    Constants.PROVIDER_LOCAL, Constants.PROVIDER_ANTHROPIC -> "unsupported"
                    else -> "openai"
                },
                imageGenModel = resolveImageGenModelId(imageGenModel),
                imageGenSize = settings.images.imageGenSize.state.value,
            ) else null,
            automationToolsEnabled = settings.automation.automationToolsEnabled.state.value,
            mcpToolsEnabled = settings.mcp.enabled.state.value,
            disabledToolGroups = effectiveSettings.disabledToolGroups.orEmpty().toSet(),
            shell = ShellGrant(
                shellEnabled = effectiveSettings.shellEnabled ?: settings.tools.shellEnabled.state.value,
                sandboxEnabled = settings.tools.sandboxEnabled.state.value,
                sandboxSharedStorageEnabled = settings.sandboxSharedStorageEnabled.value,
                shellDevices = settings.shellDevices.value.filter { it.enabled },
                currentShellDevices = { if (settings.tools.shellEnabled.state.value) settings.shellDevices.value else emptyList() },
            ).let { if (preview) it.forPreview() else it },
        )
        // A queued run follows its admitted model even if the visible conversation changes.
        val transcribe = settings.images.imageTranscriptionEnabled.state.value && modelId in settings.images.imageTranscriptionEnabledModels.value
        val transcription = if (preview || !transcribe) ImageTranscription(transcribe) else ImageTranscription(
            imageTranscriptionEnabled = true,
            imageTranscriptionPrompt = settings.images.imageTranscriptionPrompt.state.value,
            transcriptionProviderName = transcriptionProviderName,
            transcriptionUserCa = settings.userCaFor(transcriptionProviderName),
            transcriptionAnthropicCacheEnabled = isAnthropicCacheEnabledForProvider(
                transcriptionProviderName, cacheEnabled, cacheProviders,
            ),
            transcriptionAnthropicCacheTtl = anthropicCacheTtlForProvider(
                transcriptionProviderName, cacheTtl, cacheProviders,
            ),
            transcriptionModelId = resolveTranscriptionModelId(transcriptionModel),
            transcriptionApiKey = resolveTranscriptionApiKey(transcriptionModel),
            transcriptionBaseUrl = resolveTranscriptionBaseUrl(transcriptionModel),
        )
        return PreparedGeneration(config, tools, transcription)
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
        check(targetPromptId !in memoryManager.blockedPrompts) { "Review the system prompt conflict before sending." }
        if (memoryManager.activeBlocked && entry != null) {
            check(sequenceOf(entry.resolvedSystemItems, entry.resolvedUserItems, entry.resolvedAssistantItems)
                .flatten().none { it.value == PredefinedVariables.ACTIVE_MEMORY &&
                    it.type == com.newoether.agora.data.PromptItemType.PREDEFINED }) {
                "Review the Active Memory conflict before sending."
            }
        }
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
        val memoryCatalog = if (usesMemoryCatalog && settings.tools.accessSavedMemories.state.value &&
            "memory" !in buildEffectiveConversationSettings(currentId).disabledToolGroups.orEmpty()
        ) withContext(Dispatchers.IO) { memoryManager.catalog() } else ""
        val skillCatalog = if (settings.tools.accessSkills.state.value) skillManager.catalog() else ""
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
    ): ProviderRequestResolver = ProviderRequestResolver { messages, providerConfig ->
        val resolved = resolvePromptTemplate(promptTemplate, activeModel)
        val extraPrompt = extraSystemPromptProvider?.invoke(conversationId)?.trim().orEmpty()
        val effectiveSystemPrompt = when {
            extraPrompt.isEmpty() -> resolved.systemPrompt
            resolved.systemPrompt.isNullOrBlank() -> extraPrompt
            else -> "${resolved.systemPrompt}\n\n$extraPrompt"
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
