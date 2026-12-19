package app.localslide.core

import fi.iki.elonen.NanoHTTPD
import fi.iki.elonen.NanoHTTPD.Response.Status
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.net.URLEncoder
import java.security.SecureRandom
import java.util.UUID

/** Where the built web interface comes from (Android assets, or a folder on a computer). */
fun interface WebRoot { fun open(path: String): InputStream? }

/**
 * Port of api.py on NanoHTTPD. Binds to 127.0.0.1 only. Because other apps on a phone can reach
 * localhost too, every request must carry a per-launch secret (a cookie set from the start URL).
 */
class Server(port: Int, private val web: WebRoot?, val token: String = newToken()) : NanoHTTPD("127.0.0.1", port) {
    companion object {
        const val MAX_UPLOAD = 300L * 1024 * 1024
        val AUDIO = setOf(".wav", ".mp3", ".m4a", ".ogg", ".webm", ".flac", ".aac", ".opus", ".mp4", ".3gp", ".amr")
        fun newToken(): String = ByteArray(24).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
    }

    /** The address the app opens first; it sets the cookie and goes on to the interface. */
    val startUrl get() = "http://127.0.0.1:$listeningPort/__start?k=$token"

    init { housekeeping() }

    private fun housekeeping() {
        Voices.purgeDrafts(); Home.uploads.deleteRecursively(); Home.uploads.mkdirs()
        Home.compare.listFiles()?.forEach { if (it.lastModified() < System.currentTimeMillis() - 86400_000L) it.deleteRecursively() }
    }

    class Req(val s: IHTTPSession, val method: String, val path: String, val files: Map<String, String>) {
        private var bodyCache: Map<String, Any?>? = null
        fun json(): Map<String, Any?> {
            bodyCache?.let { return it }
            val t = files["postData"] ?: files["content"]?.let { File(it).readText() } ?: ""
            return (if (t.isBlank()) linkedMapOf() else Json.parse(t).obj()).also { bodyCache = it }
        }
        fun form(k: String): String? = s.parameters[k]?.firstOrNull()
        fun query(k: String): String? = s.parameters[k]?.firstOrNull()
    }

    private fun json(v: Any?, status: Status = Status.OK): Response =
        newFixedLengthResponse(status, "application/json", Json.write(v)).also { it.addHeader("Cache-Control", "no-store") }

    private fun err(msg: String, status: Status) = json(mapOf("detail" to msg), status)

    private fun type(name: String) = when (name.substringAfterLast('.', "").lowercase()) {
        "html" -> "text/html; charset=utf-8"; "js" -> "text/javascript"; "css" -> "text/css"; "svg" -> "image/svg+xml"
        "png" -> "image/png"; "jpg", "jpeg" -> "image/jpeg"; "webp" -> "image/webp"; "ico" -> "image/x-icon"; "json" -> "application/json"
        "woff2" -> "font/woff2"; "woff" -> "font/woff"; "wav" -> "audio/wav"; "m4a" -> "audio/mp4"; "mp4" -> "video/mp4"
        "pptx" -> "application/vnd.openxmlformats-officedocument.presentationml.presentation"; "txt" -> "text/plain"
        else -> "application/octet-stream"
    }

    /** Files with Range support, so audio players can seek. */
    private fun file(s: IHTTPSession, f: File, media: String? = null, download: String? = null): Response {
        if (!f.isFile) return err("Not found.", Status.NOT_FOUND)
        val len = f.length(); val mime = media ?: type(f.name)
        val range = s.headers["range"]?.let { Regex("bytes=(\\d*)-(\\d*)").matchEntire(it.trim()) }
        val r: Response
        if (range != null && len > 0) {
            var a = range.groupValues[1].toLongOrNull(); var b = range.groupValues[2].toLongOrNull()
            if (a == null) { a = len - (b ?: 0); b = len - 1 } else if (b == null || b >= len) b = len - 1
            if (a < 0 || a > b) return newFixedLengthResponse(Status.RANGE_NOT_SATISFIABLE, "text/plain", "").also { it.addHeader("Content-Range", "bytes */$len") }
            val inp = FileInputStream(f); inp.skip(a)
            r = newFixedLengthResponse(Status.PARTIAL_CONTENT, mime, inp, b - a + 1)
            r.addHeader("Content-Range", "bytes $a-$b/$len")
        } else r = newFixedLengthResponse(Status.OK, mime, FileInputStream(f), len)
        r.addHeader("Accept-Ranges", "bytes"); r.addHeader("Cache-Control", "no-store")
        if (download != null) r.addHeader("Content-Disposition", "attachment; filename*=UTF-8''" + URLEncoder.encode(download, "UTF-8").replace("+", "%20"))
        return r
    }

