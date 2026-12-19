package app.localslide.core

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.UUID
import kotlin.math.*

/** Port of denoise.py: rumble filter, DPDFNet noise removal, trimming, pause shortening, levelling, best-window first. */
object Denoise {
    const val SR = 48000
    val LEVELS = linkedMapOf("off" to 0, "light" to 12, "standard" to 24, "strong" to 40)

    /** 4th-order Butterworth high-pass run forwards and backwards (zero phase), like scipy's sosfiltfilt. */
    fun highpass(a: FloatArray, sr: Int, hz: Double = 70.0): FloatArray {
        if (a.size < sr / 10) return a
        val mean = a.average()
        var x = DoubleArray(a.size) { a[it] - mean }
        val pad = min(a.size - 1, 3 * 5)
        for (q in listOf(0.5411961, 1.3065630)) {
            val w = 2 * PI * hz / sr; val c = cos(w); val al = sin(w) / (2 * q)
            val b0 = (1 + c) / 2; val b1 = -(1 + c); val b2 = (1 + c) / 2; val a0 = 1 + al; val a1 = -2 * c; val a2 = 1 - al
            val f = doubleArrayOf(b0 / a0, b1 / a0, b2 / a0, a1 / a0, a2 / a0)
            // odd extension at both ends reduces edge transients, as filtfilt does
            val ext = DoubleArray(x.size + 2 * pad)
            for (i in 0 until pad) { ext[i] = 2 * x[0] - x[pad - i]; ext[ext.size - 1 - i] = 2 * x[x.size - 1] - x[x.size - 1 - (pad - i)] }
            System.arraycopy(x, 0, ext, pad, x.size)
            biquad(ext, f); ext.reverse(); biquad(ext, f); ext.reverse()
            x = ext.copyOfRange(pad, pad + x.size)
        }
        return FloatArray(x.size) { x[it].toFloat() }
    }

    private fun biquad(x: DoubleArray, f: DoubleArray) {
        var z1 = 0.0; var z2 = 0.0
        for (i in x.indices) { val v = x[i]; val y = f[0] * v + z1; z1 = f[1] * v - f[3] * y + z2; z2 = f[2] * v - f[4] * y; x[i] = y }
    }

    fun snr(a: FloatArray, sr: Int = 24000): Double {
        val db = Audio.levels(a, sr); if (db.size < 10) return 0.0
        return Audio.percentile(db, 95.0) - Audio.percentile(db, 10.0)
    }

    fun autoLevel(s: Double) = if (s >= 45) "off" else if (s >= 32) "light" else "standard"

    fun clean(src: File, level0: String = "auto", longestPause: Double = .35): Pair<FloatArray, MutableMap<String, Any?>> {
        val raw = Audio.load(src, SR)
        val before = Audio.resample(raw, SR, 24000)
        val rep = linkedMapOf<String, Any?>("seconds_in" to raw.size.toDouble() / SR, "snr_before" to snr(before), "method" to "none")
        val level = if (level0 == "auto") autoLevel(rep["snr_before"] as Double) else level0
        rep["level"] = level
        var a = highpass(raw, SR)
        val limit = LEVELS[level] ?: 24
        if (limit > 0) {
            val out = if (Catalog.installed("cleaner")) try {
                Home.platform.denoise(a, limit.toFloat(), File(Catalog.path("cleaner"), "onnx/dpdfnet2_48khz_hr.onnx"))
            } catch (e: Exception) { rep["note"] = "Noise model failed (${e.javaClass.simpleName}); only the rumble filter was used."; null } else null
            if (out != null) { a = out; rep["method"] = "DPDFNet-2 48 kHz" }
            else if (!rep.containsKey("note")) rep["note"] = "Download the noise remover on the Models page for stronger cleaning."
        }
        a = Audio.resample(a, SR, 24000)
        a = Audio.trim(a)
        if (a.size > 24000) a = Audio.tighten(a, longestPause)
        a = Audio.loudness(a)
        rep["seconds_out"] = a.size / 24000.0; rep["snr_after"] = snr(a)
        rep["clipped"] = raw.count { abs(it) > .99f }.toDouble() / max(1, raw.size)
        return a to rep
    }

    fun windows(n: Int, size: Double = 15.0, hop: Double = 1.5, sr: Int = 24000): List<IntRange> {
        val w = (size * sr).toInt(); val h = (hop * sr).toInt()
        if (n <= w) return listOf(0 until n)
        return (0..n - w step h).map { it until it + w } + listOf(n - w until n)
    }

