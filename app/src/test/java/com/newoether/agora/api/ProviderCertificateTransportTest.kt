package com.newoether.agora.api

import com.newoether.agora.api.anthropic.AnthropicProvider
import com.newoether.agora.api.gemini.GeminiProvider
import com.newoether.agora.api.ollama.OllamaProvider
import com.newoether.agora.api.openai.OpenAiProvider
import com.newoether.agora.webui.WebUiCertificateStore
import com.newoether.agora.data.*
import com.newoether.agora.util.Constants
import com.newoether.agora.viewmodel.ProviderDirectory
import kotlinx.coroutines.flow.MutableStateFlow
import com.sun.net.httpserver.HttpsConfigurator
import com.sun.net.httpserver.HttpsServer
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.security.Key
import java.security.KeyStoreSpi
import java.security.Provider
import java.security.Security
import java.security.cert.Certificate
import java.util.Collections
import java.util.Date
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLException
import javax.net.ssl.SSLPeerUnverifiedException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Real TLS on loopback. Only the Android-only certificate store is simulated on the JVM. */
class ProviderCertificateTransportTest {
    @get:Rule val directory = TemporaryFolder()

    class TestRoots : KeyStoreSpi() {
        companion object {
            var root: Certificate? = null
        }

        override fun engineAliases() = Collections.enumeration(listOfNotNull(root?.let { "user:test" }))
        override fun engineContainsAlias(alias: String) = alias == "user:test" && root != null
        override fun engineGetCertificate(alias: String) = root.takeIf { engineContainsAlias(alias) }
        override fun engineGetCertificateAlias(cert: Certificate) = "user:test".takeIf { cert == root }
        override fun engineGetCreationDate(alias: String) = Date(0)
        override fun engineSize() = if (root == null) 0 else 1
        override fun engineIsKeyEntry(alias: String) = false
        override fun engineIsCertificateEntry(alias: String) = engineContainsAlias(alias)
        override fun engineGetKey(alias: String, password: CharArray?): Key? = null
        override fun engineGetCertificateChain(alias: String): Array<Certificate>? = null
        override fun engineLoad(stream: InputStream?, password: CharArray?) = Unit
        override fun engineStore(stream: OutputStream, password: CharArray?) = error("Read-only")
        override fun engineSetKeyEntry(alias: String, key: ByteArray, chain: Array<out Certificate>) = error("Read-only")
        override fun engineSetKeyEntry(
            alias: String, key: Key, password: CharArray, chain: Array<out Certificate>,
        ) = error("Read-only")
        override fun engineDeleteEntry(alias: String) = error("Read-only")
        override fun engineSetCertificateEntry(alias: String, cert: Certificate) = error("Read-only")
    }

    private val ip = "127.0.0.1"
    private val hits = AtomicInteger()

