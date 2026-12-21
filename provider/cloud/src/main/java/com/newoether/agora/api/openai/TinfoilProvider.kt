package com.newoether.agora.api.openai

import com.newoether.agora.api.GenerationError
import com.newoether.agora.api.ModelFetchHttpException
import com.newoether.agora.api.ModelFetchInvalidResponseException
import com.newoether.agora.api.OpenAiChatRequest
import com.newoether.agora.api.OpenAiModelListResponse
import com.newoether.agora.api.ProviderConfig
import com.newoether.agora.api.decodeModelFetchResponse
import com.newoether.agora.api.extractModelFetchErrorDetail
import com.newoether.agora.api.nextOpenAiModelPageUrl
import com.newoether.agora.api.openAiAuthHeaders
import com.newoether.agora.api.util.RequestFormatException
import com.newoether.agora.model.ThinkingProviderFamily
import com.newoether.agora.util.CloudDebugLog as DebugLog
import com.newoether.agora.model.ModelConstants as Constants
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import sh.tinfoil.AttestationException
import sh.tinfoil.ConfigurationException
import sh.tinfoil.EnclaveHttpClient
import sh.tinfoil.NetworkException
import sh.tinfoil.Transport
import sh.tinfoil.Trust
import sh.tinfoil.VerificationAttempt
import sh.tinfoil.tinfoilException
import java.io.IOException

private const val TINFOIL_ROUTER_REPO = "tinfoilsh/confidential-model-router"

internal class TinfoilTransport(
    val callFactory: Call.Factory,
    val origin: String,
    val ensureVerified: suspend () -> Unit,
    val close: () -> Unit,
)

internal interface TinfoilTransportFactory {
    suspend fun connect(host: String): TinfoilTransport
}

internal object DefaultTinfoilTransportFactory : TinfoilTransportFactory {
    override suspend fun connect(host: String): TinfoilTransport {
        val client = EnclaveHttpClient.create(host, Trust.RepoPin(TINFOIL_ROUTER_REPO)) {
            transport = Transport.Tls
            onVerificationAttempt = { verifiedHost, attempt ->
                when (attempt) {
                    is VerificationAttempt.Passed -> DebugLog.d(
                        "AgoraAPI",
                        "[Tinfoil] verified host=$verifiedHost " +
                            "codeDigest=${attempt.report.verifiedFacts?.codeDigest}",
                    )
                    is VerificationAttempt.Failed -> DebugLog.w(
                        "AgoraAPI",
                        "[Tinfoil] verification failed host=$verifiedHost detail=${attempt.error.detail}",
                    )
                    else -> Unit
                }
            }
        }
        return TinfoilTransport(
            callFactory = client,
            origin = client.baseUrl.toString().trimEnd('/'),
            ensureVerified = { client.ensureVerified(); Unit },
            close = { client.close() },
        )
    }
}

