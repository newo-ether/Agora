package com.newoether.agora.data.repository

import androidx.datastore.preferences.core.edit
import com.newoether.agora.SHARED_STORAGE_SUPPORTED
import com.newoether.agora.data.SANDBOX_SHARED_STORAGE_ENABLED
import com.newoether.agora.data.SettingsManager
import com.newoether.agora.data.dataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

// A Play upgrade may inherit an enabled mount. Ignore it on Play without changing the saved value.
internal val SettingsManager.sandboxSharedStorageEnabled: Flow<Boolean>
    get() = if (SHARED_STORAGE_SUPPORTED) {
        context.dataStore.data.map { it[SANDBOX_SHARED_STORAGE_ENABLED] ?: false }
    } else {
        flowOf(false)
    }

internal suspend fun SettingsManager.saveSandboxSharedStorageEnabled(enabled: Boolean) {
    if (!SHARED_STORAGE_SUPPORTED) return
    context.dataStore.edit { it[SANDBOX_SHARED_STORAGE_ENABLED] = enabled }
}

internal fun SettingsRepository.sharedStorageFlow(): StateFlow<Boolean> =
    publication.hot(settingsManager.sandboxSharedStorageEnabled, false)

internal fun SettingsRepository.saveSharedStorageSetting(enabled: Boolean) = scope.launch {
    settingsManager.saveSandboxSharedStorageEnabled(enabled)
}
