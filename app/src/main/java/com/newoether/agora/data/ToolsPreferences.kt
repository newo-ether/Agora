package com.newoether.agora.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import com.newoether.agora.SHARED_STORAGE_SUPPORTED
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json

internal class ToolsPreferences(private val store: DataStore<Preferences>, json: Json) {
    val shell = SettingsShellDeviceStore(store, json)
    val mcp = McpPreferences(store, json)
    val archive = ToolArchiveStore(store, json)

    val accessPastConversations: Flow<Boolean> = store.data.map { it[ACCESS_PAST_CONVERSATIONS] ?: true }

    suspend fun saveAccessPastConversations(enabled: Boolean) {
        store.edit { it[ACCESS_PAST_CONVERSATIONS] = enabled }
    }

    val accessSavedMemories: Flow<Boolean> = store.data.map { it[ACCESS_SAVED_MEMORIES] ?: true }

    suspend fun saveAccessSavedMemories(enabled: Boolean) {
        store.edit { it[ACCESS_SAVED_MEMORIES] = enabled }
    }

    val accessActiveMemory: Flow<Boolean> = store.data.map { it[ACCESS_ACTIVE_MEMORY] ?: true }

    suspend fun saveAccessActiveMemory(enabled: Boolean) {
        store.edit { it[ACCESS_ACTIVE_MEMORY] = enabled }
    }

    val accessSkills: Flow<Boolean> = store.data.map { it[ACCESS_SKILLS] ?: false }

    suspend fun saveAccessSkills(enabled: Boolean) {
        store.edit { it[ACCESS_SKILLS] = enabled }
    }

    /** Modify access follows the legacy single access_skills value until explicitly set. */
    val accessSkillsModify: Flow<Boolean> = store.data.map { pref ->
        pref[ACCESS_SKILLS_MODIFY] ?: pref[ACCESS_SKILLS] ?: false
    }

    suspend fun saveAccessSkillsModify(enabled: Boolean) {
        store.edit { it[ACCESS_SKILLS_MODIFY] = enabled }
    }

    val shellEnabled: Flow<Boolean> = store.data.map { it[SHELL_ENABLED] ?: true }

    suspend fun saveShellEnabled(enabled: Boolean) { store.edit { it[SHELL_ENABLED] = enabled } }

    // Confirm before the model runs state-changing commands on remote shell servers. Default on.
    val shellConfirmEnabled: Flow<Boolean> = store.data.map { it[SHELL_CONFIRM_ENABLED] ?: true }

    suspend fun saveShellConfirmEnabled(enabled: Boolean) {
        store.edit { it[SHELL_CONFIRM_ENABLED] = enabled }
    }

    val askUserEnabled: Flow<Boolean> = store.data.map { it[ASK_USER_ENABLED] ?: true }

    suspend fun saveAskUserEnabled(enabled: Boolean) {
        store.edit { it[ASK_USER_ENABLED] = enabled }
    }

    val askUserTimeoutMinutes: Flow<Int> = store.data.map { normalizeAskUserTimeoutMinutes(it[ASK_USER_TIMEOUT_MINUTES]) }

    suspend fun saveAskUserTimeoutMinutes(minutes: Int) {
        store.edit { it[ASK_USER_TIMEOUT_MINUTES] = normalizeAskUserTimeoutMinutes(minutes) }
    }

    val todoEnabled: Flow<Boolean> = store.data.map { it[TODO_ENABLED] ?: true }

    suspend fun saveTodoEnabled(enabled: Boolean) {
        store.edit { it[TODO_ENABLED] = enabled }
    }

    val sandboxEnabled: Flow<Boolean> = store.data.map { it[SANDBOX_ENABLED] ?: false }

    suspend fun saveSandboxEnabled(enabled: Boolean) {
        store.edit { it[SANDBOX_ENABLED] = enabled }
    }

    // A Play upgrade can inherit a mount. Ignore it there without changing the saved value.
    val sharedStorage: Flow<Boolean> = if (SHARED_STORAGE_SUPPORTED) {
        store.data.map { it[SANDBOX_SHARED_STORAGE_ENABLED] ?: false }
    } else {
        flowOf(false)
    }

    suspend fun saveSharedStorage(enabled: Boolean) {
        if (SHARED_STORAGE_SUPPORTED) store.edit { it[SANDBOX_SHARED_STORAGE_ENABLED] = enabled }
    }

    val sandboxMirror: Flow<String> = store.data.map { it[SANDBOX_MIRROR].orEmpty() }

    suspend fun saveSandboxMirror(id: String) {
        store.edit { it[SANDBOX_MIRROR] = id }
    }
}
