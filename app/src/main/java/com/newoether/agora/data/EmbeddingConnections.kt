package com.newoether.agora.data

import com.newoether.agora.api.ProviderDefaults
import com.newoether.agora.util.Constants
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeFromJsonElement

/**
 * An explicit embedding URL and its optional credential form one saved connection.
 * Only legacy entries with neither field set inherit the default OpenAI connection.
 * Resolve lazily so local inference and standalone endpoints never read the key store.
 */
internal inline fun EmbeddingModelConfig.resolveEmbeddingConnection(
    connections: () -> ProviderConnections,
): EmbeddingModelConfig {
    if (type == EmbeddingModelType.LOCAL || remoteBaseUrl.isNotBlank()) return this
    if (remoteApiKey.isNotBlank()) return copy(remoteBaseUrl = ProviderDefaults.OPENAI_BASE_URL)
    val endpoint = connections().embeddingEndpoint(Constants.PROVIDER_OPENAI) ?: return this
    return copy(remoteBaseUrl = checkNotNull(endpoint.baseUrl), remoteApiKey = endpoint.key)
}

/** A preset may use only its named owner's active key, together with that owner's endpoint. */
internal fun ProviderConnections.embeddingEndpoint(provider: String): ProviderEndpoint? {
    if (!readable) return null
    val endpoint = endpoint(provider)
    if (!endpoint.listed || endpoint.key.isBlank()) return null
    if (endpoint.baseUrl != null) return endpoint
    if (endpoint.custom != null) return null
    return endpoint.copy(baseUrl = ProviderDefaults.modelBaseUrl(provider) ?: return null)
}

private val embeddingArchiveJson = Json { ignoreUnknownKeys = true }

/** Missing structural metadata is allowed for a secrets-only backup. Invalid metadata grants nothing. */
internal fun archiveEmbeddingModels(settings: JsonObject): List<EmbeddingModelConfig>? {
    val element = settings["remoteEmbeddingModels"] ?: settings["embeddingModels"] ?: return null
    return try {
        embeddingArchiveJson.decodeFromJsonElement<List<EmbeddingModelConfig>>(element)
    } catch (_: IllegalArgumentException) {
        emptyList()
    }
}

internal fun List<EmbeddingModelConfig>.uniqueRemoteModels(): Map<String, EmbeddingModelConfig> =
    groupBy { it.id }.mapNotNull { (id, matches) ->
        val model = matches.singleOrNull() ?: return@mapNotNull null
        if (id.isBlank() || model.type != EmbeddingModelType.REMOTE) return@mapNotNull null
        id to model
    }.toMap()

/** Match the exact request base, including path, after the same slash trimming as EmbeddingClient. */
internal fun EmbeddingModelConfig.credentialEndpoint(): String =
    remoteBaseUrl.ifBlank { ProviderDefaults.OPENAI_BASE_URL }.trimEnd('/')
