package com.newoether.agora.data

import com.newoether.agora.model.OpenAiServiceTiers
import com.newoether.agora.model.ThinkingLevels
import kotlinx.coroutines.flow.first
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import java.io.File

internal data class RestoredCustomFont(
    val path: String,
    val displayName: String,
)

/**
 * The explicit cross-device settings allowlist used by native backup v4.
 *
 * Nothing enters this object merely because it lives in DataStore. Derived model catalogs,
 * device-local paths/models/sandbox state, app lifecycle metadata, backup scheduling, secrets,
 * and per-conversation overrides are intentionally absent.
 */
internal fun importedContextCompactThresholdPercent(value: Int?): Int? =
    value?.takeIf(CONTEXT_COMPACT_THRESHOLD_PERCENT_RANGE::contains)

internal object PortableSettingsArchive {
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun toJsonObject(
        sm: SettingsManager,
        customFontIncluded: Boolean,
        embeddingModels: List<EmbeddingModelConfig>? = null,
    ): JsonObject = buildJsonObject {
        put("selectedModel", JsonPrimitive(sm.modelPreferenceStore.selectedModel.first()))
        putEncoded("customModels", sm.modelPreferenceStore.customModels.first())
        putEncoded("enabledModels", sm.modelPreferenceStore.enabledModels.first())
        putEncoded("modelAliases", sm.modelPreferenceStore.modelAliases.first())
        putEncoded("modelProviderNames", sm.modelPreferenceStore.modelProviderNames.first())
        putEncoded("modelContextWindows", sm.modelPreferenceStore.modelContextWindows.first())
        put("contextTokenBudget", JsonPrimitive(sm.generation.maxContextWindow.first()))
        put("visualizeContextRollout", JsonPrimitive(sm.generation.visualizeContextRollout.first()))
        put("contextCompactEnabled", JsonPrimitive(sm.compaction.contextCompactEnabled.first()))
        putNullableString("contextCompactModel", sm.compaction.contextCompactModel.first())
        put("contextCompactPrompt", JsonPrimitive(sm.compaction.contextCompactPrompt.first()))
        put("contextCompactRetainCount", JsonPrimitive(sm.compaction.contextCompactRetainCount.first()))
        put(
            "contextCompactPreserveSystemPrompt",
            JsonPrimitive(sm.compaction.contextCompactPreserveSystemPrompt.first()),
        )
        put("contextCompactThresholdPercent", JsonPrimitive(sm.compaction.contextCompactThresholdPercent.first()))
        put("codeExecutionEnabled", JsonPrimitive(sm.generation.codeExecutionEnabled.first()))
        put("googleSearchEnabled", JsonPrimitive(sm.generation.googleSearchEnabled.first()))
        put("thinkingEnabled", JsonPrimitive(sm.generation.thinkingEnabled.first()))
        put("thinkingLevel", JsonPrimitive(sm.generation.thinkingLevel.first()))
        put("thinkingBudgetEnabled", JsonPrimitive(sm.generation.thinkingBudgetEnabled.first()))
        put("thinkingBudgetTokens", JsonPrimitive(sm.generation.thinkingBudgetTokens.first()))
        put("openAiServiceTierEnabled", JsonPrimitive(sm.generation.openAiServiceTierEnabled.first()))
        put("openAiServiceTier", JsonPrimitive(sm.generation.openAiServiceTier.first()))
        put("openAiResponsesApiEnabled", JsonPrimitive(sm.generation.openAiResponsesApiEnabled.first()))
        put("anthropicCacheEnabled", JsonPrimitive(sm.modelPreferenceStore.anthropicCacheEnabled.first()))
        put("anthropicCacheTtl", JsonPrimitive(sm.modelPreferenceStore.anthropicCacheTtl.first()))
        putEncoded("providerBaseUrls", sm.modelPreferenceStore.providerBaseUrls.first())
        put("titleGenerationEnabled", JsonPrimitive(sm.titles.titleGenerationEnabled.first()))
        putNullableString("titleGenerationModel", sm.titles.titleGenerationModel.first())
        put("titleGenerationPrompt", JsonPrimitive(sm.titles.titleGenerationPrompt.first()))
        put(
            "titleGenerationNotificationsEnabled",
            JsonPrimitive(sm.titles.titleGenerationNotificationsEnabled.first()),
        )
        put("accessPastConversations", JsonPrimitive(sm.tools.accessPastConversations.first()))
        put("accessSavedMemories", JsonPrimitive(sm.tools.accessSavedMemories.first()))
        put("accessActiveMemory", JsonPrimitive(sm.tools.accessActiveMemory.first()))
        put("accessSkills", JsonPrimitive(sm.tools.accessSkills.first()))
        put("ragSearchEnabled", JsonPrimitive(sm.search.ragSearchEnabled.first()))
        put("modelSearchMethod", JsonPrimitive(sm.search.modelSearchMethod.first()))
        put("manualSearchMethod", JsonPrimitive(sm.search.manualSearchMethod.first()))

        val remoteEmbeddingModels = (embeddingModels ?: sm.search.embeddingModels.first())
            .mapNotNull(EmbeddingModelConfig::asPortableRemoteConfig)
        putEncoded("remoteEmbeddingModels", remoteEmbeddingModels)
        val activeEmbeddingId = sm.search.activeEmbeddingModelId.first()
            .takeIf { activeId -> remoteEmbeddingModels.any { it.id == activeId } }
        putNullableString("activeRemoteEmbeddingModelId", activeEmbeddingId)

        put("appLanguage", JsonPrimitive(sm.application.appLanguage.first()))
        put("webSearchEnabled", JsonPrimitive(sm.webSearch.webSearchEnabled.first()))
        put("webSearchProvider", JsonPrimitive(sm.webSearch.webSearchProvider.first()))
        put("webSearchNumResults", JsonPrimitive(sm.webSearch.webSearchNumResults.first()))
        put("webSearchBaseUrl", JsonPrimitive(sm.webSearch.webSearchBaseUrl.first()))
        val imageQuality = sm.imageQuality.settings.first()
        put("imageQualityMode", JsonPrimitive(imageQuality.mode))
        put("imageQualityMaxLongEdge", JsonPrimitive(imageQuality.customMaxLongEdge))
        put("imageQualityJpegQuality", JsonPrimitive(imageQuality.customJpegQuality))
        SpeechRecognitionPortableSettings.export(sm.speechRecognition).forEach { (key, value) -> put(key, value) }
        TextToSpeechPortableSettings.export(sm.textToSpeech).forEach { (key, value) -> put(key, value) }
        put("imageGenEnabled", JsonPrimitive(sm.images.imageGenEnabled.first()))
        putNullableString("imageGenModel", sm.images.imageGenModel.first())
        put("imageGenSize", JsonPrimitive(sm.images.imageGenSize.first()))
        put("searchContextWindow", JsonPrimitive(sm.search.searchContextWindow.first()))
        put("searchMatchLimit", JsonPrimitive(sm.search.searchMatchLimit.first()))
        put("ragThreshold", JsonPrimitive(sm.search.ragThreshold.first()))
        put("autoCacheEnabled", JsonPrimitive(sm.application.autoCacheEnabled.first()))
        put("showUncachedNotification", JsonPrimitive(sm.application.showUncachedNotification.first()))
        put("autoUpdateCheck", JsonPrimitive(sm.application.autoUpdateCheck.first()))

        put("imageTranscriptionEnabled", JsonPrimitive(sm.images.imageTranscriptionEnabled.first()))
        putEncoded(
            "imageTranscriptionEnabledModels",
            sm.images.imageTranscriptionEnabledModels.first(),
        )
        putNullableString("imageTranscriptionModel", sm.images.imageTranscriptionModel.first())
        put("imageTranscriptionBatchSize", JsonPrimitive(sm.images.imageTranscriptionBatchSize.first()))
        put("imageTranscriptionPrompt", JsonPrimitive(sm.images.imageTranscriptionPrompt.first()))

        put("shellEnabled", JsonPrimitive(sm.tools.shellEnabled.first()))
        put("shellConfirmEnabled", JsonPrimitive(sm.tools.shellConfirmEnabled.first()))
        put("askUserEnabled", JsonPrimitive(sm.tools.askUserEnabled.first()))
        put("askUserTimeoutMinutes", JsonPrimitive(sm.tools.askUserTimeoutMinutes.first()))
        put("todoEnabled", JsonPrimitive(sm.tools.todoEnabled.first()))
        put("goalEnabled", JsonPrimitive(sm.plan.goalEnabled.first()))
        put("planAfterCompact", JsonPrimitive(sm.plan.planAfterCompact.first()))
        put("subagentToolsEnabled", JsonPrimitive(sm.automation.subagentToolsEnabled.first()))
        put("subagentDeleteEnabled", JsonPrimitive(sm.automation.subagentDeleteEnabled.first()))
        val subagentMaxTotal = sm.automation.subagentMaxTotal.first()
        put("subagentMaxTotal", JsonPrimitive(subagentMaxTotal))
        put(
            "subagentMaxConcurrent",
            JsonPrimitive(normalizeSubagentMaxConcurrent(sm.automation.subagentMaxConcurrent.first(), subagentMaxTotal)),
        )
        put("subagentCapsuleDisplayMode", JsonPrimitive(sm.appearance.subagentCapsuleDisplayMode.first()))
        putEncoded("subagentEnabledModels", sm.modelPreferenceStore.subagentEnabledModels.first())
        putNullableString("subagentRecommendedModel", sm.modelPreferenceStore.subagentRecommendedModel.first())
        putEncoded("shellDevices", sm.shellDeviceStore.shellDevices.first().map(ShellDeviceConfig::withoutSecrets))
        put("automationToolsEnabled", JsonPrimitive(sm.automation.automationToolsEnabled.first()))
        put("exactExecutionEnabled", JsonPrimitive(sm.automation.exactExecutionEnabled.first()))
        put("automationWakeLockEnabled", JsonPrimitive(sm.automation.automationWakeLockEnabled.first()))
        putEncoded("customProviders", sm.modelPreferenceStore.customProviders.first())
        putEncoded("providerList", sm.providerListStore.providerList.first())
        putEncoded("hiddenProviderModels", sm.providerListStore.hiddenProviderModels.first())
        put("mcpToolsEnabled", JsonPrimitive(sm.mcp.mcpToolsEnabled.first()))
        putEncoded("mcpServers", sm.mcp.mcpServers.first().map(McpServerConfig::withoutSecrets))

        put("proxyEnabled", JsonPrimitive(sm.proxy.proxyEnabled.first()))
        put("proxyType", JsonPrimitive(sm.proxy.proxyType.first()))
        put("proxyHost", JsonPrimitive(sm.proxy.proxyHost.first()))
        put("proxyPort", JsonPrimitive(sm.proxy.proxyPort.first()))
        put("proxyUsername", JsonPrimitive(sm.proxy.proxyUsername.first()))
        put("proxyBypass", JsonPrimitive(sm.proxy.proxyBypass.first()))

        put("showDocumentationFab", JsonPrimitive(sm.application.showDocumentationFab.first()))
        put("themeMode", JsonPrimitive(sm.appearance.themeMode.first()))
        put("amoledEnabled", JsonPrimitive(sm.appearance.amoledEnabled.first()))
        put("colorScheme", JsonPrimitive(sm.appearance.colorScheme.first()))
        put("dynamicColor", JsonPrimitive(sm.appearance.dynamicColor.first()))
        put("blurEffectsEnabled", JsonPrimitive(sm.appearance.blurEffectsEnabled.first()))
        put("reduceMotion", JsonPrimitive(sm.appearance.reduceMotion.first()))
        put("messageNavigation", JsonPrimitive(sm.appearance.messageNavigation.first()))
        put("stickToBottom", JsonPrimitive(sm.appearance.stickToBottom.first()))
        put("parseInlineDollarMath", JsonPrimitive(sm.appearance.parseInlineDollarMath.first()))
        put("autoWrapCodeBlocks", JsonPrimitive(sm.appearance.autoWrapCodeBlocks.first()))
        put("uiFontScalePercent", JsonPrimitive(sm.uiFontScalePercent.first()))
        put("chatFontScalePercent", JsonPrimitive(sm.chatFontScalePercent.first()))
        put("codeBlockFontSizeSp", JsonPrimitive(sm.codeBlockFontSizeSp.first()))
        put("sidebarWidthDp", JsonPrimitive(sm.sidebarWidthDp.first()))
        put("hapticsEnabled", JsonPrimitive(sm.appearance.hapticsEnabled.first()))
        put("detailedTokenUsage", JsonPrimitive(sm.appearance.detailedTokenUsage.first()))
        put("toolCallDisplayMode", JsonPrimitive(sm.appearance.toolCallDisplayMode.first()))
        put("thinkingSegmentDisplayMode", JsonPrimitive(sm.appearance.thinkingSegmentDisplayMode.first()))
        put("autoExpandActiveGroup", JsonPrimitive(sm.appearance.autoExpandActiveGroup.first()))
        put("schemeStyle", JsonPrimitive(sm.appearance.schemeStyle.first()))

        val fontPreference = sm.appearance.fontPreference.first()
        put(
            "fontPreference",
            JsonPrimitive(
                if (fontPreference == "custom" && !customFontIncluded) {
                    "app_default"
                } else {
                    fontPreference
                },
            ),
        )
        if (customFontIncluded) {
            put("customFontName", JsonPrimitive(sm.appearance.customFontName.first()))
        }

        put("generationRetries", sm.generationRetries.first().toSettingsJson())
        putNullableFloat("defaultTemperature", sm.generation.defaultTemperature.first())
        putNullableInt("defaultMaxTokens", sm.generation.defaultMaxTokens.first())
        putNullableFloat("defaultTopP", sm.generation.defaultTopP.first())
        putNullableFloat("defaultFrequencyPenalty", sm.generation.defaultFrequencyPenalty.first())
        putNullableFloat("defaultPresencePenalty", sm.generation.defaultPresencePenalty.first())
        putNullableString("activeSystemPromptId", sm.systemPromptStore.activeSystemPromptId.first())
    }

