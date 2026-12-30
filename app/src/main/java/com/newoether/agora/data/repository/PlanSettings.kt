package com.newoether.agora.data.repository

import com.newoether.agora.data.PlanPreferences

internal class PlanSettings(preferences: PlanPreferences, publication: SettingsFlowPublication) {
    val goalEnabled = publication.editable(preferences.goalEnabled, true, preferences::saveGoalEnabled)
    val planAfterCompact = publication.editable(preferences.planAfterCompact, true, preferences::savePlanAfterCompact)
}
