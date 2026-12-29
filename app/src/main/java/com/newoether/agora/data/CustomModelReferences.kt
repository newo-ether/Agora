package com.newoether.agora.data

import androidx.datastore.preferences.core.MutablePreferences

internal fun Set<String>.replaceModelReference(
    oldModelId: String,
    newModelId: String?,
): Set<String> = buildSet {
    this@replaceModelReference.forEach { modelId ->
        when {
            modelId != oldModelId -> add(modelId)
            newModelId != null -> add(newModelId)
        }
    }
}

internal fun String?.replaceModelReference(
    oldModelId: String,
    newModelId: String?,
): String? = if (this == oldModelId) newModelId else this

internal fun Map<String, String>.replaceCustomModelAlias(
    oldModelId: String,
    newModelId: String?,
    alias: String,
): Map<String, String> = toMutableMap().apply {
    remove(oldModelId)
    if (newModelId != null && alias.isNotBlank()) {
        this[newModelId] = alias.trim()
    }
}

/** Keep feature selections bound to an explicitly renamed or deleted model. */
internal fun MutablePreferences.replaceModelDependents(oldId: String, nextId: String?) {
    for (key in listOf(IMAGE_TRANSCRIPTION_ENABLED_MODELS, SUBAGENT_ENABLED_MODELS)) {
        this[key]?.let { this[key] = it.replaceModelReference(oldId, nextId) }
    }
    for (key in listOf(
        TITLE_GENERATION_MODEL, IMAGE_TRANSCRIPTION_MODEL, IMAGE_GEN_MODEL,
        CONTEXT_COMPACT_MODEL, SUBAGENT_RECOMMENDED_MODEL,
    )) {
        if (this[key] == oldId) {
            if (nextId == null) remove(key) else this[key] = nextId
        }
    }
}
