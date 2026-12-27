package com.newoether.agora.api.gemini

import com.newoether.agora.api.DiscoveredModel
import com.newoether.agora.api.HttpClient
import com.newoether.agora.api.ModelFetchEmptyResultException
import com.newoether.agora.api.asReportedContextWindowTokens
import com.newoether.agora.api.decodeModelFetchResponse
import com.newoether.agora.api.requireModelFetchBody
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Gemini model-list discovery, split from the generation template method. The native prompt-side
 * context limit arrives as `inputTokenLimit` on the same `/models` list; entries without it (and
 * non-generation models) stay unknown rather than being guessed, and a malformed value cannot
 * fail the whole discovery.
 */
internal suspend fun GeminiProvider.fetchGeminiModelsWithMetadata(
    apiKey: String,
    baseUrl: String?,
): List<DiscoveredModel> = withContext(Dispatchers.IO) {
    val effectiveBaseUrl = baseUrl?.trimEnd('/')?.ifBlank { null } ?: defaultBaseUrl
    val finalUrlString = if (effectiveBaseUrl.contains("/v1") || effectiveBaseUrl.contains("/v1beta")) {
        "$effectiveBaseUrl/models"
    } else {
        "$effectiveBaseUrl/v1beta/models"
    }

    val responseText = HttpClient.fetchModelsResponse(
        finalUrlString,
        mapOf("x-goog-api-key" to apiKey),
    ).requireModelFetchBody()
    val models = decodeModelFetchResponse {
        json.decodeFromString<ModelListResponse>(responseText)
            .models
            .filter { it.supportedGenerationMethods.contains("generateContent") }
    }
    if (models.isEmpty()) throw ModelFetchEmptyResultException()
    models.map { model ->
        DiscoveredModel(
            id = model.name.removePrefix("models/"),
            contextWindowTokens = model.inputTokenLimit.asReportedContextWindowTokens(),
        )
    }
}
