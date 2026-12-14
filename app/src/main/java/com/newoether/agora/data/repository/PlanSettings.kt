package com.newoether.agora.data.repository

import com.newoether.agora.data.PlanPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

class PlanSettings internal constructor(
    private val preferences: PlanPreferences,
    publication: SettingsFlowPublication,
    private val scope: CoroutineScope,
) {
    val goalEnabled: StateFlow<Boolean> = publication.hot(preferences.goalEnabled, true)
    val planAfterCompact: StateFlow<Boolean> = publication.hot(preferences.planAfterCompact, true)
    fun setGoalEnabled(enabled: Boolean) = scope.launch { preferences.saveGoalEnabled(enabled) }
    fun setPlanAfterCompact(enabled: Boolean) = scope.launch { preferences.savePlanAfterCompact(enabled) }
}
