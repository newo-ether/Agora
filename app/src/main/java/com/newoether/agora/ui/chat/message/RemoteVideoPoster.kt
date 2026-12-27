package com.newoether.agora.ui.chat.message

import android.graphics.Bitmap
import android.media.MediaDataSource
import android.media.MediaMetadataRetriever
import com.newoether.agora.api.HttpClient
import com.newoether.agora.api.getRange
import com.newoether.agora.data.ShellDeviceConfig
import com.newoether.agora.tool.FileTransferEndpoint
import com.newoether.agora.tool.TRANSFER_CHUNK_BYTES
import com.newoether.agora.tool.TRANSFER_MAX_BYTES
import com.newoether.agora.tool.transferLong
import com.newoether.agora.tool.transferString
import com.newoether.agora.ui.chat.extractVideoPosterFrame
import com.newoether.agora.util.ShellClient
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking

private const val HTTP_POSTER_CHUNK_BYTES = 256 * 1024
private const val MAX_POSTER_FETCH_BYTES = 8L * 1024 * 1024
private const val MAX_DIRECT_200_POSTER_BYTES = 4L * 1024 * 1024
private val HTTP_CONTENT_RANGE_REGEX = Regex("""bytes\s+(\d+)-(\d+)/(\d+)""", RegexOption.IGNORE_CASE)

/** Parsed RFC 9110 `Content-Range: bytes start-end/total` header with a known total size. */
internal data class HttpContentRange(
    val start: Long,
    val endInclusive: Long,
    val total: Long,
)

internal fun parseHttpContentRange(header: String?): HttpContentRange? {
    val match = HTTP_CONTENT_RANGE_REGEX.matchEntire(header?.trim().orEmpty()) ?: return null
    val start = match.groupValues[1].toLongOrNull() ?: return null
    val end = match.groupValues[2].toLongOrNull() ?: return null
    val total = match.groupValues[3].toLongOrNull() ?: return null
    if (start < 0L || end < start || total <= end) return null
    return HttpContentRange(start = start, endInclusive = end, total = total)
}

/**
 * Random-access [MediaDataSource] backed by fixed-size chunks with an upper bound on total fetched
 * bytes so [MediaMetadataRetriever] can read container headers and a single keyframe without
 * downloading a large remote video.
 */
internal class ChunkedMediaDataSource(
    private val totalSize: Long,
    private val chunkSize: Int,
    private val maxFetchBytes: Long = MAX_POSTER_FETCH_BYTES,
    initialChunk0: ByteArray? = null,
    private val fetchChunk: (chunkOffset: Long, expectedLength: Int) -> ByteArray?,
) : MediaDataSource() {
    private val cache = HashMap<Long, ByteArray>()
    private var fetchedBytes = 0L

    @Volatile
    private var closed = false

    init {
        if (initialChunk0 != null && initialChunk0.isNotEmpty()) {
            cache[0L] = initialChunk0
            fetchedBytes = initialChunk0.size.toLong()
        }
    }

    override fun getSize(): Long = totalSize

    override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
        if (closed || position < 0L || position >= totalSize) return -1
        if (size <= 0) return 0
        val maxReadable = minOf(size.toLong(), totalSize - position).toInt()
        var copied = 0
        while (copied < maxReadable) {
            val currentPos = position + copied
            val chunkIndex = currentPos / chunkSize
            val inChunk = (currentPos % chunkSize).toInt()
            val chunk = getOrFetchChunk(chunkIndex) ?: break
            if (inChunk >= chunk.size) break
            val toCopy = minOf(maxReadable - copied, chunk.size - inChunk)
            System.arraycopy(chunk, inChunk, buffer, offset + copied, toCopy)
            copied += toCopy
        }
        return if (copied > 0) copied else -1
    }

    private fun getOrFetchChunk(chunkIndex: Long): ByteArray? {
        val chunkOffset = chunkIndex * chunkSize
        if (chunkOffset >= totalSize) return null
        val expectedLength = minOf(chunkSize.toLong(), totalSize - chunkOffset).toInt()
        synchronized(this) {
            if (closed) return null
            cache[chunkIndex]?.let { return it }
            if (fetchedBytes + expectedLength > maxFetchBytes) return null
        }
        val fetched = try {
            fetchChunk(chunkOffset, expectedLength)
        } catch (_: Exception) {
            return null
        } ?: return null
        if (fetched.isEmpty()) return null
        synchronized(this) {
            if (closed) return null
            cache.putIfAbsent(chunkIndex, fetched)?.let { return it }
            fetchedBytes += fetched.size
            return fetched
        }
    }

    override fun close() {
        closed = true
        synchronized(this) {
            cache.clear()
        }
    }
}

