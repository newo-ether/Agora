package com.newoether.agora.speech

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Pure-Kotlin Whisper log-mel spectrogram extractor matching Pipecat's Smart Turn v3.2 reference
 * pipeline (`WhisperFeatureExtractor(chunk_length=8)` with `do_normalize=True`).
 *
 * Pipeline:
 * 1. Truncate to the last 8 s (128,000 samples at 16 kHz) or zero-pad at the beginning.
 * 2. Zero-mean unit-variance normalize (`eps = 1e-7`).
 * 3. Reflect-pad by `N_FFT / 2 = 200`, apply periodic Hann window (`N_FFT = 400`, `HOP = 160`),
 *    and compute 400-point power spectrum via a mixed-radix 16x25 FFT.
 * 4. Project 201 frequency bins onto 80 Slaney-normalized Mel bands (`0..8000 Hz`).
 * 5. Compute `log10(max(x, 1e-10))`, drop the trailing frame to obtain `(80, 800)`, clamp to
 *    `max - 8.0`, and scale `(x + 4.0) / 4.0`.
 */
internal object WhisperFeatureExtractor {
    const val SAMPLE_RATE = 16_000
    const val CHUNK_SECONDS = 8
    const val MAX_SAMPLES = SAMPLE_RATE * CHUNK_SECONDS // 128,000
    const val N_FFT = 400
    const val HOP_LENGTH = 160
    const val N_MELS = 80
    const val N_FRAMES = MAX_SAMPLES / HOP_LENGTH // 800
    private const val HALF_FFT = N_FFT / 2 // 200
    private const val N_FREQ_BINS = HALF_FFT + 1 // 201
    private const val NORM_EPS = 1e-7
    private const val LOG_FLOOR = 1e-10f

    // Periodic Hann window of length 400: 0.5 * (1 - cos(2*pi*n / N_FFT))
    private val hannWindow = FloatArray(N_FFT) { n ->
        (0.5 - 0.5 * cos(2.0 * PI * n / N_FFT)).toFloat()
    }

    // Slaney Mel filterbank [N_MELS][N_FREQ_BINS] stored row-major plus compact non-zero bin spans
    // so matrix multiplication skips all zero entries (~10x speedup).
    private val melFilters: Array<FloatArray>
    private val melBinStart = IntArray(N_MELS)
    private val melBinEnd = IntArray(N_MELS)

    // Precomputed twiddle tables for 16x25 mixed-radix Cooley-Tukey DFT of size 400.
    // Index decomposition: n = 16 * n2 + n1 (n1 in 0..15, n2 in 0..24)
    // Output decomposition: k = 25 * k1 + k2 (k1 in 0..15, k2 in 0..24)
    private val dft25Cos = Array(25) { k -> FloatArray(25) { n -> cos(-2.0 * PI * k * n / 25.0).toFloat() } }
    private val dft25Sin = Array(25) { k -> FloatArray(25) { n -> sin(-2.0 * PI * k * n / 25.0).toFloat() } }
    private val twiddle400Cos = Array(16) { n1 -> FloatArray(25) { k2 -> cos(-2.0 * PI * n1 * k2 / 400.0).toFloat() } }
    private val twiddle400Sin = Array(16) { n1 -> FloatArray(25) { k2 -> sin(-2.0 * PI * n1 * k2 / 400.0).toFloat() } }
    private val fft16Cos = FloatArray(8) { i -> cos(-2.0 * PI * i / 16.0).toFloat() }
    private val fft16Sin = FloatArray(8) { i -> sin(-2.0 * PI * i / 16.0).toFloat() }

    init {
        melFilters = buildSlaneyMelFilters()
        for (m in 0 until N_MELS) {
            val row = melFilters[m]
            var start = N_FREQ_BINS
            var end = 0
            for (b in 0 until N_FREQ_BINS) {
                if (row[b] != 0f) {
                    if (b < start) start = b
                    if (b + 1 > end) end = b + 1
                }
            }
            melBinStart[m] = start.coerceAtMost(N_FREQ_BINS)
            melBinEnd[m] = end
        }
    }