    /**
     * Restores only keys present in [obj]. MERGE therefore cannot reset fields absent from an old
     * archive. REPLACE first clears the portable allowlist, so absent fields resolve to current app
     * defaults without touching device-local or secret state.
     */
    suspend fun restoreFromJsonObject(
        obj: JsonObject,
        sm: SettingsManager,
        replace: Boolean,
        allowLegacySecrets: Boolean,
        restoredCustomFont: RestoredCustomFont?,
        resolveSystemPromptId: (String?) -> String?,
    ): List<String> {
        val warnings = mutableListOf<String>()
        val previousShellDevices = sm.shellDeviceStore.shellDevices.first()
        val previousMcpServers = sm.mcp.mcpServers.first()
        val previousEmbeddingModels = sm.search.embeddingModels.first()
        val previousSpeech = sm.speechRecognition.snapshot()
        val previousTts = sm.textToSpeech.snapshot()
        val previousFontPath = sm.appearance.customFontPath.first()
        val previousFontName = sm.appearance.customFontName.first()
        val previousCustomProviders = sm.modelPreferenceStore.customProviders.first()
        val cacheRecords = listOf(obj) + (obj["customProviders"] as? JsonArray)
            .orEmpty().mapNotNull { it as? JsonObject }
        cacheRecords.forEach { record ->
            record["anthropicCacheTtl"]?.let { value ->
                require(value is JsonPrimitive && value.isString && value.content in setOf("5m", "1h")) {
                    "Invalid Anthropic cache duration"
                }
            }
            record["anthropicCacheEnabled"]?.let { value ->
                require(value is JsonPrimitive && !value.isString && value.booleanOrNull != null) {
                    "Invalid Anthropic cache switch"
                }
            }
        }
        obj["imageQualityMode"]?.let { value ->
            require(value is JsonPrimitive && value.isString) { "Invalid image quality mode" }
        }
        listOf("imageQualityMaxLongEdge", "imageQualityJpegQuality").forEach { key ->
            obj[key]?.let { value ->
                require(value is JsonPrimitive && !value.isString && value.intOrNull != null) {
                    "Invalid image quality integer"
                }
            }
        }
        val importedCacheTtl = obj.string("anthropicCacheTtl")
        val importedProviderIdentities = prepareImportedCustomProviders(
            raw = obj.decode<List<CustomProviderConfig>>("customProviders").orEmpty(),
            existing = previousCustomProviders,
            replace = replace,
        )
        if (importedProviderIdentities.rejected.isNotEmpty()) {
            warnings += "skipped invalid custom provider name(s): " +
                importedProviderIdentities.rejected.joinToString { it.name }
        }
        fun remapModel(modelId: String): String = modelId.remapProviderReference(
            importedProviderIdentities.modelReferenceRemap,
        )

        if (replace) sm.resetPortableSettingsForImport()
        obj.boolean("anthropicCacheEnabled")?.let { sm.modelPreferenceStore.saveAnthropicCacheEnabled(it) }
        importedCacheTtl?.let { sm.modelPreferenceStore.saveAnthropicCacheTtl(it) }

        obj.string("selectedModel")?.let { sm.modelPreferenceStore.saveSelectedModel(remapModel(it)) }

        obj.decode<Set<String>>("customModels")?.let { imported ->
            val remapped = imported.mapTo(linkedSetOf(), ::remapModel)
            val value = if (replace) remapped else sm.modelPreferenceStore.customModels.first() + remapped
            sm.modelPreferenceStore.saveCustomModels(value)
        }
        obj.decode<Set<String>>("enabledModels")?.let { imported ->
            val remapped = imported.mapTo(linkedSetOf(), ::remapModel)
            val value = if (replace) remapped else sm.modelPreferenceStore.enabledModels.first() + remapped
            sm.modelPreferenceStore.saveEnabledModels(value)
        }
        obj.decode<Map<String, String>>("modelAliases")?.let { imported ->
            val remapped = imported.entries.associateTo(linkedMapOf()) { (modelId, alias) ->
                remapModel(modelId) to alias
            }
            val value = if (replace) remapped else sm.modelPreferenceStore.modelAliases.first() + remapped
            sm.modelPreferenceStore.saveModelAliases(value)
        }
        obj.decode<Map<String, Int>>("modelContextWindows")?.let { imported ->
            sm.modelPreferenceStore.saveModelContextWindows(
                remapModelPreferenceKeys(imported, importedProviderIdentities.modelReferenceRemap),
                replace = replace,
            )
        }
        obj.decode<Map<String, Boolean>>("modelProviderNames")?.let { imported ->
            sm.modelPreferenceStore.saveModelProviderNames(
                remapModelPreferenceKeys(imported, importedProviderIdentities.modelReferenceRemap),
                replace = replace,
            )
        }

        (obj.int("contextTokenBudget") ?: obj.int("maxContextWindow"))
            ?.let { sm.generation.saveMaxContextWindow(it) }
        obj.boolean("visualizeContextRollout")?.let { sm.generation.saveVisualizeContextRollout(it) }
        obj.boolean("contextCompactEnabled")?.let { sm.compaction.saveContextCompactEnabled(it) }
        if (obj.containsKey("contextCompactModel")) {
            sm.compaction.saveContextCompactModel(obj.nullableString("contextCompactModel")?.let(::remapModel))
        }
        obj.string("contextCompactPrompt")?.let { sm.compaction.saveContextCompactPrompt(it) }
        obj.int("contextCompactRetainCount")?.takeIf { it >= 0 }?.let { sm.compaction.saveContextCompactRetainCount(it) }
        obj.boolean("contextCompactPreserveSystemPrompt")?.let {
            sm.compaction.saveContextCompactPreserveSystemPrompt(it)
        }
        importedContextCompactThresholdPercent(
            obj.int("contextCompactThresholdPercent"),
        )?.let { sm.compaction.saveContextCompactThresholdPercent(it) }
        obj.boolean("codeExecutionEnabled")?.let { sm.generation.saveCodeExecutionEnabled(it) }
        obj.boolean("googleSearchEnabled")?.let { sm.generation.saveGoogleSearchEnabled(it) }
        obj.boolean("thinkingEnabled")?.let { sm.generation.saveThinkingEnabled(it) }
        obj.string("thinkingLevel")?.let { level ->
            val legacyBudgetTokens = ThinkingLevels.legacyBudgetTokens(level)
            sm.generation.saveThinkingLevel(ThinkingLevels.normalize(level))
            if (!obj.containsKey("thinkingBudgetEnabled") && legacyBudgetTokens != null) {
                sm.generation.saveThinkingBudgetEnabled(true)
            }
            if (!obj.containsKey("thinkingBudgetTokens") && legacyBudgetTokens != null) {
                sm.generation.saveThinkingBudgetTokens(legacyBudgetTokens)
            }
        }
        obj.boolean("thinkingBudgetEnabled")?.let { sm.generation.saveThinkingBudgetEnabled(it) }
        obj.int("thinkingBudgetTokens")?.let { sm.generation.saveThinkingBudgetTokens(it) }
        obj.boolean("openAiServiceTierEnabled")?.let { sm.generation.saveOpenAiServiceTierEnabled(it) }
        obj.string("openAiServiceTier")?.let {
            sm.generation.saveOpenAiServiceTier(OpenAiServiceTiers.normalize(it))
        }
        obj.boolean("openAiResponsesApiEnabled")?.let {
            sm.generation.saveOpenAiResponsesApiEnabled(it)
        }

        obj.decode<Map<String, String>>("providerBaseUrls")?.let { imported ->
            val remapped = imported.entries.associateTo(linkedMapOf()) { (name, url) ->
                (importedProviderIdentities.providerNameRemap[name] ?: name) to url
            }
            val value = if (replace) remapped else sm.modelPreferenceStore.providerBaseUrls.first() + remapped
            sm.modelPreferenceStore.saveProviderBaseUrls(value)
        }
        obj.boolean("titleGenerationEnabled")?.let { sm.titles.saveTitleGenerationEnabled(it) }
        if (obj.containsKey("titleGenerationModel")) {
            sm.titles.saveTitleGenerationModel(obj.nullableString("titleGenerationModel")?.let(::remapModel))
        }
        obj.string("titleGenerationPrompt")?.let { sm.titles.saveTitleGenerationPrompt(it) }
        obj.boolean("titleGenerationNotificationsEnabled")?.let {
            sm.titles.saveTitleGenerationNotificationsEnabled(it)
        }
        obj.boolean("accessPastConversations")?.let { sm.tools.saveAccessPastConversations(it) }
        obj.boolean("accessSavedMemories")?.let { sm.tools.saveAccessSavedMemories(it) }
        obj.boolean("accessActiveMemory")?.let { sm.tools.saveAccessActiveMemory(it) }
        obj.boolean("accessSkills")?.let { sm.tools.saveAccessSkills(it) }
        obj.boolean("ragSearchEnabled")?.let { sm.search.saveRagSearchEnabled(it) }
        obj.string("modelSearchMethod")?.let { sm.search.saveModelSearchMethod(it) }
        obj.string("manualSearchMethod")?.let { sm.search.saveManualSearchMethod(it) }

        val importedModels = archiveEmbeddingModels(obj)
        val hasActiveReference = obj.containsKey("activeRemoteEmbeddingModelId") ||
            obj.containsKey("activeEmbeddingModelId")
        if (importedModels != null || replace || hasActiveReference) {
            val previousById = previousEmbeddingModels.uniqueRemoteModels()
            val importedById = importedModels.orEmpty().uniqueRemoteModels()
            var conflicts = 0
            val restoredRemote = importedModels.orEmpty().mapNotNull { raw ->
                val imported = raw.asPortableRemoteConfig() ?: return@mapNotNull null
                val previous = previousById[raw.id]
                val key = when {
                    importedById[raw.id] == null -> ""
                    allowLegacySecrets && raw.remoteApiKey.isNotBlank() -> raw.remoteApiKey
                    previous == null || previous.remoteApiKey.isBlank() -> ""
                    previous.credentialEndpoint() == imported.credentialEndpoint() -> previous.remoteApiKey
                    else -> {
                        conflicts++
                        ""
                    }
                }
                imported.copy(remoteApiKey = key)
            }
            if (conflicts > 0) warnings += "ignored $conflicts embedding credential(s) after endpoint changes"
            val existingLocal = previousEmbeddingModels.filter { it.type == EmbeddingModelType.LOCAL }
            val finalRemote = if (replace) {
                restoredRemote
            } else {
                mergeById(
                    previousEmbeddingModels.filter { it.type == EmbeddingModelType.REMOTE },
                    restoredRemote,
                ) { it.id }
            }
            val finalModels = existingLocal + finalRemote
            sm.search.saveEmbeddingModels(finalModels)

            val requestedActive = when {
                obj.containsKey("activeRemoteEmbeddingModelId") ->
                    obj.nullableString("activeRemoteEmbeddingModelId")
                // v1-v3 compatibility.
                obj.containsKey("activeEmbeddingModelId") -> obj.string("activeEmbeddingModelId")
                else -> null
            }
            val previousActive = sm.search.activeEmbeddingModelId.first()
            val active = requestedActive
                ?.takeIf { requested -> finalRemote.any { it.id == requested } }
                ?: previousActive.takeIf { previous ->
                    finalModels.any {
                        it.id == previous &&
                            (it.type == EmbeddingModelType.LOCAL || (!replace && !hasActiveReference))
                    }
                }
                .orEmpty()
            sm.search.setActiveEmbeddingModelId(active)
        }

        obj.string("appLanguage")?.let { sm.application.saveAppLanguage(it) }
        obj.boolean("webSearchEnabled")?.let { sm.webSearch.saveWebSearchEnabled(it) }
        obj.string("webSearchProvider")?.let { sm.webSearch.saveWebSearchProvider(it) }
        obj.int("webSearchNumResults")?.let { sm.webSearch.saveWebSearchNumResults(it) }
        obj.string("webSearchBaseUrl")?.let { sm.webSearch.saveWebSearchBaseUrl(it) }
        sm.imageQuality.update(
            mode = obj.string("imageQualityMode"),
            customMaxLongEdge = obj.int("imageQualityMaxLongEdge"),
            customJpegQuality = obj.int("imageQualityJpegQuality"),
        )
        SpeechRecognitionPortableSettings.restore(obj, sm.speechRecognition, previousSpeech, replace)
        TextToSpeechPortableSettings.restore(obj, sm.textToSpeech, previousTts, replace)
        obj.boolean("imageGenEnabled")?.let { sm.images.saveImageGenEnabled(it) }
        if (obj.containsKey("imageGenModel")) {
            sm.images.saveImageGenModel(obj.nullableString("imageGenModel")?.let(::remapModel))
        }
        obj.string("imageGenSize")?.let { sm.images.saveImageGenSize(it) }
        obj.int("searchContextWindow")?.let { sm.search.saveSearchContextWindow(it) }
        obj.int("searchMatchLimit")?.let { sm.search.saveSearchMatchLimit(it) }
        obj.float("ragThreshold")?.let { sm.search.saveRagThreshold(it) }
        obj.boolean("autoCacheEnabled")?.let { sm.application.saveAutoCacheEnabled(it) }
        obj.boolean("showUncachedNotification")?.let { sm.application.saveShowUncachedNotification(it) }
        obj.boolean("autoUpdateCheck")?.let { sm.application.saveAutoUpdateCheck(it) }

        obj.boolean("imageTranscriptionEnabled")?.let { sm.images.saveImageTranscriptionEnabled(it) }
        obj.decode<Set<String>>("imageTranscriptionEnabledModels")?.let { imported ->
            val remapped = imported.mapTo(linkedSetOf(), ::remapModel)
            val value = if (replace) remapped else {
                sm.images.imageTranscriptionEnabledModels.first() + remapped
            }
            sm.images.saveImageTranscriptionEnabledModels(value)
        }
        if (obj.containsKey("imageTranscriptionModel")) {
            sm.images.saveImageTranscriptionModel(
                obj.nullableString("imageTranscriptionModel")?.let(::remapModel),
            )
        }
        obj.int("imageTranscriptionBatchSize")?.let { sm.images.saveImageTranscriptionBatchSize(it) }
        obj.string("imageTranscriptionPrompt")?.let { sm.images.saveImageTranscriptionPrompt(it) }

        obj.boolean("shellEnabled")?.let { sm.tools.saveShellEnabled(it) }
        obj.boolean("shellConfirmEnabled")?.let { sm.tools.saveShellConfirmEnabled(it) }
        obj.boolean("askUserEnabled")?.let { sm.tools.saveAskUserEnabled(it) }
        obj.int("askUserTimeoutMinutes")?.let { sm.tools.saveAskUserTimeoutMinutes(it) }
        obj.boolean("todoEnabled")?.let { sm.tools.saveTodoEnabled(it) }
        obj.boolean("goalEnabled")?.let { sm.plan.saveGoalEnabled(it) }
        obj.boolean("planAfterCompact")?.let { sm.plan.savePlanAfterCompact(it) }
        obj.boolean("subagentToolsEnabled")?.let { sm.automation.saveSubagentToolsEnabled(it) }
        obj.boolean("subagentDeleteEnabled")?.let { sm.automation.saveSubagentDeleteEnabled(it) }
        val subagentMaxTotal = obj.int("subagentMaxTotal")
        val subagentMaxConcurrent = obj.int("subagentMaxConcurrent")
        if (subagentMaxTotal != null || subagentMaxConcurrent != null) {
            sm.automation.saveSubagentLimits(subagentMaxTotal, subagentMaxConcurrent)
        }
        obj.string("subagentCapsuleDisplayMode")?.let { sm.appearance.saveSubagentCapsuleDisplayMode(it) }
        obj.decode<Set<String>>("subagentEnabledModels")?.let { imported ->
            sm.modelPreferenceStore.saveSubagentEnabledModels(imported.mapTo(linkedSetOf(), ::remapModel), merge = !replace)
        }
        obj.nullableString("subagentRecommendedModel")?.let(::remapModel)?.let { recommended ->
            if (recommended in sm.modelPreferenceStore.subagentModelIds.first()) {
                sm.modelPreferenceStore.saveSubagentRecommendedModel(recommended)
            }
        }
        val shellElement = obj["shellDevices"]
        if (shellElement != null || replace) {
            val decoded = shellElement
                ?.let { runCatching { json.decodeFromJsonElement<List<ShellDeviceConfig>>(it) }.getOrNull() }
                .orEmpty()
            val previousById = previousShellDevices.associateBy { it.id }
            val imported = decoded.map { raw ->
                val existing = previousById[raw.id]
                raw.copy(
                    apiKey = if (allowLegacySecrets) raw.apiKey else existing?.apiKey.orEmpty(),
                    sshPassword = if (allowLegacySecrets) {
                        raw.sshPassword
                    } else {
                        existing?.sshPassword.orEmpty()
                    },
                    // Private keys were introduced after secrets moved out of structural settings.
                    // Even legacy mode cannot authorize a settings-embedded private key.
                    sshPrivateKey = existing?.sshPrivateKey.orEmpty(),
                    sshKeyPassphrase = existing?.sshKeyPassphrase.orEmpty(),
                )
            }
            sm.shellDeviceStore.saveShellDevices(
                if (replace) imported else mergeById(previousShellDevices, imported) { it.id },
            )
        }
        obj.boolean("automationToolsEnabled")?.let { sm.automation.saveAutomationToolsEnabled(it) }
        obj.boolean("exactExecutionEnabled")?.let { sm.automation.saveExactExecutionEnabled(it) }
        obj.boolean("automationWakeLockEnabled")?.let {
            sm.automation.saveAutomationWakeLockEnabled(it)
        }

        if (obj.containsKey("customProviders")) {
            val value = if (replace) {
                importedProviderIdentities.providers
            } else {
                mergeById(
                    previousCustomProviders,
                    importedProviderIdentities.providers,
                ) { it.providerId }
            }
            sm.modelPreferenceStore.saveCustomProviders(value)
        }
        // After custom Providers, URLs and enabled models, so derivation and parking see them.
        sm.providerListStore.restoreImported(
            importedList = obj.decode<List<String>>("providerList")
                ?.map { importedProviderIdentities.providerNameRemap[it] ?: it },
            importedHidden = obj.decode<Map<String, Set<String>>>("hiddenProviderModels")
                .orEmpty()
                .mapValues { (_, models) -> models.mapTo(linkedSetOf(), ::remapModel) },
            replace = replace,
        )

        obj.boolean("mcpToolsEnabled")?.let { sm.mcp.saveMcpToolsEnabled(it) }
        val mcpElement = obj["mcpServers"]
        if (mcpElement != null || replace) {
            val decoded = mcpElement
                ?.let { runCatching { json.decodeFromJsonElement<List<McpServerConfig>>(it) }.getOrNull() }
                .orEmpty()
            val previousById = previousMcpServers.associateBy { it.id }
            val imported = decoded.map { raw ->
                val existing = previousById[raw.id]
                raw.copy(
                    headers = if (allowLegacySecrets) raw.headers else existing?.headers.orEmpty(),
                )
            }
            sm.mcp.saveMcpServers(
                if (replace) imported else mergeById(previousMcpServers, imported) { it.id },
            )
        }

        restoreProxyAppearanceAndDefaults(
            obj = obj,
            sm = sm,
            replace = replace,
            restoredCustomFont = restoredCustomFont,
            previousFontPath = previousFontPath,
            previousFontName = previousFontName,
        )

        val activePromptKey = when {
            obj.containsKey("activeSystemPromptId") -> "activeSystemPromptId"
            obj.containsKey("active_system_prompt_id") -> "active_system_prompt_id"
            else -> null
        }
        if (activePromptKey != null) {
            sm.systemPromptStore.setActive(
                resolveSystemPromptId(obj.nullableString(activePromptKey)),
            )
        } else if (replace) {
            sm.systemPromptStore.setActive(null)
        }

        sm.modelPreferenceStore.invalidatePortableModelCaches()
        return warnings
    }

