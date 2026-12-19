package app.localslide.core

import java.io.File
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.UUID

/**
 * Port of project.py. A project folder holds everything for one presentation, so work resumes after a crash
 * or cancel. Audio is linked to a slide's stable uid, never its position; a clip remembers the script it was
 * made from, and is "outdated" once the script changes.
 */
object Project {
    const val VERSION = "v3"

    fun clean(n: String): String {
        val s = Regex("\\s+").replace(Regex("[^\\w .-]").replace(n, " "), " ").trim(' ', '.').take(60)
        return s.ifEmpty { "presentation" }
    }

    fun load(d: File): MutableMap<String, Any?> = Json.parse(File(d, "project.json").readText()).obj()
    fun store(d: File, p: MutableMap<String, Any?>) {
        p["updated"] = Jobs.now(); val t = File(d, "project.tmp"); t.writeText(Json.write(p, true))
        if (!t.renameTo(File(d, "project.json"))) { File(d, "project.json").delete(); t.renameTo(File(d, "project.json")) }
    }

    fun folder(pid: String?): File {
        if (pid.isNullOrEmpty() || '/' in pid || '\\' in pid || pid.startsWith(".") || !File(Home.projects, "$pid/project.json").exists())
            throw UserError("Unknown project.")
        return File(Home.projects, pid)
    }

    private fun slides(p: Map<String, Any?>): List<MutableMap<String, Any?>> = p["slides"].list().map { it.obj() }
    private fun clips(p: MutableMap<String, Any?>): MutableMap<String, Any?> = p["clips"].obj().also { p["clips"] = it }

    fun recent(): List<Map<String, Any?>> {
        val fs = (Home.projects.listFiles() ?: emptyArray()).map { File(it, "project.json") }.filter { it.exists() }.sortedByDescending { it.lastModified() }.take(50)
        return fs.mapNotNull { f ->
            val p = try { Json.parse(f.readText()).obj() } catch (e: Exception) { return@mapNotNull null }
            linkedMapOf("id" to f.parentFile.name, "name" to p["name"], "source" to p["source"].str("file"), "slides" to p["slides"].list().size,
                "updated" to f.lastModified() / 1000.0, "narrated" to slides(p).count { status(p, it) == "ready" })
        }
    }

    private fun newProject(name: String, fill: (File) -> Unit, source: String, outline: MutableMap<String, Any?>? = null, meta: Map<String, Any?> = emptyMap(), fileName: String = "source.pptx"): String {
        val d = File(Home.projects, "${clean(name)} ${SimpleDateFormat("yyyyMMdd-HHmmss").format(Date())} ${UUID.randomUUID().toString().replace("-", "").take(6)}")
        d.mkdirs()
        val sl: List<MutableMap<String, Any?>>
        try {
            val src = File(d, "source.pptx"); fill(src)
            sl = Deck.read(src); val ids = Deck.slideIds(src)
            for ((s, i) in sl.zip(ids)) {
                val n = s["n"].int()
                s["uid"] = if (outline != null && n > 1) outline["slides"].list()[n - 2].obj()["uid"] else "s$i"
                s["script"] = if (s["hidden"].bool()) "" else s["notes"]; s["flag"] = ""
            }
        } catch (e: Throwable) { d.deleteRecursively(); throw e }
        val p = linkedMapOf<String, Any?>("name" to clean(name), "source" to source, "slides" to sl, "clips" to linkedMapOf<String, Any?>(), "created" to Jobs.now())
        p.putAll(meta)
        if (outline != null) p["outline"] = outline
        store(d, p); return d.name
    }

    fun fromFile(path: File, name: String, original: String): String {
        Deck.openDeck(path, original)
        return newProject(name, { dst -> path.copyTo(dst, true) }, "file")
    }

    fun fromTopic(w: Llm.Writer, topic: String, audience: String, count: Int, notes: String = ""): String {
        if (Audio.words(topic).isEmpty()) throw UserError("Type or speak a topic first.")
        if (topic.length > 3000) throw UserError("The topic is too long. Keep it under 3,000 characters, or put details in the notes.")
        if (count !in 1..30) throw UserError("Choose between 1 and 30 slides.")
        val (title, sl0) = Write.outline(w, topic, audience, count, notes)
        val sl = sl0.map { it.toMutableMap().also { s -> s["uid"] = UUID.randomUUID().toString().replace("-", "").take(10) } }
        val outline = linkedMapOf<String, Any?>("title" to title, "slides" to sl)
        return newProject(title, { dst -> Deck.create(title, sl, dst) }, "topic", outline, mapOf("topic" to topic, "audience" to audience))
    }

