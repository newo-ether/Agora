package com.newoether.agora.data.repository

import com.newoether.agora.data.ModelContextDefaults

/** Resolve the actual request's model, which may differ from the foreground chat. */
internal fun SettingsRepository.defaultContextFor(modelId: String): Int =
    ModelContextDefaults.resolve(modelId, modelContextWindows.value, generation.maxContextWindow.state.value, localModels.models.value)
