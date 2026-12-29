package com.newoether.agora.api

import com.newoether.agora.api.util.ProviderRetryPolicy
import com.newoether.agora.api.util.asRetryableResponseBodyReadError
import com.newoether.agora.util.NetworkRequestProgress
import com.newoether.agora.util.executeWithNetworkRetry
import com.newoether.agora.diagnostics.DiagnosticRequestContext
import okhttp3.MediaType.Companion.toMediaType
import com.newoether.agora.util.CloudDebugLog as DebugLog
import okhttp3.OkHttpClient
import okhttp3.Call
import okhttp3.EventListener
import okhttp3.Handshake
import okhttp3.Protocol
import java.net.InetSocketAddress
import java.net.Proxy
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.Response
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSource
import kotlinx.coroutines.asContextElement
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

object HttpClient {
    class RequestTrace(
        private val requestId: String,
        private val origin: String,
        private val diagnosticContext: DiagnosticRequestContext? = null,
        private val onStage: (DiagnosticRequestContext?, String, Long, String) -> Unit = { _, _, _, _ -> },
        private val onRequest: (DiagnosticRequestContext?, String, String, Map<String, String>, String) -> Unit =
            { _, _, _, _, _ -> },
        private val onResponseBody: (DiagnosticRequestContext?, Int, String) -> Unit = { _, _, _ -> },
        private val onWireLine: (DiagnosticRequestContext?, Long, String) -> Unit = { _, _, _ -> },
        private val onParsedEvent: (DiagnosticRequestContext?, StreamEvent) -> Unit = { _, _ -> },
    ) {
        private val startedAtNanos = System.nanoTime()
        private val markedStages = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
        private val exchangeOrdinal = java.util.concurrent.atomic.AtomicLong(0L)

        @Volatile
        private var currentDiagnosticContext = diagnosticContext

        fun child(requestKind: String, requestIdSuffix: String): RequestTrace {
            require(requestKind.isNotBlank())
            require(requestIdSuffix.isNotBlank())
            val childRequestId = "$requestId:$requestIdSuffix"
            return RequestTrace(
                requestId = childRequestId,
                origin = requestKind,
                diagnosticContext = diagnosticContext?.copy(
                    requestId = childRequestId,
                    requestKind = requestKind,
                ),
                onStage = onStage,
                onRequest = onRequest,
                onResponseBody = onResponseBody,
                onWireLine = onWireLine,
                onParsedEvent = onParsedEvent,
            )
        }

        internal fun beginHttpExchange(): DiagnosticRequestContext? {
            val base = diagnosticContext ?: return null
            val exchange = base.copy(
                requestId = base.requestId?.let {
                    it + ":http-" + exchangeOrdinal.incrementAndGet()
                },
            )
            currentDiagnosticContext = exchange
            return exchange
        }

        internal fun recordRequest(
            context: DiagnosticRequestContext?,
            method: String,
            url: String,
            headers: Map<String, String>,
            body: String,
        ) = onRequest(context, method, url, headers, body)

        internal fun recordResponseBody(context: DiagnosticRequestContext?, code: Int, body: String) =
            onResponseBody(context, code, body)

        internal fun recordWireLine(context: DiagnosticRequestContext?, lineNumber: Long, line: String) =
            onWireLine(context, lineNumber, line)

        fun recordParsedEvent(event: StreamEvent) {
            onParsedEvent(currentDiagnosticContext, event)
        }

        fun mark(stage: String, detail: String = "") {
            val context = currentDiagnosticContext
            val stageIdentity = context?.requestId?.let { it + "|" + stage } ?: stage
            if (!markedStages.add(stageIdentity)) return
            val elapsedMs = (System.nanoTime() - startedAtNanos) / 1_000_000L
            val suffix = detail.takeIf { it.isNotBlank() }?.let { " $it" }.orEmpty()
            DebugLog.d(
                "AgoraTTFT",
                "[req=$requestId origin=$origin] stage=$stage elapsedMs=$elapsedMs$suffix",
            )
            onStage(context, stage, elapsedMs, detail)
        }
    }

    data class TextResponse(
        val code: Int,
        val body: String,
        val isSuccessful: Boolean,
    )
    private val JSON = "application/json; charset=utf-8".toMediaType()

    // Header names that carry secret credentials across the providers.
    private const val DSH_TOKEN = "x-dsh-auth-token"
    private val CREDENTIAL_HEADERS = setOf("authorization", "x-api-key", "x-goog-api-key", "api-key", DSH_TOKEN)

