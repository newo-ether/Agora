package com.newoether.agora.data.repository

import com.newoether.agora.data.DEFAULT_LOCAL_INFERENCE_THREADS
import com.newoether.agora.data.DEFAULT_LOCAL_KV_CACHE_TYPE
import com.newoether.agora.data.DEFAULT_LOCAL_LOW_CONTEXT_MODE_ENABLED
import com.newoether.agora.data.DEFAULT_LOCAL_MODEL_IDLE_RETENTION_MINUTES
import com.newoether.agora.data.LocalChatModelConfig
import com.newoether.agora.data.SettingsLocalInferenceStore
import kotlinx.coroutines.CoroutineScope

/** Inference tuning never replaces the model catalog. Each knob has its own ordered writer. */
internal class LocalModelSettings(
    store: SettingsLocalInferenceStore,
    publication: SettingsFlowPublication,
    scope: CoroutineScope,
) {
    private val observations = SettingWrites(scope)
    val catalog = store.catalog
    val models = publication.hot(catalog.models, emptyList())
    val toolIncapableModels = publication.hot(store.localToolIncapableModels, emptySet())
    val idleRetention = publication.editable(
        store.localModelIdleRetentionMinutes, DEFAULT_LOCAL_MODEL_IDLE_RETENTION_MINUTES,
        store::saveLocalModelIdleRetentionMinutes,
    )
    val lowContextMode = publication.editable(
        store.localLowContextModeEnabled, DEFAULT_LOCAL_LOW_CONTEXT_MODE_ENABLED, store::saveLocalLowContextModeEnabled,
    )
    val inferenceThreads = publication.editable(
        store.inferenceThreads, DEFAULT_LOCAL_INFERENCE_THREADS, store::saveInferenceThreads,
    )
    val kvCacheType = publication.editable(store.kvCacheType, DEFAULT_LOCAL_KV_CACHE_TYPE, store::saveKvCacheType)

    fun markToolIncapable(model: LocalChatModelConfig) = observations.enqueue { catalog.markToolIncapable(model) }

    fun idTaken(modelId: String, excludeId: String? = null): Boolean =
        models.value.any { it.modelId == modelId && it.id != excludeId }
}
