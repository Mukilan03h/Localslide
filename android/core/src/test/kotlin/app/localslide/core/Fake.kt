package app.localslide.core

import java.io.File
import kotlin.math.PI
import kotlin.math.sin

/** A stand-in for the phone: WAV in place of AAC, a tone generator in place of the voice model. */
class FakePlatform : Platform {
    override val name = "Test"
    override val ramGb = 8.0
    @Volatile var lastSpoken = ""
    override fun decode(file: File, sr: Int): FloatArray = Audio.readWav(file, sr)
    override fun encodeM4a(a: FloatArray, sr: Int, out: File) = Audio.writeWav(out, a, sr)
    override fun denoise(a48k: FloatArray, limitDb: Float, model: File): FloatArray = a48k
    override fun embed(a16k: FloatArray, model: File): FloatArray? = if (a16k.size < 8000) null else FloatArray(192).also { it[0] = 1f }
    /** What the "listener" hears: the last line spoken by the fake voice, or the consent sentence. */
    @Volatile var heard: String? = null
    override fun transcribe(a16k: FloatArray, modelDir: File): String = heard?.also { heard = null } ?: lastSpoken
    override fun voiceEngine(modelDir: File, variant: String): VoiceEngine = object : VoiceEngine {
        override fun setVoice(a24k: FloatArray) {}
        override fun say(text: String, seed: Int): FloatArray {
            lastSpoken = text
            val n = 24000 * (1 + text.length / 15) / 3
            return FloatArray(n) { (sin(2 * PI * 180 * it / 24000.0) * .3 * sin(PI * it / n)).toFloat() }
        }
        override fun close() {}
    }
    override fun writerEngine(gguf: File): WriterEngine = throw UserError("no local writer in tests")
}

/** Writer that answers the outline and script prompts from the schema alone. */
class FakeWriter : Llm.Writer {
    override fun ask(prompt: String, schema: Map<String, Any?>, maxTokens: Int): Map<String, Any?> {
        val props = schema["properties"].obj()
        if ("narration" in props) return mapOf("narration" to "Hello all! This slide explains one clear idea with an example, and why it matters to you.")
        val n = props["slides"].obj()["minItems"].int()
        return mapOf("title" to "Loops in C++", "slides" to (1..n).map { i ->
            mapOf("title" to "Idea $i", "bullets" to listOf("First point for idea $i", "Second point"),
                "code" to if (i == 2) "#include <iostream>\nint main() {\n  for (int i = 0; i < 3; i++) std::cout << i;\n}" else "")
        })
    }
}

fun testHome(): File {
    val d = File(System.getProperty("java.io.tmpdir"), "ls-test-" + System.nanoTime()); d.mkdirs()
    Home.init(d, FakePlatform())
    for (k in listOf("checker", "listener", "cleaner", "turbo")) { Catalog.path(k).mkdirs(); java.io.File(Catalog.path(k), ".complete").writeText("test") }
    return d
}