    /** True for loopback / RFC-1918 / link-local hosts, bare LAN hostnames
     *  (e.g. "ollama", "nas.local"), and Tailscale tailnet addresses. Public FQDNs like
     *  api.openai.com return false.
     *
     *  Tailscale counts as local because the tailnet is itself an encrypted WireGuard overlay:
     *  cleartext HTTP inside it is not cleartext on any wire. Recognizing it specifically is
     *  what lets a self-hosted provider work over http:// WITHOUT having to disable the
     *  credential guard for every public host as well. */
    internal fun isLocalHost(host: String): Boolean {
        if (host.isBlank()) return false
        val h = host.lowercase().trim('[', ']')
        if (h == "localhost" || h == "::1" || h.endsWith(".local") || h.endsWith(".lan") ||
            h.endsWith(".home") || h.endsWith(".internal")) return true
        // Tailscale MagicDNS: <machine>.<tailnet>.ts.net
        if (h == "ts.net" || h.endsWith(".ts.net")) return true
        // Tailscale IPv6 ULA range fd7a:115c:a1e0::/48
        if (h.startsWith("fd7a:115c:a1e0")) return true
        // Bare hostname with no dot → LAN name, not a public domain.
        if (!h.contains('.')) return true
        val o = h.split('.')
        if (o.size == 4 && o.all { it.toIntOrNull() in 0..255 }) {
            val a = o[0].toInt(); val b = o[1].toInt()
            return a == 127 || a == 10 || (a == 192 && b == 168) ||
                (a == 172 && b in 16..31) || (a == 169 && b == 254) ||
                // Tailscale hands out 100.64.0.0/10 (RFC 6598 CGNAT space) to tailnet nodes.
                (a == 100 && b in 64..127)
        }
        return false
    }

    /** Fail-closed guard: never transmit API credentials over cleartext HTTP to a
     *  non-local host. LAN / loopback / Tailscale endpoints (Ollama, self-hosted) stay allowed. */
    fun guardCleartextCredentials(url: String, headers: Map<String, String>) {
        if (!url.startsWith("http://", ignoreCase = true)) return
        val host = try { java.net.URI(url).host ?: "" } catch (_: Exception) { "" }
        if (isLocalHost(host)) return
        if (headers.keys.any { it.lowercase() in CREDENTIAL_HEADERS }) {
            throw IOException(
                "Refusing to send API credentials over cleartext HTTP to a non-local host. " +
                    "Use an https:// endpoint, or reach it over LAN/Tailscale."
            )
        }
    }

    // ── Network proxy ─────────────────────────────────────────────────────
    enum class ProxyType { HTTP, SOCKS }

    /** Active proxy config, or null = direct connection. Read live by the proxy
     *  selector, so changing it takes effect immediately without rebuilding the client. */
    data class ProxyConfig(
        val type: ProxyType,
        val host: String,
        val port: Int,
        val username: String = "",
        val password: String = "",
        /** Hosts/CIDRs that bypass the proxy (e.g. localhost, 192.168.0.0/16). */
        val bypass: List<String> = emptyList()
    )

    @Volatile private var proxyConfig: ProxyConfig? = null

    /** Apply (or clear) the proxy. Also installs a default [java.net.Authenticator] for
     *  SOCKS proxy auth, which OkHttp's proxyAuthenticator does not cover. */
    fun setProxy(config: ProxyConfig?) {
        proxyConfig = config?.takeIf { it.host.isNotBlank() && it.port in 1..65535 }
        val cfg = proxyConfig
        if (cfg != null && cfg.username.isNotBlank()) {
            java.net.Authenticator.setDefault(object : java.net.Authenticator() {
                override fun getPasswordAuthentication(): java.net.PasswordAuthentication? =
                    if (requestorType == RequestorType.PROXY)
                        java.net.PasswordAuthentication(cfg.username, cfg.password.toCharArray())
                    else null
            })
        } else {
            java.net.Authenticator.setDefault(null)
        }
    }

    private fun resolveProxy(host: String): java.net.Proxy {
        val cfg = proxyConfig ?: return java.net.Proxy.NO_PROXY
        if (isProxyBypassed(host, cfg.bypass)) return java.net.Proxy.NO_PROXY
        val type = if (cfg.type == ProxyType.SOCKS) java.net.Proxy.Type.SOCKS else java.net.Proxy.Type.HTTP
        return java.net.Proxy(type, java.net.InetSocketAddress.createUnresolved(cfg.host, cfg.port))
    }

