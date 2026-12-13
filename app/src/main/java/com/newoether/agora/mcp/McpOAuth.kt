package com.newoether.agora.mcp

import android.content.Context
import com.newoether.agora.api.HttpClient
import com.newoether.agora.auth.CallbackReply
import com.newoether.agora.auth.LoopbackCallbackServer
import com.newoether.agora.auth.OAuthCredentialFile
import com.newoether.agora.auth.OAuthException
import com.newoether.agora.auth.Pkce
import com.newoether.agora.auth.executeForText
import com.newoether.agora.auth.openInBrowser
import com.newoether.agora.util.DebugLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.Locale

/**
 * Per-server OAuth state for a remote MCP server (MCP authorization spec: protected resource
 * metadata, authorization server metadata, dynamic client registration, PKCE loopback redirect,
 * and refresh tokens). Tokens live in the same encrypted, no-backup store as provider accounts.
 */
internal interface McpOAuthProvider {
    /** Current `Bearer` header value, refreshing when the access token is about to expire. */
    suspend fun authorizationHeader(): String?

    /** Called once on HTTP 401. True means a fresh access token is ready for one replay. */
    suspend fun reauthorize(): Boolean
}

/** The server answered 401 and needs an interactive browser sign-in. */
internal class McpAuthRequiredException(
    val resourceMetadataUrl: String? = null,
    val scope: String? = null,
) : IOException("MCP server requires OAuth sign-in")

internal data class OAuthChallenge(
    val resourceMetadataUrl: String?,
    val scope: String?,
)

/** Parses `WWW-Authenticate: Bearer ... resource_metadata="...", scope="..."`. */
internal fun parseOAuthChallenge(header: String?): OAuthChallenge {
    if (header.isNullOrBlank()) return OAuthChallenge(null, null)
    val text = header.trim()
    var schemeEnd = 0
    while (schemeEnd < text.length && !text[schemeEnd].isWhitespace()) schemeEnd++
    val params = mutableMapOf<String, String>()
    val part = StringBuilder()
    var quoted = false
    fun commit() {
        val entry = part.toString()
        part.clear()
        val equals = entry.indexOf('=')
        if (equals <= 0) return
        val key = entry.substring(0, equals).trim().lowercase(Locale.ROOT)
        if (key.isEmpty()) return
        params[key] = entry.substring(equals + 1).trim().trim('"')
    }
    for (index in schemeEnd until text.length) {
        when (val char = text[index]) {
            '"' -> {
                quoted = !quoted
                part.append(char)
            }
            ',' -> if (quoted) part.append(char) else commit()
            else -> part.append(char)
        }
    }
    commit()
    return OAuthChallenge(
        resourceMetadataUrl = params["resource_metadata"]?.takeIf(String::isNotBlank),
        scope = params["scope"]?.takeIf(String::isNotBlank),
    )
}

private fun originOf(url: HttpUrl): HttpUrl =
    url.newBuilder().encodedPath("/").query(null).fragment(null).build()

/** RFC 9728 well-known locations for the MCP endpoint, most specific first. */
internal fun protectedResourceMetadataUrls(endpoint: HttpUrl): List<HttpUrl> {
    val origin = originOf(endpoint)
    val path = endpoint.encodedPath.trimEnd('/')
    return listOfNotNull(
        origin.newBuilder()
            .encodedPath("/.well-known/oauth-protected-resource$path")
            .build(),
        origin.newBuilder()
            .encodedPath("/.well-known/oauth-protected-resource")
            .build(),
    ).distinct()
}

/** RFC 8414 / OIDC discovery locations for the authorization server issuer. */
internal fun authorizationServerMetadataUrls(issuer: HttpUrl): List<HttpUrl> {
    val origin = originOf(issuer)
    val path = issuer.encodedPath.trimEnd('/')
    return listOfNotNull(
        origin.newBuilder().encodedPath("/.well-known/oauth-authorization-server$path").build(),
        origin.newBuilder().encodedPath("/.well-known/openid-configuration$path").build(),
        origin.newBuilder().encodedPath("/.well-known/openid-configuration").build(),
    ).distinct()
}

internal fun isMcpAccessTokenFresh(expiresAt: Long, now: Long): Boolean =
    expiresAt <= 0L || expiresAt > now + TOKEN_EXPIRY_SKEW_MS

