package com.newoether.agora.data

import com.newoether.agora.model.ThinkingLevels
import com.newoether.agora.model.OpenAiServiceTiers
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.int
import kotlinx.serialization.json.float
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.contentOrNull

/**
 * Extra settings serialized as JsonObject to avoid D8 field-count crash on large @Serializable classes.
 * All serialization is done at runtime (no compile-time serializer codegen).
 */
object ExportExtraSettings {
    suspend fun restoreLegacyFromJsonObject(
        obj: JsonObject,
        sm: SettingsManager,
        replace: Boolean,
        allowSecrets: Boolean,
        allowedConversationIds: Set<String>,
    ) {
        // System prompts are restored standalone from system_prompts.json — NOT duplicated here.
        obj["imageTranscriptionEnabled"]?.jsonPrimitive?.boolean?.let {
            sm.images.saveImageTranscriptionEnabled(it)
        }
        obj["imageTranscriptionEnabledModels"]?.jsonPrimitive?.contentOrNull?.let {
            val set = it.split(",").filter { s -> s.isNotBlank() }.toSet()
            sm.images.saveImageTranscriptionEnabledModels(set)
        }
        obj["imageTranscriptionModel"]?.jsonPrimitive?.contentOrNull?.let { sm.images.saveImageTranscriptionModel(it) }
        obj["imageTranscriptionBatchSize"]?.jsonPrimitive?.int?.let { sm.images.saveImageTranscriptionBatchSize(it) }
        obj["imageTranscriptionPrompt"]?.jsonPrimitive?.contentOrNull?.let { sm.images.saveImageTranscriptionPrompt(it) }
        obj["webSearchNumResults"]?.jsonPrimitive?.int?.let { sm.webSearch.saveWebSearchNumResults(it) }
        obj["searchContextWindow"]?.jsonPrimitive?.int?.let { sm.search.saveSearchContextWindow(it) }
        obj["searchMatchLimit"]?.jsonPrimitive?.int?.let { sm.search.saveSearchMatchLimit(it) }
        obj["defaultTemperature"]?.jsonPrimitive?.float?.let { sm.generation.saveDefaultTemperature(it) }
        obj["defaultMaxTokens"]?.jsonPrimitive?.int?.let { sm.generation.saveDefaultMaxTokens(it) }
        obj["defaultTopP"]?.jsonPrimitive?.float?.let { sm.generation.saveDefaultTopP(it) }
        obj["defaultFrequencyPenalty"]?.jsonPrimitive?.float?.let { sm.generation.saveDefaultFrequencyPenalty(it) }
        obj["defaultPresencePenalty"]?.jsonPrimitive?.float?.let { sm.generation.saveDefaultPresencePenalty(it) }
        obj["conversationSettings"]?.jsonObject?.forEach { (convId, settingsJson) ->
            if (convId !in allowedConversationIds) return@forEach
            val s = settingsJson.jsonObject
            val legacyBudgetTokens = ThinkingLevels.legacyBudgetTokens(s["thinkingLevel"]?.jsonPrimitive?.contentOrNull)
            val cs = ConversationSettings(
                contextWindow = s["contextWindow"]?.jsonPrimitive?.int,
                temperature = s["temperature"]?.jsonPrimitive?.float,
                maxTokens = s["maxTokens"]?.jsonPrimitive?.int,
                topP = s["topP"]?.jsonPrimitive?.float,
                frequencyPenalty = s["frequencyPenalty"]?.jsonPrimitive?.float,
                presencePenalty = s["presencePenalty"]?.jsonPrimitive?.float,
                codeExecutionEnabled = s["codeExecutionEnabled"]?.jsonPrimitive?.boolean,
                googleSearchEnabled = s["googleSearchEnabled"]?.jsonPrimitive?.boolean,
                openAiWebSearchEnabled = s["openAiWebSearchEnabled"]?.jsonPrimitive?.boolean,
                thinkingEnabled = s["thinkingEnabled"]?.jsonPrimitive?.boolean,
                thinkingLevel = s["thinkingLevel"]?.jsonPrimitive?.contentOrNull?.let { ThinkingLevels.normalize(it) },
                thinkingBudgetEnabled = s["thinkingBudgetEnabled"]?.jsonPrimitive?.boolean
                    ?: legacyBudgetTokens?.let { true },
                thinkingBudgetTokens = s["thinkingBudgetTokens"]?.jsonPrimitive?.int ?: legacyBudgetTokens,
                openAiServiceTierEnabled =
                    s["openAiServiceTierEnabled"]?.jsonPrimitive?.boolean,
                openAiServiceTier = s["openAiServiceTier"]
                    ?.jsonPrimitive
                    ?.contentOrNull
                    ?.let(OpenAiServiceTiers::normalize),
                webSearchEnabled = s["webSearchEnabled"]?.jsonPrimitive?.boolean,
                shellEnabled = s["shellEnabled"]?.jsonPrimitive?.boolean,
                lowContextModeEnabled = s["lowContextModeEnabled"]?.jsonPrimitive?.boolean,
                disabledToolGroups = s["disabledToolGroups"]
                    ?.jsonArray
                    ?.mapNotNull { it.jsonPrimitive.contentOrNull }
                    ?.toSet(),
            )
            if (!cs.isAllNull()) sm.saveConversationSettings(convId, cs)
        }
        obj["showDocumentationFab"]?.jsonPrimitive?.boolean?.let { sm.application.saveShowDocumentationFab(it) }
        obj["proxyEnabled"]?.jsonPrimitive?.boolean?.let { sm.proxy.saveProxyEnabled(it) }
        obj["proxyType"]?.jsonPrimitive?.contentOrNull?.let { sm.proxy.saveProxyType(it) }
        obj["proxyHost"]?.jsonPrimitive?.contentOrNull?.let { sm.proxy.saveProxyHost(it) }
        obj["proxyPort"]?.jsonPrimitive?.contentOrNull?.let { sm.proxy.saveProxyPort(it) }
        obj["proxyUsername"]?.jsonPrimitive?.contentOrNull?.let { sm.proxy.saveProxyUsername(it) }
        if (allowSecrets) {
            obj["proxyPassword"]?.jsonPrimitive?.contentOrNull?.let {
                if (it.isNotEmpty()) sm.proxy.saveProxyPassword(it)
            }
        }
        obj["proxyBypass"]?.jsonPrimitive?.contentOrNull?.let { if (it.isNotEmpty()) sm.proxy.saveProxyBypass(it) }
        obj["themeMode"]?.jsonPrimitive?.contentOrNull?.let { sm.appearance.saveThemeMode(it) }
        obj["colorScheme"]?.jsonPrimitive?.contentOrNull?.let { sm.appearance.saveColorScheme(it) }
        obj["dynamicColor"]?.jsonPrimitive?.boolean?.let { sm.appearance.saveDynamicColor(it) }
        obj["blurEffectsEnabled"]?.jsonPrimitive?.boolean?.let { sm.appearance.saveBlurEffectsEnabled(it) }
        obj["reduceMotion"]?.jsonPrimitive?.boolean?.let { sm.appearance.saveReduceMotion(it) }
        obj["messageNavigation"]?.jsonPrimitive?.boolean?.let { sm.saveMessageNavigation(it) }
        obj["openAiServiceTierEnabled"]?.jsonPrimitive?.boolean?.let {
            sm.generation.saveOpenAiServiceTierEnabled(it)
        }
        obj["openAiServiceTier"]?.jsonPrimitive?.contentOrNull?.let {
            sm.generation.saveOpenAiServiceTier(OpenAiServiceTiers.normalize(it))
        }
        obj["hapticsEnabled"]?.jsonPrimitive?.boolean?.let { sm.appearance.saveHapticsEnabled(it) }
        obj["detailedTokenUsage"]?.jsonPrimitive?.boolean?.let {
            sm.appearance.saveDetailedTokenUsage(it)
        }
        obj["autoExpandActiveGroup"]?.jsonPrimitive?.boolean?.let {
            sm.appearance.saveAutoExpandActiveGroup(it)
        }
        obj["schemeStyle"]?.jsonPrimitive?.contentOrNull?.let { sm.appearance.saveSchemeStyle(it) }
        obj["fontPreference"]?.jsonPrimitive?.contentOrNull?.let { sm.appearance.saveFontPreference(it) }
        obj["autoUpdateCheck"]?.jsonPrimitive?.boolean?.let { sm.application.saveAutoUpdateCheck(it) }
        obj["automationToolsEnabled"]?.jsonPrimitive?.boolean?.let { sm.automation.saveAutomationToolsEnabled(it) }
        obj["exactExecutionEnabled"]?.jsonPrimitive?.boolean?.let { sm.automation.saveExactExecutionEnabled(it) }
        obj["automationWakeLockEnabled"]?.jsonPrimitive?.boolean
            ?.let { sm.automation.saveAutomationWakeLockEnabled(it) }

        obj["modelAliases"]?.jsonObject?.let { aliasesObj ->
            val map = aliasesObj.mapNotNull { (k, v) ->
                v.jsonPrimitive?.contentOrNull?.let { k to it }
            }.toMap()
            if (map.isNotEmpty()) {
                sm.modelPreferenceStore.saveModelAliases(if (replace) map else sm.modelPreferenceStore.modelAliases.first() + map)
            }
        }
        (obj["customModels"] as? JsonArray)?.let { models ->
            val imported = models.mapNotNull { it.jsonPrimitive.contentOrNull }.toSet()
            sm.modelPreferenceStore.saveCustomModels(if (replace) imported else sm.modelPreferenceStore.customModels.first() + imported)
        }
    }
}