    // ---------- review ----------

    private fun words(t: String?) = Regex("[a-z]{3,}").findAll((t ?: "").lowercase()).map { it.value }.toSet()

    fun review(p: Map<String, Any?>): Map<String, List<String>> {
        val out = LinkedHashMap<String, List<String>>()
        val vis = slides(p).filter { !it["hidden"].bool() }
        for ((i, s) in vis.withIndex()) {
            val notes = ArrayList<String>()
            for (o in vis.take(i)) {
                val same = s["title"].str().trim().lowercase() == o["title"].str().trim().lowercase() && !s["title"].str().startsWith("Slide ")
                val a = words(s["script"].str()); val b = words(o["script"].str())
                if (same || (a.size > 12 && (a intersect b).size.toDouble() / (a union b).size > .55)) { notes.add("repeats slide ${o["n"].int()}"); break }
            }
            val sc = s["script"].str()
            if (Regex("\\d|percent|per cent|according to|study|survey|research shows", RegexOption.IGNORE_CASE).containsMatchIn(sc)) notes.add("check numbers and sources")
            val w = sc.split(Regex("\\s+")).filter { it.isNotEmpty() }.size
            if (w > 300) notes.add("about ${w / 150} min long, consider splitting")
            if (s["flag"].str().isNotEmpty()) notes.add(0, s["flag"].str())
            out[s["uid"].str()] = notes
        }
        return out
    }

    // ---------- editing ----------

    fun status(p: Map<String, Any?>, s: Map<String, Any?>): String {
        if (s["hidden"].bool()) return "hidden"
        if (s["script"].str().isBlank()) return "silent"
        val c = p["clips"].obj()[s["uid"].str()] ?: return "none"
        return if (c.obj()["script"] == s["script"]) "ready" else "outdated"
    }

    fun view(pid: String): Map<String, Any?> {
        val d = folder(pid); val p = load(d); val sl = slides(p)
        for (s in sl) {
            s["status"] = status(p, s); val c = p["clips"].obj()[s["uid"].str()]?.obj()
            s["clip"] = c?.let { cc -> listOf("seconds", "match", "word_errors", "ok").filter { cc.containsKey(it) }.associateWith { cc[it] } }
            s["audio_version"] = c?.get("key")
        }
        val rv = review(p)
        for (s in sl) s["review"] = rv[s["uid"].str()] ?: emptyList<String>()
        p["slides"] = sl; p["id"] = pid
        p["has_output"] = (d.listFiles() ?: emptyArray()).any { it.name.endsWith("narrated.pptx") }
        return p
    }

    fun updateScripts(pid: String, scripts: Map<String, Any?>): Map<String, Any?> {
        val d = folder(pid); val p = load(d); val sl = slides(p)
        for (s in sl) if (scripts.containsKey(s["uid"].str())) {
            val new = scripts[s["uid"].str()].str().take(6000)
            if (new != s["script"]) { s["script"] = new; s["flag"] = "" }
        }
        p["slides"] = sl; store(d, p); return view(pid)
    }