    private fun cookie(s: IHTTPSession): String? = s.headers["cookie"]?.split(';')?.map { it.trim() }?.firstOrNull { it.startsWith("ls=") }?.substring(3)

    override fun serve(s: IHTTPSession): Response {
        val host = s.headers["host"] ?: ""
        if (host != "127.0.0.1:$listeningPort" && host != "localhost:$listeningPort") return err("Wrong host.", Status.FORBIDDEN)
        val path = s.uri
        if (path == "/__start") {
            if (s.parameters["k"]?.firstOrNull() != token) return err("Open LocalSlide from its app icon.", Status.FORBIDDEN)
            return newFixedLengthResponse(Status.REDIRECT_SEE_OTHER, "text/plain", "").also {
                it.addHeader("Location", "/"); it.addHeader("Set-Cookie", "ls=$token; Path=/; HttpOnly; SameSite=Strict")
            }
        }
        if (cookie(s) != token && s.headers["x-localslide-key"] != token) return err("Open LocalSlide from its app icon.", Status.FORBIDDEN)
        return try {
            if (path.startsWith("/api/") || path == "/api") api(s) else static(s, path)
        } catch (e: NotFound) { err("Not found.", Status.NOT_FOUND) }
        catch (e: UserError) { err(e.message ?: "Failed.", Status.BAD_REQUEST) }
        catch (e: Json.JsonError) { err("The request was not valid JSON.", Status.BAD_REQUEST) }
        catch (e: Exception) { e.printStackTrace(); err("Unexpected problem: ${e.javaClass.simpleName}: ${e.message}", Status.INTERNAL_ERROR) }
    }

    private fun static(s: IHTTPSession, path: String): Response {
        val w = web ?: return err("Not found.", Status.NOT_FOUND)
        val clean = path.trimStart('/').split('/').filter { it.isNotEmpty() && it != "." && it != ".." }.joinToString("/")
        if (clean.isNotEmpty()) w.open(clean)?.let { inp ->
            return newChunkedResponse(Status.OK, type(clean), inp).also { if (clean.startsWith("assets/")) it.addHeader("Cache-Control", "max-age=31536000, immutable") }
        }
        val idx = w.open("index.html") ?: return err("Not found.", Status.NOT_FOUND)
        return newChunkedResponse(Status.OK, "text/html; charset=utf-8", idx).also { it.addHeader("Cache-Control", "no-store") }
    }

    // ---------- helpers ----------

    private fun save(r: Req, field: String, allowed: Set<String>): Pair<File, String> {
        val tmp = r.files[field] ?: throw UserError("Choose a file first.")
        val name = r.form(field) ?: "upload"
        val ext = ("." + name.substringAfterLast('.', "")).lowercase()
        if (ext !in allowed) throw UserError("This file type is not accepted. Use ${allowed.sorted().joinToString(", ")}.")
        val src = File(tmp)
        if (src.length() > MAX_UPLOAD) throw UserError("The file is larger than 300 MB.")
        val dst = File(Home.uploads, UUID.randomUUID().toString().replace("-", "") + ext)
        if (!src.renameTo(dst)) { src.copyTo(dst, true) }
        return dst to name
    }

    private fun done(job: Map<String, Any?>, timeoutMs: Long = 600_000): Any? {
        val j = Jobs.wait(job["id"].str(), timeoutMs)
        when (j["state"]) {
            "failed" -> throw UserError(j["error"].str())
            "cancelled" -> throw UserError("Cancelled.")
            "done" -> return j["result"]
        }
        throw UserError("Still working. Check the activity panel.")
    }

    private fun models() = Catalog.CATALOG.values.map { mapOf("key" to it.key, "label" to it.label, "kind" to it.kind, "licence" to it.licence, "installed" to Catalog.installed(it.key)) }