class TinfoilProvider internal constructor(
    private val transportFactory: TinfoilTransportFactory,
) : BaseOpenAiProvider() {
    constructor() : this(DefaultTinfoilTransportFactory)

    override val name: String = Constants.PROVIDER_TINFOIL
    override val thinkingProviderFamily = ThinkingProviderFamily.OPENAI_COMPATIBLE
    override val defaultBaseUrl: String = "https://inference.tinfoil.sh/v1"

    private val transportMutex = Mutex()

    @Volatile
    private var cachedTransport: Pair<String, TinfoilTransport>? = null

    override fun usesResponsesApi(config: ProviderConfig): Boolean = false

    override fun customizeRequest(
        request: OpenAiChatRequest,
        config: ProviderConfig,
    ): OpenAiChatRequest = request.copy(
        serviceTier = null,
        promptCacheKey = null,
        reasoningEffort = null,
        thinking = null,
        enableThinking = null,
        thinkingBudget = null,
        chatTemplateKwargs = null,
        reasoning = null,
        includeReasoning = null,
        plugins = null,
    )

    protected override suspend fun callFactory(config: ProviderConfig): Call.Factory {
        requireApiKey(config.apiKey)
        val host = resolveHost(config.baseUrl)
        val transport = transportFor(host)
        transport.ensureVerified()
        return transport.callFactory
    }

    protected override fun retryableTransportFailure(cause: Throwable): GenerationError? =
        (cause.tinfoilException as? NetworkException)?.let { failure ->
            GenerationError.Network(failure.status ?: 0, failure.detail)
        }

    protected override fun isFatalTransportFailure(cause: Throwable): Boolean =
        cause.tinfoilException?.isRetryable == false

    protected override fun mapTransportException(cause: Throwable): GenerationError? =
        when (val failure = cause.tinfoilException) {
            is AttestationException -> GenerationError.Api(
                code = null,
                type = "attestation_failed",
                message = failure.detail,
            )
            is ConfigurationException -> GenerationError.Configuration(failure.detail)
            is NetworkException -> GenerationError.Network(failure.status ?: 0, failure.detail)
            else -> null
        }

    override suspend fun fetchModels(apiKey: String, baseUrl: String?): List<String> =
        withContext(Dispatchers.IO) {
            requireApiKey(apiKey)
            val host = resolveHost(baseUrl)
            val transport = transportFor(host)
            transport.ensureVerified()
            val headers = openAiAuthHeaders(apiKey)
            val modelIds = linkedSetOf<String>()
            val seenCursors = mutableSetOf<String>()
            val modelsUrl = "${transport.origin}/v1/models"
            var pageUrl = modelsUrl

            for (pageIndex in 0 until MAX_MODEL_LIST_PAGES) {
                val page = try {
                    val request = Request.Builder().url(pageUrl).get().apply {
                        headers.forEach { (key, value) -> addHeader(key, value) }
                    }.build()
                    transport.callFactory.newCall(request).execute().use { response ->
                        val body = response.body?.string().orEmpty()
                        if (!response.isSuccessful) {
                            throw ModelFetchHttpException(
                                statusCode = response.code,
                                detail = extractModelFetchErrorDetail(body),
                            )
                        }
                        if (body.isBlank()) {
                            throw ModelFetchInvalidResponseException(
                                IOException("Empty response body"),
                            )
                        }
                        decodeModelFetchResponse {
                            json.decodeFromString<OpenAiModelListResponse>(body)
                        }
                    }
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    if (pageIndex == 0) throw error
                    DebugLog.w(
                        "AgoraAPI",
                        "Stopped paginating Tinfoil models after $pageIndex completed pages; " +
                            "returning ${modelIds.size} models",
                    )
                    return@withContext modelIds.sorted()
                }

                modelIds += page.data.map { it.id }
                if (!page.hasMore) return@withContext modelIds.sorted()

                val cursor = page.lastId?.takeIf(String::isNotBlank)
                    ?: page.data.lastOrNull()?.id?.takeIf(String::isNotBlank)
                if (cursor == null || !seenCursors.add(cursor)) {
                    return@withContext modelIds.sorted()
                }
                pageUrl = nextOpenAiModelPageUrl(modelsUrl, cursor)
            }

            modelIds.sorted()
        }

    private suspend fun transportFor(host: String): TinfoilTransport {
        cachedTransport?.takeIf { it.first == host }?.second?.let { transport ->
            transport.ensureVerified()
            return transport
        }
        return transportMutex.withLock {
            cachedTransport?.takeIf { it.first == host }?.second?.let { transport ->
                transport.ensureVerified()
                return@withLock transport
            }
            val previous = cachedTransport
            val created = transportFactory.connect(host)
            try {
                created.ensureVerified()
            } catch (error: Throwable) {
                created.close()
                throw error
            }
            cachedTransport = host to created
            if (previous != null) previous.second.close()
            created
        }
    }

    private fun resolveHost(baseUrl: String?): String {
        val configured = baseUrl?.trim()?.takeIf(String::isNotEmpty)
        val effective = configured ?: defaultBaseUrl
        val url = effective.toHttpUrlOrNull() ?: throw RequestFormatException(
            name,
            listOf("Tinfoil base URL must be an absolute HTTPS URL"),
        )
        if (!url.isHttps) {
            throw RequestFormatException(name, listOf("Tinfoil base URL must use HTTPS"))
        }
        if (url.username.isNotEmpty() || url.password.isNotEmpty()) {
            throw RequestFormatException(name, listOf("Tinfoil base URL must not carry credentials"))
        }
        if (url.query != null || url.fragment != null) {
            throw RequestFormatException(name, listOf("Tinfoil base URL must not carry a query or fragment"))
        }
        if (configured != null && url.encodedPath.trimEnd('/') != "/v1") {
            throw RequestFormatException(name, listOf("Tinfoil base URL must end with /v1"))
        }
        return url.toUrl().authority
            ?: throw RequestFormatException(name, listOf("Tinfoil base URL has no host"))
    }

    private fun requireApiKey(apiKey: String) {
        if (apiKey.isBlank()) {
            throw RequestFormatException(name, listOf("Tinfoil requires an API key"))
        }
    }

    private companion object {
        const val MAX_MODEL_LIST_PAGES = 50
    }
}