    private fun withServer(includeIp: Boolean = true, run: (String) -> Unit) {
        val address = InetAddress.getByName(ip)
        val identity = WebUiCertificateStore(
            directory.newFolder(), seal = { it }, unseal = { it },
            addresses = { if (includeIp) listOf(address) else emptyList() },
        ).loadOrCreate()
        val keys = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm())
        keys.init(identity.keyStore, identity.password)
        val context = SSLContext.getInstance("TLS").apply { init(keys.keyManagers, null, null) }
        val server = HttpsServer.create(InetSocketAddress(address, 0), 0)
        server.httpsConfigurator = HttpsConfigurator(context)
        server.createContext("/") { exchange ->
            exchange.use {
                it.requestBody.readBytes()
                if (it.requestURI.path == "/redirect") {
                    it.responseHeaders.set("Location", "https://localhost:${server.address.port}/other")
                    it.sendResponseHeaders(302, -1)
                } else {
                    hits.incrementAndGet()
                    val reply = when {
                        it.requestURI.path.endsWith("/models") || it.requestURI.path.endsWith("/tags") -> """
                            {"data":[{"id":"model"}],"models":[{"name":"model","displayName":"test",
                            "supportedGenerationMethods":["generateContent"]}]}
                        """.trimIndent()
                        else -> "ok"
                    }.toByteArray()
                    it.sendResponseHeaders(200, reply.size.toLong())
                    it.responseBody.write(reply)
                }
            }
        }
        val roots = object : Provider("AgoraProviderTransportTest", 1.0, "Test roots") {
            init { put("KeyStore.AndroidCAStore", TestRoots::class.java.name) }
        }
        check(Security.addProvider(roots) != -1)
        try {
            TestRoots.root = identity.certificate
            server.start()
            run("https://$ip:${server.address.port}")
        } finally {
            server.stop(0)
            TestRoots.root = null
            Security.removeProvider(roots.name)
        }
    }

    @Test
    fun persistedSwitchControlsLiveGenerationTlsIncludingRevocation() = withServer { url ->
        runBlocking {
            withFileSettings { manager, context ->
                val name = Constants.PROVIDER_OPENAI
                context.dataStore.seedAddress(name, url)
                val live = MutableStateFlow(manager.providerCatalog.read().approvals)
                suspend fun grant(): ProviderUserCa? {
                    val snapshot = manager.providerCatalog.read()
                    live.value = snapshot.approvals
                    return ProviderDirectory(snapshot, emptyMap(), live).userCaFor(name)
                }
                fun stream(approval: ProviderUserCa?) {
                    val handle = HttpClient.streamPost(url, "{}", userCa = approval)
                    try { assertEquals(200, handle.code) } finally { handle.close() }
                }
                val initial = grant()
                assertNull(initial)
                assertThrows(SSLException::class.java) { stream(initial) }
                manager.providerCatalog.saveTrustUserCertificates(true)
                val active = requireNotNull(grant())
                stream(active)
                manager.providerCatalog.saveTrustUserCertificates(false)
                assertNull(grant())
                assertThrows(SSLException::class.java) { stream(active) }
                assertEquals(1, hits.get())
            }
        }
    }

    @Test
    fun userTrustOnlyReachesOptedInRequestsAndDoesNotSurviveRevocation() = withServer { url ->
        var enabled = true
        val approval = ProviderUserCa(ip) { enabled }
        assertThrows(SSLException::class.java) { HttpClient.fetchModelsResponse(url) }
        assertThrows(SSLException::class.java) {
            HttpClient.fetchModelsResponse(url, userCa = ProviderUserCa("localhost") { true })
        }
        assertEquals("ok", HttpClient.fetchModelsResponse(url, userCa = approval).body)
        val stream = HttpClient.streamPost(url, "{}", userCa = approval)
        try {
            assertEquals(200, stream.code)
            assertEquals("ok", stream.source?.readUtf8())
        } finally {
            stream.close()
        }
        assertEquals(302, HttpClient.fetchModelsResponse("$url/redirect", userCa = approval).code)
        assertThrows(SSLException::class.java) { HttpClient.fetchModelsResponse(url) }
        enabled = false
        assertThrows(SSLException::class.java) { HttpClient.fetchModelsResponse(url, userCa = approval) }
        enabled = true
        TestRoots.root = null
        assertThrows(SSLException::class.java) { HttpClient.fetchModelsResponse(url, userCa = approval) }
        assertEquals(2, hits.get())
    }

    @Test
    fun eachEditableProtocolListsModelsOverTheApprovedTransport() = withServer { url ->
        val grant = ProviderUserCa(ip) { true }
        val providers = listOf(OpenAiProvider(), AnthropicProvider(), GeminiProvider(), OllamaProvider())
        runBlocking {
            for (provider in providers) {
                assertEquals(provider.name, listOf("model"), provider.fetchModels("fixture", url, grant))
            }
        }
        assertEquals(4, hits.get())
    }

    @Test
    fun approvedTrustAnchorStillRequiresTheConfiguredHostOnTheCertificate() = withServer(includeIp = false) { url ->
        assertThrows(SSLPeerUnverifiedException::class.java) {
            HttpClient.fetchModelsResponse(url, userCa = ProviderUserCa(ip) { true })
        }
        assertEquals(0, hits.get())
    }
}
