package app.localslide.core

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.*

/** Port of audio.py: levels, trimming, loudness, pause shortening, quality checks, word error rate. */
object Audio {
    const val SR = 24000

    fun load(f: File, sr: Int = SR): FloatArray {
        val a = try { if (isWav(f)) readWav(f, sr) else Home.platform.decode(f, sr) } catch (e: UserError) { throw e } catch (e: Exception) { null }
        if (a == null || a.isEmpty()) throw UserError("This audio file could not be read. Use WAV, MP3 or M4A.")
        return a
    }

    fun save(f: File, a: FloatArray, sr: Int = SR) = writeWav(f, a, sr)

    // ---------- WAV ----------

    private fun isWav(f: File): Boolean = f.length() > 12 && RandomAccessFile(f, "r").use { r ->
        val b = ByteArray(12); r.readFully(b); String(b, 0, 4, Charsets.US_ASCII) == "RIFF" && String(b, 8, 4, Charsets.US_ASCII) == "WAVE"
    }

    fun writeWav(f: File, a: FloatArray, sr: Int) {
        val n = a.size; val bb = ByteBuffer.allocate(44 + n * 2).order(ByteOrder.LITTLE_ENDIAN)
        bb.put("RIFF".toByteArray()); bb.putInt(36 + n * 2); bb.put("WAVE".toByteArray())
        bb.put("fmt ".toByteArray()); bb.putInt(16); bb.putShort(1); bb.putShort(1); bb.putInt(sr); bb.putInt(sr * 2); bb.putShort(2); bb.putShort(16)
        bb.put("data".toByteArray()); bb.putInt(n * 2)
        for (x in a) bb.putShort((x.coerceIn(-1f, 1f) * 32767f).roundToInt().toShort())
        val t = File(f.parentFile, f.name + ".tmp"); t.writeBytes(bb.array()); if (!t.renameTo(f)) { f.delete(); t.renameTo(f) }
    }

    /** PCM 8/16/24/32-bit integer and 32-bit float WAV, any channels, resampled to sr. */
    fun readWav(f: File, sr: Int): FloatArray {
        val d = ByteBuffer.wrap(f.readBytes()).order(ByteOrder.LITTLE_ENDIAN)
        d.position(12); var fmt = 1; var ch = 1; var rate = sr; var bits = 16; var data: ByteBuffer? = null
        while (d.remaining() >= 8) {
            val id = ByteArray(4).also { d.get(it) }.toString(Charsets.US_ASCII); val len = d.int
            val start = d.position(); val take = min(len.toLong() and 0xffffffffL, d.remaining().toLong()).toInt()
            when (id) {
                "fmt " -> { fmt = d.short.toInt() and 0xffff; ch = d.short.toInt(); rate = d.int; d.int; d.short; bits = d.short.toInt()
                    if (fmt == 0xFFFE && len >= 26) { d.position(start + 24); fmt = d.short.toInt() and 0xffff } }
                "data" -> { data = d.slice().order(ByteOrder.LITTLE_ENDIAN).also { it.limit(take) } }
            }
            d.position(min(d.limit(), start + take + (take and 1)))
        }
        val b = data ?: throw UserError("This audio file could not be read. Use WAV, MP3 or M4A.")
        val bps = bits / 8; val frames = b.remaining() / (bps * ch); val out = FloatArray(frames)
        for (i in 0 until frames) {
            var s = 0.0
            for (c in 0 until ch) {
                val p = (i * ch + c) * bps
                s += when {
                    fmt == 3 && bits == 32 -> b.getFloat(p).toDouble()
                    bits == 16 -> b.getShort(p) / 32768.0
                    bits == 24 -> ((b.get(p).toInt() and 0xff) or ((b.get(p + 1).toInt() and 0xff) shl 8) or (b.get(p + 2).toInt() shl 16)) / 8388608.0
                    bits == 32 -> b.getInt(p) / 2147483648.0
                    bits == 8 -> ((b.get(p).toInt() and 0xff) - 128) / 128.0
                    else -> throw UserError("This WAV format is not supported.")
                }
            }
            out[i] = (s / ch).toFloat()
        }
        return resample(out, rate, sr)
    }