    /** True if [host] matches a bypass entry: exact host, `*.suffix` wildcard, or IPv4 CIDR. */
    private fun isProxyBypassed(host: String, bypass: List<String>): Boolean {
        if (host.isBlank()) return true
        val h = host.lowercase().trim('[', ']')
        for (raw in bypass) {
            val entry = raw.trim().lowercase()
            when {
                entry.isEmpty() -> continue
                entry.contains('/') -> if (ipv4InCidr(h, entry)) return true
                entry.startsWith("*.") -> if (h == entry.drop(2) || h.endsWith(entry.drop(1))) return true
                else -> if (h == entry) return true
            }
        }
        return false
    }

    private fun ipv4ToLong(ip: String): Long? {
        val o = ip.split('.')
        if (o.size != 4) return null
        var v = 0L
        for (p in o) { val n = p.toIntOrNull() ?: return null; if (n !in 0..255) return null; v = (v shl 8) or n.toLong() }
        return v
    }

    private fun ipv4InCidr(host: String, cidr: String): Boolean {
        val parts = cidr.split('/')
        if (parts.size != 2) return false
        val bits = parts[1].toIntOrNull()?.takeIf { it in 0..32 } ?: return false
        val ipL = ipv4ToLong(host) ?: return false
        val netL = ipv4ToLong(parts[0]) ?: return false
        val mask = if (bits == 0) 0L else (-1L shl (32 - bits)) and 0xFFFFFFFFL
        return (ipL and mask) == (netL and mask)
    }

    private val proxySelector = object : java.net.ProxySelector() {
        override fun select(uri: java.net.URI?): MutableList<java.net.Proxy> =
            mutableListOf(resolveProxy(uri?.host ?: ""))
        override fun connectFailed(uri: java.net.URI?, sa: java.net.SocketAddress?, e: IOException?) {}
    }

    private val proxyAuthenticator = object : okhttp3.Authenticator {
        override fun authenticate(route: okhttp3.Route?, response: okhttp3.Response): Request? {
            val cfg = proxyConfig
            if (cfg == null || cfg.username.isBlank() || cfg.type != ProxyType.HTTP) return null
            if (response.request.header("Proxy-Authorization") != null) return null // already tried
            return response.request.newBuilder()
                .header("Proxy-Authorization", okhttp3.Credentials.basic(cfg.username, cfg.password))
                .build()
        }
    }

    private val traceEventListenerFactory = EventListener.Factory { call ->
        object : EventListener() {
            private fun mark(stage: String, detail: String = "") {
                call.request().tag(RequestTrace::class.java)?.mark(stage, detail)
            }
            override fun dnsStart(call: Call, domainName: String) = mark("dns_start")
            override fun dnsEnd(call: Call, domainName: String, inetAddressList: List<java.net.InetAddress>) =
                mark("dns_end", "addresses=${inetAddressList.size}")
            override fun connectStart(call: Call, inetSocketAddress: InetSocketAddress, proxy: Proxy) =
                mark("connect_start", "proxy=${proxy.type()}")
            override fun secureConnectStart(call: Call) = mark("tls_start")
            override fun secureConnectEnd(call: Call, handshake: Handshake?) =
                mark("tls_end", "version=${handshake?.tlsVersion}")
            override fun connectEnd(call: Call, inetSocketAddress: InetSocketAddress, proxy: Proxy, protocol: Protocol?) =
                mark("connect_end", "protocol=$protocol")
            override fun requestHeadersStart(call: Call) {
                call.request().tag(NetworkRequestProgress::class.java)?.sending = true
            }
            override fun requestBodyStart(call: Call) = mark("request_body_start")
            override fun requestBodyEnd(call: Call, byteCount: Long) = mark("request_body_end", "bytes=$byteCount")
            override fun responseHeadersStart(call: Call) = mark("response_headers_start")
            override fun responseHeadersEnd(call: Call, response: Response) {
                mark("response_headers_end", "code=${response.code}")
                call.request().tag(NetworkRequestProgress::class.java)?.statusCode = response.code
            }
        }
    }

    val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .eventListenerFactory(traceEventListenerFactory)
        .readTimeout(5, TimeUnit.MINUTES)
        .writeTimeout(30, TimeUnit.SECONDS)
        .proxySelector(proxySelector)
        .proxyAuthenticator(proxyAuthenticator)
        .build()

