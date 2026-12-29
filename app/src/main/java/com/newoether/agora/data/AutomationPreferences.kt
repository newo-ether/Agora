package com.newoether.agora.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

internal class AutomationPreferences(private val store: DataStore<Preferences>) {
    val automationToolsEnabled: Flow<Boolean> = store.data.map { it[AUTOMATION_TOOLS_ENABLED] ?: false }

    suspend fun saveAutomationToolsEnabled(enabled: Boolean) { store.edit { it[AUTOMATION_TOOLS_ENABLED] = enabled } }

    val exactExecutionEnabled: Flow<Boolean> = store.data.map { it[EXACT_EXECUTION_ENABLED] ?: false }

    suspend fun saveExactExecutionEnabled(enabled: Boolean) {
        store.edit { it[EXACT_EXECUTION_ENABLED] = enabled }
    }

    val automationWakeLockEnabled: Flow<Boolean> =
        store.data.map { it[AUTOMATION_WAKE_LOCK_ENABLED] ?: false }

    suspend fun saveAutomationWakeLockEnabled(enabled: Boolean) {
        store.edit { it[AUTOMATION_WAKE_LOCK_ENABLED] = enabled }
    }

    val subagentToolsEnabled: Flow<Boolean> = store.data.map { it[SUBAGENT_TOOLS_ENABLED] ?: false }

    suspend fun saveSubagentToolsEnabled(enabled: Boolean) {
        store.edit { it[SUBAGENT_TOOLS_ENABLED] = enabled }
    }

    val subagentDeleteEnabled: Flow<Boolean> = store.data.map { it[SUBAGENT_DELETE_ENABLED] ?: false }

    suspend fun saveSubagentDeleteEnabled(enabled: Boolean) { store.edit { it[SUBAGENT_DELETE_ENABLED] = enabled } }

    val subagentMaxTotal: Flow<Int> = store.data.map { normalizeSubagentMaxTotal(it[SUBAGENT_MAX_TOTAL]) }

    suspend fun saveSubagentMaxTotal(value: Int) = saveSubagentLimits(maxTotal = value)

    val subagentMaxConcurrent: Flow<Int> = store.data.map {
        normalizeSubagentMaxConcurrent(it[SUBAGENT_MAX_CONCURRENT], normalizeSubagentMaxTotal(it[SUBAGENT_MAX_TOTAL]))
    }

    suspend fun saveSubagentMaxConcurrent(value: Int) = saveSubagentLimits(maxConcurrent = value)

    internal suspend fun saveSubagentLimits(maxTotal: Int? = null, maxConcurrent: Int? = null) {
        store.edit { prefs ->
            val previousTotal = normalizeSubagentMaxTotal(prefs[SUBAGENT_MAX_TOTAL])
            val total = normalizeSubagentMaxTotal(maxTotal ?: previousTotal)
            val concurrent = maxConcurrent ?: normalizeSubagentMaxConcurrent(prefs[SUBAGENT_MAX_CONCURRENT], previousTotal)
            prefs[SUBAGENT_MAX_TOTAL] = total
            prefs[SUBAGENT_MAX_CONCURRENT] = normalizeSubagentMaxConcurrent(concurrent, total)
        }
    }
}
