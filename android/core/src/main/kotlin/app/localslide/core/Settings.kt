package app.localslide.core

import java.io.File

/** Port of settings.py. API keys stay on the phone and are never sent back to the page in full. */
object Settings {
    private val file get() = File(Home.dir, "settings.json")

    fun defaults(): MutableMap<String, Any?> = linkedMapOf(
        "writer" to linkedMapOf<String, Any?>(
            "provider" to "local", "local_model" to "gemma", "temperature" to .5,
            "nim" to linkedMapOf<String, Any?>("base_url" to "https://integrate.api.nvidia.com/v1", "api_key" to "", "model" to ""),
            "openai" to linkedMapOf<String, Any?>("base_url" to "https://api.openai.com/v1", "api_key" to "", "model" to ""),
        ),
        "voice" to linkedMapOf<String, Any?>("engine" to "turbo", "clean_level" to "auto", "takes" to 1L, "pause" to .22, "tail" to .9),
        // No MP4 on the phone: the PowerPoint carries the narration and timings.
        "deck" to linkedMapOf<String, Any?>("label" to true, "video" to false, "silent_seconds" to 5.0),
    )

    @Suppress("UNCHECKED_CAST")
    private fun merge(base: Any?, over: Any?): Any? {
        if (base !is Map<*, *> || over !is Map<*, *>) return deepCopy(over)
        val out = deepCopy(base) as MutableMap<String, Any?>
        for ((k, v) in over) { val key = k.toString(); out[key] = if (out[key] is Map<*, *> && v is Map<*, *>) merge(out[key], v) else deepCopy(v) }
        return out
    }

    @Synchronized
    fun load(): MutableMap<String, Any?> = try {
        merge(defaults(), Json.parse(file.readText())).obj()
    } catch (e: Exception) { defaults() }

    @Synchronized
    fun save(new: Map<String, Any?>): Map<String, Any?> {
        val cur = load(); val n = deepCopy(new).obj()
        for (p in listOf("nim", "openai")) {
            val w = n["writer"] as? MutableMap<String, Any?> ?: continue
            val pv = w[p] as? MutableMap<String, Any?> ?: continue
            val k = pv["api_key"] as? String ?: continue
            if (k == "" || '•' in k) pv["api_key"] = cur["writer"].obj()[p].obj()["api_key"]
        }
        val s = merge(cur, n).obj()
        if (s["writer"].obj()["provider"] !in listOf("local", "nim", "openai")) throw UserError("Unknown provider.")
        val t = File(Home.dir, "settings.tmp"); t.writeText(Json.write(s, true))
        t.setReadable(false, false); t.setReadable(true, true)
        if (!t.renameTo(file)) { file.delete(); t.renameTo(file) }
        return s
    }

    fun keyFor(p: String): String = load()["writer"].obj()[p].obj()["api_key"].str()

    fun public(): Map<String, Any?> {
        val s = load()
        for (p in listOf("nim", "openai")) {
            val pv = s["writer"].obj()[p].obj(); val k = pv["api_key"].str()
            pv["api_key"] = if (k.isNotEmpty()) "••••" + k.takeLast(4) else ""
            pv["key_from_env"] = false
            s["writer"].obj()[p] = pv
        }
        return s
    }
}