    private fun String.withoutDshToken(token: String?) =
        if (token.isNullOrBlank()) this else replace(token, "[REDACTED_SECRET]")

    // OkHttp does not strip the DSH credential header on a cross-origin redirect.
    private fun Request.requiresFixedEndpoint() =
        header(DSH_TOKEN) != null || url.host == "opencode.ai" && url.encodedPath.startsWith("/inference/go/v1/")

    private val fixedEndpointCalls by lazy { providerCalls.newBuilder().followRedirects(false).build() }
    private val providerCalls by lazy { client.newBuilder().retryOnConnectionFailure(false).build() }

    /** Every currently-live streaming handle in the process. Per-conversation scopes additionally
     * index their own handles for targeted Stop; this global set remains the process-shutdown
     * backstop. Registered on open by [streamPost], removed on [StreamHandle.close]. */
    private val liveHandles: MutableSet<StreamHandle> =
        java.util.Collections.newSetFromMap(java.util.concurrent.ConcurrentHashMap())

    class StreamHandle(
        private val call: okhttp3.Call,
        private val scope: com.newoether.agora.viewmodel.StreamScope?,
        private val trace: RequestTrace?,
        private val diagnosticContext: DiagnosticRequestContext?,
        private val maxLineBytes: Long? = null,
        private val maxErrorBytes: Long? = null,
        private val dshToken: String? = null,
    ) : com.newoether.agora.viewmodel.GenerationCancelHandle {
        private val response = AtomicReference<okhttp3.Response?>(null)
        private val cancelled = AtomicBoolean(false)
        private val closed = AtomicBoolean(false)
        private val firstLineObserved = AtomicBoolean(false)
        private val wireLineNumber = java.util.concurrent.atomic.AtomicLong(0L)

        val retryAfter: String? get() = response.get()?.header("Retry-After")
        val code: Int get() = checkNotNull(response.get()) { "Response headers are not available" }.code
        val source: BufferedSource? get() = response.get()?.body?.source()
        val errorBody: String?
            get() = try {
                val openedResponse = response.get()
                val body = openedResponse?.body?.let { responseBody ->
                    maxErrorBytes?.let { responseBody.source().readBoundedWireText(it) }
                        ?: responseBody.string()
                }
                if (openedResponse != null && body != null) {
                    trace?.recordResponseBody(
                        context = diagnosticContext,
                        code = openedResponse.code,
                        body = body.withoutDshToken(dshToken),
                    )
                }
                body
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                // Keep explicit read diagnostics available to the provider's existing retry owner.
                (failure.asRetryableResponseBodyReadError() as? GenerationError.Network)?.message
            }

        internal fun attach(openedResponse: okhttp3.Response) {
            if (cancelled.get() || closed.get()) {
                openedResponse.close()
                throw IOException("Streaming request was cancelled before response headers")
            }
            check(response.compareAndSet(null, openedResponse)) { "Response is already attached" }
            if (cancelled.get() || closed.get()) {
                response.getAndSet(null)?.close()
                throw IOException("Streaming request was cancelled while attaching response")
            }
        }

        fun close() {
            if (!closed.compareAndSet(false, true)) return
            HttpClient.liveHandles.remove(this)
            scope?.unregister(this)
            // Cancel the Call even on normal completion: a no-op when already done,
            // but guarantees any blocked readLine() on this handle is woken the moment
            // the response is torn down rather than waiting on the read timeout.
            runCatching { call.cancel() }
            response.getAndSet(null)?.close()
        }

        fun readLine(): String? {
            val line = source?.let { input ->
                if (maxLineBytes != null) input.readBoundedWireLine(maxLineBytes) else input.readUtf8Line()
            }
            if (line != null) {
                trace?.recordWireLine(
                    context = diagnosticContext,
                    lineNumber = wireLineNumber.incrementAndGet(),
                    line = line.withoutDshToken(dshToken),
                )
                if (firstLineObserved.compareAndSet(false, true)) {
                    trace?.mark("first_wire_line", "chars=${line.length}")
                }
            }
            return line
        }
        /**
         * Shortens subsequent blocking reads on this one response. OpenAI-compatible SSE streams
         * use this after a semantic terminal `finish_reason`: a bounded grace window accepts the
         * optional trailing usage chunk / `[DONE]`, but peer socket closure is no longer required
         * to complete the generation.
         */
        fun setReadTimeoutMillis(timeoutMillis: Long) {
            require(timeoutMillis > 0L)
            source?.timeout()?.timeout(timeoutMillis, TimeUnit.MILLISECONDS)
        }
        /** Cancel the underlying HTTP call immediately — unblocks [readLine]. */
        override fun cancel() {
            cancelled.set(true)
            call.cancel()
            response.get()?.close()
        }
    }