    private suspend fun restoreProxyAppearanceAndDefaults(
        obj: JsonObject,
        sm: SettingsManager,
        replace: Boolean,
        restoredCustomFont: RestoredCustomFont?,
        previousFontPath: String,
        previousFontName: String,
    ) {
        obj.boolean("proxyEnabled")?.let { sm.proxy.saveProxyEnabled(it) }
        obj.string("proxyType")?.let { sm.proxy.saveProxyType(it) }
        obj.string("proxyHost")?.let { sm.proxy.saveProxyHost(it) }
        obj.string("proxyPort")?.let { sm.proxy.saveProxyPort(it) }
        obj.string("proxyUsername")?.let { sm.proxy.saveProxyUsername(it) }
        obj.string("proxyBypass")?.let { sm.proxy.saveProxyBypass(it) }

        obj.boolean("showDocumentationFab")?.let { sm.application.saveShowDocumentationFab(it) }
        obj.string("themeMode")?.let { sm.appearance.saveThemeMode(it) }
        obj.boolean("amoledEnabled")?.let { sm.appearance.saveAmoledEnabled(it) }
        obj.string("colorScheme")?.let { sm.appearance.saveColorScheme(it) }
        obj.boolean("dynamicColor")?.let { sm.appearance.saveDynamicColor(it) }
        obj.boolean("blurEffectsEnabled")?.let { sm.appearance.saveBlurEffectsEnabled(it) }
        obj.boolean("reduceMotion")?.let { sm.appearance.saveReduceMotion(it) }
        obj.boolean("messageNavigation")?.let { sm.saveMessageNavigation(it) }
        obj.boolean("stickToBottom")?.let { sm.appearance.saveStickToBottom(it) }
        obj.boolean("parseInlineDollarMath")?.let { sm.appearance.saveParseInlineDollarMath(it) }
        obj.boolean("autoWrapCodeBlocks")?.let { sm.appearance.saveAutoWrapCodeBlocks(it) }
        obj.int("uiFontScalePercent")?.let { sm.saveUiFontScalePercent(it) }
        obj.int("chatFontScalePercent")?.let { sm.saveChatFontScalePercent(it) }
        obj.int("codeBlockFontSizeSp")?.let { sm.saveCodeBlockFontSizeSp(it) }
        obj.int("sidebarWidthDp")?.let { sm.saveSidebarWidthDp(it) }
        obj.boolean("hapticsEnabled")?.let { sm.appearance.saveHapticsEnabled(it) }
        obj.boolean("detailedTokenUsage")?.let { sm.appearance.saveDetailedTokenUsage(it) }
        obj.string("toolCallDisplayMode")?.let { sm.appearance.saveToolCallDisplayMode(it) }
        obj.string("thinkingSegmentDisplayMode")?.let { sm.appearance.saveThinkingSegmentDisplayMode(it) }
        obj.boolean("autoExpandActiveGroup")?.let { sm.appearance.saveAutoExpandActiveGroup(it) }
        obj.string("schemeStyle")?.let { sm.appearance.saveSchemeStyle(it) }

        if (obj.containsKey("fontPreference") || replace) {
            val requestedPreference = obj.string("fontPreference") ?: "app_default"
            when {
                restoredCustomFont != null -> {
                    sm.appearance.saveCustomFontPath(restoredCustomFont.path)
                    sm.appearance.saveCustomFontName(restoredCustomFont.displayName)
                    sm.appearance.saveFontPreference(requestedPreference)
                }
                requestedPreference == "custom" &&
                    previousFontPath.isNotBlank() &&
                    File(previousFontPath).isFile -> {
                    sm.appearance.saveCustomFontPath(previousFontPath)
                    sm.appearance.saveCustomFontName(previousFontName)
                    sm.appearance.saveFontPreference("custom")
                }
                else -> {
                    if (replace) {
                        sm.appearance.saveCustomFontPath("")
                        sm.appearance.saveCustomFontName("")
                    }
                    sm.appearance.saveFontPreference(
                        if (requestedPreference == "custom") "app_default" else requestedPreference,
                    )
                }
            }
        }

        sm.restoreGenerationRetries(obj["generationRetries"])
        if (obj.containsKey("defaultTemperature")) {
            sm.generation.saveDefaultTemperature(obj.float("defaultTemperature"))
        }
        if (obj.containsKey("defaultMaxTokens")) {
            sm.generation.saveDefaultMaxTokens(obj.int("defaultMaxTokens"))
        }
        if (obj.containsKey("defaultTopP")) {
            sm.generation.saveDefaultTopP(obj.float("defaultTopP"))
        }
        if (obj.containsKey("defaultFrequencyPenalty")) {
            sm.generation.saveDefaultFrequencyPenalty(obj.float("defaultFrequencyPenalty"))
        }
        if (obj.containsKey("defaultPresencePenalty")) {
            sm.generation.saveDefaultPresencePenalty(obj.float("defaultPresencePenalty"))
        }
    }

