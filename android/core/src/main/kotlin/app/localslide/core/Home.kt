package app.localslide.core

import java.io.File

/** Where everything lives, and what the platform provides. Set once at start-up. */
object Home {
    lateinit var dir: File
    lateinit var platform: Platform
    val models get() = File(dir, "models")
    val voices get() = File(dir, "voices")
    val projects get() = File(dir, "projects")
    val drafts get() = File(dir, "drafts")
    val uploads get() = File(dir, "uploads")
    val compare get() = File(dir, "compare")
    var threads = Runtime.getRuntime().availableProcessors().coerceIn(1, 8)
    const val VERSION = "1.0.0"

    fun init(dir: File, platform: Platform) {
        this.dir = dir; this.platform = platform
        listOf(models, voices, projects, drafts, uploads, compare).forEach { it.mkdirs() }
    }
}

/** Raised for problems the user can act on; the message is shown as-is. */
open class UserError(msg: String) : RuntimeException(msg)
class Cancelled(msg: String = "Cancelled. Finished slides are kept.") : UserError(msg)
class NotFound : RuntimeException("Not found.")

/** Speech model: set a reference voice, then say short text. */
interface VoiceEngine : AutoCloseable {
    fun setVoice(a24k: FloatArray)
    fun say(text: String, seed: Int): FloatArray   // 24 kHz
    fun cancel() {}
}

/** Local writing model. Returns the raw text the model produced. */
interface WriterEngine : AutoCloseable {
    fun ask(prompt: String, schema: String, maxTokens: Int, temperature: Float, seed: Int): String
    fun cancel() {}
}

/** Everything that needs native code or the phone's media stack. */
interface Platform {
    val name: String                                       // shown as the operating system
    val ramGb: Double?
    /** Decode any audio file to mono float at `sr`. */
    fun decode(file: File, sr: Int = 24000): FloatArray
    /** Encode mono float audio to AAC in an .m4a file. */
    fun encodeM4a(a: FloatArray, sr: Int, out: File)
    /** Noise removal (DPDFNet) at 48 kHz; null when unavailable. */
    fun denoise(a48k: FloatArray, limitDb: Float, model: File): FloatArray?
    /** Normalised speaker embedding from 16 kHz audio; null when too short. */
    fun embed(a16k: FloatArray, model: File): FloatArray?
    /** English speech to text from 16 kHz audio. */
    fun transcribe(a16k: FloatArray, modelDir: File): String
    fun voiceEngine(modelDir: File, variant: String): VoiceEngine
    fun writerEngine(gguf: File): WriterEngine
    /** PerTh watermark encoder, added to every generated clip as the desktop voice model does. */
    fun watermarkEncoder(): Watermark.Encoder? = null
    /** Free cached helper models (speaker checker, listener, cleaner). */
    fun releaseHelpers() {}
}