    fun streamPost(
        url: String,
        jsonBody: String,
        headers: Map<String, String> = emptyMap(),
        userCa: ProviderUserCa? = null,
    ): StreamHandle = streamPost(url, jsonBody, headers, scope = boundStreamScope(), userCa = userCa)

    /**
     * Open a streaming POST. If [scope] is non-null, the handle is registered there so a
     * per-conversation Stop can cancel exactly this generation's streams without severing
     * another conversation's in-flight stream. If null, the handle is only in the global
     * [liveHandles] set cancelled by [cancelAllStreams].
     *
     * GenerationManager binds the scope to its coroutine context through [withStreamScope].
     * Child `withContext` calls inherit that binding, while parallel conversation coroutines keep
     * independent values even when they execute on the same pooled thread.
     */
    fun streamPost(
        url: String,
        jsonBody: String,
        headers: Map<String, String> = emptyMap(),
        scope: com.newoether.agora.viewmodel.StreamScope?,
        callClient: okhttp3.Call.Factory = providerCalls,
        maxLineBytes: Long? = null,
        maxErrorBytes: Long? = null,
        userCa: ProviderUserCa? = null,
    ): StreamHandle = streamPostBody(
        url = url,
        body = jsonBody.toRequestBody(JSON),
        headers = headers,
        diagnosticBody = jsonBody,
        scope = scope,
        callClient = callClient,
        maxLineBytes = maxLineBytes,
        maxErrorBytes = maxErrorBytes,
        userCa = userCa,
    )

    fun streamPostBody(
        url: String,
        body: RequestBody,
        headers: Map<String, String> = emptyMap(),
        diagnosticBody: String? = null,
        userCa: ProviderUserCa? = null,
    ): StreamHandle = streamPostBody(
        url = url,
        body = body,
        headers = headers,
        diagnosticBody = diagnosticBody,
        scope = boundStreamScope(),
        userCa = userCa,
    )

    fun streamPostBody(
        url: String,
        body: RequestBody,
        headers: Map<String, String> = emptyMap(),
        diagnosticBody: String? = null,
        scope: com.newoether.agora.viewmodel.StreamScope?,
        callClient: okhttp3.Call.Factory = providerCalls,
        maxLineBytes: Long? = null,
        maxErrorBytes: Long? = null,
        userCa: ProviderUserCa? = null,
    ): StreamHandle {
        guardCleartextCredentials(url, headers)
        val trace = boundRequestTrace()
        val diagnosticContext = trace?.beginHttpExchange()
        val dshToken = if (trace == null) null else headers.entries.firstOrNull { it.key.equals(DSH_TOKEN, true) }?.value
        trace?.recordRequest(
            context = diagnosticContext,
            method = "POST",
            url = url,
            headers = if (dshToken == null) headers else headers.mapValues { it.value.withoutDshToken(dshToken) },
            body = diagnosticBody?.withoutDshToken(dshToken) ?: "{\"streaming_body\":true}",
        )
        val requestBuilder = Request.Builder().url(url).post(body)
        headers.forEach { (k, v) -> requestBuilder.addHeader(k, v) }
        val request = requestBuilder.build().newBuilder()
            .tag(RequestTrace::class.java, trace)
            .build()
        val factory = when {
            callClient !== providerCalls -> callClient
            request.requiresFixedEndpoint() -> fixedEndpointCalls.forProvider(request.url, userCa)
            else -> providerCalls.forProvider(request.url, userCa)
        }
        val call = factory.newCall(request)
        val handle = StreamHandle(call, scope, trace, diagnosticContext, maxLineBytes, maxErrorBytes, dshToken)
        // Register before execute(): Stop must be able to cancel DNS, connect, TLS, request upload,
        // and response-header wait rather than only an already-open response body.
        if (scope != null) scope.register(handle)
        liveHandles.add(handle)
        return try {
            val bodyBytes = runCatching { body.contentLength() }.getOrDefault(-1L)
            trace?.mark(
                "http_execute",
                "bodyBytes=$bodyBytes",
            )
            val response = call.execute()
            handle.attach(response)
            trace?.mark("response_headers", "code=${response.code}")
            handle
        } catch (t: Throwable) {
            handle.close()
            throw t
        }
    }

