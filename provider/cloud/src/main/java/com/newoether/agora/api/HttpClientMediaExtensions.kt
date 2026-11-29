package com.newoether.agora.api

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import okhttp3.Request

/** Raw response returned by [HttpClient.getRange] for partial-content probes and chunked readers. */
data class HttpByteRangeResponse(
    val statusCode: Int,
    val contentRange: String?,
    val contentLength: Long,
    val bytes: ByteArray,
)

/**
 * Fetches one byte range with `Accept-Encoding: identity`. When a server ignores Range and
 * returns a 200 larger than [maxBytes], returns an empty [HttpByteRangeResponse.bytes] instead of
 * buffering the full payload. Returns null on non-2xx responses.
 */
fun HttpClient.getRange(
    url: String,
    start: Long,
    endInclusive: Long,
    maxBytes: Long,
    headers: Map<String, String> = emptyMap(),
    callTimeoutMillis: Long? = 15_000L,
    readTimeoutMillis: Long? = 15_000L,
): HttpByteRangeResponse? {
    require(start >= 0L && endInclusive >= start && maxBytes > 0L)
    guardCleartextCredentials(url, headers)
    val requestBuilder = Request.Builder()
        .url(url)
        .get()
        .header("Range", "bytes=$start-$endInclusive")
        .header("Accept-Encoding", "identity")
    headers.forEach { (k, v) -> requestBuilder.addHeader(k, v) }
    return executeBuffered(requestBuilder.build(), callTimeoutMillis, readTimeoutMillis) { response ->
        if (!response.isSuccessful) return@executeBuffered null
        val body = response.body ?: return@executeBuffered null
        val contentRange = response.header("Content-Range")
        val contentLength = body.contentLength()
        if (response.code == 200 && contentLength > maxBytes) {
            return@executeBuffered HttpByteRangeResponse(response.code, contentRange, contentLength, ByteArray(0))
        }
        val buffer = ByteArray(16 * 1024)
        val output = ByteArrayOutputStream(
            contentLength.takeIf { length -> length in 1L..262_144L }?.toInt() ?: 8192,
        )
        var loaded = 0L
        body.byteStream().use { input ->
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                loaded += count
                if (loaded > maxBytes) {
                    return@executeBuffered HttpByteRangeResponse(response.code, contentRange, contentLength, ByteArray(0))
                }
                output.write(buffer, 0, count)
            }
        }
        HttpByteRangeResponse(response.code, contentRange, contentLength, output.toByteArray())
    }
}

/**
 * Streams GET response bytes directly to [destination], reporting incremental progress and
 * returning the lowercase SHA-256 hex digest of the written file.
 */
fun HttpClient.downloadToFileWithProgress(
    url: String,
    destination: File,
    headers: Map<String, String> = emptyMap(),
    callTimeoutMillis: Long? = null,
    readTimeoutMillis: Long? = 30_000L,
    maxBytes: Long? = null,
    isCancelled: () -> Boolean = { false },
    onProgress: (loaded: Long, total: Long) -> Unit = { _, _ -> },
): String {
    guardCleartextCredentials(url, headers)
    val requestBuilder = Request.Builder().url(url).get()
    headers.forEach { (k, v) -> requestBuilder.addHeader(k, v) }
    return executeBuffered(requestBuilder.build(), callTimeoutMillis, readTimeoutMillis) { response ->
        if (!response.isSuccessful) throw IOException("Download failed (HTTP ${response.code})")
        val body = response.body ?: throw IOException("Empty download response")
        val contentLength = body.contentLength().takeIf { length -> length > 0L } ?: 0L
        if (maxBytes != null && contentLength > maxBytes) {
            throw IOException("Download exceeds its byte bound")
        }
        onProgress(0L, contentLength)
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(32 * 1024)
        var loaded = 0L
        body.byteStream().use { input ->
            FileOutputStream(destination).use { output ->
                while (true) {
                    if (isCancelled() || Thread.currentThread().isInterrupted) {
                        throw IOException("Download cancelled")
                    }
                    val count = input.read(buffer)
                    if (count < 0) break
                    loaded += count
                    if (maxBytes != null && loaded > maxBytes) {
                        throw IOException("Download exceeds its byte bound")
                    }
                    output.write(buffer, 0, count)
                    digest.update(buffer, 0, count)
                    onProgress(loaded, contentLength)
                }
                output.fd.sync()
            }
        }
        if (loaded <= 0L) throw IOException("Download returned no data")
        digest.digest().joinToString("") { "%02x".format(it) }
    }
}
