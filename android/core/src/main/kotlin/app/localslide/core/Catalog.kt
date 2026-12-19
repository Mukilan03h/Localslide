package app.localslide.core

import java.io.File
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/** Downloadable models for the phone. Every file is pinned to one revision and checked by size (and SHA-256 when known). */
object Catalog {
    class F(val path: String, val size: Long, val sha256: String? = null)
    class Model(val key: String, val kind: String, val label: String, val repo: String, val rev: String, val files: List<F>, val licence: String)

    private const val CB = "ResembleAI/chatterbox-turbo-ONNX"
    private const val CBREV = "d21799bd0354adb85e348b8a0442a8405110a2cf"
    private val cbCommon = listOf(
        F("onnx/speech_encoder_q4.onnx", 1200346, "37956c20b67bed85a0da4bc83509d67b5969a1b257d1c546516a5236a17ad71e"),
        F("onnx/speech_encoder_q4.onnx_data", 229560112, "58956db217c6443e49c91bdd54d7cf76b4a243f225c748b7bf746459fc27bc7d"),
        F("onnx/embed_tokens_q4.onnx", 2844, "fd6ba1d22902e8f539d3dd6d7c1c44b98ebb4c84ebbb5e47fcb826ddcf667561"),
        F("onnx/embed_tokens_q4.onnx_data", 37286384, "f54a51e234b509b64c3a03bb79e1149fba7e2eba6c2d9c222f18883379e1f5d8"),
        F("onnx/language_model_q4.onnx", 274572, "b39d03d3f8b943b9e60c6fce3fb41191dbc1df4589f913291db1e214eef669b1"),
        F("onnx/language_model_q4.onnx_data", 204456572, "2c029dc0acf48752473d8c74c72b5ceaaad76b9886fe106eaf2022142d5b5d5e"),
        F("tokenizer.json", 3562272),
    )

    val CATALOG: LinkedHashMap<String, Model> = linkedMapOf(
        "turbo" to Model("turbo", "voice", "Chatterbox Turbo (phone, 0.9 GB)", CB, CBREV, cbCommon + listOf(
            F("onnx/conditional_decoder_fp16.onnx", 2104016, "cbdc0281548eb90a02fa2430647237df63fa0cb695e42b91c10b860b9b6d2230"),
            F("onnx/conditional_decoder_fp16.onnx_data", 384019328, "c6c3e79e6ff86bc41f77381a3d67b8edaa16b13e43a2700ca8159d0894bd594a")), "MIT"),
        "turbo_hq" to Model("turbo_hq", "voice", "Chatterbox Turbo (full-precision decoder, 1.2 GB, closest voice)", CB, CBREV, cbCommon + listOf(
            F("onnx/conditional_decoder.onnx", 1889468, "8c43f3a1d0ddb1a86e226a244d7cda5396c67f5c6412789c23900c646e3ffc50"),
            F("onnx/conditional_decoder.onnx_data", 768593792, "05f162a519f3e9abaf0b7337ae037f4af8b2b30c4455d39b2c61ed3a9b2b5476")), "MIT"),
        "gemma" to Model("gemma", "writer", "Gemma 4 E2B (recommended: phone-class, most accurate)", "unsloth/gemma-4-E2B-it-GGUF",
            "0314792d7f1f7e229411f620751375812bb9faf2", listOf(F("gemma-4-E2B-it-Q4_K_M.gguf", -1)), "Apache-2.0"),
        "qwen" to Model("qwen", "writer", "Qwen3.5 2B (lighter, less accurate)", "unsloth/Qwen3.5-2B-GGUF",
            "f6d5376be1edb4d416d56da11e5397a961aca8ae", listOf(F("Qwen3.5-2B-Q4_K_M.gguf", -1)), "Apache-2.0"),
        "checker" to Model("checker", "required", "Voice match checker", "csukuangfj/speaker-embedding-models",
            "7829dca2f727a909e19d85983779c16db91a8f98", listOf(F("nemo_en_titanet_large.onnx", -1)), "see model card"),
        "cleaner" to Model("cleaner", "required", "Noise remover (DPDFNet-2, 48 kHz full band)", "Ceva-IP/DPDFNet",
            "dd6818d00f50c836fed43a6243ebe49116de5964", listOf(F("onnx/dpdfnet2_48khz_hr.onnx", -1)), "Apache-2.0"),
        "listener" to Model("listener", "required", "Speech to text (Whisper base English)", "csukuangfj/sherpa-onnx-whisper-base.en",
            "59eea950fc76df2453efb57e6c0fd334548e8ffe", listOf(
                F("base.en-encoder.int8.onnx", 29120534, "ef6b936f4c9b1d90a3b68634b60c4ed8576b26172b33c2535ec0e933c9edb823"),
                F("base.en-decoder.int8.onnx", 130669978, "f7162ad6db2dbef16cfaeaa7f945b9d7dd9c1b8d472f6aca82f2273d185e4d41"),
                F("base.en-tokens.txt", 835554)), "MIT"),
    )

    var baseUrl = "https://huggingface.co"