    private val coroutineStreamScope =
        ThreadLocal<com.newoether.agora.viewmodel.StreamScope?>()
    private val coroutineRequestTrace = ThreadLocal<RequestTrace?>()
    private val coroutineRequestJob = ThreadLocal<kotlinx.coroutines.Job?>()

    /** Bind [scope] to the current generation coroutine. Thread-context propagation keeps the
     * value stable across suspensions/dispatcher hops without exposing process-global mutable
     * ownership to parallel conversations. */
    suspend fun <T> withStreamScope(
        scope: com.newoether.agora.viewmodel.StreamScope?,
        requestTrace: RequestTrace? = null,
        block: suspend () -> T,
    ): T = withContext(
        coroutineStreamScope.asContextElement(scope) +
            coroutineRequestTrace.asContextElement(requestTrace) +
            coroutineRequestJob.asContextElement(kotlinx.coroutines.currentCoroutineContext()[kotlinx.coroutines.Job])
    ) {
        block()
    }

    fun boundStreamScope(): com.newoether.agora.viewmodel.StreamScope? =
        coroutineStreamScope.get()

    internal fun isRequestCancelled(): Boolean =
        coroutineRequestJob.get()?.isActive == false || Thread.currentThread().isInterrupted

    fun boundRequestTrace(): RequestTrace? = coroutineRequestTrace.get()

    /** Cancel EVERY in-flight streaming Call in the process — the "stop everything" backstop
     *  (e.g. ViewModel cleared). Per-conversation Stop should use the conversation's
     *  [com.newoether.agora.viewmodel.StreamScope] instead, so it doesn't kill another
     *  conversation's generation. */
    fun cancelAllStreams() {
        liveHandles.toList().forEach { runCatching { it.cancel() } }
        liveHandles.clear()
    }

    internal fun <T> executeBuffered(
        request: Request,
        callTimeoutMillis: Long?,
        readTimeoutMillis: Long? = null,
        replaySafe: Boolean = true,
        userCa: ProviderUserCa? = null,
        read: (okhttp3.Response) -> T,
    ): T {
        val callClient = readTimeoutMillis?.let { timeoutMillis ->
            require(timeoutMillis > 0L)
            client.newBuilder().readTimeout(timeoutMillis, TimeUnit.MILLISECONDS).build()
        } ?: client
        val transport = if (request.requiresFixedEndpoint()) fixedEndpointCalls else callClient
        return transport.forProvider(request.url, userCa).executeWithNetworkRetry(
            request, replaySafe = replaySafe, callTimeoutMillis = callTimeoutMillis, read = read,
        )
    }

    fun post(
        url: String,
        jsonBody: String,
        headers: Map<String, String> = emptyMap(),
        callTimeoutMillis: Long? = null,
        readTimeoutMillis: Long? = null,
        replaySafe: Boolean = true,
    ): String? {
        guardCleartextCredentials(url, headers)
        val body = jsonBody.toRequestBody(JSON)
        val requestBuilder = Request.Builder().url(url).post(body)
        headers.forEach { (k, v) -> requestBuilder.addHeader(k, v) }
        return executeBuffered(requestBuilder.build(), callTimeoutMillis, readTimeoutMillis, replaySafe) {
            if (it.isSuccessful) it.body.string()
            else {
                DebugLog.e("HttpClient", "POST failed status=${it.code}")
                null
            }
        }
    }

    fun postTextResponse(
        url: String,
        bodyText: String,
        headers: Map<String, String> = emptyMap(),
        callTimeoutMillis: Long? = null,
    ): TextResponse = postBodyResponse(url, bodyText.toRequestBody(JSON), headers, callTimeoutMillis)

