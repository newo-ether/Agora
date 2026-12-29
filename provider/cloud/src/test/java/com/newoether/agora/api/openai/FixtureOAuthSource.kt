package com.newoether.agora.api.openai

import com.newoether.agora.api.OAuthLogin
import com.newoether.agora.api.OAuthSession
import com.newoether.agora.api.OAuthTokenSource

internal class FixtureOAuthSource(private val url: String, private val token: String = "fixture") : OAuthTokenSource {
    @Volatile private var active: OAuthSession? = OAuthSession(OAuthLogin(url), token)
    override val login get() = active?.login

    fun signOut() { active = null }
    fun signInAgain() { active = OAuthSession(OAuthLogin(url), token) }

    override suspend fun session(expected: OAuthLogin?) = active?.takeIf { it.login === expected }
    override suspend fun onUnauthorized(rejected: OAuthSession): OAuthSession? = null
}
