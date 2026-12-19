package app.localslide.engine

import android.app.ActivityManager
import android.content.Context
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import app.localslide.core.*
import com.k2fsa.sherpa.onnx.*
import java.io.File
import java.nio.ByteOrder

/** The phone's side of LocalSlide: media codecs, sherpa-onnx helpers, and the native voice and writing models. */
class AndroidPlatform(private val ctx: Context) : Platform {
    override val name = "Android"
    override val ramGb: Double? get() {
        val m = ActivityManager.MemoryInfo(); (ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(m)
        return Math.round(m.totalMem / 1e8) / 10.0
    }
    /** Model threads go on the performance cores only: on big.LITTLE phones the slow cores hold every step back. */
    private val threads by lazy { performanceCores() }

    private fun performanceCores(): Int {
        val n = Runtime.getRuntime().availableProcessors()
        val freqs = (0 until n).mapNotNull { File("/sys/devices/system/cpu/cpu$it/cpufreq/cpuinfo_max_freq").takeIf { f -> f.canRead() }?.readText()?.trim()?.toLongOrNull() }
        if (freqs.size != n || freqs.isEmpty()) return (n / 2).coerceIn(2, 4)
        val top = freqs.max()
        return freqs.count { it >= top * 0.75 }.coerceIn(2, 6)
    }

    // ---------- media ----------

    override fun decode(file: File, sr: Int): FloatArray {
        val ex = MediaExtractor()
        try {
            ex.setDataSource(file.path)
            val track = (0 until ex.trackCount).firstOrNull { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true }
                ?: throw UserError("This file has no sound in it.")
            ex.selectTrack(track)
            val fmt = ex.getTrackFormat(track)
            val codec = MediaCodec.createDecoderByType(fmt.getString(MediaFormat.KEY_MIME)!!)
            codec.configure(fmt, null, null, 0); codec.start()
            var rate = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE); var ch = fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            var pcmFloat = false
            val out = java.io.ByteArrayOutputStream(); val info = MediaCodec.BufferInfo(); var inDone = false
            try {
                while (true) {
                    if (!inDone) {
                        val i = codec.dequeueInputBuffer(10000)
                        if (i >= 0) {
                            val buf = codec.getInputBuffer(i)!!; val n = ex.readSampleData(buf, 0)
                            if (n < 0) { codec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inDone = true }
                            else { codec.queueInputBuffer(i, 0, n, ex.sampleTime, 0); ex.advance() }
                        }
                    }
                    val o = codec.dequeueOutputBuffer(info, 10000)
                    if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        val f = codec.outputFormat; rate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE); ch = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        pcmFloat = f.containsKey(MediaFormat.KEY_PCM_ENCODING) && f.getInteger(MediaFormat.KEY_PCM_ENCODING) == android.media.AudioFormat.ENCODING_PCM_FLOAT
                    } else if (o >= 0) {
                        val b = codec.getOutputBuffer(o)!!; val arr = ByteArray(info.size); b.position(info.offset); b.get(arr); out.write(arr)
                        codec.releaseOutputBuffer(o, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                    }
                }
            } finally { codec.stop(); codec.release() }
            val bb = java.nio.ByteBuffer.wrap(out.toByteArray()).order(ByteOrder.nativeOrder())
            val frames = if (pcmFloat) bb.remaining() / 4 / ch else bb.remaining() / 2 / ch
            val mono = FloatArray(frames)
            for (k in 0 until frames) {
                var s = 0f
                for (c in 0 until ch) s += if (pcmFloat) bb.getFloat((k * ch + c) * 4) else bb.getShort((k * ch + c) * 2) / 32768f
                mono[k] = s / ch
            }
            return Audio.resample(mono, rate, sr)
        } finally { ex.release() }
    }

    override fun encodeM4a(a: FloatArray, sr: Int, out: File) {
        val rate = 48000; val pcm = Audio.resample(a, sr, rate)
        val fmt = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, rate, 1)
        fmt.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
        fmt.setInteger(MediaFormat.KEY_BIT_RATE, 160_000); fmt.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384)
        val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        codec.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE); codec.start()
        val tmp = File(out.parentFile, out.name + ".tmp")
        val mux = MediaMuxer(tmp.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        var track = -1; var pos = 0; val info = MediaCodec.BufferInfo(); var inDone = false
        try {
            while (true) {
                if (!inDone) {
                    val i = codec.dequeueInputBuffer(10000)
                    if (i >= 0) {
                        val buf = codec.getInputBuffer(i)!!.order(ByteOrder.LITTLE_ENDIAN); buf.clear()
                        val n = minOf(buf.capacity() / 2, pcm.size - pos)
                        for (k in 0 until n) buf.putShort((pcm[pos + k].coerceIn(-1f, 1f) * 32767).toInt().toShort())
                        val ptsUs = pos * 1_000_000L / rate; pos += n
                        if (n == 0) { codec.queueInputBuffer(i, 0, 0, ptsUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inDone = true }
                        else codec.queueInputBuffer(i, 0, n * 2, ptsUs, 0)
                    }
                }
                val o = codec.dequeueOutputBuffer(info, 10000)
                if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) { track = mux.addTrack(codec.outputFormat); mux.start() }
                else if (o >= 0) {
                    if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) info.size = 0
                    if (info.size > 0 && track >= 0) mux.writeSampleData(track, codec.getOutputBuffer(o)!!, info)
                    codec.releaseOutputBuffer(o, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                }
            }
        } finally {
            codec.stop(); codec.release()
            try { if (track >= 0) mux.stop() } catch (_: Exception) {}
            mux.release()
        }
        if (!tmp.renameTo(out)) throw UserError("Could not save the narration clip.")
    }

    // ---------- helper models (kept loaded between calls, freed before big models load) ----------

    private var denoiser: Pair<String, OfflineSpeechDenoiser>? = null
    private var speaker: Pair<String, SpeakerEmbeddingExtractor>? = null
    private var asr: Pair<String, OfflineRecognizer>? = null

    @Synchronized override fun denoise(a48k: FloatArray, limitDb: Float, model: File): FloatArray? {
        val key = "${model.path}@$limitDb"
        if (denoiser?.first != key) {
            denoiser?.second?.release()
            val cfg = OfflineSpeechDenoiserConfig(model = OfflineSpeechDenoiserModelConfig(
                dpdfnet = OfflineSpeechDenoiserDpdfNetModelConfig(model = model.path, attenuationLimitDb = limitDb), numThreads = minOf(threads, 4)))
            denoiser = key to OfflineSpeechDenoiser(null, cfg)
        }
        val r = denoiser!!.second.run(a48k, Denoise.SR)
        return Audio.resample(r.samples, r.sampleRate, Denoise.SR)
    }

    @Synchronized override fun embed(a16k: FloatArray, model: File): FloatArray? {
        if (speaker?.first != model.path) {
            speaker?.second?.release()
            speaker = model.path to SpeakerEmbeddingExtractor(null, SpeakerEmbeddingExtractorConfig(model = model.path, numThreads = minOf(threads, 4)))
        }
        val ex = speaker!!.second; val s = ex.createStream()
        try {
            s.acceptWaveform(a16k, 16000); s.inputFinished()
            if (!ex.isReady(s)) return null
            val e = ex.compute(s); val n = Math.sqrt(e.sumOf { it.toDouble() * it }).toFloat()
            return FloatArray(e.size) { e[it] / maxOf(n, 1e-9f) }
        } finally { s.release() }
    }

    @Synchronized override fun transcribe(a16k: FloatArray, modelDir: File): String {
        if (asr?.first != modelDir.path) {
            asr?.second?.release()
            val cfg = OfflineRecognizerConfig(modelConfig = OfflineModelConfig(
                whisper = OfflineWhisperModelConfig(encoder = File(modelDir, "base.en-encoder.int8.onnx").path,
                    decoder = File(modelDir, "base.en-decoder.int8.onnx").path, language = "en", task = "transcribe"),
                tokens = File(modelDir, "base.en-tokens.txt").path, numThreads = threads, modelType = "whisper"))
            asr = modelDir.path to OfflineRecognizer(null, cfg)
        }
        // Whisper reads 30 s at a time; longer audio is split at quiet points.
        val out = StringBuilder(); var at = 0; val win = 16000 * 28
        while (at < a16k.size) {
            var end = minOf(a16k.size, at + win)
            if (end < a16k.size) {
                var best = end; var low = Double.MAX_VALUE
                var k = end - 16000 * 3
                while (k < end - 1600) { var e = 0.0; for (j in k until k + 1600) e += a16k[j] * a16k[j]; if (e < low) { low = e; best = k + 800 }; k += 800 }
                end = best
            }
            val s = asr!!.second.createStream()
            try { s.acceptWaveform(a16k.copyOfRange(at, end), 16000); asr!!.second.decode(s); out.append(' ').append(asr!!.second.getResult(s).text.trim()) }
            finally { s.release() }
            at = end
        }
        return out.toString().trim()
    }

    /** Small (9 MB) and needed for every clip, so it stays loaded. */
    private val wm by lazy { Native.wmOpen(ctx.assets.open("perth_encoder.onnx").use { it.readBytes() }, minOf(threads, 4)) }

    override fun watermarkEncoder() = app.localslide.core.Watermark.Encoder { mag, frames ->
        Native.wmRun(wm, mag, app.localslide.core.Watermark.BINS, frames)
    }

    @Synchronized override fun releaseHelpers() {
        denoiser?.second?.release(); speaker?.second?.release(); asr?.second?.release()
        denoiser = null; speaker = null; asr = null
    }

    // ---------- big models ----------

    override fun voiceEngine(modelDir: File, variant: String): VoiceEngine {
        val o = File(modelDir, "onnx")
        val dec = if (File(o, "conditional_decoder_fp16.onnx").exists()) "conditional_decoder_fp16.onnx" else "conditional_decoder.onnx"
        return TurboVoice(Gpt2Tokenizer(File(modelDir, "tokenizer.json")),
            Native.ttsOpen(File(o, "speech_encoder_q4.onnx").path, File(o, "embed_tokens_q4.onnx").path, File(o, "language_model_q4.onnx").path, File(o, dec).path, threads))
    }

    override fun writerEngine(gguf: File): WriterEngine {
        Native.llmInit(ctx.applicationInfo.nativeLibraryDir)
        return NativeWriter(Native.llmOpen(gguf.path, 6144, threads))
    }
}

class TurboVoice(private val tok: Gpt2Tokenizer, private var h: Long) : VoiceEngine {
    override fun setVoice(a24k: FloatArray) = Native.ttsVoice(h, a24k)
    override fun say(text: String, seed: Int): FloatArray = Native.ttsSay(h, tok.encode(text), .8f, .95f, 1.2f, 1000, seed)
    override fun cancel() = Native.ttsCancel(h)
    override fun close() { if (h != 0L) Native.ttsClose(h); h = 0 }
}

class NativeWriter(private var h: Long) : WriterEngine {
    override fun ask(prompt: String, schema: String, maxTokens: Int, temperature: Float, seed: Int): String =
        Native.llmAsk(h, "", prompt, schema, maxTokens, temperature, seed) { !Jobs.cancelled() }
    override fun cancel() = Native.llmCancel(h)
    override fun close() { if (h != 0L) Native.llmClose(h); h = 0 }
}
