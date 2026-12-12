package com.newoether.agora.api.openai

import com.newoether.agora.api.*
import com.newoether.agora.util.CloudDebugLog as DebugLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

/**
 * Owns OpenAI-compatible `/models` discovery for one provider: endpoint-candidate fallback,
 * bounded cursor pagination, and the two projections of the same fetch (plain ids and
 * metadata-aware [DiscoveredModel]s). Split from the generation template method so the request
 * path and the model-discovery path stay independently reviewable.
 *
 * OpenRouter reports per-model `context_length` on the same list; plain OpenAI-compatible
 * endpoints omit it. Metadata is read leniently, so a malformed value stays unknown instead of
 * failing discovery.
 */
internal class OpenAiModelCatalogFetcher(
    private val providerName: String,
    private val json: Json,
    private val defaultBaseUrl: String,
    private val retryMissingV1BaseUrl: Boolean,
) {
    private fun fetchModelPages(
        endpointUrl: String,
        headers: Map<String, String>,
    ): List<OpenAiModelInfo> {
        // First occurrence wins and the result is sorted by ID, matching former behavior.
        val modelsById = linkedMapOf<String, OpenAiModelInfo>()
        val seenCursors = mutableSetOf<String>()
        var pageUrl = endpointUrl

        repeat(MAX_MODEL_LIST_PAGES) { pageIndex ->
            val page = try {
                val responseText = HttpClient.fetchModelsResponse(pageUrl, headers)
                    .requireModelFetchBody()
                decodeModelFetchResponse {
                    json.decodeFromString<OpenAiModelListResponse>(responseText)
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                if (pageIndex == 0) throw error
                DebugLog.w(
                    "AgoraAPI",
                    "Stopped paginating $providerName models after $pageIndex completed pages; " +
                        "returning ${modelsById.size} models",
                )
                return modelsById.values.sortedBy { it.id }
            }

            page.data.forEach { model ->
                modelsById.putIfAbsent(model.id, model)
            }
            if (!page.hasMore) return modelsById.values.sortedBy { it.id }

            val cursor = page.lastId?.takeIf(String::isNotBlank)
                ?: page.data.lastOrNull()?.id?.takeIf(String::isNotBlank)
            if (cursor == null) {
                DebugLog.w(
                    "AgoraAPI",
                    "$providerName model list reported has_more without a usable cursor; " +
                        "returning ${modelsById.size} models",
                )
                return modelsById.values.sortedBy { it.id }
            }
            if (!seenCursors.add(cursor)) {
                DebugLog.w(
                    "AgoraAPI",
                    "$providerName model list repeated a cursor; " +
                        "returning ${modelsById.size} models",
                )
                return modelsById.values.sortedBy { it.id }
            }

            pageUrl = nextOpenAiModelPageUrl(endpointUrl, cursor)
        }

        DebugLog.w(
            "AgoraAPI",
            "$providerName model list exceeded $MAX_MODEL_LIST_PAGES pages; " +
                "returning ${modelsById.size} models",
        )
        return modelsById.values.sortedBy { it.id }
    }

    /** Endpoint-candidate loop shared by the plain and metadata-aware fetch paths. */
    suspend fun fetchModelInfos(apiKey: String, baseUrl: String?): List<OpenAiModelInfo> =
        withContext(Dispatchers.IO) {
            val effectiveBaseUrl = baseUrl?.trimEnd('/')?.ifBlank { null } ?: defaultBaseUrl
            val endpointUrls = openAiEndpointCandidates(
                effectiveBaseUrl,
                "models",
                retryMissingV1BaseUrl,
            )
            val headers = openAiAuthHeaders(apiKey)
            var lastFailure: Exception? = null

            for ((index, endpointUrl) in endpointUrls.withIndex()) {
                try {
                    val models = fetchModelPages(endpointUrl, headers)
                    if (models.isEmpty()) throw ModelFetchEmptyResultException()
                    return@withContext models
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    lastFailure = error
                    if (index < endpointUrls.lastIndex) {
                        DebugLog.w(
                            "AgoraAPI",
                            "Failed to fetch $providerName models; trying endpoint candidate " +
                                "${index + 2}/${endpointUrls.size}",
                        )
                    }
                }
            }

            val failure = lastFailure ?: ModelFetchEmptyResultException()
            DebugLog.e(
                "AgoraAPI",
                "Failed to fetch $providerName models exception=${failure.javaClass.simpleName}",
            )
            throw failure
        }

    suspend fun fetchDiscoveredModels(apiKey: String, baseUrl: String?): List<DiscoveredModel> =
        fetchModelInfos(apiKey, baseUrl).map { info ->
            DiscoveredModel(info.id, info.contextWindowTokens())
        }

    private companion object {
        const val MAX_MODEL_LIST_PAGES = 50
    }
}