    private fun JsonObject.string(key: String): String? =
        (get(key) as? JsonPrimitive)?.contentOrNull

    private fun JsonObject.nullableString(key: String): String? =
        if (get(key) == JsonNull) null else string(key)

    private fun JsonObject.boolean(key: String): Boolean? =
        (get(key) as? JsonPrimitive)?.booleanOrNull

    private fun JsonObject.int(key: String): Int? =
        (get(key) as? JsonPrimitive)?.intOrNull

    private fun JsonObject.float(key: String): Float? =
        (get(key) as? JsonPrimitive)?.floatOrNull

    private inline fun <reified T> JsonObject.decode(key: String): T? =
        get(key)?.let { element ->
            runCatching { json.decodeFromJsonElement<T>(element) }.getOrNull()
        }

    private inline fun <reified T> JsonObjectBuilder.putEncoded(key: String, value: T) {
        put(key, json.encodeToJsonElement(value))
    }

    private fun JsonObjectBuilder.putNullableString(key: String, value: String?) {
        put(key, value?.let(::JsonPrimitive) ?: JsonNull)
    }

    private fun JsonObjectBuilder.putNullableInt(key: String, value: Int?) {
        put(key, value?.let(::JsonPrimitive) ?: JsonNull)
    }

    private fun JsonObjectBuilder.putNullableFloat(key: String, value: Float?) {
        put(key, value?.let(::JsonPrimitive) ?: JsonNull)
    }

