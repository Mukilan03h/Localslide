package app.localslide.core

/** Port of speech.py: script text to speakable text and short chunks. */
object Speech {
    private val SPOKEN = listOf("std::" to "", "#include" to "include", "->" to " arrow ", "<<" to " output operator ", ">>" to " input operator ",
        "<=" to " less than or equal to ", ">=" to " greater than or equal to ", "==" to " is equal to ", "!=" to " is not equal to ",
        "&&" to " and ", "||" to " or ", "++" to " plus plus ", "--" to " minus minus ", "%" to " percent ", "\u20b9" to " rupees ", "&" to " and ")
    private val WORDS = linkedMapOf("cout" to "see out", "cin" to "see in", "endl" to "end line", "iostream" to "I O stream", "int" to "int", "nullptr" to "null pointer")

    fun speakable(text: String, custom: Map<String, String>? = null): String {
        var t = text
        for ((k, v) in custom ?: emptyMap()) t = Regex("(?<!\\w)" + Regex.escape(k) + "(?!\\w)", RegexOption.IGNORE_CASE).replace(t) { v }
        t = Regex("https?://\\S+").replace(t, "the link on the slide")
        t = Regex("\\bC\\+\\+").replace(t, "C plus plus")
        for ((a, b) in SPOKEN) t = t.replace(a, b)
        for ((k, v) in WORDS) t = Regex("\\b$k\\b").replace(t, v)
        t = Regex("(?<=\\d),(?=\\d{2,3}\\b)").replace(t, "")
        t = Regex("\\d+(\\.\\d+)?").replace(t) { if ('.' in it.value) Numbers.decimal(it.value) else Numbers.words(it.value.toBigInteger()) }
        t = Regex("[*_`#{}\\[\\]<>|\\\\~^=/;]").replace(t, " ")
        t = Regex("[^\\x00-\\x7f\\u2018\\u2019\\u201c\\u201d\\u2013\\u2014\\u2026\\u00c0-\\u024f]").replace(t, " ")
        return Regex("\\s+([,.!?:])").replace(Regex("\\s+").replace(t, " "), "$1").trim()
    }

    fun chunks(t: String, limit: Int = 240): List<String> {
        val out = ArrayList<String>()
        for (s0 in t.trim().split(Regex("(?<=[.!?])\\s+"))) {
            var s = s0
            while (s.length > limit) {
                val c = listOf(", ", "; ", ": ").maxOf { s.lastIndexOf(it, limit - it.length) }
                val cut = if (c > 60) c + 1 else if (s.substring(0, limit).contains(' ')) s.lastIndexOf(' ', limit - 1) else limit
                out.add(s.substring(0, cut).trim()); s = s.substring(cut).trim()
            }
            if (out.isNotEmpty() && out.last().length + s.length + 1 <= limit * .75) out[out.size - 1] = out.last() + " " + s
            else if (s.isNotEmpty()) out.add(s)
        }
        return out.filter { Regex("\\w").containsMatchIn(it) }
    }
}

/** Port of narrate.py: one clip per slide, every sentence checked for skipped words and voice match. */
object Narrate {
    const val MAX_ERR = .12

    class Take(val a: FloatArray, val err: Double, val match: Double, val ok: Boolean)

    fun sentence(eng: VoiceEngine, print: FloatArray?, text: String, seed: Int, takes: Int, check: () -> Unit = {}): Take {
        var best: Take? = null; var bestScore = Double.NEGATIVE_INFINITY
        for (k in 0 until takes + 2) {
            check()
            val a = Audio.trim(eng.say(text, seed * 100 + k + 1))
            if (a.size < 2400) continue
            val err = Audio.wordErrors(text, Audio.transcribe(a)); val m = Audio.match(print, a)
            val ok = err <= MAX_ERR || Audio.words(text).size * err <= 1.01
            val score = if (ok) m else m - 2 * err
            val b = best
            if (b == null || (ok && !b.ok) || (ok == b.ok && score > bestScore)) { best = Take(a, err, m, ok); bestScore = score }
            if (best!!.ok && k + 1 >= takes) break
        }
        val b = best ?: throw UserError("No usable audio was produced for: " + text.take(80))
        return Take(mark(b.a), b.err, b.match, b.ok)
    }

    /** Adds the PerTh watermark (24 kHz audio) when the platform provides it. */
    fun mark(a: FloatArray): FloatArray = Home.platform.watermarkEncoder()?.let { Watermark.apply(a, 24000, it) } ?: a

    class Clip(val a: FloatArray, val wordErrors: Double, val match: Double, val ok: Boolean)

    fun slide(eng: VoiceEngine, print: FloatArray?, script: String, seed: Int = 1, takes: Int = 1, custom: Map<String, String>? = null,
              pause: Double = .22, check: () -> Unit = {}): Clip {
        val parts = ArrayList<FloatArray>(); val errs = ArrayList<Double>(); val ms = ArrayList<Double>(); var allOk = true
        val gap = FloatArray((.22 * Audio.SR).toInt())
        for (c in Speech.chunks(Speech.speakable(script, custom))) {
            val t = sentence(eng, print, c, seed, takes, check)
            val a = t.a.copyOf(); val f = 240
            if (a.size > 2 * f) for (i in 0 until f) { val w = i.toFloat() / (f - 1); a[i] *= w; a[a.size - 1 - i] *= w }
            if (parts.isNotEmpty()) parts.add(gap)
            parts.add(Audio.loudness(a)); errs.add(t.err); ms.add(t.match); allOk = allOk && t.ok
        }
        if (parts.isEmpty()) throw UserError("The script has no words to speak.")
        return Clip(Audio.tighten(Audio.concat(parts), pause), errs.average(), ms.average(), allOk)
    }
}