    /**
     * Extracts Whisper log-mel features laid out in C-order `[N_MELS, N_FRAMES]` (length 64,000),
     * ready to wrap as an ONNX tensor of shape `[1, 80, 800]`.
     */
    fun extract(samples16k: FloatArray, doNormalize: Boolean = true): FloatArray {
        val prepared = prepareAudio(samples16k, doNormalize)
        val features = FloatArray(N_MELS * N_FRAMES)
        val frame = FloatArray(N_FFT)
        val power = FloatArray(N_FREQ_BINS)
        val scratch = Dft400Scratch()

        var maxLogMel = Float.NEGATIVE_INFINITY
        for (t in 0 until N_FRAMES) {
            val center = t * HOP_LENGTH
            for (i in 0 until N_FFT) {
                val idx = reflectIndex(center - HALF_FFT + i, MAX_SAMPLES)
                frame[i] = prepared[idx] * hannWindow[i]
            }
            powerSpectrum400(frame, power, scratch)
            for (m in 0 until N_MELS) {
                val row = melFilters[m]
                var acc = 0f
                val start = melBinStart[m]
                val end = melBinEnd[m]
                for (b in start until end) {
                    acc += row[b] * power[b]
                }
                val logVal = log10(max(acc, LOG_FLOOR).toDouble()).toFloat()
                if (logVal > maxLogMel) maxLogMel = logVal
                features[m * N_FRAMES + t] = logVal
            }
        }

        val floor = maxLogMel - 8.0f
        for (i in features.indices) {
            val clamped = max(features[i], floor)
            features[i] = (clamped + 4.0f) / 4.0f
        }
        return features
    }

    /** Keeps the last 8 s or left-pads with zeros, then applies zero-mean unit-variance scaling. */
    internal fun prepareAudio(samples16k: FloatArray, doNormalize: Boolean = true): FloatArray {
        val out = FloatArray(MAX_SAMPLES)
        if (samples16k.size >= MAX_SAMPLES) {
            samples16k.copyInto(out, destinationOffset = 0, startIndex = samples16k.size - MAX_SAMPLES)
        } else if (samples16k.isNotEmpty()) {
            samples16k.copyInto(out, destinationOffset = MAX_SAMPLES - samples16k.size, startIndex = 0)
        }
        if (!doNormalize) return out
        var sum = 0.0
        for (v in out) sum += v
        val mean = sum / MAX_SAMPLES
        var varSum = 0.0
        for (v in out) {
            val d = v - mean
            varSum += d * d
        }
        val invStd = (1.0 / sqrt(varSum / MAX_SAMPLES + NORM_EPS)).toFloat()
        val meanF = mean.toFloat()
        for (i in out.indices) {
            out[i] = (out[i] - meanF) * invStd
        }
        return out
    }

    private fun reflectIndex(idx: Int, length: Int): Int {
        var i = idx
        while (i < 0 || i >= length) {
            if (i < 0) i = -i
            if (i >= length) i = 2 * length - 2 - i
        }
        return i
    }