    /** Order the sample so the best 15 s window comes first. Returns (audio, info). */
    fun reference(a: FloatArray, embed: ((FloatArray) -> FloatArray?)?, sr: Int = 24000, margin: Double = .15): Pair<FloatArray, MutableMap<String, Any?>> {
        val ws = windows(a.size, sr = sr)
        val info = linkedMapOf<String, Any?>("windows" to ws.size, "start" to 0.0, "spread" to null)
        if (ws.size == 1) return a to info
        val whole = embed?.invoke(a)
        var best = Double.NEGATIVE_INFINITY; var bi = 0; val scores = ArrayList<Double>(); val sims = ArrayList<Double>()
        for ((k, r) in ws.withIndex()) {
            if (Jobs.cancelled()) throw Cancelled()
            val w = a.copyOfRange(r.first, r.last + 1)
            val db = Audio.levels(w, sr); val top = db.max(); val sp = db.filter { it > top - 30 }
            val speech = sp.size.toDouble() / db.size
            val mean = sp.average(); val steady = -sqrt(sp.sumOf { (it - mean).pow(2) } / sp.size) / 10
            val clip = w.count { abs(it) > .98f }.toDouble() / w.size * 50
            var sim = 0.0
            if (whole != null) { val ew = embed.invoke(w); sim = if (ew != null) Audio.dot(whole, ew) else 0.0; sims.add(sim) }
            val score = speech + .5 * steady - clip + 2 * sim
            scores.add(score)
            if (score > best) { best = score; bi = k }
        }
        info["spread"] = sims.minOrNull()
        if (best < scores[0] + margin) return a to info
        val r = ws[bi]; info["start"] = r.first.toDouble() / sr
        return Audio.concat(listOf(a.copyOfRange(r.first, r.last + 1), a.copyOfRange(0, r.first), a.copyOfRange(r.last + 1, a.size))) to info
    }

    fun severalSpeakers(info: Map<String, Any?>, limit: Double = .35) = info["spread"] != null && info["spread"].num() < limit
}

/** Port of voices.py: drafts, consent, voice profiles and sample clips. */
object Voices {
    val CODES = "river apple seven orange window garden silver monday yellow bridge candle planet".split(" ")
    val PREVIEW_LINES = listOf(
        "Hello all! Welcome to today's lesson. Let's begin with a quick look at what we will cover.",
        "Notice how the first step leads straight into the second. Take a moment and think about why.",
        "In 2024, about forty-two percent of the class chose this option. That number will matter later.",
    )

    fun consentLine() = "I agree to this phone making a copy of my voice. My code words are " + CODES.shuffled().take(3).joinToString(" ") + "."
    fun allNames(): List<String> = (Home.voices.listFiles() ?: emptyArray()).filter { File(it, "voice.json").exists() }.map { it.name }.sorted()
    fun info(n: String): MutableMap<String, Any?> = Json.parse(File(Home.voices, "$n/voice.json").readText()).obj()
    private fun store(n: String, d: Map<String, Any?>) { val t = File(Home.voices, "$n/voice.tmp"); t.writeText(Json.write(d, true)); t.renameTo(File(Home.voices, "$n/voice.json")) }

    private fun safeId(x: String?): String {
        if (x == null || !Regex("[0-9a-f]{32}").matches(x)) throw UserError("Unknown draft. Upload the recording again.")
        return x
    }

    fun draft(src: File, level: String = "auto"): Map<String, Any?> {
        val did = UUID.randomUUID().toString().replace("-", ""); val d = File(Home.drafts, did); d.mkdirs()
        try {
            Audio.save(File(d, "original.wav"), Audio.trim(Audio.load(src)))
            return clean(did, level)
        } catch (e: Throwable) { d.deleteRecursively(); throw e }
    }

    fun reclean(did: String, level: String) = clean(safeId(did), level)

    private fun embedOrNull(a: FloatArray): FloatArray? = try { Audio.embed(a) } catch (e: UserError) { null }

    private fun clean(did: String, level: String): Map<String, Any?> {
        val d = File(Home.drafts, did)
        if (!File(d, "original.wav").exists()) throw UserError("This draft has expired. Upload the recording again.")
        val raw = Audio.load(File(d, "original.wav"))
        val (bad, warn) = Audio.quality(raw)
        val (a, rep) = Denoise.clean(File(d, "original.wav"), level)
        val (ref, ri) = Denoise.reference(a, if (Catalog.installed("checker")) ::embedOrNull else null)
        if (Denoise.severalSpeakers(ri)) bad.add("More than one voice was heard. Record one speaker only, with no TV or other people talking.")
        if (ri["start"].num() > 0) rep["note"] = (rep["note"].str() + " The clearest 15 s (from ${ri["start"].num().roundToInt()} s) was moved to the front, because the model listens to the start most closely.").trim()
        if (rep["seconds_out"].num() > 90) warn.add("The recording is longer than 90 s. 30 to 60 s of steady speech is enough.")
        if (rep["snr_after"].num() < 25) warn.add("Some noise remains even after cleaning. A quieter room will give a closer voice.")
        Audio.save(File(d, "cleaned.wav"), ref)
        val out = linkedMapOf<String, Any?>("id" to did, "report" to rep, "problems" to bad, "warnings" to warn, "created" to Jobs.now())
        File(d, "draft.json").writeText(Json.write(out))
        return out
    }

    fun draftFile(did: String, which: String): File {
        if (which !in listOf("original", "cleaned")) throw UserError("Unknown file.")
        val f = File(Home.drafts, "${safeId(did)}/$which.wav")
        if (!f.exists()) throw UserError("This draft has expired. Upload the recording again.")
        return f
    }

