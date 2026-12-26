package com.newoether.agora.api.openai

import com.newoether.agora.api.HttpClient
import com.newoether.agora.api.ModelFetchEmptyResultException
import com.newoether.agora.api.ProviderConfig
import com.newoether.agora.api.decodeModelFetchResponse
import com.newoether.agora.api.openAiAuthHeaders
import com.newoether.agora.api.requireModelFetchBody
import com.newoether.agora.model.ModelConstants as Constants
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject

/**
 * Command Code's OpenAI-compatible provider API. It requires a stable CommandCode-Session-Id per
 * conversation; Claude models in its catalog are served only on /messages and hidden here.
 *
 * Command Code also reads a session ID from the request body: a custom OpenAI-compatible endpoint
 * pointed here keeps working because Agora sends the conversation ID as prompt_cache_key when its
 * Cache switch is on (the default). That fallback is undocumented for this purpose, disappears
 * when the switch is off, and title/transcription requests never carry it — so this provider sends
 * the canonical header on every path.
 */
class CommandCodeProvider : BaseOpenAiProvider() {
    override val name: String = Constants.PROVIDER_COMMAND_CODE
    override val defaultBaseUrl: String = "https://api.commandcode.ai/provider/v1"

    override fun getExtraHeaders(config: ProviderConfig): Map<String, String> =
        commandCodeSessionHeaders(config.sessionId)

    override suspend fun fetchModels(apiKey: String, baseUrl: String?): List<String> =
        withContext(Dispatchers.IO) {
            val base = baseUrl?.trimEnd('/')?.ifBlank { null } ?: defaultBaseUrl
            val body = HttpClient.fetchModelsResponse("$base/models", openAiAuthHeaders(apiKey))
                .requireModelFetchBody()
            val models = decodeModelFetchResponse {
                parseCommandCodeModels(json.parseToJsonElement(body).jsonObject)
            }
            models.ifEmpty { throw ModelFetchEmptyResultException() }
        }
}

internal fun commandCodeSessionHeaders(sessionId: String?): Map<String, String> =
    sessionId
        ?.takeIf { it.length in 1..256 && it.all { ch -> ch in '!'..'~' } }
        ?.let { mapOf("CommandCode-Session-Id" to it) }
        .orEmpty()

internal fun parseCommandCodeModels(root: JsonObject): List<String> =
    (root["data"] as? JsonArray).orEmpty()
        .mapNotNull { it as? JsonObject }
        .filter { model ->
            val endpoints = (model["supported_endpoints"] as? JsonArray).orEmpty()
                .mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
            endpoints.isEmpty() || "/chat/completions" in endpoints
        }
        .mapNotNull { (it["id"] as? JsonPrimitive)?.contentOrNull }
        .distinct()
        .sorted()
