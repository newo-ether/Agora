package com.newoether.agora.util

import com.newoether.agora.api.GenerationRetries
import com.newoether.agora.api.RetryCondition
import java.io.EOFException
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.security.cert.CertificateException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import javax.net.ssl.SSLException
import javax.net.ssl.SSLPeerUnverifiedException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.currentCoroutineContext

/** Shared budget and classification; request owners decide whether replay is safe. Non-LLM
 *  callers (Conch, MCP, web tools, downloads) retry three times, five seconds apart; LLM streams
 *  default to five retries, the first three after five seconds and the rest after thirty. */
object NetworkRetryPolicy {
    const val MAX_RETRIES = 3
    const val MAX_ATTEMPTS = MAX_RETRIES + 1

    /** Default LLM budget, independent of other network requests. */
    var PROVIDER_MAX_RETRIES = GenerationRetries.DEFAULT_COUNT
        private set
    var PROVIDER_MAX_ATTEMPTS = PROVIDER_MAX_RETRIES + 1
        private set

    /** Fixed spacing between every non-LLM retry and the first three provider replays. */
    const val RETRY_DELAY_MILLIS = 5_000L

    /** Provider replays four and five wait longer: a stalled generation needs time to recover. */
    var PROVIDER_LONG_DELAY_MILLIS = 30_000L
        private set

    fun configureProviderRetry(maxRetries: Int, longDelayMillis: Long) {
        PROVIDER_MAX_RETRIES = maxRetries.coerceIn(0, 20)
        PROVIDER_MAX_ATTEMPTS = PROVIDER_MAX_RETRIES + 1
        PROVIDER_LONG_DELAY_MILLIS = longDelayMillis.coerceAtLeast(1_000L)
    }
    val HTTP_CODES = RetryCondition.byHttpCode.keys
    private val messages = listOf(
        "unexpected end of stream", "unexpected end of file", "eofexception",
        "software caused connection abort", "socket is closed", "socket closed",
        "connection reset", "connection aborted", "broken pipe", "connection shutdown",
        "ssl peer shut down incorrectly", "connection closed by peer", "unexpected eof",
        "stream was reset", "protocol_error", "refused_stream", "timed out", "timeout",
        // OkHttp replaces EOF before the first HTTP/2 frame header with a plain IOException.
        "required settings preface not received",
        "the server response could not be read", "incomplete encrypted event line",
    )

    fun isTransientMessage(message: String?): Boolean =
        message != null && messages.any { message.contains(it, ignoreCase = true) }

    fun causes(failure: Throwable): List<Throwable> {
        val seen = mutableSetOf<Throwable>()
        return generateSequence(failure) { it.cause }.takeWhile { seen.add(it) }.toList()
    }

    fun throwIfCancelled(failure: Throwable) {
        causes(failure).filterIsInstance<CancellationException>().firstOrNull()?.let { throw it }
    }

    fun isTransient(failure: Throwable): Boolean {
        val chain = causes(failure)
        if (chain.any { it is CancellationException || it is CertificateException ||
                it is SSLPeerUnverifiedException || it is ConchAuthenticationException
            }) return false
        if (chain.any { it is NetworkHttpException && it.statusCode !in HTTP_CODES }) return false
        return chain.any {
            it is EOFException || it is SocketTimeoutException || it is ConnectException ||
                it is UnknownHostException || it is SocketException ||
                it is InterruptedIOException ||
                (it is SSLException && isTransientMessage(it.message)) ||
                it.javaClass.name == "okhttp3.internal.http2.StreamResetException" ||
                it.javaClass.name == "okhttp3.internal.http2.ConnectionShutdownException" ||
                isTransientMessage(it.message)
        }
    }

    /** A timeout leaves the request possibly running server-side, so side effects never replay it. */
    fun isTimeout(failure: Throwable): Boolean =
        causes(failure).any { it is InterruptedIOException }

    /** An EOF or reset may follow a committed write even when headers never arrived. */
    fun isReplayableUnanswered(failure: Throwable, statusCode: Int? = null): Boolean =
        statusCode == null && (failure is ConnectException || failure is UnknownHostException) &&
            !isTimeout(failure) && isTransient(failure)

    /** Fixed five-second spacing; a server-provided Retry-After is only a floor. */
    fun delayMillis(
        retryNumber: Int,
        retryAfter: String? = null,
        nowMillis: Long = System.currentTimeMillis(),
    ): Long {
        require(retryNumber in 1..MAX_RETRIES)
        return maxOf(RETRY_DELAY_MILLIS, retryAfterMillis(retryAfter, nowMillis) ?: 0L)
    }

    /** Five seconds for the first three provider replays, thirty seconds for later ones. */
    fun providerDelayMillis(
        retryNumber: Int,
        retryAfter: String? = null,
        nowMillis: Long = System.currentTimeMillis(),
    ): Long {
        require(retryNumber > 0)
        val base = if (retryNumber <= MAX_RETRIES) RETRY_DELAY_MILLIS else PROVIDER_LONG_DELAY_MILLIS
        return maxOf(base, retryAfterMillis(retryAfter, nowMillis) ?: 0L)
    }

    fun retryAfterMillis(value: String?, nowMillis: Long = System.currentTimeMillis()): Long? {
        val raw = value?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        raw.toLongOrNull()?.let { return it.coerceIn(0, Long.MAX_VALUE / 1_000) * 1_000 }
        return runCatching {
            val format = SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss 'GMT'", Locale.US)
            format.timeZone = TimeZone.getTimeZone("GMT")
            format.isLenient = false
            ((format.parse(raw) ?: Date(nowMillis)).time - nowMillis).coerceAtLeast(0)
        }.getOrNull()
    }

    suspend fun <T> retry(
        maxRetries: Int = MAX_RETRIES,
        canRetry: (Throwable) -> Boolean = {
            isTransient(it) || (it is NetworkHttpException && it.statusCode in HTTP_CODES)
        },
        retryAfter: () -> String? = { null },
        onRetry: suspend (Int) -> Unit = {},
        block: suspend () -> T,
    ): T {
        require(maxRetries in 0..MAX_RETRIES) { "maxRetries must be within 0..$MAX_RETRIES" }
        var retries = 0
        while (true) {
            currentCoroutineContext().ensureActive()
            try {
                return block()
            } catch (failure: Exception) {
                throwIfCancelled(failure)
                currentCoroutineContext().ensureActive()
                if (retries == maxRetries || !canRetry(failure)) throw failure
                retries++
                onRetry(retries)
                delay(delayMillis(retries, retryAfter()))
            }
        }
    }
}