    fun purgeDrafts(days: Int = 1) {
        val cut = System.currentTimeMillis() - days * 86400_000L
        Home.drafts.listFiles()?.forEach { if (it.isDirectory && it.lastModified() < cut) it.deleteRecursively() }
    }

    fun create(name0: String, did: String, use: String, consent: File, line: String, adult: Boolean): Pair<String, List<Any?>> {
        val name = Regex("[^\\w -]").replace(name0, "").trim().take(40)
        if (name.isEmpty()) throw UserError("Give the voice a name.")
        if (name in allNames()) throw UserError("That name already exists. Delete it first or choose another.")
        if (!adult) throw UserError("Confirm that the speaker is 18 or older and is recording this themselves.")
        val d0 = File(Home.drafts, safeId(did)); val meta = Json.parse(File(d0, "draft.json").readText()).obj()
        if (meta["problems"].list().isNotEmpty()) throw UserError(meta["problems"].list().joinToString(" "))
        val a = Audio.load(File(d0, if (use == "cleaned") "cleaned.wav" else "original.wav"))
        val c = Audio.trim(Audio.load(consent))
        val heard = Audio.transcribe(c); val h = Audio.words(heard).toSet(); val codes = Audio.words(line).takeLast(3)
        if (codes.count { it in h } < 3 || "agree" !in h)
            throw UserError("The consent sentence was heard as: \"$heard\". Read the shown sentence again, clearly.")
        val e = Audio.embed(a) ?: throw UserError("The voice sample is too short to check.")
        val m = Audio.match(e, c)
        if (m < .4) throw UserError("The consent recording does not sound like the voice sample (match ${"%.2f".format(m)}). The same person must record both.")
        val d = File(Home.voices, name); d.mkdirs()
        Audio.save(File(d, "sample.wav"), a); Audio.save(File(d, "consent.wav"), c); savePrint(File(d, "print.bin"), e)
        if (use == "cleaned") File(d0, "original.wav").copyTo(File(d, "original.wav"), true)
        store(name, linkedMapOf("name" to name, "seconds" to a.size / 24000.0, "cleaned" to (use == "cleaned"), "cleaning" to meta["report"],
            "consent" to linkedMapOf("sentence" to line, "heard" to heard, "match" to m, "at" to SimpleDateFormat("yyyy-MM-dd HH:mm:ss").format(Date())),
            "previews" to emptyList<Any?>()))
        d0.deleteRecursively()
        return name to meta["warnings"].list()
    }

    fun savePrint(f: File, e: FloatArray) {
        val b = ByteBuffer.allocate(e.size * 4).order(ByteOrder.LITTLE_ENDIAN); e.forEach { b.putFloat(it) }; f.writeBytes(b.array())
    }
    fun print(name: String): FloatArray {
        val b = ByteBuffer.wrap(File(Home.voices, "$name/print.bin").readBytes()).order(ByteOrder.LITTLE_ENDIAN)
        return FloatArray(b.remaining() / 4) { b.float }
    }

    fun delete(n: String) { if (n in allNames()) File(Home.voices, n).deleteRecursively(); Engines.unload() }

    fun summary(n: String): Map<String, Any?> = info(n).also { it["has_original"] = File(Home.voices, "$n/original.wav").exists() }

    fun prepare(name: String, key: String): Pair<VoiceEngine, FloatArray> {
        val eng = Engines.voice(key); eng.setVoice(Audio.load(File(Home.voices, "$name/sample.wav")))
        return eng to print(name)
    }

    fun previews(name: String, key: String, lines0: List<String>? = null, say: Say): List<Map<String, Any?>> {
        if (name !in allNames()) throw UserError("Choose a voice first.")
        val lines = (lines0 ?: PREVIEW_LINES).filter { it.isNotBlank() }.take(5).ifEmpty { PREVIEW_LINES }
        val d = File(Home.voices, "$name/previews"); d.deleteRecursively(); d.mkdirs()
        say(.02, "Loading the voice model"); val (eng, pr) = prepare(name, key); val out = ArrayList<Map<String, Any?>>()
        for ((i, l) in lines.withIndex()) {
            say(.1 + .85 * i / lines.size, "Speaking sample ${i + 1} of ${lines.size}")
            val c = Narrate.slide(eng, pr, l, seed = i + 1) { say(.1 + .85 * i / lines.size, "") }
            Audio.save(File(d, "${i + 1}.wav"), c.a)
            out.add(linkedMapOf("n" to i + 1, "text" to l, "seconds" to c.a.size / 24000.0, "match" to c.match, "word_errors" to c.wordErrors, "ok" to c.ok, "engine" to key))
        }
        val v = info(name); v["previews"] = out; store(name, v)
        return out
    }

    fun previewFile(name: String, n: Int): File {
        if (name !in allNames()) throw UserError("Unknown voice.")
        val f = File(Home.voices, "$name/previews/$n.wav")
        if (!f.exists()) throw UserError("Make the sample clips first.")
        return f
    }

    fun sampleFile(name: String, which: String): File {
        if (name !in allNames() || which !in listOf("sample", "original")) throw UserError("Unknown voice.")
        return File(Home.voices, "$name/$which.wav")
    }
}
