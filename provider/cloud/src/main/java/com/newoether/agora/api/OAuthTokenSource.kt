package com.newoether.agora.api

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.IOException

/** Reference identity changes on every successful login, even for the same account and token. */
class OAuthLogin(val baseUrl: String)

/** One credential revision. Keep tokens out of configuration, logs and equality-based keys. */
class OAuthSession(val login: OAuthLogin, val token: String, val organization: String? = null)

interface OAuthTokenSource {
    val login: OAuthLogin?
    val signedIn: Boolean get() = login != null

    /** Check the login under the same lock that guards credential renewal. */
    suspend fun session(expected: OAuthLogin? = login): OAuthSession?

    /** Rotate only the rejected revision, or return its same-login successor. */
    suspend fun onUnauthorized(rejected: OAuthSession): OAuthSession?
}

/** Captures the login at admission, without capturing its rotating credentials. */
private class BoundLogin(private val source: OAuthTokenSource) : OAuthTokenSource {
    private val admitted = source.login
    val current get() = source.login === admitted
    override val login: OAuthLogin? get() = admitted?.takeIf { current }

    override suspend fun session(expected: OAuthLogin?): OAuthSession? {
        if (expected == null || expected !== admitted || !current) return null
        return source.session(expected)?.takeIf { it.login === admitted && current }
    }

    override suspend fun onUnauthorized(rejected: OAuthSession): OAuthSession? {
        if (rejected.login !== admitted || !current) return null
        return source.onUnauthorized(rejected)?.takeIf { it.login === admitted && current }
    }
}

internal fun OAuthTokenSource.boundLogin(): OAuthTokenSource = if (this is BoundLogin) this else BoundLogin(this)

internal suspend fun OAuthTokenSource.requireSession() =
    session() ?: throw IOException("Account session ended")

/** Capture before dispatching to IO. Check again after the catalog is decoded. */
internal suspend fun OAuthTokenSource.fetchModelsForLogin(
    fetch: suspend (OAuthTokenSource, OAuthSession) -> List<String>,
): List<String> {
    val source = boundLogin()
    return withContext(Dispatchers.IO) {
        val session = source.requireSession()
        currentCoroutineContext().ensureActive()
        source.requireCurrent(session)
        fetch(source, session).also { source.requireCurrent(session) }
    }
}

internal fun OAuthTokenSource.requireCurrent(session: OAuthSession) {
    if (login !== session.login) throw IOException("Account session ended")
}

interface OAuthBackedProvider {
    val tokenSource: OAuthTokenSource
    val loginCurrent: Boolean get() = (tokenSource as? BoundLogin)?.current ?: true
    fun bindLogin(): LlmProvider
}
