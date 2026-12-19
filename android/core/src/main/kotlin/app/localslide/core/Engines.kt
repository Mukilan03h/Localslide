package app.localslide.core

import java.io.File

/** Only one heavy model (a voice model or a writing model) is in memory at a time. */
object Engines {
    private var key: String? = null
    private var obj: AutoCloseable? = null

    @Synchronized fun unload() {
        try { obj?.close() } catch (_: Exception) {}
        obj = null; key = null
        System.gc()
    }

    @Synchronized fun voice(k: String): VoiceEngine {
        if (key != k || obj !is VoiceEngine) {
            unload(); Home.platform.releaseHelpers()
            val m = Catalog.CATALOG[k] ?: throw UserError("Unknown voice model.")
            if (m.kind != "voice") throw UserError("Choose a voice model.")
            obj = try { Home.platform.voiceEngine(Catalog.need(k), k) } catch (e: UserError) { throw e } catch (e: Throwable) {
                throw UserError("The voice model could not start (${e.message}). Remove it on the Models page and download it again.")
            }
            key = k
        }
        return obj as VoiceEngine
    }

    @Synchronized fun writer(k: String): WriterEngine {
        if (key != k || obj !is WriterEngine) {
            unload(); Home.platform.releaseHelpers()
            val dir = Catalog.need(k)
            val gguf = dir.walkTopDown().firstOrNull { it.name.endsWith(".gguf") } ?: throw UserError("The writing model is missing. Download it again.")
            obj = try { Home.platform.writerEngine(gguf) } catch (e: UserError) { throw e } catch (e: Throwable) {
                throw UserError("The writing model could not start (${e.message}). Close other apps, or choose the lighter model.")
            }
            key = k
        }
        return obj as WriterEngine
    }

    @Synchronized fun cancelRunning() {
        (obj as? VoiceEngine)?.cancel(); (obj as? WriterEngine)?.cancel()
    }
}

/** Byte-level BPE tokenizer for the GPT-2 vocabulary used by Chatterbox Turbo. */
class Gpt2Tokenizer(tokenizerJson: File) {
    private val vocab = HashMap<String, Int>()
    private val ranks = HashMap<String, Int>()
    private val byteToChar = CharArray(256)
    private val cache = HashMap<String, IntArray>()
    private val pattern = Regex("'s|'t|'re|'ve|'m|'ll|'d| ?\\p{L}+| ?\\p{N}+| ?[^\\s\\p{L}\\p{N}]+|\\s+(?!\\S)|\\s+")
    val eos: Int

    init {
        val t = Json.parse(tokenizerJson.readText()).obj()
        val model = t["model"].obj()
        for ((k, v) in model["vocab"].obj()) vocab[k] = v.int()
        for ((i, m) in model["merges"].list().withIndex()) {
            val pair = if (m is List<*>) "${m[0]} ${m[1]}" else m.str()
            ranks[pair] = i
        }
        eos = t["added_tokens"].list().map { it.obj() }.firstOrNull { it["content"] == "<|endoftext|>" }?.get("id").int(50256)
        // GPT-2 bytes_to_unicode
        val bs = ArrayList<Int>(); (33..126).forEach { bs.add(it) }; (161..172).forEach { bs.add(it) }; (174..255).forEach { bs.add(it) }
        val cs = ArrayList(bs); var n = 0
        for (b in 0..255) if (b !in bs) { bs.add(b); cs.add(256 + n); n++ }
        for (i in bs.indices) byteToChar[bs[i]] = cs[i].toChar()
    }

    private fun bpe(word: String): IntArray {
        cache[word]?.let { return it }
        var parts = word.map { it.toString() }.toMutableList()
        while (parts.size > 1) {
            var best = -1; var bestRank = Int.MAX_VALUE
            for (i in 0 until parts.size - 1) { val r = ranks[parts[i] + " " + parts[i + 1]] ?: continue; if (r < bestRank) { bestRank = r; best = i } }
            if (best < 0) break
            val a = parts[best]; val b = parts[best + 1]; val merged = ArrayList<String>(parts.size)
            var i = 0
            while (i < parts.size) {
                if (i < parts.size - 1 && parts[i] == a && parts[i + 1] == b) { merged.add(a + b); i += 2 } else { merged.add(parts[i]); i++ }
            }
            parts = merged
        }
        val ids = parts.map { vocab[it] ?: throw UserError("The voice model's tokenizer is damaged.") }.toIntArray()
        if (cache.size < 20000) cache[word] = ids
        return ids
    }

    /** Ids for the text followed by two end-of-text tokens, as the reference tokenizer produces. */
    fun encode(text: String): LongArray {
        val out = ArrayList<Long>()
        for (m in pattern.findAll(text)) {
            val w = String(m.value.toByteArray(Charsets.UTF_8).map { byteToChar[it.toInt() and 0xff] }.toCharArray())
            for (id in bpe(w)) out.add(id.toLong())
        }
        out.add(eos.toLong()); out.add(eos.toLong())
        return out.toLongArray()
    }
}
