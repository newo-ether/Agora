package com.newoether.agora.data

import android.content.Context
import androidx.datastore.preferences.core.edit
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

class PlanPreferences(private val context: Context) {
    val goalEnabled: Flow<Boolean> = context.dataStore.data.map { it[GOAL_ENABLED] ?: true }
    val planAfterCompact: Flow<Boolean> = context.dataStore.data.map { it[PLAN_AFTER_COMPACT] ?: true }
    suspend fun saveGoalEnabled(enabled: Boolean) {
        context.dataStore.edit { it[GOAL_ENABLED] = enabled }
    }
    suspend fun savePlanAfterCompact(enabled: Boolean) {
        context.dataStore.edit { it[PLAN_AFTER_COMPACT] = enabled }
    }
}
