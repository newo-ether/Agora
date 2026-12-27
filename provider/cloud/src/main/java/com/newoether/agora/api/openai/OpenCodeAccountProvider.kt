package com.newoether.agora.api.openai

import com.newoether.agora.api.HttpClient
import com.newoether.agora.api.ModelFetchEmptyResultException
import com.newoether.agora.api.OAuthBackedProvider
import com.newoether.agora.api.OAuthTokenSource
import com.newoether.agora.api.ProviderConfig
import com.newoether.agora.api.decodeModelFetchResponse
import com.newoether.agora.api.requireModelFetchBody
import com.newoether.agora.model.ChatMessage
import com.newoether.agora.model.ModelConstants as Constants
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import java.io.IOException
import java.util.UUID

/** Keep the token and its organization together across refresh and sign-out. */
class OpenCodeSession(val token: String, val organization: String?)

interface OpenCodeTokenSource : OAuthTokenSource {
    suspend fun session(): OpenCodeSession?
    override suspend fun accessToken(): String? = session()?.token
}

class OpenCodeAccountProvider internal constructor(
    override val tokenSource: OpenCodeTokenSource,
    private val appVersion: String,
    private val models: (String, Map<String, String>) -> HttpClient.TextResponse,
) : BaseOpenAiProvider(), OAuthBackedProvider {
    constructor(tokenSource: OpenCodeTokenSource, appVersion: String) :
        this(tokenSource, appVersion, { url, headers -> HttpClient.fetchModelsResponse(url, headers) })

    override val name = Constants.PROVIDER_OPENCODE_ACCOUNT
    override val defaultBaseUrl = "https://opencode.ai/inference/go/v1"

    // A custom base URL or a restored provider preference must never receive account credentials.
    internal fun goConfig(config: ProviderConfig) = config.copy(
        baseUrl = defaultBaseUrl,
        apiKey = "",
        responsesApiEnabled = false,
        sessionId = config.sessionId?.takeIf(String::isNotBlank)?.let { id ->
            // Imported conversations may contain Unicode or line breaks. Keep their identity stable.
            if (id.length <= 256 && id.all { it in '!'..'~' }) id
            else UUID.nameUUIDFromBytes(id.toByteArray()).toString()
        } ?: UUID.randomUUID().toString(),
    )

    override fun generateResponse(messages: List<ChatMessage>, config: ProviderConfig) =
        super.generateResponse(messages, goConfig(config))

    override suspend fun authHeaders(config: ProviderConfig) = accountHeaders(requireNotNull(config.sessionId))

    override suspend fun reauthorize(config: ProviderConfig) = tokenSource.onUnauthorized()

    override suspend fun fetchModels(
        apiKey: String,
        baseUrl: String?,
        userCa: com.newoether.agora.api.ProviderUserCa?,
    ): List<String> = withContext(Dispatchers.IO) {
        val session = UUID.randomUUID().toString()
        suspend fun fetch() = models("$defaultBaseUrl/models", accountHeaders(session))
        val first = fetch()
        val response = if (first.code == 401 && tokenSource.onUnauthorized()) fetch() else first
        val body = response.requireModelFetchBody()
        val ids = decodeModelFetchResponse {
            (json.parseToJsonElement(body).jsonObject["data"] as? JsonArray).orEmpty().mapNotNull {
                val model = it as? JsonObject ?: return@mapNotNull null
                if ((model["type"] as? JsonPrimitive)?.contentOrNull != "chat") return@mapNotNull null
                (model["id"] as? JsonPrimitive)?.takeIf { id -> id.isString }?.contentOrNull?.takeIf(String::isNotBlank)
            }
        }
        ids.ifEmpty { throw ModelFetchEmptyResultException() }.distinct().sorted()
    }

    private suspend fun accountHeaders(sessionId: String): Map<String, String> {
        val session = tokenSource.session() ?: throw IOException("Not signed in to OpenCode Go")
        return buildMap {
            put("Authorization", "Bearer ${session.token}")
            session.organization?.let { put("x-org-id", it) }
            put("User-Agent", "Agora/$appVersion")
            put("x-opencode-session", sessionId)
        }
    }
}
