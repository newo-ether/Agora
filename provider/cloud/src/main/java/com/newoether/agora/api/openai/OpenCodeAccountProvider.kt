package com.newoether.agora.api.openai

import com.newoether.agora.api.HttpClient
import com.newoether.agora.api.ModelFetchEmptyResultException
import com.newoether.agora.api.OAuthBackedProvider
import com.newoether.agora.api.OAuthTokenSource
import com.newoether.agora.api.OAuthSession
import com.newoether.agora.api.boundLogin
import com.newoether.agora.api.requireCurrent
import com.newoether.agora.api.fetchModelsForLogin
import com.newoether.agora.api.ProviderConfig
import com.newoether.agora.api.decodeModelFetchResponse
import com.newoether.agora.api.requireModelFetchBody
import com.newoether.agora.model.ChatMessage
import com.newoether.agora.model.ModelConstants as Constants
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import java.util.UUID

class OpenCodeAccountProvider internal constructor(
    override val tokenSource: OAuthTokenSource,
    private val appVersion: String,
    private val models: (String, Map<String, String>) -> HttpClient.TextResponse,
) : BaseOpenAiProvider(), OAuthBackedProvider {
    constructor(tokenSource: OAuthTokenSource, appVersion: String) :
        this(tokenSource, appVersion, { url, headers -> HttpClient.fetchModelsResponse(url, headers) })

    override val name = Constants.PROVIDER_OPENCODE_ACCOUNT
    override val defaultBaseUrl = com.newoether.agora.api.ModelServiceUrls.OPENCODE_ACCOUNT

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

    override fun bindLogin() = OpenCodeAccountProvider(tokenSource.boundLogin(), appVersion, models)

    override fun accountHeaders(config: ProviderConfig, session: OAuthSession) =
        accountHeaders(requireNotNull(config.sessionId), session)

    override suspend fun fetchModels(
        apiKey: String,
        baseUrl: String?,
        userCa: com.newoether.agora.api.ProviderUserCa?,
    ): List<String> = tokenSource.fetchModelsForLogin { source, initial ->
        val session = UUID.randomUUID().toString()
        fun fetch(credential: OAuthSession): HttpClient.TextResponse {
            source.requireCurrent(credential)
            return models("$defaultBaseUrl/models", accountHeaders(session, credential))
        }
        val first = fetch(initial)
        val renewed = if (first.code == 401) source.onUnauthorized(initial) else null
        val response = renewed?.let(::fetch) ?: first
        source.requireCurrent(initial)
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

    private fun accountHeaders(sessionId: String, session: OAuthSession): Map<String, String> {
        return buildMap {
            put("Authorization", "Bearer ${session.token}")
            session.organization?.let { put("x-org-id", it) }
            put("User-Agent", "Agora/$appVersion")
            put("x-opencode-session", sessionId)
        }
    }
}
