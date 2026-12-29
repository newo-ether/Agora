package com.newoether.agora.speech

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import com.newoether.agora.data.SpeechInputDevices
import com.newoether.agora.util.DebugLog
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread
import kotlin.math.log10
import kotlin.math.sqrt

/** 16 kHz mono 16-bit PCM: the input every supported cloud recognizer accepts without resampling. */
internal object SpeechAudioFormat {
    const val SAMPLE_RATE = 16_000
    const val CHANNELS = 1
    const val BITS_PER_SAMPLE = 16
    const val BYTES_PER_SECOND = SAMPLE_RATE * CHANNELS * BITS_PER_SAMPLE / 8
    /** Short enough for every provider's per-request limit (DashScope caps at 5 minutes). */
    const val MAX_DURATION_MS = 5 * 60 * 1000L
    const val MAX_PCM_BYTES = (BYTES_PER_SECOND * MAX_DURATION_MS / 1000L).toInt()
}

/** Wraps little-endian PCM in a canonical 44-byte RIFF/WAVE header. */
internal fun encodeWav(
    pcm: ByteArray,
    sampleRate: Int = SpeechAudioFormat.SAMPLE_RATE,
    channels: Int = SpeechAudioFormat.CHANNELS,
    bitsPerSample: Int = SpeechAudioFormat.BITS_PER_SAMPLE,
): ByteArray {
    val byteRate = sampleRate * channels * bitsPerSample / 8
    val blockAlign = channels * bitsPerSample / 8
    val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
        put("RIFF".toByteArray(Charsets.US_ASCII))
        putInt(36 + pcm.size)
        put("WAVE".toByteArray(Charsets.US_ASCII))
        put("fmt ".toByteArray(Charsets.US_ASCII))
        putInt(16)
        putShort(1)
        putShort(channels.toShort())
        putInt(sampleRate)
        putInt(byteRate)
        putShort(blockAlign.toShort())
        putShort(bitsPerSample.toShort())
        put("data".toByteArray(Charsets.US_ASCII))
        putInt(pcm.size)
    }.array()
    return header + pcm
}

/** Encodes float samples in [-1, 1] as little-endian 16-bit PCM, the inverse of `pcm16ToFloat`. */
internal fun floatSamplesToPcm16(samples: FloatArray): ByteArray {
    val pcm = ByteArray(samples.size * 2)
    for (i in samples.indices) {
        val s = (samples[i].coerceIn(-1f, 1f) * 32767f).toInt().coerceIn(-32768, 32767)
        pcm[i * 2] = (s and 0xFF).toByte()
        pcm[i * 2 + 1] = ((s ushr 8) and 0xFF).toByte()
    }
    return pcm
}

/**
 * Maps one frame of 16-bit samples to a 0..1 loudness for the waveform. dBFS is linear between
 * -60 dB (silence floor) and 0 dB, which reads closer to perceived loudness than raw RMS.
 */
internal fun pcmFrameLevel(samples: ShortArray, count: Int): Float {
    if (count <= 0) return 0f
    var sum = 0.0
    for (i in 0 until count) {
        val s = samples[i] / 32768.0
        sum += s * s
    }
    val rms = sqrt(sum / count)
    if (rms <= 1e-6) return 0f
    val db = 20 * log10(rms)
    return ((db + 60.0) / 60.0).coerceIn(0.0, 1.0).toFloat()
}

/**
 * Captures microphone PCM on a dedicated thread. [onLevel] runs on that thread every ~40 ms.
 * Callers must hold RECORD_AUDIO; [start] throws [SpeechRecognitionException] if the mic is busy.
 */