    fun updateOutline(pid: String, title0: String?, slides0: List<Any?>): Map<String, Any?> {
        val d = folder(pid); val p = load(d)
        if (p["source"] != "topic") throw UserError("Slides from an uploaded file keep their original design. Edit them in PowerPoint and upload again.")
        if (slides0.isEmpty()) throw UserError("Keep at least one slide.")
        if (slides0.size > 30) throw UserError("At most 30 slides.")
        val old = slides(p).associateBy { it["uid"].str() }
        val cl = slides0.map { it.obj() }.map { s ->
            linkedMapOf<String, Any?>("uid" to s["uid"].str().ifEmpty { UUID.randomUUID().toString().replace("-", "").take(10) },
                "title" to s["title"].str().trim().ifEmpty { "Untitled" }.take(120),
                "bullets" to s["bullets"].list().map { it.str().trim().take(160) }.filter { it.isNotEmpty() }.take(6),
                "code" to s["code"].str().take(2000))
        }
        val title = (title0?.trim()?.takeIf { it.isNotEmpty() } ?: p["outline"].obj()["title"].str()).take(120)
        val tmp = File(d, "source.tmp.pptx"); Deck.create(title, cl, tmp)
        val src = File(d, "source.pptx"); src.delete(); tmp.renameTo(src)
        val read = Deck.read(src); val ids = Deck.slideIds(src)
        val firstUid = slides(p).firstOrNull()?.get("uid")?.str() ?: "s${ids[0]}"
        for (s in read) {
            val n = s["n"].int()
            s["uid"] = if (n == 1) firstUid else cl[n - 2]["uid"]
            val prev = old[s["uid"].str()]
            s["script"] = prev?.get("script").str(); s["flag"] = prev?.get("flag").str()
            if (prev != null && prev["title"] != s["title"] && prev["script"].str().isNotEmpty()) s["flag"] = "slide changed, check that the script still fits"
        }
        p["slides"] = read; p["outline"] = linkedMapOf("title" to title, "slides" to cl); p["name"] = clean(title)
        val keep = read.map { it["uid"].str() }.toSet()
        p["clips"] = p["clips"].obj().filterKeys { it in keep }.toMutableMap()
        store(d, p); return view(pid)
    }

    fun writeScripts(pid: String, w: Llm.Writer, overwrite: Boolean = false, only: List<String>? = null, say: Say): Map<String, Any?> {
        val d = folder(pid); val p = load(d); val sl = slides(p); p["slides"] = sl
        val todo = sl.filter { !it["hidden"].bool() }; var prev = ""
        for ((k, s) in todo.withIndex()) {
            if ((only == null || s["uid"].str() in only) && (overwrite || s["script"].str().isBlank())) {
                if (s["text"].str().isNotEmpty() || !s["title"].str().startsWith("Slide ")) {
                    say(k.toDouble() / todo.size, "Writing slide ${s["n"].int()} of ${sl.size}")
                    val (t, f) = Write.script(w, s, s["n"].int(), sl.size, p["name"].str(), prev, p["audience"].str())
                    s["script"] = t; s["flag"] = f; store(d, p)
                } else { s["flag"] = "script needed: this slide has no readable text"; store(d, p) }
            }
            prev = s["script"].str().takeLast(300)
        }
        return view(pid)
    }

    // ---------- narration ----------

    private fun key(vararg parts: Any?): String {
        val b = MessageDigest.getInstance("SHA-256").digest(Json.write(parts.toList() + VERSION).toByteArray())
        return b.joinToString("") { "%02x".format(it) }.take(16)
    }

    /** Make (or reuse) one clip per narrated slide; finished clips are saved one by one. Returns failures. */
    fun narrateSlides(pid: String, voice: String?, engine: String, takes: Int, custom: Map<String, String>?, pause: Double,
                      redo: Set<String>, only: List<String>?, say: Say): List<String> {
        val d = folder(pid); var p = load(d); val au = File(d, "audio"); au.mkdirs()
        val todo = slides(p).filter { !it["hidden"].bool() && it["script"].str().isNotBlank() && (only == null || it["uid"].str() in only) }
        if (todo.isEmpty()) throw UserError("Every script is empty. Write at least one script first.")
        if (voice == null || voice !in Voices.allNames()) throw UserError("Choose a voice first.")
        val stamp = Voices.info(voice)["consent"].obj()["at"].str()
        var eng: VoiceEngine? = null; var pr: FloatArray? = null; val failed = ArrayList<String>()
        for ((k, s) in todo.withIndex()) {
            val u = s["uid"].str(); val c = clips(p)[u]?.obj()
            val seed = (c?.get("seed")?.int(1) ?: 1) + if (u in redo) 1 else 0
            val key = key(s["script"], voice, stamp, engine, takes, custom?.toSortedMap(), seed, pause)
            if (c != null && c["key"] == key && File(au, c["file"].str()).exists()) continue
            say(k.toDouble() / todo.size, "Narrating slide ${s["n"].int()} (${k + 1} of ${todo.size})")
            try {
                if (eng == null) { val (e, x) = Voices.prepare(voice, engine); eng = e; pr = x }
                val clip = Narrate.slide(eng, pr, s["script"].str(), seed, takes, custom, pause) { say(k.toDouble() / todo.size, "") }
                val f = "${u}_$key.m4a"
                Home.platform.encodeM4a(clip.a, Audio.SR, File(au, f))
                au.listFiles()?.forEach { if (it.name.startsWith("${u}_") && it.name.endsWith(".m4a") && it.name != f) it.delete() }
                p = load(d)   // the user may have edited while we worked
                clips(p)[u] = linkedMapOf("key" to key, "seed" to seed, "file" to f, "script" to s["script"], "seconds" to Audio.load(File(au, f)).size.toDouble() / Audio.SR,
                    "voice" to voice, "engine" to engine, "word_errors" to clip.wordErrors, "match" to clip.match, "ok" to clip.ok)
                store(d, p)
            } catch (e: Cancelled) { throw e } catch (e: UserError) { failed.add("Slide ${s["n"].int()}: ${e.message}") }
        }
        return failed
    }

