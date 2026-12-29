package com.newoether.agora.api.openai

import com.newoether.agora.api.GenerationRetries
import com.newoether.agora.api.HttpClient
import com.newoether.agora.api.OAuthBackedProvider
import com.newoether.agora.api.OAuthLogin
import com.newoether.agora.api.OAuthSession
import com.newoether.agora.api.OAuthTokenSource
import com.newoether.agora.api.ProviderConfig
import com.newoether.agora.api.StreamEvent
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicReference

class OAuthTransportTest : OpenAiSseTestFixture() {
    private class Endpoint(respond: (HttpExchange) -> Unit) : AutoCloseable {
        private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val url = "http://127.0.0.1:${server.address.port}/v1"
        val requests = CopyOnWriteArrayList<String>()
        init {
            server.createContext("/") { exchange ->
                exchange.use {
                    it.requestBody.readBytes()
                    requests += it.requestURI.path
                    respond(it)
                }
            }
            server.start()
        }
        override fun close() = server.stop(0)
    }

    private fun HttpExchange.reply(code: Int, body: String) {
        val bytes = body.toByteArray()
        sendResponseHeaders(code, bytes.size.toLong())
        responseBody.use { it.write(bytes) }
    }

    private val completed = "data: {\"type\":\"response.completed\",\"sequence_number\":1," +
        "\"response\":{\"status\":\"completed\"}}\n\n"
    private val stopped = "data: {\"choices\":[{\"index\":0,\"delta\":{},\"finish_reason\":\"stop\"}]}\n\n" +
        "data: [DONE]\n\n"

    @Test fun customAccountHeaderCannotFollowRedirectInModelsOrInference() {
        val header = mapOf("X-DSH-AUTH-TOKEN" to "fixture-private")
        val error = runCatching { HttpClient.guardCleartextCredentials("http://example.invalid", header) }
        assertTrue(error.exceptionOrNull() is IOException)
        Endpoint { it.reply(200, "ok") }.use { other ->
            Endpoint {
                it.responseHeaders.add("Location", other.url)
                it.reply(302, "redirect")
            }.use { original ->
                assertEquals(302, HttpClient.fetchModelsResponse(original.url, header).code)
                val handle = HttpClient.streamPost(original.url, "{}", header)
                try {
                    assertEquals(302, handle.code)
                } finally {
                    handle.close()
                }
                assertTrue(other.requests.isEmpty())
                assertEquals(200, HttpClient.fetchModelsResponse(original.url).code)
                assertEquals(listOf("/v1"), other.requests)
            }
        }
    }

    @Test fun accountOwnerSelectsBothEndpointsWhileApiKeysRetainTheirOverride() {
        val received = CopyOnWriteArrayList<Pair<String?, String?>>()
        Endpoint { it.reply(200, stopped) }.use { custom ->
            Endpoint {
                received += it.requestHeaders.getFirst("Authorization") to it.requestHeaders.getFirst("x-dsh-auth-token")
                val body = when (it.requestURI.path) {
                    "/v1/models" -> """{"data":[{"id":"gpt-6.3-astra"}],"models":[{"slug":"gpt-6.3-astra"}]}"""
                    "/v1/responses" -> completed
                    else -> stopped
                }
                it.reply(200, body)
            }.use { official ->
                val tokens = FixtureOAuthSource(official.url)
                val config = ProviderConfig("custom-key", "gpt-6.3-astra", baseUrl = custom.url)
                for (account in listOf(ChatGptProvider(tokens), DeepSeekAccountProvider(tokens))) {
                    val events = collect(account, config)
                    assertTrue(events.toString(), events.none { it is StreamEvent.Error })
                    val ids = runBlocking { account.fetchModels("custom-key", custom.url) }
                    assertEquals(listOf("gpt-6.3-astra"), ids)
                }
                assertEquals(listOf("/v1/responses", "/v1/models", "/v1/chat/completions", "/v1/models"),
                    official.requests)
                assertEquals(listOf("Bearer fixture" to null, "Bearer fixture" to null,
                    null to "fixture", null to "fixture"), received)
                assertTrue(custom.requests.isEmpty())
                collect(DeepSeekProvider(), config)
                assertEquals(listOf("/v1/chat/completions"), custom.requests)
            }
        }
    }

    @Test fun newLoginCannotBeBorrowedByAnAdmittedProviderOrColdFlow() = runBlocking {
        Endpoint { it.reply(401, "denied") }.use { endpoint ->
            val source = FixtureOAuthSource(endpoint.url)
            val config = ProviderConfig("", "gpt-6.3-astra", baseUrl = endpoint.url)
            for (account in listOf<OAuthBackedProvider>(
                ChatGptProvider(source), DeepSeekAccountProvider(source), OpenCodeAccountProvider(source, "test"),
            )) {
                val bound = account.bindLogin()
                val flow = (account as BaseOpenAiProvider).generateResponse(messages(), config)
                source.signOut()
                val signedOut = account.bindLogin()
                source.signInAgain()
                assertFalse((bound as OAuthBackedProvider).loginCurrent)
                assertNull(bound.tokenSource.session())
                assertNull((signedOut as OAuthBackedProvider).tokenSource.session())
                assertTrue(flow.toList().any { it is StreamEvent.Error })
                assertTrue(bound.generateResponse(messages(), config).toList().any { it is StreamEvent.Error })
                assertTrue(endpoint.requests.isEmpty())
            }
        }
    }

    @Test fun unauthorizedCanRefreshOnceWithinALoginButCannotRetryAfterReplacement() {
        for (replace in listOf(false, true)) {
            val headers = CopyOnWriteArrayList<String>()
            Endpoint {
                headers += it.requestHeaders.getFirst("Authorization")
                if (headers.size == 1) it.reply(401, "expired") else it.reply(200, completed)
            }.use { server ->
                val tokens = object : OAuthTokenSource {
                    var current = OAuthSession(OAuthLogin(server.url), "initial")
                    override val login get() = current.login
                    override suspend fun session(expected: OAuthLogin?) = current.takeIf { it.login === expected }
                    override suspend fun onUnauthorized(rejected: OAuthSession): OAuthSession {
                        check(current === rejected)
                        current = if (replace) OAuthSession(OAuthLogin(server.url), "other")
                            else OAuthSession(login, "renewed")
                        return current
                    }
                }
                val provider = ChatGptProvider(tokens).bindLogin()
                val events = collect(provider, ProviderConfig("", "gpt-6.3-astra", baseUrl = server.url))
                assertEquals(replace, events.any { it is StreamEvent.Error })
                assertEquals(!replace, provider.loginCurrent)
                assertEquals(if (replace) listOf("Bearer initial") else listOf("Bearer initial", "Bearer renewed"), headers)
            }
        }
    }

    @Test fun retryable503CannotSendAnotherAttemptAfterIdenticalLoginReplacement() {
        val source = AtomicReference<FixtureOAuthSource>()
        Endpoint {
            source.get().signInAgain()
            it.reply(503, "temporary")
        }.use { endpoint ->
            val tokens = FixtureOAuthSource(endpoint.url)
            source.set(tokens)
            val events = collect(
                ChatGptProvider(tokens),
                ProviderConfig(
                    "", "gpt-6.3-astra", baseUrl = endpoint.url,
                    retries = GenerationRetries(count = 1, cooldownSeconds = 1),
                ),
                timeoutMillis = 5_000L,
            )
            assertEquals(1, events.count { it is StreamEvent.Retrying })
            assertTrue(events.last() is StreamEvent.Error)
            assertEquals(listOf("/v1/responses"), endpoint.requests)
        }
    }
}
