package com.newoether.agora.data.repository

import com.newoether.agora.data.BuiltInPrompts
import com.newoether.agora.data.TitlesPreferences

internal class TitlesSettings(
    store: TitlesPreferences,
    publication: SettingsFlowPublication,
) {
    val titleGenerationEnabled = publication.editable(
        store.titleGenerationEnabled, true, store::saveTitleGenerationEnabled,
    )
    val titleGenerationModel = publication.editable(store.titleGenerationModel, null, store::saveTitleGenerationModel)
    val titleGenerationPrompt = publication.editable(
        store.titleGenerationPrompt, BuiltInPrompts.TITLE_GENERATION_SYSTEM, store::saveTitleGenerationPrompt,
    )
    val titleGenerationNotificationsEnabled = publication.editable(
        store.titleGenerationNotificationsEnabled, false, store::saveTitleGenerationNotificationsEnabled,
    )
}
