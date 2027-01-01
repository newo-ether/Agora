package com.newoether.agora.auth

import android.content.Context
import com.newoether.agora.api.ModelServiceUrls
import com.newoether.agora.api.OAuthLogin
import com.newoether.agora.api.OAuthSession
import com.newoether.agora.api.OAuthTokenSource
import com.newoether.agora.util.DebugLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import java.util.UUID

/**
 * The persisted SIWC record. [hostId] and [clientId] outlive sign-out: the host id must stay
 * stable for this install and the issued client id is reused for later sign-ins of the account.
 */
@Serializable
internal data class ChatGptCredential(
    val hostId: String = "urn:uuid:${UUID.randomUUID()}",
    val clientId: String? = null,
    val subject: String? = null,
    val email: String? = null,
    /** ChatGPT plan from the ID token's auth claim, e.g. "plus". */
    val plan: String? = null,
    val idToken: String? = null,
    val accessToken: String? = null,
    val refreshToken: String? = null,
    val expiresAt: Long = 0,
    val savedAt: Long = 0,
    val scopes: List<String> = emptyList(),
) {
    val signedIn: Boolean get() = !refreshToken.isNullOrBlank() && !clientId.isNullOrBlank()

    fun signedOut(): ChatGptCredential =
        copy(idToken = null, accessToken = null, refreshToken = null, expiresAt = 0, scopes = emptyList())
}

/**
 * Sign in with ChatGPT for open-source agents (developers.openai.com/siwc/token-sharing-open-source).
 * Public PKCE client with dynamic registration, loopback redirect, ID-token validation, and
 * rotating refresh tokens. All token operations are serialized by one mutex, as the guide requires.
 */
