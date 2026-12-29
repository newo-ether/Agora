package com.newoether.agora.data.repository

import com.newoether.agora.data.BuiltInPrompts
import com.newoether.agora.data.CompactionPreferences
import com.newoether.agora.data.DEFAULT_CONTEXT_COMPACT_ENABLED
import com.newoether.agora.data.DEFAULT_CONTEXT_COMPACT_PRESERVE_SYSTEM_PROMPT
import com.newoether.agora.data.DEFAULT_CONTEXT_COMPACT_RETAIN_COUNT
import com.newoether.agora.data.DEFAULT_CONTEXT_COMPACT_THRESHOLD_PERCENT

internal class CompactionSettings(
    store: CompactionPreferences,
    publication: SettingsFlowPublication,
) {
    val contextCompactEnabled = publication.editable(
        store.contextCompactEnabled, DEFAULT_CONTEXT_COMPACT_ENABLED, store::saveContextCompactEnabled,
    )
    val contextCompactModel = publication.editable(store.contextCompactModel, null, store::saveContextCompactModel)
    val contextCompactPrompt = publication.editable(
        store.contextCompactPrompt, BuiltInPrompts.CONTEXT_COMPACT_SYSTEM, store::saveContextCompactPrompt,
    )
    val contextCompactRetainCount = publication.editable(
        store.contextCompactRetainCount, DEFAULT_CONTEXT_COMPACT_RETAIN_COUNT, store::saveContextCompactRetainCount,
    )
    val contextCompactPreserveSystemPrompt = publication.editable(
        store.contextCompactPreserveSystemPrompt, DEFAULT_CONTEXT_COMPACT_PRESERVE_SYSTEM_PROMPT, store::saveContextCompactPreserveSystemPrompt,
    )
    val contextCompactThresholdPercent = publication.editable(
        store.contextCompactThresholdPercent, DEFAULT_CONTEXT_COMPACT_THRESHOLD_PERCENT, store::saveContextCompactThresholdPercent,
    )
}
