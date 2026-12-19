package app.localslide.core

import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/**
 * Resemble AI's PerTh implicit watermark (MIT), the same one the desktop Chatterbox package adds to every clip.
 * The neural encoder runs as ONNX; this is the signal processing around it, a port of
 * perth_net_implicit (torchaudio Spectrogram / InverseSpectrogram, centre padding, Hann window).
 */
object Watermark {
    const val SR = 32000
    private const val N_FFT = 2048
    private const val HOP = 320
    private const val MIN_DB = -180.0          // 20·log10(1e-9)
    private const val RANGE = 195.0            // −MIN_DB + 15 dB headroom
    const val BINS = N_FFT / 2 + 1

    /** Runs the encoder: normalised magnitudes, bins-major [BINS × frames], to the same shape. */
    fun interface Encoder { fun run(mag: FloatArray, frames: Int): FloatArray }

    fun apply(signal: FloatArray, sr: Int, enc: Encoder): FloatArray {
        val x = if (sr == SR) signal else Audio.resample(signal, sr, SR)
        if (x.size < N_FFT) return signal                     // too short to carry a mark
        val (mag, phase, frames) = analyse(x)
        val out = enc.run(mag, frames)
        require(out.size == mag.size) { "Watermark model returned the wrong shape." }
        val y = synthesise(out, phase, frames)
        return if (sr == SR) y else Audio.resample(y, SR, sr)
    }

    private val window = DoubleArray(N_FFT) { 0.5 - 0.5 * cos(2 * PI * it / N_FFT) }   // periodic Hann, as torch

    private fun reflectPad(x: FloatArray, p: Int): DoubleArray {
        val n = x.size
        return DoubleArray(n + 2 * p) { i ->
            var j = i - p
            while (j < 0 || j >= n) { if (j < 0) j = -j; if (j >= n) j = 2 * (n - 1) - j }
            x[j].toDouble()
        }
    }

    internal fun analyse(x: FloatArray): Triple<FloatArray, FloatArray, Int> {
        val pad = reflectPad(x, N_FFT / 2)
        val frames = 1 + x.size / HOP
        val mag = FloatArray(BINS * frames); val ph = FloatArray(BINS * frames)
        val re = DoubleArray(N_FFT); val im = DoubleArray(N_FFT)
        for (t in 0 until frames) {
            val o = t * HOP
            for (k in 0 until N_FFT) { re[k] = pad[o + k] * window[k]; im[k] = 0.0 }
            fft(re, im, false)
            for (f in 0 until BINS) {
                val a = max(hypot(re[f], im[f]), 1e-9)
                mag[f * frames + t] = ((20 * log10(a) - MIN_DB) / RANGE).toFloat()
                ph[f * frames + t] = atan2(im[f], re[f]).toFloat()
            }
        }
        return Triple(mag, ph, frames)
    }

    internal fun synthesise(mag: FloatArray, ph: FloatArray, frames: Int): FloatArray {
        val total = N_FFT + HOP * (frames - 1)
        val acc = DoubleArray(total); val wsum = DoubleArray(total)
        val re = DoubleArray(N_FFT); val im = DoubleArray(N_FFT)
        for (t in 0 until frames) {
            for (f in 0 until BINS) {
                val db = mag[f * frames + t] * RANGE + MIN_DB
                val a = 10.0.pow(min(db / 20, 10.0))
                val p = ph[f * frames + t].toDouble()
                re[f] = a * cos(p); im[f] = a * sin(p)
            }
            im[0] = 0.0; im[BINS - 1] = 0.0                     // irfft ignores these imaginary parts
            for (f in 1 until BINS - 1) { re[N_FFT - f] = re[f]; im[N_FFT - f] = -im[f] }
            fft(re, im, true)
            val o = t * HOP
            for (k in 0 until N_FFT) { acc[o + k] += re[k] * window[k]; wsum[o + k] += window[k] * window[k] }
        }
        val start = N_FFT / 2; val n = HOP * (frames - 1)
        return FloatArray(n) { i -> val j = start + i; (if (wsum[j] > 1e-11) acc[j] / wsum[j] else 0.0).toFloat() }
    }

    /** In-place radix-2 complex FFT; the inverse includes the 1/N scale. */
    private fun fft(re: DoubleArray, im: DoubleArray, inverse: Boolean) {
        val n = re.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }
            j = j xor bit
            if (i < j) { var t = re[i]; re[i] = re[j]; re[j] = t; t = im[i]; im[i] = im[j]; im[j] = t }
        }
        var len = 2
        while (len <= n) {
            val ang = 2 * PI / len * (if (inverse) 1 else -1)
            val wr = cos(ang); val wi = sin(ang)
            var i = 0
            while (i < n) {
                var cr = 1.0; var ci = 0.0
                for (k in 0 until len / 2) {
                    val a = i + k; val b = a + len / 2
                    val xr = re[b] * cr - im[b] * ci; val xi = re[b] * ci + im[b] * cr
                    re[b] = re[a] - xr; im[b] = im[a] - xi; re[a] += xr; im[a] += xi
                    val nr = cr * wr - ci * wi; ci = cr * wi + ci * wr; cr = nr
                }
                i += len
            }
            len = len shl 1
        }
        if (inverse) for (i in 0 until n) { re[i] /= n; im[i] /= n }
    }
}