    private fun cloud(b: Map<String, Any?>): Llm.Cloud {
        val p = b["provider"].str()
        if (p !in listOf("nim", "openai")) throw UserError("Only cloud providers can be tested here.")
        val k = b["api_key"].str().let { if (it.isNotEmpty() && '•' !in it) it else Settings.keyFor(p) }
        return Llm.Cloud(b["base_url"].str().ifEmpty { if (p == "nim") Llm.NIM_URL else "" }, k, b["model"].str().ifEmpty { "-" }, .2,
            if (p == "nim") "NVIDIA NIM" else "The endpoint", 60000)
    }

    private fun pron(t: String?): Map<String, String> = (t ?: "").lines().mapNotNull { l ->
        val i = l.indexOf('='); if (i < 0) null else (l.substring(0, i).trim() to l.substring(i + 1).trim()).takeIf { it.first.isNotEmpty() && it.second.isNotEmpty() }
    }.toMap()

    // ---------- routes ----------

    private fun api(s: IHTTPSession): Response {
        val method = s.method.name
        val files = HashMap<String, String>()
        val ct = s.headers["content-type"] ?: ""
        if (method in listOf("POST", "PUT", "PATCH")) {
            if (ct.startsWith("multipart/form-data")) {
                if ((s.headers["content-length"]?.toLongOrNull() ?: 0) > MAX_UPLOAD + 1_000_000) throw UserError("The file is larger than 300 MB.")
                s.parseBody(files)
            } else {
                val n = s.headers["content-length"]?.toIntOrNull() ?: 0
                if (n > 5_000_000) throw UserError("The request is too large.")
                val b = ByteArray(n); var got = 0
                while (got < n) { val k = s.inputStream.read(b, got, n - got); if (k < 0) break; got += k }
                files["postData"] = String(b, 0, got, Charsets.UTF_8)
            }
        }
        val path = s.uri.removePrefix("/api").split('/').filter { it.isNotEmpty() }
        val r = Req(s, method, s.uri, files)
        fun m(vararg p: String) = path.size == p.size && p.indices.all { p[it] == "*" || p[it] == path[it] }
        fun vs() = Settings.load()["voice"].obj()

        return when {
            // ----- system -----
            method == "GET" && m("status") -> json(linkedMapOf("version" to Home.VERSION, "home" to Home.dir.path, "cpu" to Runtime.getRuntime().availableProcessors(),
                "ram_gb" to Home.platform.ramGb, "os" to Home.platform.name, "slides_renderer" to null, "phone" to true, "writer" to Llm.describe(),
                "models" to models(), "voices" to Voices.allNames().size, "projects" to Project.recent().size))
            method == "GET" && m("models") -> json(models())
            method == "POST" && m("models", "*", "download") -> {
                val key = path[1]; if (key !in Catalog.CATALOG) throw NotFound()
                val keys = listOf("checker", "listener", "cleaner", key).distinct().filter { !Catalog.installed(it) }
                json(Jobs.submit("download", "Download ${Catalog.CATALOG[key]!!.label}", dedupe = "dl:$key") { say ->
                    for ((i, k) in keys.withIndex()) Catalog.download(k) { f, msg -> say((i + f) / maxOf(1, keys.size), msg) }
                    models()
                })
            }
            method == "DELETE" && m("models", "*") -> {
                if (path[1] !in Catalog.CATALOG) throw NotFound()
                Engines.unload(); Home.platform.releaseHelpers(); Catalog.remove(path[1]); json(models())
            }

            // ----- settings and providers -----
            method == "GET" && m("settings") -> json(Settings.public())
            method == "PUT" && m("settings") -> { Settings.save(r.json()); json(mapOf("settings" to Settings.public(), "writer" to Llm.describe())) }
            method == "POST" && m("providers", "models") -> json(mapOf("models" to cloud(r.json()).models()))
            method == "POST" && m("providers", "test") -> {
                val b = r.json(); if (b["model"].str().isEmpty()) throw UserError("Choose a model first.")
                val t = System.currentTimeMillis()
                val rep = cloud(b).ask("Reply with ok set to the word ready.", mapOf("type" to "object", "properties" to mapOf("ok" to mapOf("type" to "string")), "required" to listOf("ok")), 30)
                json(mapOf("ok" to true, "reply" to rep["ok"], "seconds" to (System.currentTimeMillis() - t) / 1000.0))
            }

            // ----- jobs -----
            method == "GET" && m("jobs") -> json(Jobs.all())
            method == "GET" && m("jobs", "*") -> json(Jobs.get(path[1]))
            method == "POST" && m("jobs", "*", "cancel") -> json(Jobs.cancel(path[1]))
            method == "GET" && m("events") -> events()

            // ----- speech to text -----
            method == "POST" && m("transcribe") -> {
                val (src, _) = save(r, "file", AUDIO)
                json(mapOf("text" to done(Jobs.submit("transcribe", "Transcribe the spoken topic") { say ->
                    try {
                        say(.1, "Listening"); val a = Audio.load(src)
                        if (Audio.trim(a).size < 24000 * .5 || (Audio.levels(a).maxOrNull() ?: -99.0) < -50) throw UserError("Nothing was heard. Check the microphone and try again.")
                        Audio.transcribe(a)
                    } finally { src.delete() }
                })))
            }

            // ----- voices -----
            method == "GET" && m("voices") -> json(Voices.allNames().map { Voices.summary(it) })
            method == "GET" && m("consent-line") -> json(mapOf("line" to Voices.consentLine()))
            method == "POST" && m("voices", "drafts") -> {
                val (src, _) = save(r, "file", AUDIO); val level = r.form("level") ?: "auto"
                json(done(Jobs.submit("clean", "Clean the voice sample") { say -> try { say(.2, "Removing background noise"); Voices.draft(src, level) } finally { src.delete() } }))
            }
            method == "POST" && m("voices", "drafts", "*", "clean") -> {
                val did = path[2]; val level = r.json()["level"].str("auto")
                json(done(Jobs.submit("clean", "Clean the voice sample again") { say -> say(.2, "Removing background noise"); Voices.reclean(did, level) }))
            }
            method == "GET" && m("voices", "drafts", "*", "*") && path[3].endsWith(".wav") -> file(s, Voices.draftFile(path[2], path[3].removeSuffix(".wav")), "audio/wav")
            method == "POST" && m("voices") -> {
                val (src, _) = save(r, "consent", AUDIO)
                val name = r.form("name") ?: ""; val did = r.form("draft_id") ?: ""; val use = r.form("use") ?: "cleaned"
                val line = r.form("line") ?: ""; val adult = r.form("adult").bool()
                @Suppress("UNCHECKED_CAST")
                val res = done(Jobs.submit("voice", "Save voice $name") { say ->
                    try { say(.3, "Checking the consent recording"); Voices.create(name, did, use, src, line, adult).let { listOf(it.first, it.second) } } finally { src.delete() }
                }) as List<Any?>
                val n = res[0].str(); val eng = vs()["engine"].str("turbo")
                val pj = if (Catalog.installed(eng)) Jobs.submit("preview", "Sample clips for $n", dedupe = "pv:$n") { say -> Voices.previews(n, eng, null, say) } else null
                json(mapOf("voice" to Voices.summary(n), "warnings" to res[1], "preview_job" to pj))
            }
            method == "DELETE" && m("voices", "*") -> {
                val n = path[1]; if (n !in Voices.allNames()) throw NotFound()
                val removed = Project.forgetVoice(n); Voices.delete(n); json(mapOf("deleted" to n, "clips_removed" to removed))
            }
            method == "POST" && m("voices", "*", "previews") -> {
                val n = path[1]; if (n !in Voices.allNames()) throw NotFound()
                val b = r.json(); val eng = b["engine"].str().ifEmpty { vs()["engine"].str("turbo") }
                val lines = b["lines"].list().map { it.str().take(400) }.ifEmpty { null }
                json(Jobs.submit("preview", "Sample clips for $n", dedupe = "pv:$n") { say -> Voices.previews(n, eng, lines, say) })
            }
            method == "GET" && m("voices", "*", "previews", "*") -> file(s, Voices.previewFile(path[1], path[3].removeSuffix(".wav").toIntOrNull() ?: throw NotFound()), "audio/wav")
            method == "GET" && m("voices", "*", "*") && path[2].endsWith(".wav") -> file(s, Voices.sampleFile(path[1], path[2].removeSuffix(".wav")), "audio/wav")
            method == "POST" && m("compare") -> compare(r)
            method == "GET" && m("compare", "*", "*") -> {
                if (!Regex("[0-9a-f]{12}").matches(path[1])) throw NotFound()
                file(s, File(Home.compare, "${path[1]}/${path[2].removeSuffix(".wav").toIntOrNull() ?: throw NotFound()}.wav"), "audio/wav")
            }

            // ----- projects -----
            method == "GET" && m("projects") -> json(Project.recent())
            method == "POST" && m("projects", "upload") -> {
                val (src, name) = save(r, "file", setOf(".pptx", ".ppt", ".pptm", ".odp", ".pdf", ".key"))
                val pid = try { Project.fromFile(src, name.substringBeforeLast('.').ifEmpty { "presentation" }, name) } finally { src.delete() }
                json(Project.view(pid))
            }
            method == "POST" && m("projects", "topic") -> {
                val b = r.json(); val topic = b["topic"].str(); val audience = b["audience"].str(); val count = b["count"].int(6); val notes = b["notes"].str()
                json(Jobs.submit("topic", "Create slides: ${topic.take(60)}", dedupe = "topic:$topic:$count") { say ->
                    say(.05, "Connecting to the writing model"); val w = Llm.current()
                    say(.15, "Planning $count slides"); val pid = Project.fromTopic(w, topic, audience, count, notes)
                    say(.6, "Writing the narration"); Project.writeScripts(pid, w, say = { f, msg -> say(.6 + .4 * f, msg) })
                    mapOf("id" to pid)
                })
            }
            method == "GET" && m("projects", "*") -> json(Project.view(path[1]))
            method == "DELETE" && m("projects", "*") -> { Project.delete(path[1]); json(mapOf("deleted" to path[1])) }
            method == "PATCH" && m("projects", "*", "scripts") -> json(Project.updateScripts(path[1], r.json()["scripts"].obj()))
            method == "PUT" && m("projects", "*", "outline") -> { val b = r.json(); json(Project.updateOutline(path[1], b["title"] as? String, b["slides"].list())) }
            method == "POST" && m("projects", "*", "scripts") -> {
                val pid = path[1]; Project.folder(pid); val b = r.json()
                val only = (b["only"] as? List<*>)?.map { it.str() }
                json(Jobs.submit("scripts", "Write narration scripts", project = pid, dedupe = "scripts:$pid") { say ->
                    say(.02, "Connecting to the writing model"); Project.writeScripts(pid, Llm.current(), b["overwrite"].bool(), only, say)
                })
            }
            method == "POST" && m("projects", "*", "narrate") -> narrate(path[1], r.json())
            method == "GET" && m("projects", "*", "audio", "*") -> file(s, Project.clipFile(path[1], path[3]), "audio/mp4")
            method == "GET" && m("projects", "*", "download", "*") -> {
                if (path[3] !in listOf("pptx", "mp4")) throw NotFound()
                val f = Project.outputFile(path[1], path[3]); file(s, f, download = f.name)
            }
            // Slide pictures need PowerPoint or LibreOffice, which a phone does not have; the interface shows titles instead.
            method == "POST" && m("projects", "*", "thumbs") -> { Project.folder(path[1]); json(null) }
            method == "GET" && m("projects", "*", "thumbs", "*") -> err("Not found.", Status.NOT_FOUND)
            else -> err("Not found.", Status.NOT_FOUND)
        }
    }

