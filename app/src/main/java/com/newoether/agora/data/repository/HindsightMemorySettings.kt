package com.newoether.agora.data.repository

import com.newoether.agora.data.saveHindsightMemoryApiKey
import com.newoether.agora.data.saveHindsightMemoryBankId
import com.newoether.agora.data.saveHindsightMemoryBaseUrl
import com.newoether.agora.data.saveHindsightMemoryEnabled
import kotlinx.coroutines.launch

fun SettingsRepository.setHindsightMemoryEnabled(enabled: Boolean) =
    scope.launch { settingsManager.saveHindsightMemoryEnabled(enabled) }

fun SettingsRepository.setHindsightMemoryBaseUrl(value: String) =
    scope.launch { settingsManager.saveHindsightMemoryBaseUrl(value) }

fun SettingsRepository.setHindsightMemoryBankId(value: String) =
    scope.launch { settingsManager.saveHindsightMemoryBankId(value) }

fun SettingsRepository.setHindsightMemoryApiKey(value: String) =
    scope.launch { settingsManager.saveHindsightMemoryApiKey(value) }
