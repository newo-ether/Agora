package com.newoether.agora.data.repository

import com.newoether.agora.data.AutomationPreferences
import com.newoether.agora.data.DEFAULT_SUBAGENT_MAX_CONCURRENT
import com.newoether.agora.data.DEFAULT_SUBAGENT_MAX_TOTAL
import kotlinx.coroutines.flow.first

internal class AutomationSettings(
    private val store: AutomationPreferences,
    publication: SettingsFlowPublication,
) {
    val automationToolsEnabled = publication.editable(
        store.automationToolsEnabled, false, store::saveAutomationToolsEnabled,
    )
    val exactExecutionEnabled = publication.editable(
        store.exactExecutionEnabled, false, store::saveExactExecutionEnabled,
    )
    val automationWakeLockEnabled = publication.editable(
        store.automationWakeLockEnabled, false, store::saveAutomationWakeLockEnabled,
    )
    val subagentToolsEnabled = publication.editable(
        store.subagentToolsEnabled, false, store::saveSubagentToolsEnabled,
    )
    val subagentDeleteEnabled = publication.editable(
        store.subagentDeleteEnabled, false, store::saveSubagentDeleteEnabled,
    )
    val subagentMaxTotal = publication.editable(
        store.subagentMaxTotal, DEFAULT_SUBAGENT_MAX_TOTAL, store::saveSubagentMaxTotal,
    )
    val subagentMaxConcurrent = publication.editable(
        store.subagentMaxConcurrent, DEFAULT_SUBAGENT_MAX_CONCURRENT, store::saveSubagentMaxConcurrent,
    )

    suspend fun getSubagentMaxTotal(): Int = store.subagentMaxTotal.first()

    suspend fun getSubagentMaxConcurrent(): Int = store.subagentMaxConcurrent.first()
}