    private fun narrate(pid: String, b: Map<String, Any?>): Response {
        Project.folder(pid); val vs = Settings.load()["voice"].obj(); val ds = Settings.load()["deck"].obj()
        val voice = b["voice"] as? String; val eng = b["engine"].str().ifEmpty { vs["engine"].str("turbo") }
        val takes = (b["takes"] ?: vs["takes"]).int(1).coerceIn(1, 5); val pause = (b["pause"] ?: vs["pause"]).num(.22)
        val only = (b["only"] as? List<*>)?.map { it.str() }; val redo = b["redo"].list().map { it.str() }.toSet()
        val custom = pron(b["pronunciations"] as? String).ifEmpty { null }
        val build = if (b.containsKey("build")) b["build"].bool() else only == null
        val label = if (b.containsKey("label")) b["label"].bool() else ds["label"].bool(true)
        val silent = (b["silent"] ?: ds["silent_seconds"]).num(5.0)
        val title = if (only != null && only.size == 1) "Narrate slide" else if (build) "Create narrated presentation" else "Narrate slides"
        return json(Jobs.submit("narrate", title, project = pid, dedupe = "narrate:$pid:${Json.write(only)}") { say ->
            val failed = Project.narrateSlides(pid, voice, eng, takes, custom, pause, redo, only) { f, msg -> say(f * if (build) .8 else 1.0, msg) }
            if (failed.isNotEmpty()) throw UserError("Finished slides are saved. Retry to make the rest.\n" + failed.joinToString("\n"))
            if (!build) mapOf("project" to Project.view(pid))
            else { val out = Project.build(pid, label, silent) { f, msg -> say(.8 + .2 * f, msg) }; mapOf("project" to Project.view(pid), "output" to out) }
        })
    }

