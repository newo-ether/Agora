package com.newoether.agora.auth

import android.content.Context
import com.newoether.agora.R
import com.newoether.agora.api.ModelServiceUrls
import com.newoether.agora.api.OAuthLogin
import com.newoether.agora.api.OAuthSession
import com.newoether.agora.api.OAuthTokenSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException

private const val CONSOLE = "https://opencode.ai/console/"
private const val CLIENT = "agora"

@Serializable
private class OpenCodeCredential(
    val access: String,
    val refresh: String,
    val expiresAt: Long,
    val organization: String?,
)

private class ExpiredGrant : IOException()

/** Browser device authorization with rotating, organization-scoped console credentials. */
class OpenCodeAccount internal constructor(
    private val appVersion: String,
    load: () -> String?,
    private val save: (String?) -> Unit,
    private val browser: (String) -> Unit,
    private val send: suspend (Request) -> Pair<Int, String>,
    private val message: (Int) -> String,
    private val now: () -> Long = System::currentTimeMillis,
) : OAuthTokenSource, OAuthAccount {
    internal constructor(
        context: Context,
        appVersion: String,
        file: OAuthCredentialFile = OAuthCredentialFile(context, "opencode-go", requireEncryption = true),
        displayResources: () -> android.content.res.Resources = { context.resources },
    ) : this(
        appVersion,
        load = file::read,
        save = { if (it == null) file.delete() else file.write(it) },
        browser = { openInBrowser(context, it) },
        send = { executeForText(it, replayable = false, followRedirects = false) },
        message = { displayResources().getString(it) },
    )

    private val mutex = Mutex()
    private val browserLogin = BrowserLogin(mutex)
    @Volatile private var credential = runCatching {
        load()?.let { Json.decodeFromString<OpenCodeCredential>(it) }
    }.getOrNull()

    @Volatile private var active = credential?.sessionFor(OAuthLogin(ModelServiceUrls.OPENCODE_ACCOUNT))
    override val login get() = active?.login
    private fun OpenCodeCredential.sessionFor(login: OAuthLogin) = OAuthSession(login, access, organization)

    private val observable = MutableStateFlow(snapshot())
    override val state = observable.asStateFlow()

    private fun snapshot() = OAuthAccountState(signedIn = signedIn, account = if (signedIn) "OpenCode Go" else null)

    private fun persist(value: OpenCodeCredential?, renewing: OAuthLogin? = null) {
        save(value?.let { Json.encodeToString(OpenCodeCredential.serializer(), it) })
        credential = value
        active = value?.sessionFor(renewing ?: OAuthLogin(ModelServiceUrls.OPENCODE_ACCOUNT))
        observable.value = snapshot()
    }

    override suspend fun signIn() = browserLogin.run(
        begin = {
            if (signedIn) false else {
                observable.value = snapshot().copy(busy = true)
                true
            }
        },
        authorize = ::authorize,
        commit = { persist(it) },
        failed = { error ->
            val reason = when (error) {
                null -> null
                is TimeoutCancellationException, is ExpiredGrant -> message(R.string.opencode_sign_in_expired)
                else -> message(R.string.opencode_sign_in_error)
            }
            observable.value = snapshot().copy(error = reason)
        },
    )

    override suspend fun signOut() {
        val old = mutex.withLock {
            browserLogin.invalidate()
            credential.also { persist(null) }
        } ?: return
        try {
            withTimeout(5_000) {
                send(request("oauth/revoke").post(FormBody.Builder()
                    .add("client_id", CLIENT)
                    .add("token_type_hint", "refresh_token")
                    .add("token", old.refresh)
                    .build()).build())
            }
        } catch (e: CancellationException) {
            currentCoroutineContext().ensureActive()
        } catch (_: Exception) {
            // Local sign-out is complete even when the console is unreachable.
        }
    }

    override suspend fun session(expected: OAuthLogin?): OAuthSession? = mutex.withLock {
        if (expected == null || login !== expected) return@withLock null
        val previous = checkNotNull(credential)
        if (now() >= previous.expiresAt - 60_000L) renew(previous)
        active
    }

    override suspend fun onUnauthorized(rejected: OAuthSession): OAuthSession? = mutex.withLock {
        if (login !== rejected.login) return@withLock null
        if (active === rejected) renew(checkNotNull(credential))
        active
    }

    // Do not lose a rotating refresh token when a streaming request is cancelled.
    private suspend fun renew(old: OpenCodeCredential): OpenCodeCredential? = withContext(NonCancellable) {
        try {
            withTimeout(30_000) {
                val (status, body) = post("device/token", buildJsonObject {
                    put("grant_type", "refresh_token")
                    put("refresh_token", old.refresh)
                    put("client_id", CLIENT)
                })
                if (status in 400..401 && body.string("error") == "invalid_grant") {
                    persist(null)
                    observable.value = snapshot().copy(error = message(R.string.opencode_sign_in_expired))
                    return@withTimeout null
                }
                require(status in 200..299)
                parseTokens(body, old.organization).also { persist(it, checkNotNull(login)) }
            }
        } catch (_: Exception) {
            throw IOException("Could not refresh OpenCode Go session")
        }
    }

    private suspend fun authorize(): OpenCodeCredential {
        val (status, grant) = withTimeout(30_000) {
            post("device/code", buildJsonObject {
                put("client_id", CLIENT)
                put("supports_org_scope", true)
            })
        }
        require(status in 200..299)
        val code = grant.requiredString("user_code")
        require(code.matches(Regex("[a-zA-Z0-9-]{1,64}")))
        val deviceCode = grant.requiredString("device_code")
        val uri = requireNotNull(CONSOLE.toHttpUrl().resolve(grant.requiredString("verification_uri_complete")))
        require(uri.scheme == "https" && uri.host == "opencode.ai" && uri.port == 443 &&
            uri.encodedPath == "/console/device" && uri.username.isEmpty() && uri.password.isEmpty() &&
            uri.queryParameter("user_code") == code && uri.queryParameter("client_id") == CLIENT)
        val trusted = "${CONSOLE}device".toHttpUrl().newBuilder()
            .addQueryParameter("client_id", CLIENT).addQueryParameter("user_code", code).build()
        val wait = ((grant["interval"] as? JsonPrimitive)?.longOrNull ?: 5L).coerceIn(1, 600) * 1_000L
        val expiresIn = grant.lifetime().coerceAtMost(600L)
        val poll = buildJsonObject {
            put("client_id", CLIENT)
            put("grant_type", "urn:ietf:params:oauth:grant-type:device_code")
            put("device_code", deviceCode)
        }
        return withTimeout(expiresIn * 1_000L) {
            mutex.withLock {
                currentCoroutineContext().ensureActive()
                observable.value = snapshot().copy(busy = true, userCode = code)
                browser(trusted.toString())
            }
            pollTokens(poll, wait)
        }
    }

    private suspend fun pollTokens(poll: JsonObject, initialWait: Long): OpenCodeCredential {
        var wait = initialWait
        while (true) {
            delay(wait)
            val (result, body) = post("device/token", poll)
            when {
                result == 429 || body.string("error") == "slow_down" -> wait += 5_000L
                body.string("error") == "authorization_pending" -> continue
                body.string("error") == "expired_token" -> throw ExpiredGrant()
                result in 200..299 && body["error"] == null -> return parseTokens(body, null)
                else -> throw IOException()
            }
        }
    }

    private fun request(path: String) = Request.Builder()
        .url("${CONSOLE}auth/$path").header("User-Agent", "Agora/$appVersion").header("Accept", "application/json")

    private suspend fun post(path: String, data: JsonObject): Pair<Int, JsonObject> {
        val body = data.toString().toRequestBody("application/json".toMediaType())
        val (status, response) = send(request(path).post(body).build())
        if (status == 429) return status to JsonObject(emptyMap())
        return status to Json.parseToJsonElement(response).jsonObject
    }

    private fun parseTokens(body: JsonObject, fallbackOrg: String?) = OpenCodeCredential(
        access = body.requiredString("access_token"),
        refresh = body.requiredString("refresh_token"),
        expiresAt = now() + body.lifetime() * 1_000L,
        organization = body.string("org_id")?.takeIf(String::isNotBlank) ?: fallbackOrg,
    )

    private fun JsonObject.lifetime() =
        requireNotNull((this["expires_in"] as? JsonPrimitive)?.longOrNull).also { require(it in 1..31_536_000L) }

    private fun JsonObject.requiredString(key: String) =
        requireNotNull((this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf(String::isNotBlank))
}
