package app.localslide.core

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import java.io.File
import java.nio.FloatBuffer
import kotlin.math.log10
import kotlin.test.Test
import kotlin.test.assertTrue

/** The phone watermark must be the one Resemble's own detector finds; run tools/check_watermark.py on the output. */
class WatermarkTest {
    private val model = File("../app/src/main/assets/perth_encoder.onnx")

    private fun snr(a: FloatArray, b: FloatArray): Double {
        var s = 0.0; var n = 0.0
        for (i in 0 until minOf(a.size, b.size)) { s += a[i] * a[i].toDouble(); val d = a[i] - b[i]; n += d * d.toDouble() }
        return 10 * log10(s / n)
    }

    @Test fun stftRoundTripIsTransparent() {
        val a = Audio.load(File(javaClass.getResource("/sig.wav")!!.toURI()))
        val x = Audio.resample(a, 24000, Watermark.SR)
        val (m, p, t) = Watermark.analyse(x)
        val y = Watermark.synthesise(m, p, t)
        val r = snr(x, y); println("round trip SNR %.1f dB".format(r))
        assertTrue(r > 60)
    }

    @Test fun marksAudio() {
        val env = OrtEnvironment.getEnvironment()
        env.createSession(model.path).use { s ->
            val enc = Watermark.Encoder { mag, frames ->
                OnnxTensor.createTensor(env, FloatBuffer.wrap(mag), longArrayOf(1, Watermark.BINS.toLong(), frames.toLong())).use { inp ->
                    s.run(mapOf("magspec" to inp)).use { r -> val o = r[0] as OnnxTensor; FloatArray(mag.size).also { o.floatBuffer.get(it) } }
                }
            }
            val a = Audio.load(File(javaClass.getResource("/sig.wav")!!.toURI()))
            val t0 = System.nanoTime(); val w = Watermark.apply(a, 24000, enc); val ms = (System.nanoTime() - t0) / 1e6
            val q = snr(a, w); println("watermark: %.0f ms for %.1f s of audio, SNR %.1f dB".format(ms, a.size / 24000.0, q))
            assertTrue(q > 15, "watermark should be quiet")
            Audio.save(File("build/watermarked.wav"), w)
        }
    }
}
