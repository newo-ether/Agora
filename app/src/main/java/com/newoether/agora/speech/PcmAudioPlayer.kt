package com.newoether.agora.speech

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.MediaPlayer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.thread
import kotlin.concurrent.withLock
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Where streaming TTS engines put their audio. [PcmAudioPlayer] plays it; a capture sink can
 * collect it instead, which is how the latency filler turns one utterance into a cache file.
 */
internal interface TtsAudioSink {
    fun writePcm16(bytes: ByteArray, offset: Int = 0, length: Int = bytes.size - offset, sampleRate: Int)

    fun writeFloatPcm(samples: FloatArray, sampleRate: Int)

    suspend fun playEncodedAudio(bytes: ByteArray, extension: String = "mp3")
}

/**
 * Streams 16-bit mono PCM audio through [AudioTrack] via a bounded asynchronous playback queue so
 * TTS engines (local ONNX or cloud chunked streams) can synthesize the next sentence while the
 * current one is still playing. Also supports playing fallback encoded files (MP3/OGG/AAC)
 * returned by non-standard OpenAI-compatible servers.
 */
internal class PcmAudioPlayer(
    context: Context,
    private val communicationMode: Boolean = false,
    private val onPlaybackPcm: ((bytes: ByteArray, offset: Int, length: Int, sampleRate: Int) -> Unit)? = null,
) : TtsAudioSink {
    private val appContext = context.applicationContext
    private val lock = Any()
    private var session: PlaybackSession? = null
    private var mediaPlayer: MediaPlayer? = null
    @Volatile
    private var stopped = false
    @Volatile
    private var volumeGain = 1.0f

    fun setVolume(gain: Float) {
        val clamped = gain.coerceIn(0f, 1f)
        volumeGain = clamped
        val (activeSession, mp) = synchronized(lock) { session to mediaPlayer }
        activeSession?.setVolume(clamped)
        if (mp != null) runCatching { mp.setVolume(clamped, clamped) }
    }

    fun reset() {
        val old = synchronized(lock) {
            stopped = false
            val prev = session
            session = PlaybackSession(::createTrack, { volumeGain }, onPlaybackPcm)
            prev
        }
        old?.abort()
    }

    /** Enqueues raw 16-bit signed little-endian mono PCM bytes for asynchronous playback. */
    override fun writePcm16(bytes: ByteArray, offset: Int, length: Int, sampleRate: Int) {
        if (stopped || length <= 0) return
        val alignedLength = length and 1.inv()
        if (alignedLength <= 0) return
        val copy = bytes.copyOfRange(offset, offset + alignedLength)
        ensureSession()?.enqueue(copy, sampleRate)
    }

    /** Converts float samples in [-1, 1] to 16-bit LE PCM and enqueues them for playback. */
    override fun writeFloatPcm(samples: FloatArray, sampleRate: Int) {
        if (stopped || samples.isEmpty()) return
        val pcm = ByteArray(samples.size * 2)
        for (i in samples.indices) {
            val clamped = samples[i].coerceIn(-1f, 1f)
            val s = (clamped * 32767f).toInt().coerceIn(-32768, 32767)
            pcm[i * 2] = (s and 0xFF).toByte()
            pcm[i * 2 + 1] = ((s ushr 8) and 0xFF).toByte()
        }
        ensureSession()?.enqueue(pcm, sampleRate)
    }

    /** Plays a complete encoded audio payload (MP3/AAC/OGG/WAV) via [MediaPlayer] as a fallback. */
    override suspend fun playEncodedAudio(bytes: ByteArray, extension: String) {
        if (stopped || bytes.isEmpty()) return
        val tempFile = File.createTempFile("agora_tts_", ".$extension", appContext.cacheDir)
        try {
            tempFile.writeBytes(bytes)
            suspendCancellableCoroutine<Unit> { cont ->
                val player = MediaPlayer().apply {
                    setAudioAttributes(speechAudioAttributes())
                    setDataSource(tempFile.absolutePath)
                    setOnCompletionListener {
                        synchronized(lock) { if (mediaPlayer === it) mediaPlayer = null }
                        runCatching { it.release() }
                        if (cont.isActive) cont.resume(Unit)
                    }
                    setOnErrorListener { mp, what, extra ->
                        synchronized(lock) { if (mediaPlayer === mp) mediaPlayer = null }
                        runCatching { mp.release() }
                        if (cont.isActive) {
                            cont.resumeWithException(TtsException("Audio playback error ($what/$extra)"))
                        }
                        true
                    }
                }
                synchronized(lock) {
                    if (stopped) {
                        runCatching { player.release() }
                        if (cont.isActive) cont.resume(Unit)
                        return@suspendCancellableCoroutine
                    }
                    mediaPlayer = player
                }
                cont.invokeOnCancellation {
                    synchronized(lock) { if (mediaPlayer === player) mediaPlayer = null }
                    runCatching { player.stop() }
                    runCatching { player.release() }
                }
                try {
                    player.prepare()
                    val vol = volumeGain
                    if (vol < 0.999f) runCatching { player.setVolume(vol, vol) }
                    player.start()
                } catch (e: Exception) {
                    synchronized(lock) { if (mediaPlayer === player) mediaPlayer = null }
                    runCatching { player.release() }
                    if (cont.isActive) cont.resumeWithException(TtsException(e.message ?: "Cannot decode audio"))
                }
            }
        } finally {
            tempFile.delete()
        }
    }

    /**
     * Holds playback exactly where it is. Already written frames stay buffered in the [AudioTrack]
     * and the queued stream is untouched, so [resume] continues from the same sample.
     */
    fun pause() {
        val active = synchronized(lock) { session } ?: return
        active.pause()
    }

    /** Continues a stream paused by [pause] without rebuilding the track or dropping audio. */
    fun resume() {
        val active = synchronized(lock) { session } ?: return
        active.resume()
    }

    /** Waits until all queued PCM audio has finished playing out of [AudioTrack], then releases it. */
    suspend fun finishAndRelease() {
        val active = synchronized(lock) { session } ?: return
        active.markEof()
        withContext(Dispatchers.IO) {
            while (!active.awaitFinished(50L)) {
                if (stopped) {
                    active.abort()
                    break
                }
                currentCoroutineContext().ensureActive()
            }
        }
        synchronized(lock) {
            if (session === active) session = null
        }
    }

    /** Aborts active playback immediately and frees audio resources. */
    fun stopNow() {
        stopped = true
        val (activeSession, mp) = synchronized(lock) {
            val pair = session to mediaPlayer
            session = null
            mediaPlayer = null
            pair
        }
        activeSession?.abort()
        if (mp != null) {
            runCatching { mp.stop() }
            runCatching { mp.release() }
        }
    }

    private fun ensureSession(): PlaybackSession? = synchronized(lock) {
        if (stopped) return null
        session ?: PlaybackSession(::createTrack, { volumeGain }, onPlaybackPcm).also { session = it }
    }

    private fun createTrack(sampleRate: Int): AudioTrack {
        val minBuf = AudioTrack.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        ).coerceAtLeast(sampleRate / 5 * 2)
        return AudioTrack.Builder()
            .setAudioAttributes(speechAudioAttributes())
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(sampleRate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build(),
            )
            .setBufferSizeInBytes(minBuf * 2)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
            .also {
                val vol = volumeGain
                if (vol < 0.999f) runCatching { it.setVolume(vol) }
                it.play()
            }
    }

    private fun speechAudioAttributes(): AudioAttributes = AudioAttributes.Builder()
        .setUsage(
            if (communicationMode) AudioAttributes.USAGE_VOICE_COMMUNICATION
            else AudioAttributes.USAGE_MEDIA
        )
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()

    private class PcmChunk(val bytes: ByteArray, val sampleRate: Int)

    /**
     * Owns one playback stream's queue, consumer thread, and [AudioTrack] lifecycle. Keeping track
     * creation and release strictly on the consumer thread prevents races with [abort].
     */
    private class PlaybackSession(
        private val createTrack: (Int) -> AudioTrack,
        private val currentVolume: () -> Float,
        private val onPlaybackPcm: ((bytes: ByteArray, offset: Int, length: Int, sampleRate: Int) -> Unit)?,
    ) {
        private val queueLock = ReentrantLock()
        private val notEmpty = queueLock.newCondition()
        private val notFull = queueLock.newCondition()
        private val queue = ArrayDeque<PcmChunk>()
        private var queuedBytes = 0
        private var eof = false
        private var worker: Thread? = null
        private val finished = CountDownLatch(1)

        @Volatile
        private var aborted = false
        @Volatile
        private var paused = false
        @Volatile
        private var activeTrack: AudioTrack? = null

        fun pause() {
            paused = true
            runCatching { activeTrack?.pause() }
        }

        fun resume() {
            paused = false
            runCatching { activeTrack?.play() }
        }

        fun setVolume(gain: Float) {
            val t = activeTrack ?: return
            runCatching { t.setVolume(gain.coerceIn(0f, 1f)) }
        }

        fun enqueue(bytes: ByteArray, sampleRate: Int) {
            if (aborted || bytes.isEmpty()) return
            queueLock.withLock {
                if (aborted || eof) return
                startWorkerLocked()
                while (!aborted && !eof && queuedBytes + bytes.size > MAX_QUEUED_BYTES && queue.isNotEmpty()) {
                    try {
                        notFull.await()
                    } catch (_: InterruptedException) {
                        return
                    }
                }
                if (aborted || eof) return
                queue.addLast(PcmChunk(bytes, sampleRate))
                queuedBytes += bytes.size
                notEmpty.signal()
            }
        }

        fun markEof() {
            queueLock.withLock {
                eof = true
                notEmpty.signalAll()
                notFull.signalAll()
                if (worker == null) finished.countDown()
            }
        }

        fun awaitFinished(timeoutMs: Long): Boolean = finished.await(timeoutMs, TimeUnit.MILLISECONDS)

        fun abort() {
            aborted = true
            val t = activeTrack
            val w = queueLock.withLock {
                queue.clear()
                queuedBytes = 0
                eof = true
                notEmpty.signalAll()
                notFull.signalAll()
                if (worker == null) finished.countDown()
                worker
            }
            if (t != null) {
                runCatching { t.pause() }
                runCatching { t.flush() }
                runCatching { t.stop() }
            }
            if (w != null && w !== Thread.currentThread()) {
                runCatching { w.interrupt() }
            }
        }

        private fun startWorkerLocked() {
            if (worker != null) return
            worker = thread(name = "agora-tts-playback", isDaemon = true) {
                runPlaybackLoop()
            }
        }

        private fun runPlaybackLoop() {
            var track: AudioTrack? = null
            var currentRate = 0
            var writtenFrames = 0L
            try {
                while (!aborted) {
                    val chunk = takeNextChunk() ?: break
                    if (track == null || currentRate != chunk.sampleRate) {
                        if (track != null) {
                            drainAndRelease(track, currentRate, writtenFrames)
                            track = null
                            activeTrack = null
                            writtenFrames = 0L
                        }
                        if (aborted) break
                        val created = runCatching { createTrack(chunk.sampleRate) }.getOrNull() ?: break
                        track = created
                        activeTrack = created
                        currentRate = chunk.sampleRate
                        // A pause issued before this track existed must still hold it back.
                        if (paused) runCatching { created.pause() }
                        val vol = currentVolume()
                        if (vol < 0.999f) runCatching { created.setVolume(vol) }
                    }
                    val target = track ?: break
                    var pos = 0
                    val end = chunk.bytes.size
                    val meterStride = ((chunk.sampleRate * 2) / 25).coerceAtLeast(512) and 1.inv()
                    while (pos < end && !aborted) {
                        val step = minOf(end - pos, meterStride)
                        onPlaybackPcm?.invoke(chunk.bytes, pos, step, chunk.sampleRate)
                        val written = runCatching {
                            target.write(chunk.bytes, pos, step, AudioTrack.WRITE_BLOCKING)
                        }.getOrDefault(-1)
                        if (written <= 0) break
                        pos += written
                        writtenFrames += written / 2L
                    }
                }
                if (track != null) {
                    if (!aborted) {
                        drainAndRelease(track, currentRate, writtenFrames)
                    } else {
                        activeTrack = null
                        runCatching { track.release() }
                    }
                    track = null
                }
            } finally {
                val leftover = track
                activeTrack = null
                if (leftover != null) {
                    runCatching { leftover.release() }
                }
                finished.countDown()
            }
        }

        private fun takeNextChunk(): PcmChunk? = queueLock.withLock {
            while (!aborted && queue.isEmpty() && !eof) {
                try {
                    notEmpty.await()
                } catch (_: InterruptedException) {
                    return null
                }
            }
            if (aborted || queue.isEmpty()) return null
            val next = queue.removeFirst()
            queuedBytes = (queuedBytes - next.bytes.size).coerceAtLeast(0)
            notFull.signal()
            next
        }

        private fun drainAndRelease(track: AudioTrack, sampleRate: Int, writtenFrames: Long) {
            if (!aborted && writtenFrames > 0 && sampleRate > 0) {
                runCatching {
                    if (track.playState == AudioTrack.PLAYSTATE_PLAYING) {
                        // In MODE_STREAM, stop() lets already-written frames play out before halting.
                        track.stop()
                    }
                }
                val headNow = runCatching { track.playbackHeadPosition.toLong() and 0xFFFFFFFFL }
                    .getOrDefault(writtenFrames)
                val remainingFrames = (writtenFrames - headNow).coerceAtLeast(0L)
                val maxWaitMs = ((remainingFrames * 1000L) / sampleRate + 250L).coerceIn(120L, 2_500L)
                val deadline = System.nanoTime() + maxWaitMs * 1_000_000L
                while (!aborted && System.nanoTime() < deadline) {
                    val head = runCatching { track.playbackHeadPosition.toLong() and 0xFFFFFFFFL }
                        .getOrDefault(writtenFrames)
                    if (head >= writtenFrames) break
                    try {
                        Thread.sleep(20L)
                    } catch (_: InterruptedException) {
                        break
                    }
                }
            }
            activeTrack = null
            runCatching { track.release() }
        }
    }

    companion object {
        /** ~1.5 MB (~32 s at 24 kHz 16-bit mono), keeping synthesis well ahead of playback without unbounded RAM. */
        private const val MAX_QUEUED_BYTES = 1_536 * 1024

        /** Parses a RIFF WAV header when present and returns (pcmOffset, sampleRate), or null. */
        fun parseWavHeader(bytes: ByteArray): Pair<Int, Int>? {
            if (bytes.size < 44) return null
            if (bytes[0] != 'R'.code.toByte() || bytes[1] != 'I'.code.toByte() ||
                bytes[2] != 'F'.code.toByte() || bytes[3] != 'F'.code.toByte()
            ) return null
            if (bytes[8] != 'W'.code.toByte() || bytes[9] != 'A'.code.toByte() ||
                bytes[10] != 'V'.code.toByte() || bytes[11] != 'E'.code.toByte()
            ) return null
            val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            var sampleRate = 24_000
            var pos = 12
            while (pos + 8 <= bytes.size) {
                val id = String(bytes, pos, 4, Charsets.US_ASCII)
                val size = bb.getInt(pos + 4)
                val dataStart = pos + 8
                if (id == "fmt " && dataStart + 16 <= bytes.size) {
                    sampleRate = bb.getInt(dataStart + 4).takeIf { it in 8_000..96_000 } ?: 24_000
                } else if (id == "data") {
                    return dataStart to sampleRate
                }
                if (size < 0) break
                pos = dataStart + size + (size and 1)
            }
            return 44 to sampleRate
        }
    }
}