    private fun <T, K> mergeById(
        existing: List<T>,
        imported: List<T>,
        key: (T) -> K,
    ): List<T> {
        val merged = LinkedHashMap<K, T>()
        existing.forEach { merged[key(it)] = it }
        imported.forEach { merged[key(it)] = it }
        return merged.values.toList()
    }

    internal data class ImportedCustomProviderIdentities(
        val providers: List<CustomProviderConfig>,
        val rejected: List<CustomProviderConfig>,
        val modelReferenceRemap: Map<String, String>,
        val providerNameRemap: Map<String, String>,
    )

    internal fun prepareImportedCustomProviders(
        raw: List<CustomProviderConfig>,
        existing: List<CustomProviderConfig>,
        replace: Boolean,
    ): ImportedCustomProviderIdentities {
        val sanitization = CustomProviderNamePolicy.sanitize(raw)
        require(raw.all { it.anthropicCacheTtl == "5m" || it.anthropicCacheTtl == "1h" }) {
            "Invalid Anthropic cache duration"
        }
        val occupied = if (replace) linkedSetOf() else existing
            .mapTo(linkedSetOf(), CustomProviderConfig::providerId)
        val normalized = mutableListOf<CustomProviderConfig>()
        val modelRemap = linkedMapOf<String, String>()
        val nameRemap = linkedMapOf<String, String>()

        sanitization.accepted.forEach { imported ->
            val importedReference = imported.id
                .takeIf(CustomProviderIdentityPolicy::isStableId)
                ?: imported.name
            val matching = if (replace) null else existing.firstOrNull { current ->
                (CustomProviderIdentityPolicy.isStableId(imported.id) && current.id == imported.id) ||
                    current.name.equals(imported.name, ignoreCase = true)
            }
            val target = if (matching != null) {
                imported.copy(
                    name = matching.name,
                    id = matching.providerId,
                    legacyNames = buildSet {
                        addAll(matching.legacyNames)
                        addAll(imported.legacyNames)
                        if (importedReference != matching.providerId) add(importedReference)
                    },
                )
            } else {
                CustomProviderIdentityPolicy.normalize(
                    rawProviders = listOf(imported),
                    occupiedIds = occupied,
                ).providers.single()
            }
            occupied += target.providerId
            normalized += target
            modelRemap[importedReference] = target.providerId
            imported.legacyNames.forEach { legacy -> modelRemap[legacy] = target.providerId }
            nameRemap[imported.name] = target.name
        }
        return ImportedCustomProviderIdentities(
            providers = normalized,
            rejected = sanitization.rejected,
            modelReferenceRemap = modelRemap,
            providerNameRemap = nameRemap,
        )
    }
}