    /** Exact 400-point real-input power spectrum `|DFT(x)[k]|^2` for `k in 0..200`. */
    internal fun powerSpectrum400(frame: FloatArray, outPower: FloatArray, scratch: Dft400Scratch) {
        val stageRe = scratch.stageRe
        val stageIm = scratch.stageIm
        val fft16Re = scratch.fft16Re
        val fft16Im = scratch.fft16Im

        // Step 1: 16 independent 25-point real-input DFTs along n2 = 0..24.
        for (n1 in 0 until 16) {
            val base = n1 * 25
            for (k2 in 0 until 25) {
                val cRow = dft25Cos[k2]
                val sRow = dft25Sin[k2]
                var re = 0f
                var im = 0f
                for (n2 in 0 until 25) {
                    val x = frame[16 * n2 + n1]
                    re += x * cRow[n2]
                    im += x * sRow[n2]
                }
                // Multiply by twiddle W_400^(n1 * k2).
                val wr = twiddle400Cos[n1][k2]
                val wi = twiddle400Sin[n1][k2]
                stageRe[base + k2] = re * wr - im * wi
                stageIm[base + k2] = re * wi + im * wr
            }
        }

        // Step 2: 25 independent 16-point radix-2 FFTs along n1 = 0..15 -> k = 25 * k1 + k2.
        for (k2 in 0 until 25) {
            for (n1 in 0 until 16) {
                val src = n1 * 25 + k2
                fft16Re[n1] = stageRe[src]
                fft16Im[n1] = stageIm[src]
            }
            fft16InPlace(fft16Re, fft16Im)
            for (k1 in 0 until 16) {
                val k = 25 * k1 + k2
                if (k <= HALF_FFT) {
                    val re = fft16Re[k1]
                    val im = fft16Im[k1]
                    outPower[k] = re * re + im * im
                }
            }
        }
    }

    private fun fft16InPlace(re: FloatArray, im: FloatArray) {
        // Bit-reversal permutation for N = 16.
        var j = 0
        for (i in 1 until 16) {
            var bit = 8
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
        while (len <= 16) {
            val half = len shr 1
            val step = 16 / len
            var i = 0
            while (i < 16) {
                var k = 0
                var tw = 0
                while (k < half) {
                    val wr = fft16Cos[tw]
                    val wi = fft16Sin[tw]
                    val ur = re[i + k]
                    val ui = im[i + k]
                    val vr = re[i + k + half] * wr - im[i + k + half] * wi
                    val vi = re[i + k + half] * wi + im[i + k + half] * wr
                    re[i + k] = ur + vr
                    im[i + k] = ui + vi
                    re[i + k + half] = ur - vr
                    im[i + k + half] = ui - vi
                    k++
                    tw += step
                }
                i += len
            }
            len = len shl 1
        }
    }

    private fun buildSlaneyMelFilters(): Array<FloatArray> {
        val fMin = 0.0
        val fMax = SAMPLE_RATE / 2.0
        val melMin = hzToMelSlaney(fMin)
        val melMax = hzToMelSlaney(fMax)
        val melPoints = DoubleArray(N_MELS + 2) { i ->
            melMin + (melMax - melMin) * i / (N_MELS + 1)
        }
        val hzPoints = DoubleArray(N_MELS + 2) { i -> melToHzSlaney(melPoints[i]) }
        val fftFreqs = DoubleArray(N_FREQ_BINS) { b -> fMax * b / HALF_FFT }

        return Array(N_MELS) { m ->
            val left = hzPoints[m]
            val center = hzPoints[m + 1]
            val right = hzPoints[m + 2]
            val enorm = 2.0 / (right - left)
            FloatArray(N_FREQ_BINS) { b ->
                val f = fftFreqs[b]
                val lower = (f - left) / (center - left)
                val upper = (right - f) / (right - center)
                val w = max(0.0, minOf(lower, upper)) * enorm
                w.toFloat()
            }
        }
    }

    private fun hzToMelSlaney(hz: Double): Double {
        val fSp = 200.0 / 3.0
        val minLogHz = 1000.0
        val minLogMel = minLogHz / fSp // 15.0
        val logStep = ln(6.4) / 27.0
        return if (hz < minLogHz) {
            hz / fSp
        } else {
            minLogMel + ln(hz / minLogHz) / logStep
        }
    }

    private fun melToHzSlaney(mel: Double): Double {
        val fSp = 200.0 / 3.0
        val minLogHz = 1000.0
        val minLogMel = minLogHz / fSp
        val logStep = ln(6.4) / 27.0
        return if (mel < minLogMel) {
            mel * fSp
        } else {
            minLogHz * exp((mel - minLogMel) * logStep)
        }
    }

    internal class Dft400Scratch {
        val stageRe = FloatArray(N_FFT)
        val stageIm = FloatArray(N_FFT)
        val fft16Re = FloatArray(16)
        val fft16Im = FloatArray(16)
    }
}
