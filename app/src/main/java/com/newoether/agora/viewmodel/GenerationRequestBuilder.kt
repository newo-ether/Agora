package com.newoether.agora.viewmodel

import com.newoether.agora.tool.AutomationScope

import com.newoether.agora.data.normalizeWebSearchProvider
import com.newoether.agora.tool.PhoneGrant
import com.newoether.agora.tool.SubagentGrant
import com.newoether.agora.tool.MemoryAccess
import com.newoether.agora.tool.SkillAccess
import com.newoether.agora.tool.HistorySearchAccess
import com.newoether.agora.tool.WebSearchAccess
import com.newoether.agora.tool.AskUserGrant
import com.newoether.agora.tool.ImageGenerationSettings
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
import com.newoether.agora.data.PromptCatalog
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
import com.newoether.agora.model.ContextBudget
import com.newoether.agora.model.OpenAiServiceTiers
import com.newoether.agora.model.apiModelName
import com.newoether.agora.util.Constants
import com.newoether.agora.util.appLanguageResources
import com.newoether.agora.data.accountLabel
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
    private val remoteRevision: suspend () -> String? = { null },
) {
    private val voicePrompt = java.util.concurrent.atomic.AtomicReference<((String) -> String?)?>()

    internal fun attachVoicePrompt(read: (String) -> String?): AutoCloseable {
        // Allocate a distinct identity even if two pages register the same function.
        val owner: (String) -> String? = { id -> read(id) }
        voicePrompt.set(owner)
        return AutoCloseable { voicePrompt.compareAndSet(owner, null) }
    }

    internal fun voicePromptFor(conversationId: String): String? {
        val owner = voicePrompt.get() ?: return null
        val result = owner(conversationId)
        return if (voicePrompt.get() === owner) result else null
    }

    /** Foreground validation never hands the credential itself to the UI. */
    internal suspend fun awaitConfiguredProvider(modelId: String, report: (String) -> Unit): String? {
        val directory = providerRegistry.capture()
        val name = directory.providerForModel(modelId)
        if (directory.isConfigured(name)) return name
        val resources = appContext.appLanguageResources(settings.application.appLanguage.value)
        val display = providerDisplayName(name, directory.customProviders)
        val label = if (directory.customProviders.any { it.name == display }) display
            else accountLabel(display, resources.getString(R.string.provider_account_name))
        report(resources.getString(R.string.no_api_key_for_provider, label))
        return null
    }

    internal suspend fun prepareForegroundSend(
        target: ForegroundSendTarget,
        composer: ConversationComposerSnapshot,
        validationContext: Context,
        report: (String) -> Unit,
        fromPhone: Boolean = false,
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
        val selectedProvider = awaitConfiguredProvider(target.modelId, report) ?: return null
        markStage("validate-provider")
        if (selectedProvider == Constants.PROVIDER_LOCAL) {
            val localModelId = target.modelId.substringAfter("${Constants.PROVIDER_LOCAL}:")
            val localConfig = settings.localModels.models.value.find { it.modelId == localModelId }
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
            fromPhone = fromPhone,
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
                overrides.lowContextModeEnabled ?: settings.localModels.lowContextMode.state.value,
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
        taskProviders: ProviderDirectory? = null,
        fromPhone: Boolean = false,
    ): GenerationAdmissionSnapshot {
        settings.awaitInitialLoad()
        val directory = taskProviders ?: providerRegistry.capture()
        val selectedModelId = directory.canonicalModelId(modelId)
        val providerName = directory.providerForModel(selectedModelId)
        val conversation = conversationOverride ?: convRepo.getConversation(conversationId)
        val isSubagent = conversation?.parentConversationId != null
        val effectiveSettings = if (conversationOverride != null) {
            resolveEffectiveConversationSettings(
                conversationSettingsOverride ?: ConversationSettings(),
            )
        } else {
            buildEffectiveConversationSettings(conversationId)
        }
        check(directory.isConfigured(providerName)) {
            "Provider is no longer configured: $providerName"
        }
        val (baseConfig, context, transcription) = prepareGenerationInputs(
            providerName = providerName,
            modelId = selectedModelId,
            directory = directory,
            resolvedSystemPrompt = null,
            effectiveSettings = effectiveSettings,
            currentId = conversationId,
            applyLowContextMode = true,
            automationCaller = automationCaller,
            fromPhone = fromPhone,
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
                ?.let(directory::canonicalModelId)
                ?: selectedModelId
        }
        val compactProviderName = directory.providerForModel(compactModel)
        val providerInstances = directory.instances
        val ordinaryConfig = if (baseConfig.lowContextModeEnabled) {
            baseConfig.copy(
                prompt = baseConfig.prompt.copy(
                    effectiveSystemPrompt = null,
                    userPrepend = null,
                    userPostpend = null,
                    assistantPrepend = null,
                    assistantPostpend = null,
                    promptTemplate = null,
                    requestResolver = null,
                ),
            )
        } else resolvedPromptOverride?.let { override ->
            baseConfig.copy(
                prompt = baseConfig.prompt.copy(
                    effectiveSystemPrompt = override.systemPrompt,
                    userPrepend = override.userPrepend,
                    userPostpend = override.userPostpend,
                    assistantPrepend = override.assistantPrepend,
                    assistantPostpend = override.assistantPostpend,
                ),
            )
        } ?: run {
            val promptTemplate = capturePromptTemplate(
                currentId = conversationId,
                conversationOverride = conversation,
                promptSettings = settings.prompts.catalog.value,
            )
            baseConfig.copy(
                prompt = baseConfig.prompt.copy(
                    effectiveSystemPrompt = null,
                    userPrepend = null,
                    userPostpend = null,
                    assistantPrepend = null,
                    assistantPostpend = null,
                    promptTemplate = promptTemplate,
                    requestResolver = createRequestResolver(
                        conversationId, promptTemplate, selectedModelId, baseConfig.phoneMaxScreenshots,
                    ),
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
                directory = directory,
                resolvedSystemPrompt = settings.compaction.contextCompactPrompt.state.value,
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
                accounting = automaticCompact.accounting.copy(
                    mainModelId = ordinaryConfig.modelId,
                    mainImageTranscriptionEnabled = transcription.imageTranscriptionEnabled,
                    mainPhoneMaxScreenshots = ordinaryConfig.phoneMaxScreenshots,
                    userPrepend = ordinaryConfig.prompt.userPrepend,
                    userPostpend = ordinaryConfig.prompt.userPostpend,
                    assistantPrepend = ordinaryConfig.prompt.assistantPrepend,
                    assistantPostpend = ordinaryConfig.prompt.assistantPostpend,
                    mainPromptTemplate = ordinaryConfig.prompt.promptTemplate,
                ),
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
            directory = null,
            providerName = providerName,
            modelId = selectedModelId,
            resolvedSystemPrompt = null,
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
            promptSettings = settings.prompts.catalog.value,
            systemPromptIdOverride = systemPromptIdOverride,
        )
        val resolved = resolvePromptTemplate(promptTemplate, selectedModelId)
        return GenerationContextProjectionSnapshot(
            config = baseConfig.copy(
                prompt = baseConfig.prompt.copy(
                    effectiveSystemPrompt = resolved.systemPrompt,
                    userPrepend = resolved.userPrepend,
                    userPostpend = resolved.userPostpend,
                    assistantPrepend = resolved.assistantPrepend,
                    assistantPostpend = resolved.assistantPostpend,
                    promptTemplate = promptTemplate,
                ),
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
        directory: ProviderDirectory?,
        resolvedSystemPrompt: String?,
        effectiveSettings: ConversationSettings,
        currentId: String,
        applyLowContextMode: Boolean,
        includeSkillCatalog: Boolean,
        automationCaller: Boolean = false,
        phoneToolsEnabled: Boolean = true,
        fromPhone: Boolean = false,
    ): PreparedGeneration {
        val preview = directory == null
        fun providerOf(id: String) = directory?.providerForModel(id) ?: providerRegistry.providerForModel(id)
        fun canonical(id: String) = directory?.canonicalModelId(id) ?: providerRegistry.canonicalModelId(id)

        val lowContextModeEnabled =
            applyLowContextMode &&
                providerName == Constants.PROVIDER_LOCAL &&
                effectiveSettings.lowContextModeEnabled == true
        val imageGenModel = settings.images.imageGenModel.state.value
        val imageGenProvider = imageGenModel?.let(::providerOf).orEmpty()
        val transcriptionModel = settings.images.imageTranscriptionModel.state.value
        val cacheProviders = directory?.customProviders ?: settings.providers.customProviders.value
        val defaults = directory?.defaults ?: settings.providers.defaults.value
        val cacheEnabled = defaults.promptCache
        val cacheTtl = defaults.cacheTtl
        val transcriptionProviderName = transcriptionModel?.let(::providerOf).orEmpty()
        val configuredSkillReadAccess = settings.tools.accessSkills.state.value
        val skillReadAccess = configuredSkillReadAccess && includeSkillCatalog
        val skillModifyAccess = skillReadAccess && settings.tools.accessSkillsModify.value
        val responsesApiEnabled = isResponsesApiEnabledForProvider(
            providerName = providerName,
            builtInOpenAiEnabled = defaults.responsesApi,
            customProviders = cacheProviders,
        )
        val apiModelId = ModelId.parse(canonical(modelId)).modelName
        val phoneConfig = settings.phoneUse.value
        val thinking = effectiveSettings.thinkingEnabled ?: settings.generation.thinkingEnabled.state.value
        val deepSeekSearch = supportsDeepSeekSearch(providerName) && thinking &&
            com.newoether.agora.api.openai.supportsDeepSeekWebSearch(apiModelId)
        val config = GenerationConfig(
            providerOptions = GenerationProviderOptions(
                anthropicCacheEnabled = isAnthropicCacheEnabledForProvider(providerName, cacheEnabled, cacheProviders),
                anthropicCacheTtl = anthropicCacheTtlForProvider(providerName, cacheTtl, cacheProviders),
                promptCacheKeyEnabled = isPromptCacheKeyEnabledForProvider(providerName, cacheProviders),
                codeExecutionEnabled = if (lowContextModeEnabled) false
                else effectiveSettings.codeExecutionEnabled ?: settings.generation.codeExecutionEnabled.value,
                googleSearchEnabled = if (lowContextModeEnabled) false
                else effectiveSettings.googleSearchEnabled ?: settings.generation.googleSearchEnabled.value,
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
            ),
            providerName = providerName,
            modelId = apiModelId,
            endpoint = GenerationEndpoint(
                apiKey = directory?.activeKey(providerName).orEmpty(),
                baseUrl = directory?.getEffectiveBaseUrl(providerName),
                userCa = directory?.userCaFor(providerName),
            ),
            prompt = GenerationPrompt(
                effectiveSystemPrompt = resolvedSystemPrompt,
                userPrepend = null,
                userPostpend = null,
            ),
            maxContextWindow = ContextBudget.forConversation(
                effectiveSettings.contextWindow, settings.defaultContextFor(modelId),
            ),
            reasoning = GenerationReasoning(
                thinkingEnabled = thinking,
                thinkingLevel = effectiveSettings.thinkingLevel ?: settings.generation.thinkingLevel.state.value,
                thinkingBudgetEnabled = effectiveSettings.thinkingBudgetEnabled ?: settings.generation.thinkingBudgetEnabled.state.value,
                thinkingBudgetTokens = effectiveSettings.thinkingBudgetTokens ?: settings.generation.thinkingBudgetTokens.state.value,
                replayReasoningInHistory = settings.generation.replayReasoningInHistory.state.value,
            ),
            lowContextModeEnabled = lowContextModeEnabled,
            retries = settings.generation.retries.value,
            sampling = GenerationSampling(
                temperature = effectiveSettings.temperature,
                maxTokens = effectiveSettings.maxTokens,
                topP = effectiveSettings.topP,
                frequencyPenalty = effectiveSettings.frequencyPenalty,
                presencePenalty = effectiveSettings.presencePenalty,
            ),
            phoneMaxScreenshots = phoneConfig.maxScreenshots,
        )
        val enabledModelIds = settings.models.enabled.value.toSet()
        val subagentModelIds = settings.models.subagentEnabled.value.orEmpty()
            .intersect(enabledModelIds).sorted()
        val webProvider = normalizeWebSearchProvider(settings.webSearch.webSearchProvider.state.value)
        val webEnabled = effectiveSettings.webSearchEnabled ?: settings.webSearch.webSearchEnabled.state.value
        val historyEnabled = settings.tools.accessPastConversations.state.value
        val tools = ToolAdmission(
            conversationId = currentId,
            actions = InteractiveToolGrants(
                phone = PhoneGrant(
                    phoneEnabled = PHONE_USE_SUPPORTED && phoneToolsEnabled && phoneConfig.enabled,
                    phoneMode = phoneConfig.mode,
                    phoneAllowAutomation = phoneConfig.allowAutomation,
                    phoneReady = PHONE_USE_SUPPORTED && phoneToolsEnabled && phoneConfig.enabled && !lowContextModeEnabled &&
                        (!automationCaller || phoneConfig.allowAutomation) && phoneReady(phoneConfig.mode),
                    automationCaller = automationCaller,
                ),
                subagents = SubagentGrant(
                    subagentToolsEnabled = settings.automation.subagentToolsEnabled.state.value,
                    subagentDeleteEnabled = settings.automation.subagentDeleteEnabled.state.value,
                    subagentModelIds = subagentModelIds,
                    subagentRecommendedModel = settings.models.subagentRecommended.value?.takeIf { it in subagentModelIds },
                ),
                ask = AskUserGrant(settings.tools.askUserEnabled.state.value, settings.tools.askUserTimeoutMinutes.state.value),
                automationScope = if (settings.automation.automationToolsEnabled.state.value) AutomationScope.FULL
                    else AutomationScope.NONE,
                mcpToolsEnabled = settings.mcp.enabled.state.value,
                remoteRevision = if ((fromPhone || automationCaller || preview) && !lowContextModeEnabled)
                    remoteRevision() else null,
            ),
            plans = PlanAccess(
                todoEnabled = settings.tools.todoEnabled.state.value,
                goalEnabled = settings.plan.goalEnabled.state.value,
                planAfterCompact = settings.plan.planAfterCompact.state.value && !lowContextModeEnabled,
            ),
            memory = MemoryAccess(settings.tools.accessSavedMemories.state.value, settings.tools.accessActiveMemory.state.value),
            skills = SkillAccess(skillReadAccess, skillModifyAccess),
            history = HistorySearchAccess(
                currentId, historyEnabled, settings.search.modelSearchMethod.state.value,
                settings.search.searchMatchLimit.state.value, settings.search.searchContextWindow.state.value,
                SemanticSearchInput(
                    if (preview || !historyEnabled) null else ragManager.activeEmbeddingModel.value,
                    settings.search.ragThreshold.state.value,
                ),
            ),
            web = WebSearchAccess(
                webEnabled, settings.webSearch.webSearchNumResults.state.value, webProvider,
                if (preview) "" else settings.webSearch.baseUrl.value,
                if (preview || !webEnabled) "" else settings.webSearch.apiKeys.value[webProvider].orEmpty(),
            ),
            image = if (settings.images.imageGenEnabled.state.value && imageGenModel?.contains(":") == true) ImageGenerationSettings(
                imageGenApiKey = directory?.activeKey(imageGenProvider).orEmpty(),
                imageGenBaseUrl = directory?.getEffectiveBaseUrl(imageGenProvider)
                    ?: directory?.instances?.get(imageGenProvider)?.defaultBaseUrl.orEmpty(),
                imageGenProviderName = imageGenProvider,
                imageGenUserCa = directory?.userCaFor(imageGenProvider),
                imageGenProtocol = cacheProviders.firstOrNull {
                    it.name == imageGenProvider || it.ownsIdentity(imageGenProvider)
                }?.protocol?.wireValue ?: when (imageGenProvider) {
                    Constants.PROVIDER_GOOGLE -> "google"
                    Constants.PROVIDER_LOCAL, Constants.PROVIDER_ANTHROPIC -> "unsupported"
                    else -> "openai"
                },
                imageGenModel = ModelId.parse(canonical(imageGenModel)).apiModelName,
                imageGenSize = settings.images.imageGenSize.state.value,
            ) else null,
            disabledToolGroups = effectiveSettings.disabledToolGroups.orEmpty().toSet(),
            shell = ShellGrant(
                shellEnabled = effectiveSettings.shellEnabled ?: settings.tools.shellEnabled.state.value,
                sandboxEnabled = settings.tools.sandboxEnabled.state.value,
                sandboxSharedStorageEnabled = settings.tools.sharedStorage.state.value,
                shellDevices = settings.shell.devices.value.filter { it.enabled },
                currentShellDevices = { if (settings.tools.shellEnabled.state.value) settings.shell.devices.value else emptyList() },
            ).let { if (preview) it.forPreview() else it },
        )
        // A queued run follows its admitted model even if the visible conversation changes.
        val transcribe = settings.images.imageTranscriptionEnabled.state.value && modelId in settings.images.imageTranscriptionEnabledModels.value
        val transcription = if (directory == null || !transcribe) ImageTranscription(transcribe) else ImageTranscription(
            imageTranscriptionEnabled = true,
            imageTranscriptionPrompt = settings.images.imageTranscriptionPrompt.state.value,
            transcriptionProviderName = transcriptionProviderName,
            transcriptionUserCa = directory.userCaFor(transcriptionProviderName),
            transcriptionAnthropicCacheEnabled = isAnthropicCacheEnabledForProvider(
                transcriptionProviderName, cacheEnabled, cacheProviders,
            ),
            transcriptionAnthropicCacheTtl = anthropicCacheTtlForProvider(
                transcriptionProviderName, cacheTtl, cacheProviders,
            ),
            transcriptionModelId = transcriptionModel?.let { ModelId.parse(canonical(it)).modelName }.orEmpty(),
            transcriptionApiKey = directory.activeKey(transcriptionProviderName),
            transcriptionBaseUrl = directory.getEffectiveBaseUrl(transcriptionProviderName),
        )
        return PreparedGeneration(config, tools, transcription)
    }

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
        promptSettings: PromptCatalog,
        systemPromptIdOverride: String? = null,
    ): GenerationPromptTemplate = withContext(Dispatchers.Default) {
        val conversation = conversationOverride ?: convRepo.getConversation(currentId)
        val targetPromptId = systemPromptIdOverride
            ?: conversation?.systemPromptId
            ?: promptSettings.activeId
        val entry = promptSettings.entries.find { it.id == targetPromptId }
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
        val extraPrompt = voicePromptFor(conversationId)?.trim().orEmpty()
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
        modelId = activeModel,
    )
}