    /** Buffered binary/multipart POST with the same cancellation and retry ownership as JSON. */
    fun postBodyResponse(
        url: String,
        body: RequestBody,
        headers: Map<String, String> = emptyMap(),
        callTimeoutMillis: Long? = null,
        readTimeoutMillis: Long? = null,
        replaySafe: Boolean = true,
        maxResponseBytes: Long? = null,
        userCa: ProviderUserCa? = null,
    ): TextResponse {
        guardCleartextCredentials(url, headers)
        val requestBuilder = Request.Builder().url(url).post(body)
        headers.forEach { (key, value) -> requestBuilder.addHeader(key, value) }
        return executeBuffered(requestBuilder.build(), callTimeoutMillis, readTimeoutMillis, replaySafe, userCa) { response ->
            val responseBody = response.body
            val text = if (maxResponseBytes == null) responseBody.string() else {
                val limit = if (response.isSuccessful) maxResponseBytes else minOf(maxResponseBytes, 64L * 1024L)
                val source = responseBody.source()
                if (source.request(limit + 1L)) throw IOException("Image API response exceeds its byte bound")
                source.readUtf8()
            }
            TextResponse(code = response.code, body = text, isSuccessful = response.isSuccessful)
        }
    }

    fun fetchModels(
        url: String,
        headers: Map<String, String> = emptyMap(),
        callTimeoutMillis: Long? = null,
    ): String? = fetchModelsResponse(url, headers, callTimeoutMillis)
        .takeIf(TextResponse::isSuccessful)
        ?.body

    fun fetchModelsResponse(
        url: String,
        headers: Map<String, String> = emptyMap(),
        callTimeoutMillis: Long? = null,
        userCa: ProviderUserCa? = null,
    ): TextResponse {
        guardCleartextCredentials(url, headers)
        val requestBuilder = Request.Builder().url(url).get()
        headers.forEach { (k, v) -> requestBuilder.addHeader(k, v) }
        return executeBuffered(requestBuilder.build(), callTimeoutMillis, userCa = userCa) {
            TextResponse(
                code = it.code,
                body = it.body.string(),
                isSuccessful = it.isSuccessful,
            )
        }
    }

    fun getTextResponse(
        url: String,
        headers: Map<String, String> = emptyMap(),
    ): TextResponse {
        guardCleartextCredentials(url, headers)
        val requestBuilder = Request.Builder().url(url).get()
        headers.forEach { (key, value) -> requestBuilder.addHeader(key, value) }
        return executeBuffered(requestBuilder.build(), null) { response ->
            TextResponse(
                code = response.code,
                body = response.body.string(),
                isSuccessful = response.isSuccessful,
            )
        }
    }

    /** GET raw bytes (e.g. an image referenced by URL). Returns null on failure. */
    fun getBytes(
        url: String,
        headers: Map<String, String> = emptyMap(),
        callTimeoutMillis: Long? = null,
        readTimeoutMillis: Long? = null,
        maxBytes: Long? = null,
    ): ByteArray? = getBytesWithProgress(
        url = url,
        headers = headers,
        callTimeoutMillis = callTimeoutMillis,
        readTimeoutMillis = readTimeoutMillis,
        maxBytes = maxBytes,
    )

    /**
     * GET raw bytes while reporting incremental byte progress. `total` is 0 when the response
     * omits Content-Length. Returns null on non-2xx responses.
     */
    fun getBytesWithProgress(
        url: String,
        headers: Map<String, String> = emptyMap(),
        callTimeoutMillis: Long? = null,
        readTimeoutMillis: Long? = null,
        maxBytes: Long? = null,
        onProgress: (loaded: Long, total: Long) -> Unit = { _, _ -> },
    ): ByteArray? {
        guardCleartextCredentials(url, headers)
        val requestBuilder = Request.Builder().url(url).get()
        headers.forEach { (k, v) -> requestBuilder.addHeader(k, v) }
        return executeBuffered(requestBuilder.build(), callTimeoutMillis, readTimeoutMillis) {
            if (!it.isSuccessful) return@executeBuffered null
            val body = it.body
            val contentLength = body.contentLength().takeIf { length -> length > 0L } ?: 0L
            if (maxBytes != null && contentLength > maxBytes) {
                throw IOException("Image download exceeds its byte bound")
            }
            onProgress(0L, contentLength)
            val buffer = ByteArray(16 * 1024)
            val output = java.io.ByteArrayOutputStream(
                contentLength.takeIf { length -> length in 1L..262_144L }?.toInt() ?: 8192,
            )
            var loaded = 0L
            body.byteStream().use { input ->
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    loaded += count
                    if (maxBytes != null && loaded > maxBytes) {
                        throw IOException("Image download exceeds its byte bound")
                    }
                    output.write(buffer, 0, count)
                    onProgress(loaded, contentLength)
                }
            }
            output.toByteArray()
        }
    }
}
