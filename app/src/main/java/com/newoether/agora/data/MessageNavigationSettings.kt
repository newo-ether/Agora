package com.newoether.agora.data

import androidx.datastore.preferences.core.edit
import com.newoether.agora.data.repository.SettingsRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

internal val SettingsManager.messageNavigation: Flow<Boolean>
    get() = context.dataStore.data.map { it[MESSAGE_NAVIGATION] ?: true }

internal suspend fun SettingsManager.saveMessageNavigation(enabled: Boolean) {
    context.dataStore.edit { it[MESSAGE_NAVIGATION] = enabled }
}

internal fun SettingsRepository.setMessageNavigation(enabled: Boolean) = scope.launch {
    settingsManager.saveMessageNavigation(enabled)
}
