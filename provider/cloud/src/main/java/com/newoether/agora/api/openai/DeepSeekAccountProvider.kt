package com.newoether.agora.api.openai

import com.newoether.agora.api.HttpClient
import com.newoether.agora.api.ModelFetchEmptyResultException
import com.newoether.agora.api.OAuthBackedProvider
import com.newoether.agora.api.OAuthTokenSource
import com.newoether.agora.api.OAuthSession
import com.newoether.agora.api.boundLogin
import com.newoether.agora.api.fetchModelsForLogin
import com.newoether.agora.api.ProviderConfig
import com.newoether.agora.api.decodeModelFetchResponse
import com.newoether.agora.api.requireModelFetchBody
import com.newoether.agora.model.ModelConstants as Constants
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject

/**
 * DeepSeek through a signed-in DeepSeek account (the login DeepSeek Harness uses). The token goes
 * in `x-dsh-auth-token` without a Bearer prefix; it never expires on its own, so a 401 means the
 * user signed out elsewhere and has to sign in again.
 */
class DeepSeekAccountProvider(
    override val tokenSource: OAuthTokenSource,
    private val appVersion: String = "?",
) : DeepSeekProvider(), OAuthBackedProvider {
    override val name: String = Constants.PROVIDER_DEEPSEEK_ACCOUNT

    override fun bindLogin() = DeepSeekAccountProvider(tokenSource.boundLogin(), appVersion)

    override fun accountHeaders(config: ProviderConfig, session: OAuthSession) = accountHeaders(session)

    override suspend fun fetchModels(
        apiKey: String,
        baseUrl: String?,
        userCa: com.newoether.agora.api.ProviderUserCa?,
    ): List<String> = tokenSource.fetchModelsForLogin { _, session ->
        val response = HttpClient.fetchModelsResponse("${session.login.baseUrl}/models", accountHeaders(session))
        val body = response.requireModelFetchBody()
        val ids = decodeModelFetchResponse {
            (json.parseToJsonElement(body).jsonObject["data"] as? JsonArray).orEmpty()
                .mapNotNull { ((it as? JsonObject)?.get("id") as? JsonPrimitive)?.contentOrNull }
        }
        ids.ifEmpty { throw ModelFetchEmptyResultException() }.sorted()
    }

    private fun accountHeaders(session: OAuthSession) =
        mapOf("x-dsh-auth-token" to session.token, "User-Agent" to "Agora/$appVersion")
}