private class ByteArrayMediaDataSource(private val bytes: ByteArray) : MediaDataSource() {
    override fun getSize(): Long = bytes.size.toLong()

    override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
        if (position < 0L || position >= bytes.size) return -1
        if (size <= 0) return 0
        val count = minOf(size.toLong(), bytes.size - position).toInt()
        System.arraycopy(bytes, position.toInt(), buffer, offset, count)
        return count
    }

    override fun close() = Unit
}

/**
 * Extracts a display-only video poster frame from an HTTP(S) URL without downloading the full
 * video when the server supports Range requests. Falls back to platform [MediaMetadataRetriever]
 * URL probing when Range extraction fails.
 */
internal fun extractHttpVideoPoster(url: String): Bitmap? {
    val probe = runCatching {
        HttpClient.getRange(
            url = url,
            start = 0L,
            endInclusive = HTTP_POSTER_CHUNK_BYTES - 1L,
            maxBytes = MAX_DIRECT_200_POSTER_BYTES,
        )
    }.getOrNull()

    val fromProbe = when {
        probe == null -> null
        probe.statusCode == 206 -> {
            val range = parseHttpContentRange(probe.contentRange)
            if (range != null && range.start == 0L && probe.bytes.isNotEmpty()) {
                decodePosterFromDataSource(
                    ChunkedMediaDataSource(
                        totalSize = range.total,
                        chunkSize = HTTP_POSTER_CHUNK_BYTES,
                        maxFetchBytes = MAX_POSTER_FETCH_BYTES,
                        initialChunk0 = probe.bytes,
                    ) { chunkOffset, expectedLength ->
                        val next = HttpClient.getRange(
                            url = url,
                            start = chunkOffset,
                            endInclusive = chunkOffset + expectedLength - 1L,
                            maxBytes = HTTP_POSTER_CHUNK_BYTES.toLong(),
                        ) ?: throw IOException("Range request failed")
                        val nextRange = parseHttpContentRange(next.contentRange)
                        if (next.statusCode != 206 || nextRange == null || nextRange.start != chunkOffset) {
                            throw IOException("Unexpected range response")
                        }
                        next.bytes
                    },
                )
            } else null
        }
        probe.statusCode == 200 && probe.bytes.isNotEmpty() -> {
            decodePosterFromDataSource(ByteArrayMediaDataSource(probe.bytes))
        }
        else -> null
    }
    if (fromProbe != null) return fromProbe

    val retriever = MediaMetadataRetriever()
    return try {
        retriever.setDataSource(url, emptyMap())
        extractVideoPosterFrame(retriever)
    } catch (_: Exception) {
        null
    } catch (_: OutOfMemoryError) {
        null
    } finally {
        runCatching { retriever.release() }
    }
}

/**
 * Extracts a display-only video poster frame from a remote Conch `shell://` video by reading only
 * the chunks [MediaMetadataRetriever] requests through [FileTransferEndpoint].
 */
internal suspend fun extractConchVideoPoster(
    devices: List<ShellDeviceConfig>,
    target: ShellMediaLink,
): Bitmap? {
    val device = devices.firstOrNull { it.enabled && it.name.equals(target.server, ignoreCase = true) } ?: return null
    if (device.type == "ssh") return null
    return try {
        val endpoint = FileTransferEndpoint(
            device.name,
            client = ShellClient(device.serverUrl.trimEnd('/'), device.apiKey, device.conchPublicKey),
        )
        endpoint.checkSupport()
        val info = endpoint.info(target.path)
        val actual = info.transferString("path")
        val size = info.transferLong("size")
        if (size !in 1..TRANSFER_MAX_BYTES) return null
        decodePosterFromDataSource(
            ChunkedMediaDataSource(
                totalSize = size,
                chunkSize = TRANSFER_CHUNK_BYTES,
                maxFetchBytes = MAX_POSTER_FETCH_BYTES,
            ) { chunkOffset, _ ->
                runBlocking(Dispatchers.IO) {
                    endpoint.read(actual, chunkOffset, size)
                }
            },
        )
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }
}

private fun decodePosterFromDataSource(dataSource: MediaDataSource): Bitmap? {
    val retriever = MediaMetadataRetriever()
    return try {
        retriever.setDataSource(dataSource)
        extractVideoPosterFrame(retriever)
    } catch (_: Exception) {
        null
    } catch (_: OutOfMemoryError) {
        null
    } finally {
        runCatching { retriever.release() }
        runCatching { dataSource.close() }
    }
}
