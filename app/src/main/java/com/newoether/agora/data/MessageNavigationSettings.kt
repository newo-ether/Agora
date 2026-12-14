package com.newoether.agora.data

import androidx.datastore.preferences.core.edit
import com.newoether.agora.data.repository.SettingsRepository
import kotlinx.coroutines.launch

internal suspend fun SettingsManager.saveMessageNavigation(enabled: Boolean) {
    context.dataStore.edit { it[MESSAGE_NAVIGATION] = enabled }
}

internal fun SettingsRepository.setMessageNavigation(enabled: Boolean) = scope.launch {
    settingsManager.saveMessageNavigation(enabled)
}
