package com.newoether.agora.data.repository

import com.newoether.agora.data.BuiltInPrompts
import com.newoether.agora.data.ImagesPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow

internal class ImagesSettings(
    private val store: ImagesPreferences,
    publication: SettingsFlowPublication,
    scope: CoroutineScope,
) {
    val imageTranscriptionEnabled = publication.editable(
        store.imageTranscriptionEnabled, false, store::saveImageTranscriptionEnabled,
    )
    val imageTranscriptionEnabledModels: StateFlow<Set<String>> = publication.hot(store.imageTranscriptionEnabledModels, emptySet())
    val imageTranscriptionModel = publication.editable(
        store.imageTranscriptionModel, null, store::saveImageTranscriptionModel,
    )
    val imageTranscriptionBatchSize = publication.editable(
        store.imageTranscriptionBatchSize, 3, store::saveImageTranscriptionBatchSize,
    )
    val imageTranscriptionPrompt = publication.editable(
        store.imageTranscriptionPrompt, BuiltInPrompts.IMAGE_TRANSCRIPTION_USER, store::saveImageTranscriptionPrompt,
    )
    val imageGenEnabled = publication.editable(store.imageGenEnabled, false, store::saveImageGenEnabled)
    val imageGenModel = publication.editable(store.imageGenModel, null, store::saveImageGenModel)
    val imageGenSize = publication.editable(store.imageGenSize, "1024x1024", store::saveImageGenSize)

    private val modelWrites = SettingWrites(scope)

    fun addImageTranscriptionModels(models: Set<String>) =
        modelWrites.enqueue { store.addTranscriptionModels(models) }

    fun removeImageTranscriptionModel(model: String) =
        modelWrites.enqueue { store.removeTranscriptionModel(model) }
}