    // ---------- resampling ----------

    /** Windowed-sinc (Kaiser) resampler, the same idea as scipy's resample_poly. */
    fun resample(a: FloatArray, sr: Int, to: Int): FloatArray {
        if (sr == to || a.isEmpty()) return a
        val ratio = to.toDouble() / sr
        val cutoff = min(1.0, ratio) * 0.98
        val half = 16; val width = ceil(half / cutoff).toInt()
        val n = ceil(a.size * ratio - 1e-9).toInt().coerceAtLeast(1)
        val out = FloatArray(n)
        val beta = 8.0; val i0b = bessel0(beta)
        // table of the kernel for speed
        val steps = 512; val tabLen = width * steps + 1; val tab = DoubleArray(tabLen)
        for (k in 0 until tabLen) {
            val x = k.toDouble() / steps
            val w = if (x >= width) 0.0 else bessel0(beta * sqrt(1 - (x / width).pow(2))) / i0b
            val sx = PI * x * cutoff
            tab[k] = (if (x == 0.0) cutoff else sin(sx) / (PI * x)) * w
        }
        for (j in 0 until n) {
            val t = j / ratio; val c = floor(t).toInt()
            var s = 0.0; var ws = 0.0
            for (k in c - width + 1..c + width) {
                if (k < 0 || k >= a.size) continue
                val x = abs(t - k); val idx = x * steps; val i0 = idx.toInt()
                if (i0 >= tabLen - 1) continue
                val f = idx - i0; val h = tab[i0] * (1 - f) + tab[i0 + 1] * f
                s += a[k] * h; ws += h
            }
            out[j] = (if (ws > 1e-9) s / ws else 0.0).toFloat()
        }
        return out
    }

    private fun bessel0(x: Double): Double {
        var s = 1.0; var t = 1.0; var k = 1
        while (k < 50) { t *= (x / (2 * k)).pow(2); s += t; if (t < 1e-12 * s) break; k++ }
        return s
    }

    // ---------- measurements ----------

    fun levels(a: FloatArray, sr: Int = SR): DoubleArray {
        val n = (.03 * sr).toInt(); val m = a.size / n
        return DoubleArray(m) { i -> var s = 0.0; for (k in i * n until (i + 1) * n) s += a[k].toDouble() * a[k]; 20 * log10(sqrt(s / n) + 1e-9) }
    }

    fun percentile(v: DoubleArray, q: Double): Double {
        if (v.isEmpty()) return 0.0
        val s = v.sortedArray(); val pos = q / 100 * (s.size - 1); val lo = floor(pos).toInt(); val hi = ceil(pos).toInt()
        return s[lo] + (s[hi] - s[lo]) * (pos - lo)
    }

    fun trim(a: FloatArray, sr: Int = SR, pad: Double = .08): FloatArray {
        if (a.isEmpty()) return a
        val db = levels(a, sr); if (db.isEmpty()) return a
        val th = max(db.max() - 40, -60.0)
        val first = db.indexOfFirst { it > th }; val last = db.indexOfLast { it > th }
        if (first < 0) return FloatArray(0)
        val n = (.03 * sr).toInt(); val p = (pad * sr).toInt()
        return a.copyOfRange(max(0, first * n - p), min(a.size, (last + 1) * n + p))
    }

    fun loudness(a: FloatArray, target: Double = -20.0, sr: Int = SR): FloatArray {
        val db = levels(a, sr); if (db.isEmpty()) return a
        val top = db.max(); val v = db.filter { it > top - 30 }
        if (v.isEmpty()) return a
        val g = 10.0.pow((target - 10 * log10(v.map { 10.0.pow(it / 10) }.average())) / 20)
        val peak = a.maxOf { abs(it) }.toDouble()
        val k = min(g, .97 / (peak + 1e-9)).toFloat()
        return FloatArray(a.size) { a[it] * k }
    }

