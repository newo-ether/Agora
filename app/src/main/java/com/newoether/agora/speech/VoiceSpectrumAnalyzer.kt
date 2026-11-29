package com.newoether.agora.speech

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Computes a compact 7-bar voice frequency spectrum from 16-bit PCM frames for the Voice Chat
 * capsule. Uses a reusable 128-point radix-2 FFT with exponential smoothing so the capsule bars
 * respond smoothly at ~30–60 fps without per-frame heap churn.
 */
internal class VoiceSpectrumAnalyzer(
    val barCount: Int = DEFAULT_BAR_COUNT,
) {
    private val fftRe = FloatArray(FFT_SIZE)
    private val fftIm = FloatArray(FFT_SIZE)
    private val smoothed = FloatArray(barCount)
    private val lock = Any()

    /**
     * Feeds a mono 16-bit PCM frame at [sampleRate] Hz and returns the updated normalized bar
     * heights in `[0f, 1f]`.
     */
    fun processPcm16(samples: ShortArray, count: Int, sampleRate: Int = SpeechAudioFormat.SAMPLE_RATE): List<Float> {
        if (count <= 0 || sampleRate <= 0) return decay()
        synchronized(lock) {
            fillWindowed(samples, count)
            fftInPlace(fftRe, fftIm)
            val rawBars = mapToBands(sampleRate)
            for (i in 0 until barCount) {
                val target = rawBars[i]
                val prev = smoothed[i]
                val alpha = if (target > prev) ATTACK_ALPHA else RELEASE_ALPHA
                smoothed[i] = (prev + (target - prev) * alpha).coerceIn(0f, 1f)
            }
            return smoothed.toList()
        }
    }

    /** Convenience overload for little-endian 16-bit PCM byte arrays. */
    fun processPcm16Bytes(
        bytes: ByteArray,
        offset: Int = 0,
        length: Int = bytes.size - offset,
        sampleRate: Int = SpeechAudioFormat.SAMPLE_RATE,
    ): List<Float> {
        val sampleCount = (length / 2).coerceAtMost(FFT_SIZE)
        if (sampleCount <= 0) return decay()
        val shorts = ShortArray(sampleCount)
        // Take the most recent FFT_SIZE samples so latency matches the audio tail.
        val byteStart = offset + (length - sampleCount * 2).coerceAtLeast(0)
        for (i in 0 until sampleCount) {
            val lo = bytes[byteStart + i * 2].toInt() and 0xFF
            val hi = bytes[byteStart + i * 2 + 1].toInt()
            shorts[i] = ((hi shl 8) or lo).toShort()
        }
        return processPcm16(shorts, sampleCount, sampleRate)
    }

    /** Smoothly relaxes every bar toward zero during mute or silence. */
    fun decay(): List<Float> = synchronized(lock) {
        for (i in 0 until barCount) {
            val next = smoothed[i] * IDLE_DECAY
            smoothed[i] = if (next < 0.01f) 0f else next
        }
        smoothed.toList()
    }

    fun reset(): List<Float> = synchronized(lock) {
        smoothed.fill(0f)
        smoothed.toList()
    }

    private fun fillWindowed(samples: ShortArray, count: Int) {
        val start = (count - FFT_SIZE).coerceAtLeast(0)
        val take = minOf(count, FFT_SIZE)
        val pad = FFT_SIZE - take
        for (i in 0 until pad) {
            fftRe[i] = 0f
            fftIm[i] = 0f
        }
        for (i in 0 until take) {
            val idx = pad + i
            fftRe[idx] = (samples[start + i] / 32768f) * HANN_WINDOW[idx]
            fftIm[idx] = 0f
        }
    }

    private fun mapToBands(sampleRate: Int): FloatArray {
        val bars = FloatArray(barCount)
        val nyquistBins = FFT_SIZE / 2
        val hzPerBin = sampleRate.toFloat() / FFT_SIZE
        // Log-spaced speech bands between 120 Hz and 3800 Hz, arranged symmetrically around the
        // center bar so speech energy naturally swells from the middle outward.
        val edgesHz = FloatArray(barCount + 1)
        val logMin = ln(120.0)
        val logMax = ln(3800.0)
        for (i in 0..barCount) {
            edgesHz[i] = kotlin.math.exp(logMin + (logMax - logMin) * i / barCount).toFloat()
        }
        val raw = FloatArray(barCount)
        for (band in 0 until barCount) {
            val binStart = (edgesHz[band] / hzPerBin).toInt().coerceIn(1, nyquistBins - 1)
            val binEnd = (edgesHz[band + 1] / hzPerBin).toInt().coerceIn(binStart + 1, nyquistBins)
            var energy = 0f
            for (b in binStart until binEnd) {
                val re = fftRe[b]
                val im = fftIm[b]
                energy += re * re + im * im
            }
            val rms = sqrt(energy / (binEnd - binStart).coerceAtLeast(1)) / (FFT_SIZE / 2f)
            val db = if (rms <= 1e-6f) -65f else (20.0 * log10(rms.toDouble())).toFloat()
            raw[band] = ((db + 54f) / 42f).coerceIn(0f, 1f)
        }
        // Place the strongest speech formant bands toward the center for a balanced capsule look.
        val order = symmetricOrder(barCount)
        for (i in 0 until barCount) {
            bars[i] = raw[order[i]]
        }
        return bars
    }

    companion object {
        const val DEFAULT_BAR_COUNT = 7
        private const val FFT_SIZE = 128
        private const val ATTACK_ALPHA = 0.58f
        private const val RELEASE_ALPHA = 0.24f
        private const val IDLE_DECAY = 0.72f

        private val HANN_WINDOW = FloatArray(FFT_SIZE) { i ->
            (0.5 - 0.5 * cos(2.0 * PI * i / FFT_SIZE)).toFloat()
        }

        private val COS_TABLE = FloatArray(FFT_SIZE / 2) { i ->
            cos(-2.0 * PI * i / FFT_SIZE).toFloat()
        }
        private val SIN_TABLE = FloatArray(FFT_SIZE / 2) { i ->
            sin(-2.0 * PI * i / FFT_SIZE).toFloat()
        }

        private fun symmetricOrder(n: Int): IntArray {
            val out = IntArray(n)
            val center = n / 2
            var left = center - 1
            var right = center + 1
            out[center] = 0
            var band = 1
            while (band < n) {
                if (left >= 0 && band < n) out[left--] = band++
                if (right < n && band < n) out[right++] = band++
            }
            return out
        }

        private fun fftInPlace(re: FloatArray, im: FloatArray) {
            val n = re.size
            var j = 0
            for (i in 1 until n) {
                var bit = n shr 1
                while (j and bit != 0) {
                    j = j xor bit
                    bit = bit shr 1
                }
                j = j xor bit
                if (i < j) {
                    val tr = re[i]; re[i] = re[j]; re[j] = tr
                    val ti = im[i]; im[i] = im[j]; im[j] = ti
                }
            }
            var len = 2
            while (len <= n) {
                val half = len shr 1
                val step = n / len
                var i = 0
                while (i < n) {
                    var k = 0
                    var twiddle = 0
                    while (k < half) {
                        val wr = COS_TABLE[twiddle]
                        val wi = SIN_TABLE[twiddle]
                        val ur = re[i + k]
                        val ui = im[i + k]
                        val vr = re[i + k + half] * wr - im[i + k + half] * wi
                        val vi = re[i + k + half] * wi + im[i + k + half] * wr
                        re[i + k] = ur + vr
                        im[i + k] = ui + vi
                        re[i + k + half] = ur - vr
                        im[i + k + half] = ui - vi
                        k++
                        twiddle += step
                    }
                    i += len
                }
                len = len shl 1
            }
        }

        /**
         * Synthesizes a soft, short two-note thinking chime (~140 ms at 24 kHz) played if the LLM
         * takes longer than 1.2 s to emit its first token during a live voice call.
         */
        fun generateThinkingChimePcm16(sampleRate: Int = 24_000): ByteArray {
            val totalSamples = (sampleRate * 140) / 1000
            val out = ByteArray(totalSamples * 2)
            val f1 = 523.25 // C5
            val f2 = 659.25 // E5
            val amplitude = 0.085
            for (i in 0 until totalSamples) {
                val t = i.toDouble() / sampleRate
                val progress = i.toDouble() / totalSamples
                val env = sin(PI * progress) * sin(PI * progress)
                val tone = if (progress < 0.48) {
                    sin(2.0 * PI * f1 * t)
                } else {
                    0.45 * sin(2.0 * PI * f1 * t) + 0.55 * sin(2.0 * PI * f2 * t)
                }
                val sample = (tone * env * amplitude * 32767.0).toInt().coerceIn(-32768, 32767)
                out[i * 2] = (sample and 0xFF).toByte()
                out[i * 2 + 1] = ((sample ushr 8) and 0xFF).toByte()
            }
            return out
        }
    }
}