    fun path(key: String) = File(Home.models, key)
    fun installed(key: String) = File(path(key), ".complete").exists()
    fun ready(kind: String) = CATALOG.values.filter { it.kind == kind && installed(it.key) }
    fun remove(key: String) { path(key).deleteRecursively() }

    fun need(key: String): File {
        if (!installed(key)) throw UserError("Download \"${CATALOG[key]!!.label}\" on the Models tab first.")
        return path(key)
    }

    private fun url(m: Model, f: F) = "$baseUrl/${m.repo}/resolve/${m.rev}/${f.path}"

    private fun open(u: String, from: Long = 0): HttpURLConnection {
        var link = u
        repeat(6) {
            val c = URL(link).openConnection() as HttpURLConnection
            c.instanceFollowRedirects = false; c.connectTimeout = 20000; c.readTimeout = 60000
            c.setRequestProperty("User-Agent", "LocalSlide/${Home.VERSION}")
            if (from > 0) c.setRequestProperty("Range", "bytes=$from-")
            val code = c.responseCode
            if (code in 300..399) { link = URL(URL(link), c.getHeaderField("Location")).toString(); c.disconnect(); return@repeat }
            return c
        }
        throw UserError("Too many redirects while downloading.")
    }

    private fun remoteSize(m: Model, f: F): Long {
        if (f.size > 0) return f.size
        return try {
            val c = open(url(m, f)); c.disconnect()
            c.getHeaderField("X-Linked-Size")?.toLongOrNull() ?: c.contentLengthLong
        } catch (e: Exception) { -1 }
    }

    fun sizeBytes(key: String): Long? {
        val m = CATALOG[key] ?: return null
        var t = 0L
        for (f in m.files) { val s = remoteSize(m, f); if (s < 0) return null; t += s }
        return t
    }

    /** Download with resume. `say(fraction, message)` reports progress and may throw Cancelled. */
    fun download(key: String, say: (Double, String) -> Unit) {
        val m = CATALOG[key]!!; val dir = path(key); dir.mkdirs()
        val sizes = m.files.map { remoteSize(m, it) }
        val total = sizes.sum().takeIf { sizes.all { s -> s > 0 } }
        if (total != null) {
            val have = m.files.sumOf { File(dir, it.path + ".part").length() + (File(dir, it.path).takeIf { f -> f.exists() }?.length() ?: 0) }
            val free = dir.usableSpace
            if (free < total - have + 500_000_000L)
                throw UserError("${m.label} needs ${"%.1f".format(total / 1e9)} GB but only ${"%.1f".format(free / 1e9)} GB is free on this phone.")
        }
        var done = 0L
        for ((i, f) in m.files.withIndex()) {
            val dst = File(dir, f.path); dst.parentFile.mkdirs()
            if (dst.exists() && (sizes[i] <= 0 || dst.length() == sizes[i])) { done += dst.length(); continue }
            val part = File(dir, f.path + ".part")
            var tries = 0
            while (true) {
                try {
                    fetch(m, f, part, sizes[i]) { got ->
                        val frac = if (total != null) (done + got).toDouble() / total else i.toDouble() / m.files.size
                        val mb = (done + got) / 1_000_000
                        say(frac, "Downloading ${m.label}: ${if (total != null) "$mb of ${total / 1_000_000} MB" else "$mb MB"}")
                    }
                    break
                } catch (e: Cancelled) { throw e } catch (e: UserError) { throw e } catch (e: Exception) {
                    if (++tries >= 5) throw UserError("The download stopped (${e.javaClass.simpleName}). Check the internet connection and try again; it will resume.")
                    Thread.sleep(2000L * tries)
                }
            }
            if (f.sha256 != null && sha256(part) != f.sha256) { part.delete(); throw UserError("A downloaded file was damaged (${f.path}). Try again.") }
            if (!part.renameTo(dst)) throw UserError("Could not save ${f.path}.")
            done += dst.length()
        }
        File(dir, ".complete").writeText(m.rev)
    }

    private fun fetch(m: Model, f: F, part: File, size: Long, progress: (Long) -> Unit) {
        var from = part.length()
        if (size > 0 && from >= size) { if (from > size) { part.delete(); from = 0 } else return }
        val c = open(url(m, f), from)
        val code = c.responseCode
        if (code == 416) { c.disconnect(); return }
        if (code == 401 || code == 403) throw UserError("The model host refused the download (HTTP $code).")
        if (code >= 400) throw java.io.IOException("HTTP $code")
        if (from > 0 && code != 206) { from = 0 }
        RandomAccessFile(part, "rw").use { out ->
            out.setLength(from); out.seek(from)
            c.inputStream.use { inp ->
                val buf = ByteArray(1 shl 16); var got = from; var last = 0L
                while (true) {
                    val n = inp.read(buf); if (n < 0) break
                    out.write(buf, 0, n); got += n
                    if (got - last > 4_000_000) { last = got; progress(got) }
                }
                progress(got)
            }
        }
        if (size > 0 && part.length() != size) throw java.io.IOException("incomplete")
    }

    fun sha256(f: File): String {
        val d = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { i -> val b = ByteArray(1 shl 16); while (true) { val n = i.read(b); if (n < 0) break; d.update(b, 0, n) } }
        return d.digest().joinToString("") { "%02x".format(it) }
    }
}