    fun clipFile(pid: String, uid: String): File {
        val d = folder(pid); val c = load(d)["clips"].obj()[uid]?.obj()
        val f = c?.let { File(d, "audio/" + it["file"].str()) }
        if (f == null || !f.exists()) throw UserError("This slide has no audio yet.")
        return f
    }

    fun build(pid: String, label: Boolean, silent: Double, say: Say): Map<String, Any?> {
        val d = folder(pid); var p = load(d); val started = Jobs.now(); val sl = slides(p)
        val st = sl.associate { it["uid"].str() to status(p, it) }
        val stale = sl.filter { st[it["uid"].str()] in listOf("outdated", "none") }.map { it["n"].int().toString() }
        if (stale.isNotEmpty()) throw UserError("Narrate slide ${stale.joinToString(", ")} first: the audio is missing or older than the script.")
        val cl = p["clips"].obj()
        val clips = sl.filter { st[it["uid"].str()] == "ready" }.associate { s ->
            val c = cl[s["uid"].str()].obj()
            s["n"].int() to Deck.ClipIn(File(d, "audio/" + c["file"].str()), c["seconds"].num(), s["script"].str())
        }
        if (clips.isEmpty()) throw UserError("Nothing is narrated yet.")
        Engines.unload()
        val out = File(d, "${p["name"].str()} narrated.pptx")
        say(.1, "Building the PowerPoint"); val shown = Deck.narrate(File(d, "source.pptx"), out, clips, label, silent)
        say(.5, "Checking the PowerPoint")
        val bad = Deck.check(out, clips.mapValues { it.value.script }, File(d, "source.pptx")) { f -> Audio.load(f).size.toDouble() / Audio.SR }
        val quiet = shown.keys.filter { it !in clips }
        p = load(d)
        p["output"] = linkedMapOf("pptx" to out.name, "mp4" to null, "ok" to bad.isEmpty(), "problems" to bad,
            "note" to "MP4 export is available in the desktop app; the PowerPoint plays the narration and advances by itself.",
            "seconds" to shown.values.sum(), "silent" to quiet, "made" to Jobs.now(), "took" to Jobs.now() - started, "slides" to clips.size)
        store(d, p); return p["output"].obj()
    }

    fun outputFile(pid: String, kind: String): File {
        val d = folder(pid); val o = load(d)["output"].obj()
        val name = o[if (kind == "pptx") "pptx" else "mp4"].str()
        if (name.isEmpty() || !File(d, name).exists()) throw UserError("Create the presentation first.")
        return File(d, name)
    }

    fun delete(pid: String) { folder(pid).deleteRecursively() }

    /** Delete every narration clip made with a voice. Finished downloads cannot be recalled. */
    fun forgetVoice(name: String): Int {
        var n = 0
        for (dir in Home.projects.listFiles() ?: emptyArray()) {
            if (!File(dir, "project.json").exists()) continue
            val p = try { load(dir) } catch (e: Exception) { continue }
            val cl = clips(p); val gone = cl.filterValues { it.obj()["voice"] == name }.keys.toList()
            for (u in gone) { File(dir, "audio/" + cl[u].obj()["file"].str()).delete(); cl.remove(u); n++ }
            if (gone.isNotEmpty()) store(dir, p)
        }
        return n
    }
}