/** An OAuth-protected endpoint must be https, or a loopback address for local development. */
internal fun isSecureOAuthUrl(url: String): Boolean {
    val parsed = url.toHttpUrlOrNull() ?: return false
    if (parsed.isHttps) return true
    return parsed.host == "127.0.0.1" || parsed.host == "localhost" || parsed.host == "::1"
}

@Serializable
internal data class McpOAuthSession(
    val tokenEndpoint: String,
    val clientId: String,
    val clientSecret: String? = null,
    val redirectUri: String,
    val resource: String? = null,
    val scope: String? = null,
    val accessToken: String,
    val refreshToken: String? = null,
    val expiresAt: Long = 0L,
    val tokenEndpointAuthMethod: String = "none",
)

private data class ProtectedResourceMetadata(
    val resource: String?,
    val authorizationServers: List<String>,
    val scopes: List<String>,
)

private data class AuthorizationServerMetadata(
    val authorizationEndpoint: String,
    val tokenEndpoint: String,
    val registrationEndpoint: String?,
    val scopes: List<String>,
)

private data class RegisteredClient(
    val clientId: String,
    val clientSecret: String?,
    val tokenEndpointAuthMethod: String,
)

private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
private val MCP_OAUTH_JSON = Json { ignoreUnknownKeys = true; explicitNulls = false }

private const val PREFERRED_CALLBACK_PORT = 33418
private const val CALLBACK_PATH = "/oauth/callback"
private const val SIGN_IN_TIMEOUT_MS = 10L * 60L * 1_000L
private const val TOKEN_EXPIRY_SKEW_MS = 60_000L
private const val DISCOVERY_TIMEOUT_MS = 30_000L