class ChatGptAccount internal constructor(
    context: Context,
    private val clock: () -> Long = System::currentTimeMillis,
    private val file: OAuthCredentialFile = OAuthCredentialFile(context.applicationContext, "chatgpt"),
    private val authorizeBrowser: (suspend () -> ChatGptCredential)? = null,
    private val displayResources: () -> android.content.res.Resources = { context.resources },
    private val send: suspend (Request) -> Pair<Int, String> = { executeForText(it, replayable = false) },
) : OAuthTokenSource, OAuthAccount {
    private val appContext = context.applicationContext
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val mutex = Mutex()
    private val browserLogin = BrowserLogin(mutex)

    @Volatile
    private var record: ChatGptCredential = load()

    private val _state = MutableStateFlow(stateOf(record))
    override val state: StateFlow<OAuthAccountState> = _state.asStateFlow()

    override val detailKinds: List<AccountDetail.Kind> = listOf(AccountDetail.Kind.PLAN)

    @Volatile override var login: OAuthLogin? = record.newLogin()
        private set
    private var active = record.sessionFor(login)

    private fun ChatGptCredential.newLogin() = if (signedIn) OAuthLogin(ModelServiceUrls.OPENAI) else null

    private fun ChatGptCredential.sessionFor(login: OAuthLogin?) = login?.let { owner ->
        accessToken?.takeIf(String::isNotBlank)?.let { OAuthSession(owner, it) }
    }

    override suspend fun session(expected: OAuthLogin?): OAuthSession? = mutex.withLock {
        if (expected == null || login !== expected) return@withLock null
        if (active != null && clock() < record.expiresAt - REFRESH_MARGIN_MS) return@withLock active
        refreshLocked(record)
    }

    override suspend fun refreshDetails() {
        try {
            // SIWC shares consent to use a plan. Its name is optional. Renew only
            // when due, using the same serialized rotation as inference requests.
            session()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            DebugLog.w(TAG, "Account refresh unavailable: ${error.javaClass.simpleName}")
        }
    }

    override suspend fun onUnauthorized(rejected: OAuthSession): OAuthSession? = mutex.withLock {
        if (login !== rejected.login) return@withLock null
        if (active === rejected) refreshLocked(record) else active
    }

    override suspend fun signIn() = browserLogin.run(
        begin = {
            _state.update { it.copy(busy = true, error = null) }
            true
        },
        authorize = { authorizeBrowser?.invoke() ?: authorize(record) },
        commit = {
            save(it)
            _state.value = stateOf(record)
        },
        failed = { error ->
            val reason = when (error) {
                null -> null
                is TimeoutCancellationException -> "Sign-in timed out"
                else -> {
                    DebugLog.w(TAG, "sign-in failed: ${error.javaClass.simpleName}")
                    error.message ?: error.javaClass.simpleName
                }
            }
            _state.value = stateOf(record).copy(error = reason)
        },
    )

    /** Forget the local session before attempting remote revocation. */
    override suspend fun signOut() {
        val current = mutex.withLock {
            browserLogin.invalidate()
            record.also {
                save(it.signedOut())
                _state.value = stateOf(record)
            }
        }
        val refresh = current.refreshToken ?: return
        val clientId = current.clientId ?: return
        runCatching {
            val endpoint = OpenAiOidc.revocationEndpoint() ?: return
            val body = FormBody.Builder()
                .add("token", refresh)
                .add("token_type_hint", "refresh_token")
                .add("client_id", clientId)
                .build()
            executeForText(Request.Builder().url(endpoint).post(body).build())
        }.onFailure { if (it is CancellationException) throw it }
    }

    /** One authorization request: its own state, nonce and PKCE verifier. */
    private class Attempt(val clientId: String?) {
        val state = Pkce.randomToken()
        val nonce = Pkce.randomToken()
        val verifier = Pkce.randomToken(48)
    }

    private fun authorizeUrl(previous: ChatGptCredential, attempt: Attempt, redirectUri: String): String {
        val registered = attempt.clientId
        return "$ISSUER/api/accounts/authorize".toHttpUrl().newBuilder().apply {
            addQueryParameter("client_id", registered ?: DYNAMIC_CLIENT)
            if (registered == null) addQueryParameter("agent_name_hint", AGENT_NAME)
            addQueryParameter("ext_agent_host_id", previous.hostId)
            if (registered != null) previous.email?.let { addQueryParameter("login_hint", it) }
            addQueryParameter("response_type", "code")
            addQueryParameter("redirect_uri", redirectUri)
            addQueryParameter("scope", SCOPE)
            addQueryParameter("resource", RESOURCE)
            addQueryParameter("state", attempt.state)
            addQueryParameter("nonce", attempt.nonce)
            addQueryParameter("code_challenge", Pkce.challenge(attempt.verifier))
            addQueryParameter("code_challenge_method", "S256")
        }.build().toString()
    }

    /**
     * Browser flow on one loopback listener. When the code exchange returns invalid_grant the
     * guide says to discard the code and authorize again with the issued client id, so the
     * callback page redirects straight into a fresh attempt instead of failing.
     */
    private suspend fun authorize(previous: ChatGptCredential): ChatGptCredential {
        LoopbackCallbackServer.open(PREFERRED_PORT).use { server ->
            val redirectUri = "http://127.0.0.1:${server.port}$CALLBACK_PATH"
            var attempt = Attempt(previous.clientId?.takeIf(String::isNotBlank))
            openInBrowser(appContext, authorizeUrl(previous, attempt, redirectUri))
            return withTimeout(SIGN_IN_TIMEOUT_MS) {
                var restarts = 0
                var signedIn: ChatGptCredential? = null
                while (signedIn == null) {
                    val current = attempt
                    val outcome = server.await<Result<ChatGptCredential>?>(CALLBACK_PATH) { params ->
                        val result = runCatching {
                            callback(previous, current, params, redirectUri)
                        }
                        val failure = result.exceptionOrNull()
                        if (failure is InvalidGrantException && restarts < MAX_RESTARTS) {
                            restarts++
                            DebugLog.w(TAG, "code exchange invalid_grant; restarting authorization ($restarts)")
                            val next = Attempt(failure.clientId)
                            attempt = next
                            return@await null to CallbackReply.Redirect(authorizeUrl(previous, next, redirectUri))
                        }
                        val reply = result.fold(
                            onSuccess = { displayResources().signInPage() },
                            onFailure = { displayResources().signInPage(it.message.orEmpty()) },
                        )
                        result to reply
                    }
                    if (outcome != null) signedIn = outcome.getOrThrow()
                }
                checkNotNull(signedIn)
            }
        }
    }

    private class InvalidGrantException(val clientId: String, message: String) : OAuthException(message)

    private suspend fun callback(
        previous: ChatGptCredential,
        attempt: Attempt,
        params: Map<String, String>,
        redirectUri: String,
    ): ChatGptCredential {
        if (params["state"] != attempt.state) throw OAuthException("Sign-in state mismatch")
        params["error"]?.let { error ->
            DebugLog.w(TAG, "authorize error: $error")
            throw OAuthException(
                if (error == "access_denied") "ChatGPT sign-in was cancelled"
                else params["error_description"] ?: error,
            )
        }
        val code = params["code"]?.takeIf(String::isNotBlank)
            ?: throw OAuthException("Callback has no authorization code")
        val registered = attempt.clientId
        val issued = params["client_id"]?.takeIf(String::isNotBlank)
        val clientId = when {
            registered == null -> issued?.takeIf { it != DYNAMIC_CLIENT }
                ?: throw OAuthException("Registration did not return a client id")
            issued != null && issued != registered ->
                throw OAuthException("Callback returned a different client id")
            else -> registered
        }
        return try {
            exchange(previous, clientId, code, attempt.verifier, redirectUri, attempt.nonce, params["scope"])
        } catch (error: SessionEndedException) {
            // For an authorization code, a rejected grant only means this code is spent.
            if (error.code == "invalid_grant") throw InvalidGrantException(clientId, error.message ?: "invalid_grant")
            throw OAuthException(error.message ?: "Sign-in failed")
        }
    }

    private suspend fun exchange(
        previous: ChatGptCredential,
        clientId: String,
        code: String,
        verifier: String,
        redirectUri: String,
        nonce: String,
        callbackScope: String?,
    ): ChatGptCredential {
        val body = FormBody.Builder()
            .add("grant_type", "authorization_code")
            .add("client_id", clientId)
            .add("code", code)
            .add("code_verifier", verifier)
            .add("redirect_uri", redirectUri)
            .add("resource", RESOURCE)
            .build()
        val tokens = tokenRequest(body)
        val idToken = tokens.string("id_token") ?: throw OAuthException("Token response has no ID token")
        val identity = OpenAiIdToken.verify(idToken, clientId, nonce, clock())
        if (previous.signedIn && previous.subject != null && previous.subject != identity.subject) {
            throw OAuthException("A different ChatGPT account signed in; sign out first")
        }
        val scopes = (tokens.string("scope") ?: callbackScope.orEmpty()).split(' ', '+').filter(String::isNotBlank)
        if (DIRECT_SCOPE !in scopes) {
            throw OAuthException("ChatGPT plan use was not granted. Enable it for this agent and sign in again.")
        }
        return previous.copy(
            clientId = clientId,
            subject = identity.subject,
            email = identity.email,
            plan = identity.plan,
            idToken = idToken,
        ).withTokens(tokens, scopes)
    }

    /** Must hold [mutex]. Returns the new access token, or null after the session ended. */
    private suspend fun refreshLocked(current: ChatGptCredential): OAuthSession? {
        val body = FormBody.Builder()
            .add("grant_type", "refresh_token")
            .add("client_id", current.clientId.orEmpty())
            .add("refresh_token", current.refreshToken.orEmpty())
            .add("resource", RESOURCE)
            .build()
        val tokens = try {
            tokenRequest(body)
        } catch (error: SessionEndedException) {
            DebugLog.w(TAG, "refresh rejected: ${error.message}")
            save(current.signedOut())
            _state.value = stateOf(record).copy(error = "ChatGPT session ended; sign in again")
            return null
        }
        val scopes = tokens.string("scope")?.split(' ')?.filter(String::isNotBlank) ?: current.scopes
        save(current.withTokens(tokens, scopes), renewing = true)
        val refreshed = stateOf(record)
        _state.update { it.copy(details = refreshed.details, planAccessGranted = refreshed.planAccessGranted) }
        return active
    }

    private fun ChatGptCredential.withTokens(tokens: JsonObject, scopes: List<String>): ChatGptCredential {
        val now = clock()
        val expiresIn = (tokens["expires_in"] as? JsonPrimitive)?.longOrNull ?: 3600L
        return copy(
            accessToken = tokens.string("access_token") ?: throw OAuthException("Token response has no access token"),
            // The refresh token rotates on every use; the old one is now invalid.
            refreshToken = tokens.string("refresh_token") ?: refreshToken
                ?: throw OAuthException("Token response has no refresh token"),
            idToken = tokens.string("id_token") ?: idToken,
            expiresAt = now + expiresIn * 1000,
            savedAt = now,
            scopes = scopes,
        )
    }

    private class SessionEndedException(val code: String?, message: String) : OAuthException(message)

    private suspend fun tokenRequest(body: FormBody): JsonObject {
        val request = Request.Builder().url("$ISSUER/api/accounts/oauth/token").post(body).build()
        val (code, text) = send(request)
        val parsed = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull()
        if (code in 200..299) return parsed ?: throw OAuthException("Unreadable token response")
        val error = parsed?.string("error") ?: parsed?.get("error")?.let { (it as? JsonObject)?.string("code") }
        DebugLog.w(TAG, "token endpoint HTTP $code error=${error ?: "-"} grant=${body.grantType()}")
        val description = parsed?.string("error_description") ?: error ?: "HTTP $code"
        if (error in SESSION_ENDED_ERRORS || code == 401) throw SessionEndedException(error, description)
        throw OAuthException(description)
    }

    private fun load(): ChatGptCredential =
        file.read()?.let { runCatching { json.decodeFromString(ChatGptCredential.serializer(), it) }.getOrNull() }
            ?: ChatGptCredential().also { runCatching { file.write(json.encodeToString(ChatGptCredential.serializer(), it)) } }

    private fun save(next: ChatGptCredential, renewing: Boolean = false) {
        file.write(json.encodeToString(ChatGptCredential.serializer(), next))
        record = next
        if (!renewing) login = next.newLogin()
        active = next.sessionFor(login)
    }

    private fun FormBody.grantType(): String =
        (0 until size).firstOrNull { name(it) == "grant_type" }?.let { value(it) } ?: "-"

    private fun stateOf(credential: ChatGptCredential) = OAuthAccountState(
        signedIn = credential.signedIn,
        account = credential.email.takeIf { credential.signedIn },
        planAccessGranted = credential.signedIn && DIRECT_SCOPE in credential.scopes,
        details = listOfNotNull(
            (OpenAiIdToken.displayPlan(credential.accessToken)
                ?: OpenAiIdToken.displayPlan(credential.idToken)
                ?: credential.plan)?.takeIf { credential.signedIn && it.isNotBlank() && !it.equals("unknown", true) }
                ?.let { AccountDetail(AccountDetail.Kind.PLAN, it.replaceFirstChar(Char::titlecase)) },
        ),
    )

    private companion object {
        const val TAG = "ChatGptAccount"
        const val ISSUER = OpenAiOidc.ISSUER
        const val DYNAMIC_CLIENT = "dynamic_agent_client"
        const val AGENT_NAME = "Agora"
        const val PREFERRED_PORT = 1455
        const val CALLBACK_PATH = "/auth/callback"
        const val RESOURCE = "https://api.openai.com/v1"
        const val DIRECT_SCOPE = "chatgpt.tokens.use.direct"
        const val SCOPE = "openid profile email offline_access resource.invoke $DIRECT_SCOPE"
        const val REFRESH_MARGIN_MS = 2 * 60 * 1000L
        const val SIGN_IN_TIMEOUT_MS = 10 * 60 * 1000L
        const val MAX_RESTARTS = 2
        val SESSION_ENDED_ERRORS = setOf(
            "invalid_grant",
            "refresh_token_expired",
            "refresh_token_reused",
            "refresh_token_invalidated",
            "token_revoked",
        )
    }
}
