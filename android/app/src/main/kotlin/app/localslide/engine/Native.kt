package app.localslide.engine

/** JNI entry points in liblocalslide.so (see app/src/main/cpp/jni.cpp). */
object Native {
    init { System.loadLibrary("localslide") }

    @JvmStatic external fun ttsOpen(encoder: String, embed: String, lm: String, decoder: String, threads: Int): Long
    @JvmStatic external fun ttsVoice(h: Long, audio24k: FloatArray)
    @JvmStatic external fun ttsSay(h: Long, ids: LongArray, temperature: Float, topP: Float, penalty: Float, maxTokens: Int, seed: Int): FloatArray
    @JvmStatic external fun ttsCancel(h: Long)
    @JvmStatic external fun ttsClose(h: Long)

    @JvmStatic external fun llmInit(libDir: String)
    @JvmStatic external fun llmOpen(path: String, ctx: Int, threads: Int): Long
    @JvmStatic external fun llmAsk(h: Long, system: String, user: String, schema: String, maxTokens: Int, temperature: Float, seed: Int, progress: Progress?): String
    @JvmStatic external fun llmCancel(h: Long)
    @JvmStatic external fun llmClose(h: Long)

    @JvmStatic external fun wmOpen(model: ByteArray, threads: Int): Long
    @JvmStatic external fun wmRun(h: Long, mag: FloatArray, bins: Int, frames: Int): FloatArray
    @JvmStatic external fun wmClose(h: Long)

    fun interface Progress { fun piece(text: String): Boolean }
}
