package com.newoether.agora.auth

import android.content.Context
import com.newoether.agora.api.ModelServiceUrls
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import okhttp3.FormBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class OAuthLoginOwnershipTest {
    private val context = mockk<Context>().also { every { it.applicationContext } returns it }

    private fun file(value: String?) = mockk<OAuthCredentialFile>().also {
        every { it.read() } returns value
        every { it.write(any()) } just Runs
    }

    private val chat = ChatGptCredential(
        clientId = "client", subject = "subject", accessToken = "access", refreshToken = "initial",
        expiresAt = 3_600_000L, savedAt = 1_000L,
    )

    @Test fun concurrentRejectionsRotateOnlyTheSentRevisionAndCannotFollowANewLogin() = runTest {
        val rotating = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val requests = mutableListOf<String>()
        val account = ChatGptAccount(
            context, clock = { 1_001L }, file = file(Json.encodeToString(ChatGptCredential.serializer(), chat)),
            authorizeBrowser = { chat },
            send = {
                val body = it.body as FormBody
                requests += body.value((0 until body.size).single { index -> body.name(index) == "refresh_token" })
                rotating.complete(Unit)
                release.await()
                200 to """{"access_token":"access","refresh_token":"rotated","expires_in":3600}"""
            },
        )
        val sent = checkNotNull(account.session())
        assertEquals(ModelServiceUrls.OPENAI, sent.login.baseUrl)
        val first = async { account.onUnauthorized(sent) }
        val second = async { account.onUnauthorized(sent) }
        try {
            rotating.await()
        } finally {
            release.complete(Unit)
        }
        val current = checkNotNull(first.await())
        assertSame(current, second.await())
        assertNotSame(sent, current)
        assertSame(sent.login, current.login)
        assertSame(current, account.session(sent.login))
        assertEquals(listOf("initial"), requests)
        account.onUnauthorized(current)
        assertEquals(listOf("initial", "rotated"), requests)
        account.signIn()
        assertNotSame(sent.login, account.login)
        assertNull(account.session(sent.login))
        assertNull(account.onUnauthorized(current))
        assertEquals(listOf("initial", "rotated"), requests)
        assertTrue(account.signedIn)
    }

    @Test fun signedOutChatGptCannotBeRestoredByTheLastBrowserCallback() = runTest {
        val opened = CompletableDeferred<Unit>()
        val finish = CompletableDeferred<Unit>()
        val account = ChatGptAccount(
            context, file = file(null), authorizeBrowser = {
                opened.complete(Unit)
                withContext(NonCancellable) { finish.await() }
                chat
            },
            send = { error("No token transport expected") },
        )
        val attempt = launch { account.signIn() }
        try {
            opened.await()
            account.signOut()
        } finally {
            finish.complete(Unit)
        }
        attempt.join()
        assertTrue(attempt.isCancelled)
        assertNull(account.session())
        assertEquals(OAuthAccountState(), account.state.value)
    }

    @Test fun oldBalanceAndRejectionsCannotCrossIdenticalDeepSeekTokens() = runTest {
        for ((status, body) in listOf(
            401 to "denied", 200 to """{"code":40003}""",
            200 to """{"code":0,"data":{"biz_code":0,"biz_data":{"normal_wallets":[]}}}""",
        )) {
            val credential = DeepSeekCredential(token = "same", account = "same")
            val started = CompletableDeferred<Unit>()
            val finish = CompletableDeferred<Unit>()
            val account = DeepSeekAccount(
                context, "test", file = file(Json.encodeToString(DeepSeekCredential.serializer(), credential)),
                authorizeBrowser = { credential },
                send = {
                    if (it.url.encodedPath.endsWith("/logout")) 200 to "{}" else {
                        started.complete(Unit)
                        finish.await()
                        status to body
                    }
                },
            )
            val sent = checkNotNull(account.session())
            assertEquals(ModelServiceUrls.DEEPSEEK, sent.login.baseUrl)
            val balance = launch { account.refreshDetails() }
            try {
                started.await()
                account.signOut()
                assertNull(account.session())
                account.signIn()
            } finally {
                finish.complete(Unit)
            }
            balance.join()
            val current = checkNotNull(account.session())
            assertNotSame(sent.login, current.login)
            assertNull(account.session(sent.login))
            assertNull(account.onUnauthorized(sent))
            assertTrue(account.state.value.details.isEmpty())
            assertTrue(account.state.value.signedIn)
            assertSame(current, account.session())
            assertNull(account.onUnauthorized(current))
            assertFalse(account.signedIn)
        }
    }
}
