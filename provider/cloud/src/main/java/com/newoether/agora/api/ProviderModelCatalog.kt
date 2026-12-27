package com.newoether.agora.api

import com.newoether.agora.api.gemini.ModelListResponse
import com.newoether.agora.util.CloudDebugLog as DebugLog
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json

private const val MAX_MODEL_LIST_PAGES = 50

/** Catalog pages retain the same authorization and certificate scope as the first request. */
internal fun Json.fetchOpenAiModelPages(
    name: String,
    endpointUrl: String,
    headers: Map<String, String>,
    userCa: ProviderUserCa?,
): List<String> {
    val modelIds = linkedSetOf<String>()
    val seenCursors = mutableSetOf<String>()
    var pageUrl = endpointUrl

    repeat(MAX_MODEL_LIST_PAGES) { pageIndex ->
        val page = try {
            val responseText = HttpClient.fetchModelsResponse(pageUrl, headers, userCa = userCa)
                .requireModelFetchBody()
            decodeModelFetchResponse {
                decodeFromString<OpenAiModelListResponse>(responseText)
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            if (pageIndex == 0) throw error
            DebugLog.w(
                "AgoraAPI",
                "Stopped paginating $name models after $pageIndex completed pages; " +
                    "returning ${modelIds.size} models",
            )
            return modelIds.sorted()
        }

        modelIds += page.data.map { it.id }
        if (!page.hasMore) return modelIds.sorted()

        val cursor = page.lastId?.takeIf(String::isNotBlank)
            ?: page.data.lastOrNull()?.id?.takeIf(String::isNotBlank)
        if (cursor == null) {
            DebugLog.w(
                "AgoraAPI",
                "$name model list reported has_more without a usable cursor; " +
                    "returning ${modelIds.size} models",
            )
            return modelIds.sorted()
        }
        if (!seenCursors.add(cursor)) {
            DebugLog.w(
                "AgoraAPI",
                "$name model list repeated a cursor; " +
                    "returning ${modelIds.size} models",
            )
            return modelIds.sorted()
        }

        pageUrl = nextOpenAiModelPageUrl(endpointUrl, cursor)
    }

    DebugLog.w(
        "AgoraAPI",
        "$name model list exceeded $MAX_MODEL_LIST_PAGES pages; " +
            "returning ${modelIds.size} models",
    )
    return modelIds.sorted()
}

internal fun Json.fetchGeminiModels(
    effectiveBaseUrl: String,
    apiKey: String,
    userCa: ProviderUserCa?,
): List<String> {
    val finalUrlString = if (effectiveBaseUrl.contains("/v1") || effectiveBaseUrl.contains("/v1beta")) {
        "$effectiveBaseUrl/models"
    } else {
        "$effectiveBaseUrl/v1beta/models"
    }

    val responseText = HttpClient.fetchModelsResponse(
        finalUrlString,
        mapOf("x-goog-api-key" to apiKey),
        userCa = userCa,
    ).requireModelFetchBody()
    val models = decodeModelFetchResponse {
        decodeFromString<ModelListResponse>(responseText)
            .models
            .filter { it.supportedGenerationMethods.contains("generateContent") }
            .map { it.name.removePrefix("models/") }
    }
    if (models.isEmpty()) throw ModelFetchEmptyResultException()
    return models
}