internal class PcmSpeechRecorder(
    context: Context,
    private val inputDevice: String = SpeechInputDevices.AUTO,
    private val onLevel: (Float) -> Unit,
) {
    private val audioManager = context.applicationContext.getSystemService(AudioManager::class.java)
    private val running = AtomicBoolean(false)
    private val output = ByteArrayOutputStream(SpeechAudioFormat.BYTES_PER_SECOND * 8)
    private var record: AudioRecord? = null
    private var worker: Thread? = null
    private var routeCleanup: (() -> Unit)? = null
    @Volatile var reachedLimit: Boolean = false
        private set

    @SuppressLint("MissingPermission")
    @Synchronized
    fun start() {
        check(record == null)
        val minBuffer = AudioRecord.getMinBufferSize(
            SpeechAudioFormat.SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        if (minBuffer <= 0) throw SpeechRecognitionException("Microphone is unavailable")
        val frameBytes = SpeechAudioFormat.BYTES_PER_SECOND / 25
        val route = prepareRoute()
        routeCleanup = route.cleanup
        val audio = try {
            AudioRecord(
                route.audioSource,
                SpeechAudioFormat.SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                maxOf(minBuffer, frameBytes) * 4,
            )
        } catch (e: Exception) {
            releaseRoute()
            throw SpeechRecognitionException(e.message ?: "Microphone is unavailable")
        }
        record = audio
        try {
            if (audio.state != AudioRecord.STATE_INITIALIZED) {
                throw SpeechRecognitionException("Microphone is unavailable")
            }
            route.preferredDevice?.let { device ->
                val ok = runCatching { audio.setPreferredDevice(device) }.getOrDefault(false)
                if (!ok) DebugLog.w(TAG, "setPreferredDevice rejected type=${device.type}")
            }
            audio.startRecording()
            if (audio.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                throw SpeechRecognitionException("Microphone is busy")
            }
            running.set(true)
            val reader = thread(start = false, name = "agora-speech-capture", isDaemon = true) {
                capture(audio, frameBytes)
            }
            worker = reader
            reader.start()
        } catch (e: Exception) {
            shutdown()
            if (e is SpeechRecognitionException) throw e
            throw SpeechRecognitionException(e.message ?: "Microphone is busy")
        }
    }

    private fun capture(audio: AudioRecord, frameBytes: Int) {
        val samples = ShortArray(frameBytes / 2)
        val bytes = ByteBuffer.allocate(samples.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        while (running.get()) {
            val read = audio.read(samples, 0, samples.size)
            if (read <= 0) {
                if (read < 0) break
                continue
            }
            bytes.clear()
            for (i in 0 until read) bytes.putShort(samples[i])
            synchronized(output) {
                // Preserve the last frame during a normal join. A read returning after
                // we gave up waiting no longer owns this buffer.
                if (worker !== Thread.currentThread()) return
                val room = SpeechAudioFormat.MAX_PCM_BYTES - output.size()
                if (room <= 0) {
                    reachedLimit = true
                } else {
                    output.write(bytes.array(), 0, minOf(read * 2, room))
                }
            }
            if (running.get()) onLevel(pcmFrameLevel(samples, read))
            if (reachedLimit) break
        }
    }

    /** Stops capture and returns everything recorded. Safe to call more than once. */
    @Synchronized
    fun stop(): ByteArray {
        shutdown()
        return synchronized(output) { output.toByteArray() }
    }

    /** Stops capture and drops the audio. */
    @Synchronized
    fun cancel() {
        shutdown()
        synchronized(output) { output.reset() }
    }

    // Finish runs on IO. Main-thread cancellation must wait for the same release
    // before another capture can start. The reader never takes the lifecycle lock.
    private fun shutdown() {
        running.set(false)
        val audio = record ?: return
        record = null
        runCatching { audio.stop() }
        try {
            worker?.join(500)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        } finally {
            synchronized(output) { worker = null }
            runCatching { audio.release() }
            releaseRoute()
        }
    }

    private fun releaseRoute() {
        val cleanup = routeCleanup ?: return
        routeCleanup = null
        runCatching { cleanup() }
    }

    private data class CaptureRoute(
        val audioSource: Int,
        val preferredDevice: AudioDeviceInfo? = null,
        val cleanup: (() -> Unit)? = null,
    )

    private fun prepareRoute(): CaptureRoute {
        val manager = audioManager ?: return CaptureRoute(MediaRecorder.AudioSource.VOICE_RECOGNITION)
        return when (SpeechInputDevices.normalize(inputDevice)) {
            SpeechInputDevices.BUILTIN -> {
                val builtin = manager.getDevices(AudioManager.GET_DEVICES_INPUTS)
                    .firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_MIC }
                CaptureRoute(
                    audioSource = MediaRecorder.AudioSource.VOICE_RECOGNITION,
                    preferredDevice = builtin,
                )
            }
            SpeechInputDevices.HEADSET -> prepareHeadsetRoute(manager)
            else -> CaptureRoute(MediaRecorder.AudioSource.VOICE_RECOGNITION)
        }
    }

    @Suppress("DEPRECATION")
    private fun prepareHeadsetRoute(manager: AudioManager): CaptureRoute {
        val inputs = manager.getDevices(AudioManager.GET_DEVICES_INPUTS)
        // Prefer wired/USB headsets when attached: full bandwidth without Bluetooth SCO switching.
        val wired = inputs.firstOrNull {
            it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                it.type == AudioDeviceInfo.TYPE_USB_HEADSET ||
                it.type == AudioDeviceInfo.TYPE_USB_DEVICE
        }
        if (wired != null) {
            return CaptureRoute(
                audioSource = MediaRecorder.AudioSource.VOICE_RECOGNITION,
                preferredDevice = wired,
            )
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val comm = runCatching { manager.availableCommunicationDevices }.getOrDefault(emptyList())
                .firstOrNull {
                    it.type == AudioDeviceInfo.TYPE_BLE_HEADSET ||
                        it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO
                }
            if (comm != null) {
                val matchingInput = inputs.firstOrNull { it.type == comm.type && it.address == comm.address }
                    ?: inputs.firstOrNull {
                        it.type == AudioDeviceInfo.TYPE_BLE_HEADSET ||
                            it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO
                    }
                val route = CaptureRoute(MediaRecorder.AudioSource.VOICE_COMMUNICATION, matchingInput)
                if (runCatching { manager.communicationDevice?.id == comm.id }.getOrDefault(false)) return route
                if (runCatching { manager.setCommunicationDevice(comm) }.getOrDefault(false)) {
                    return route.copy(cleanup = {
                        if (manager.communicationDevice?.id == comm.id) manager.clearCommunicationDevice()
                    })
                }
                DebugLog.w(TAG, "setCommunicationDevice failed for type=${comm.type}")
            }
        } else {
            val scoMic = inputs.firstOrNull { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO }
            if (scoMic != null) {
                val route = CaptureRoute(MediaRecorder.AudioSource.VOICE_COMMUNICATION, scoMic)
                if (runCatching { manager.isBluetoothScoOn }.getOrDefault(false)) return route
                if (runCatching { manager.startBluetoothSco() }.isSuccess) {
                    if (runCatching { manager.isBluetoothScoOn = true }.isSuccess) {
                        return route.copy(cleanup = {
                            runCatching { manager.isBluetoothScoOn = false }
                            manager.stopBluetoothSco()
                        })
                    }
                    runCatching { manager.stopBluetoothSco() }
                }
            }
        }
        // No headset connected: fall back to the default microphone instead of failing capture.
        return CaptureRoute(MediaRecorder.AudioSource.VOICE_RECOGNITION)
    }

    private companion object {
        const val TAG = "PcmSpeechRecorder"
    }
}