internal class McpOAuth(
    context: Context,
    serverId: String,
    endpoint: String,
) : McpOAuthProvider {
    private val appContext = context.applicationContext
    private val endpointUrl: HttpUrl =
        endpoint.toHttpUrlOrNull() ?: throw IllegalArgumentException("Invalid MCP URL")
    private val store = OAuthCredentialFile(
        appContext,
        "mcp_" + serverId.filter(Char::isLetterOrDigit).take(48).ifBlank { "server" },
    )
    private val mutex = Mutex()

    @Volatile
    private var session: McpOAuthSession? = readSession()

    override suspend fun authorizationHeader(): String? = mutex.withLock {
        val current = session?.takeIf { it.accessToken.isNotBlank() } ?: return@withLock null
        val header = if (isMcpAccessTokenFresh(current.expiresAt, System.currentTimeMillis())) {
            current
        } else {
            refreshLocked(current)
        }
        header?.let { "Bearer ${it.accessToken}" }
    }

    override suspend fun reauthorize(): Boolean = mutex.withLock {
        val current = session ?: return@withLock false
        refreshLocked(current) != null
    }

    /**
     * Runs the interactive flow: discover metadata, register this client for a loopback redirect,
     * open the browser, then exchange the authorization code and persist the tokens.
     */
    suspend fun authorize() = mutex.withLock {
        if (!isSecureOAuthUrl(endpointUrl.toString())) {
            throw OAuthException("MCP sign-in requires an https:// server URL")
        }
        val challenge = probeChallenge()
        val resourceMetadata = discoverProtectedResource(challenge)
        val serverMetadata = discoverAuthorizationServer(resourceMetadata)
        val scope = challenge.scope
            ?: resourceMetadata.scopes.joinToString(" ")
                .takeIf(String::isNotBlank)
            ?: serverMetadata.scopes.joinToString(" ").takeIf(String::isNotBlank)
        val resource = resourceMetadata.resource ?: originOf(endpointUrl).toString()
        val previous = session
        try {
            LoopbackCallbackServer.open(callbackPort(previous)).use { server ->
                val redirectUri = "http://127.0.0.1:${server.port}$CALLBACK_PATH"
                val client = previous
                    ?.takeIf { it.redirectUri == redirectUri && it.clientId.isNotBlank() }
                    ?.let { RegisteredClient(it.clientId, it.clientSecret, it.tokenEndpointAuthMethod) }
                    ?: registerClient(serverMetadata, redirectUri, scope, resource)
                val state = Pkce.randomToken(24)
                val verifier = Pkce.randomToken(48)
                openInBrowser(
                    appContext,
                    authorizationUrl(
                        endpoint = serverMetadata.authorizationEndpoint.toHttpUrl(),
                        clientId = client.clientId,
                        redirectUri = redirectUri,
                        scope = scope,
                        resource = resource,
                        state = state,
                        verifier = verifier,
                    ),
                )
                val result = withTimeout(SIGN_IN_TIMEOUT_MS) {
                    server.await<Result<McpOAuthSession>>(CALLBACK_PATH) { params ->
                        val outcome = runCatching {
                            completeAuthorization(
                                params = params,
                                expectedState = state,
                                client = client,
                                tokenEndpoint = serverMetadata.tokenEndpoint,
                                redirectUri = redirectUri,
                                verifier = verifier,
                                scope = scope,
                                resource = resource,
                                previous = previous,
                            )
                        }
                        val reply: CallbackReply = outcome.fold(
                            onSuccess = {
                                CallbackReply.Page(
                                    "Signed in",
                                    "You can return to Agora now.",
                                )
                            },
                            onFailure = {
                                CallbackReply.Page(
                                    "Sign-in failed",
                                    it.message ?: "Unknown error",
                                )
                            },
                        )
                        outcome to reply
                    }
                }
                session = result.getOrThrow().also(::saveSession)
            }
        } catch (error: TimeoutCancellationException) {
            throw OAuthException("MCP sign-in timed out")
        } catch (error: OAuthException) {
            throw error
        } catch (error: IOException) {
            throw error
        } catch (error: Exception) {
            throw OAuthException(error.message ?: "MCP sign-in failed")
        }
    }

    private fun callbackPort(previous: McpOAuthSession?): Int {
        val stored = previous?.redirectUri
            ?.toHttpUrlOrNull()
            ?.port
            ?: return PREFERRED_CALLBACK_PORT
        return stored.takeIf { it in 1..65_535 } ?: PREFERRED_CALLBACK_PORT
    }

    private suspend fun probeChallenge(): OAuthChallenge = withContext(Dispatchers.IO) {
        val body = buildJsonObject {
            put("jsonrpc", "2.0")
            put("id", 0)
            put("method", "initialize")
            put("params", buildJsonObject {
                put("protocolVersion", "2025-06-18")
                put("capabilities", buildJsonObject {})
                put("clientInfo", buildJsonObject {
                    put("name", "Agora")
                    put("version", "1.0")
                })
            })
        }.toString()
        val request = Request.Builder()
            .url(endpointUrl)
            .header("Accept", "application/json, text/event-stream")
            .header("Content-Type", "application/json")
            .post(body.toRequestBody(JSON_MEDIA_TYPE))
            .build()
        runCatching {
            HttpClient.client.newBuilder()
                .retryOnConnectionFailure(false)
                .build()
                .newCall(request)
                .execute()
                .use { response -> parseOAuthChallenge(response.header("WWW-Authenticate")) }
        }.getOrDefault(OAuthChallenge(null, null))
    }

    private suspend fun discoverProtectedResource(
        challenge: OAuthChallenge,
    ): ProtectedResourceMetadata {
        val urls = buildList {
            challenge.resourceMetadataUrl?.toHttpUrlOrNull()?.let(::add)
            addAll(protectedResourceMetadataUrls(endpointUrl))
        }
        val payload = fetchJson(urls)
            ?: throw OAuthException("This MCP server did not publish OAuth metadata")
        val servers = payload["authorization_servers"]?.let(::stringList).orEmpty()
        return ProtectedResourceMetadata(
            resource = payload.stringOrNull("resource"),
            authorizationServers = servers,
            scopes = payload["scopes_supported"]?.let(::stringList).orEmpty(),
        )
    }

    private suspend fun discoverAuthorizationServer(
        resource: ProtectedResourceMetadata,
    ): AuthorizationServerMetadata {
        val issuer = resource.authorizationServers.firstOrNull()
            ?.toHttpUrlOrNull()
            ?: originOf(endpointUrl)
        val payload = fetchJson(authorizationServerMetadataUrls(issuer))
            ?: throw OAuthException("This MCP server did not publish authorization metadata")
        val authorizationEndpoint = payload.stringOrNull("authorization_endpoint")
            ?.takeIf(::isSecureOAuthUrl)
            ?: throw OAuthException("The MCP authorization server has no valid authorize endpoint")
        val tokenEndpoint = payload.stringOrNull("token_endpoint")
            ?.takeIf(::isSecureOAuthUrl)
            ?: throw OAuthException("The MCP authorization server has no valid token endpoint")
        return AuthorizationServerMetadata(
            authorizationEndpoint = authorizationEndpoint,
            tokenEndpoint = tokenEndpoint,
            registrationEndpoint = payload.stringOrNull("registration_endpoint")
                ?.takeIf(::isSecureOAuthUrl),
            scopes = payload["scopes_supported"]?.let(::stringList).orEmpty(),
        )
    }

    private suspend fun fetchJson(urls: List<HttpUrl>): JsonObject? {
        for (url in urls) {
            if (!isSecureOAuthUrl(url.toString())) continue
            val (status, body) = try {
                executeForText(
                    Request.Builder()
                        .url(url)
                        .header("Accept", "application/json")
                        .get()
                        .build(),
                )
            } catch (error: IOException) {
                DebugLog.w("McpOAuth", "Metadata request failed for $url", error)
                continue
            }
            if (status !in 200..299) continue
            runCatching { MCP_OAUTH_JSON.parseToJsonElement(body).jsonObject }
                .onSuccess { return it }
        }
        return null
    }

    private suspend fun registerClient(
        server: AuthorizationServerMetadata,
        redirectUri: String,
        scope: String?,
        resource: String,
    ): RegisteredClient {
        val endpoint = server.registrationEndpoint?.toHttpUrlOrNull()
            ?: throw OAuthException("The MCP authorization server cannot register clients")
        val payload = buildJsonObject {
            put("client_name", "Agora")
            put("redirect_uris", buildJsonArray { add(JsonPrimitive(redirectUri)) })
            put("grant_types", buildJsonArray {
                add(JsonPrimitive("authorization_code"))
                add(JsonPrimitive("refresh_token"))
            })
            put("response_types", buildJsonArray { add(JsonPrimitive("code")) })
            put("token_endpoint_auth_method", "none")
            scope?.takeIf(String::isNotBlank)?.let { put("scope", it) }
        }
        val (status, body) = executeForText(
            Request.Builder()
                .url(endpoint)
                .header("Accept", "application/json")
                .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
                .build(),
            replayable = false,
        )
        if (status !in 200..299) {
            throw OAuthException("MCP client registration failed (HTTP $status)")
        }
        val result = runCatching { MCP_OAUTH_JSON.parseToJsonElement(body).jsonObject }
            .getOrElse { throw OAuthException("MCP client registration returned invalid JSON") }
        val clientId = result.stringOrNull("client_id")?.takeIf(String::isNotBlank)
            ?: throw OAuthException("MCP client registration returned no client_id")
        return RegisteredClient(
            clientId = clientId,
            clientSecret = result.stringOrNull("client_secret"),
            tokenEndpointAuthMethod = result.stringOrNull("token_endpoint_auth_method")
                .orEmpty()
                .ifBlank { "none" },
        )
    }

    private fun authorizationUrl(
        endpoint: HttpUrl,
        clientId: String,
        redirectUri: String,
        scope: String?,
        resource: String,
        state: String,
        verifier: String,
    ): String = endpoint.newBuilder()
        .addQueryParameter("response_type", "code")
        .addQueryParameter("client_id", clientId)
        .addQueryParameter("redirect_uri", redirectUri)
        .addQueryParameter("state", state)
        .addQueryParameter("code_challenge", Pkce.challenge(verifier))
        .addQueryParameter("code_challenge_method", "S256")
        .addQueryParameter("resource", resource)
        .apply { scope?.takeIf(String::isNotBlank)?.let { addQueryParameter("scope", it) } }
        .build()
        .toString()

    private suspend fun completeAuthorization(
        params: Map<String, String>,
        expectedState: String,
        client: RegisteredClient,
        tokenEndpoint: String,
        redirectUri: String,
        verifier: String,
        scope: String?,
        resource: String,
        previous: McpOAuthSession?,
    ): McpOAuthSession {
        if (params["state"] != expectedState) throw OAuthException("Sign-in state mismatch")
        params["error"]?.let { error ->
            throw OAuthException(
                if (error == "access_denied") "MCP sign-in was cancelled" else {
                    params["error_description"]?.takeIf(String::isNotBlank)
                        ?: "MCP sign-in failed: $error"
                },
            )
        }
        val code = params["code"]?.takeIf(String::isNotBlank)
            ?: throw OAuthException("The MCP authorization server returned no code")
        val form = FormBody.Builder()
            .add("grant_type", "authorization_code")
            .add("code", code)
            .add("redirect_uri", redirectUri)
            .add("client_id", client.clientId)
            .add("code_verifier", verifier)
            .add("resource", resource)
        client.clientSecret?.let { form.add("client_secret", it) }
        val response = postToken(tokenEndpoint, form.build())
        return McpOAuthSession(
            tokenEndpoint = tokenEndpoint,
            clientId = client.clientId,
            clientSecret = client.clientSecret,
            redirectUri = redirectUri,
            resource = resource,
            scope = response.stringOrNull("scope")?.takeIf(String::isNotBlank) ?: scope,
            accessToken = response.accessToken(),
            refreshToken = response.stringOrNull("refresh_token") ?: previous?.refreshToken,
            expiresAt = response.expiry(),
            tokenEndpointAuthMethod = client.tokenEndpointAuthMethod,
        )
    }

    private suspend fun refreshLocked(current: McpOAuthSession): McpOAuthSession? {
        val refreshToken = current.refreshToken?.takeIf(String::isNotBlank) ?: return null
        val form = FormBody.Builder()
            .add("grant_type", "refresh_token")
            .add("refresh_token", refreshToken)
            .add("client_id", current.clientId)
            .apply { current.resource?.let { add("resource", it) } }
        current.clientSecret?.let { form.add("client_secret", it) }
        val response = try {
            postToken(current.tokenEndpoint, form.build())
        } catch (error: IOException) {
            DebugLog.w("McpOAuth", "MCP token refresh failed", error)
            return null
        }
        val refreshed = current.copy(
            accessToken = response.accessToken(),
            refreshToken = response.stringOrNull("refresh_token") ?: refreshToken,
            expiresAt = response.expiry(),
            scope = response.stringOrNull("scope") ?: current.scope,
        )
        session = refreshed
        saveSession(refreshed)
        return refreshed
    }

    private suspend fun postToken(tokenEndpoint: String, form: okhttp3.RequestBody): JsonObject {
        if (!isSecureOAuthUrl(tokenEndpoint)) {
            throw OAuthException("MCP token endpoint must use https")
        }
        val request = Request.Builder()
            .url(tokenEndpoint.toHttpUrl())
            .header("Accept", "application/json")
            .post(form)
            .build()
        val (status, body) = executeForText(request, replayable = false)
        if (status !in 200..299) {
            val code = runCatching {
                MCP_OAUTH_JSON.parseToJsonElement(body).jsonObject.stringOrNull("error")
            }.getOrNull()
            if (code == "invalid_grant") {
                session = null
                store.delete()
            }
            throw OAuthException("MCP token request failed (HTTP $status${code?.let { ": $it" }.orEmpty()})")
        }
        return runCatching { MCP_OAUTH_JSON.parseToJsonElement(body).jsonObject }
            .getOrElse { throw OAuthException("MCP token endpoint returned invalid JSON") }
    }

    private fun readSession(): McpOAuthSession? = runCatching {
        store.read()?.let { MCP_OAUTH_JSON.decodeFromString<McpOAuthSession>(it) }
    }.getOrNull()

    private fun saveSession(value: McpOAuthSession) {
        runCatching { store.write(MCP_OAUTH_JSON.encodeToString(value)) }
    }
}

private fun JsonObject.stringOrNull(key: String): String? =
    (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf(String::isNotBlank)

private fun JsonObject.accessToken(): String =
    stringOrNull("access_token") ?: throw OAuthException("MCP token endpoint returned no access token")

private fun JsonObject.expiry(): Long {
    val expiresIn = (this["expires_in"] as? JsonPrimitive)?.contentOrNull?.toLongOrNull()
        ?: return 0L
    return System.currentTimeMillis() + expiresIn * 1_000L
}

private fun stringList(element: kotlinx.serialization.json.JsonElement): List<String> =
    (element as? kotlinx.serialization.json.JsonArray)
        ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
        ?.filter(String::isNotBlank)
        .orEmpty()