    /** Shorten every silence to at most `longest` seconds by cutting its middle. Speech is not touched. */
    fun tighten(a: FloatArray, longest: Double = .22, sr: Int = SR): FloatArray {
        val n = (.01 * sr).toInt(); val m = a.size / n
        if (m < 10) return a
        val e0 = DoubleArray(m) { i -> var s = 0.0; for (k in i * n until (i + 1) * n) s += a[k].toDouble() * a[k]; s / n }
        val db = DoubleArray(m) { i -> val s = e0[i] + (if (i > 0) e0[i - 1] else 0.0) + (if (i < m - 1) e0[i + 1] else 0.0); 10 * log10(s / 3 + 1e-12) }
        val top = db.max()
        val loud = BooleanArray(m) { db[it] >= top - 31 }
        var k = 0
        while (k < m) {   // a breath or click shorter than 70 ms does not end a pause
            if (loud[k]) {
                var e = k; while (e < m && loud[e]) e++
                var mx = Double.NEGATIVE_INFINITY; for (z in k until e) mx = max(mx, db[z])
                if (e - k < 7 && k > 5 && e < m - 5 && mx < top - 22) for (z in k until e) loud[z] = false
                k = e
            } else k++
        }
        val q = BooleanArray(m + 1) { it < m && !loud[it] }
        val out = ArrayList<FloatArray>(); var at = 0; var i = 0; val x = (.01 * sr).toInt()
        while (i < q.size) {
            if (!q[i]) { i++; continue }
            var j = i; while (q[j]) j++
            if ((j - i) * .01 > longest + .03) {
                val keep = (longest * sr / 2).toInt(); val l = i * n + keep; val r = j * n - keep
                if (l - x >= at && r - x >= 0 && r <= a.size) {
                    out.add(a.copyOfRange(at, l - x))
                    out.add(FloatArray(x) { t -> val w = t.toFloat() / (x - 1); a[l - x + t] * (1 - w) + a[r - x + t] * w })
                    at = r
                }
            }
            i = j
        }
        out.add(a.copyOfRange(at, a.size))
        return concat(out)
    }

    fun concat(parts: List<FloatArray>): FloatArray {
        val o = FloatArray(parts.sumOf { it.size }); var p = 0
        for (x in parts) { System.arraycopy(x, 0, o, p, x.size); p += x.size }
        return o
    }

    /** (blocking problems, warnings) for a voice sample. */
    fun quality(a: FloatArray, sr: Int = SR): Pair<MutableList<String>, MutableList<String>> {
        val bad = ArrayList<String>(); val warn = ArrayList<String>()
        val s = trim(a, sr); val secs = s.size.toDouble() / sr
        if (secs < 10) bad.add("Only ${secs.roundToInt()} s of speech. Record at least 10 s; 30 to 60 s is better.")
        if (s.isEmpty()) return bad to warn
        val db = levels(s, sr)
        if (percentile(db, 90.0) < -42) bad.add("The recording is too quiet. Move closer to the microphone.")
        if (a.count { abs(it) > .99f }.toDouble() / a.size > .001) warn.add("Some peaks are distorted. Lower the microphone level and record again.")
        if (percentile(db, 95.0) - percentile(db, 5.0) < 20) warn.add("Background noise or echo is high. A quiet room with curtains or clothes nearby helps.")
        return bad to warn
    }

    // ---------- helper models ----------

    fun embed(a: FloatArray, sr: Int = SR): FloatArray? =
        Home.platform.embed(resample(a, sr, 16000), File(Catalog.need("checker"), "nemo_en_titanet_large.onnx"))

    fun match(e1: FloatArray?, a: FloatArray, sr: Int = SR): Double {
        val e2 = embed(a, sr); if (e1 == null || e2 == null) return 0.0
        var s = 0.0; for (i in e1.indices) s += e1[i] * e2[i]; return s
    }

    fun dot(a: FloatArray, b: FloatArray): Double { var s = 0.0; for (i in a.indices) s += a[i] * b[i]; return s }