    private fun compare(r: Req): Response {
        val voice = r.form("voice") ?: ""; val text = (r.form("text") ?: "").take(600)
        if (voice !in Voices.allNames()) throw UserError("Choose a voice first.")
        val eng = Catalog.ready("voice").map { it.key }
        if (eng.isEmpty()) throw UserError("Download a voice model first.")
        val up = if (r.files.containsKey("other") && !r.form("other").isNullOrEmpty()) save(r, "other", AUDIO).first else null
        return json(Jobs.submit("compare", "Blind voice comparison") { say ->
            val d = File(Home.compare, UUID.randomUUID().toString().replace("-", "").take(12)); d.mkdirs()
            val pr = Voices.print(voice); val rows = ArrayList<MutableMap<String, Any?>>(); val clips = ArrayList<FloatArray>()
            try {
                for ((i, k) in eng.withIndex()) {
                    say(i.toDouble() / (eng.size + 1), "Speaking with ${Catalog.CATALOG[k]!!.label}")
                    val (e, _) = Voices.prepare(voice, k); val t = System.currentTimeMillis()
                    val c = Narrate.slide(e, pr, text)
                    rows.add(linkedMapOf("model" to Catalog.CATALOG[k]!!.label, "match" to c.match, "word_errors" to c.wordErrors,
                        "speed" to (System.currentTimeMillis() - t) / 1000.0 / (c.a.size / 24000.0))); clips.add(c.a)
                }
                Engines.unload()
                if (up != null) {
                    val a = Audio.loudness(Audio.trim(Audio.load(up)))
                    rows.add(linkedMapOf("model" to "Your uploaded clip", "match" to Audio.match(pr, a), "word_errors" to Audio.wordErrors(text, Audio.transcribe(a)), "speed" to null)); clips.add(a)
                }
            } finally { up?.delete() }
            val order = rows.indices.shuffled()
            order.mapIndexed { i, k -> Audio.save(File(d, "$i.wav"), clips[k]); LinkedHashMap(rows[k]).also { it["clip"] = "ABCDE"[i].toString(); it["url"] = "/api/compare/${d.name}/$i.wav" } }
        })
    }

    /** Server-sent events: the whole job list whenever anything changes, with keep-alives in between. */
    private fun events(): Response {
        val stream = object : InputStream() {
            var buf = ByteArray(0); var pos = 0; var v = -1L; @Volatile var closed = false
            private fun fill() {
                val nv = Jobs.changes(v, 15000)
                buf = (if (nv != v) { v = nv; "data: ${Json.write(Jobs.all())}\n\n" } else ": keep-alive\n\n").toByteArray(); pos = 0
            }
            override fun read(): Int { if (closed) return -1; if (pos >= buf.size) fill(); return buf[pos++].toInt() and 0xff }
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (closed) return -1
                if (pos >= buf.size) fill()
                val n = minOf(len, buf.size - pos); System.arraycopy(buf, pos, b, off, n); pos += n; return n
            }
            override fun close() { closed = true }
        }
        return newChunkedResponse(Status.OK, "text/event-stream", stream).also { it.addHeader("Cache-Control", "no-store"); it.addHeader("X-Accel-Buffering", "no") }
    }
}
