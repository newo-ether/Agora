package com.newoether.agora.data.repository

import com.newoether.agora.data.saveHindsightMemoryApiKey
import com.newoether.agora.data.saveHindsightMemoryAutoRecall
import com.newoether.agora.data.saveHindsightMemoryAutoRetain
import com.newoether.agora.data.saveHindsightMemoryBankId
import com.newoether.agora.data.saveHindsightMemoryBaseUrl
import com.newoether.agora.data.saveHindsightMemoryConversationTags
import com.newoether.agora.data.saveHindsightMemoryEnabled
import com.newoether.agora.data.saveHindsightMemoryGlobalScope
import com.newoether.agora.data.saveHindsightMemoryMentalModels
import com.newoether.agora.data.saveHindsightMemoryProjectName
import com.newoether.agora.data.saveHindsightMemoryRecallBudget
import com.newoether.agora.data.saveHindsightMemoryRecallMaxTokens
import com.newoether.agora.data.saveHindsightMemoryRetainEveryNTurns
import com.newoether.agora.data.saveHindsightMemoryRetainMode
import com.newoether.agora.data.saveHindsightMemoryScoping
import kotlinx.coroutines.launch

fun SettingsRepository.setHindsightMemoryEnabled(enabled: Boolean) =
    scope.launch { settingsManager.saveHindsightMemoryEnabled(enabled) }

fun SettingsRepository.setHindsightMemoryBaseUrl(value: String) =
    scope.launch { settingsManager.saveHindsightMemoryBaseUrl(value) }

fun SettingsRepository.setHindsightMemoryBankId(value: String) =
    scope.launch { settingsManager.saveHindsightMemoryBankId(value) }

fun SettingsRepository.setHindsightMemoryApiKey(value: String) =
    scope.launch { settingsManager.saveHindsightMemoryApiKey(value) }

fun SettingsRepository.setHindsightMemoryProjectName(value: String) =
    scope.launch { settingsManager.saveHindsightMemoryProjectName(value) }

fun SettingsRepository.setHindsightMemoryScoping(value: String) =
    scope.launch { settingsManager.saveHindsightMemoryScoping(value) }

fun SettingsRepository.setHindsightMemoryGlobalScope(enabled: Boolean) =
    scope.launch { settingsManager.saveHindsightMemoryGlobalScope(enabled) }

fun SettingsRepository.setHindsightMemoryAutoRecall(enabled: Boolean) =
    scope.launch { settingsManager.saveHindsightMemoryAutoRecall(enabled) }

fun SettingsRepository.setHindsightMemoryAutoRetain(enabled: Boolean) =
    scope.launch { settingsManager.saveHindsightMemoryAutoRetain(enabled) }

fun SettingsRepository.setHindsightMemoryRecallBudget(value: String) =
    scope.launch { settingsManager.saveHindsightMemoryRecallBudget(value) }

fun SettingsRepository.setHindsightMemoryRecallMaxTokens(value: Int) =
    scope.launch { settingsManager.saveHindsightMemoryRecallMaxTokens(value) }

fun SettingsRepository.setHindsightMemoryRetainEveryNTurns(value: Int) =
    scope.launch { settingsManager.saveHindsightMemoryRetainEveryNTurns(value) }

fun SettingsRepository.setHindsightMemoryRetainMode(value: String) =
    scope.launch { settingsManager.saveHindsightMemoryRetainMode(value) }

fun SettingsRepository.setHindsightMemoryConversationTags(value: String) =
    scope.launch { settingsManager.saveHindsightMemoryConversationTags(value) }

fun SettingsRepository.setHindsightMemoryMentalModels(enabled: Boolean) =
    scope.launch { settingsManager.saveHindsightMemoryMentalModels(enabled) }