    fun transcribe(a: FloatArray, sr: Int = SR): String = Home.platform.transcribe(resample(a, sr, 16000), Catalog.need("listener")).trim()

    // ---------- words ----------

    fun words(t: String): List<String> {
        var s = t.lowercase()
        s = Regex("\\bc ?(\\+\\+|plus plus)").replace(s, "cplusplus")
        s = Regex("\\b(see|c|sea)[ -]?(out|in)\\b").replace(s) { "c" + it.groupValues[2] }
        s = s.replace("'", "").replace("\u2019", "")
        s = Regex("\\d+").replace(s) { " " + Numbers.words(it.value.toBigInteger()) + " " }
        return Regex("[^a-z]+").replace(s, " ").trim().split(' ').filter { it.isNotEmpty() }
    }

    /** Share of words that were skipped, added or changed. Spacing differences (cout / c out) are ignored. */
    fun wordErrors(want: String, got: String): Double {
        val r = words(want); val h = words(got)
        if (r.isEmpty()) return 0.0
        if (r.joinToString("") == h.joinToString("")) return 0.0
        val d = IntArray(h.size + 1) { it }
        for (i in 1..r.size) {
            var p = d[0]; d[0] = i
            for (j in 1..h.size) { val t = d[j]; d[j] = minOf(d[j] + 1, d[j - 1] + 1, p + if (r[i - 1] != h[j - 1]) 1 else 0); p = t }
        }
        return d[h.size].toDouble() / r.size
    }
}

/** English number words, matching num2words ("two thousand and twenty-four", "three point five"). */
object Numbers {
    private val ones = "zero one two three four five six seven eight nine ten eleven twelve thirteen fourteen fifteen sixteen seventeen eighteen nineteen".split(" ")
    private val tens = "  twenty thirty forty fifty sixty seventy eighty ninety".split(" ")
    private val scales = listOf("", "thousand", "million", "billion", "trillion", "quadrillion", "quintillion", "sextillion", "septillion", "octillion", "nonillion")

    private fun under100(n: Int) = if (n < 20) ones[n] else tens[n / 10] + if (n % 10 != 0) "-" + ones[n % 10] else ""
    private fun under1000(n: Int): String {
        val h = n / 100; val r = n % 100
        return when { h == 0 -> under100(r); r == 0 -> ones[h] + " hundred"; else -> ones[h] + " hundred and " + under100(r) }
    }

    fun words(n: java.math.BigInteger): String {
        if (n.signum() < 0) return "minus " + words(n.negate())
        if (n.signum() == 0) return "zero"
        val groups = ArrayList<Int>(); var x = n; val k = java.math.BigInteger.valueOf(1000)
        while (x.signum() > 0) { groups.add(x.mod(k).toInt()); x = x.divide(k) }
        if (groups.size > scales.size) return n.toString().map { ones[it - '0'] }.joinToString(" ")
        val parts = ArrayList<String>()
        for (i in groups.indices.reversed()) {
            val g = groups[i]; if (g == 0) continue
            val w = if (i == 0 && groups.size > 1 && g < 100) "and " + under100(g) else under1000(g)
            parts.add(if (scales[i].isEmpty()) w else "$w ${scales[i]}")
        }
        return parts.joinToString(", ").replace(", and ", " and ")
    }

    fun words(n: Long) = words(java.math.BigInteger.valueOf(n))

    /** "3.50" -> "three point five zero" (as num2words does for a float written that way). */
    fun decimal(text: String): String {
        val (a, b) = text.split('.', limit = 2).let { it[0] to it.getOrElse(1) { "" } }
        val whole = words(a.ifEmpty { "0" }.toBigInteger())
        // num2words(float("3.50")) -> "three point five": trailing zeros go away, except a single zero
        val frac = b.trimEnd('0')
        if (frac.isEmpty()) return whole
        return whole + " point " + frac.map { ones[it - '0'] }.joinToString(" ")
    }
}
