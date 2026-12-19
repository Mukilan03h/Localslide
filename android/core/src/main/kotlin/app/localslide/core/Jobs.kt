package app.localslide.core

import java.util.UUID

/**
 * Port of jobs.py. One worker runs every heavy task in order, so only one large model is in memory at a time.
 * A job reports progress through say(fraction, message); cancelling turns the next say() into Cancelled.
 */
typealias Say = (Double, String) -> Unit

object Jobs {

    private class Job(val id: String, val kind: String, val title: String, val project: String?, val fn: (Say) -> Any?, val dedupe: String?) {
        var state = "queued"; var progress = 0.0; var message = "Waiting"
        val steps = ArrayList<MutableMap<String, Any?>>()
        var result: Any? = null; var error: String? = null
        val created = now(); var started: Double? = null; var finished: Double? = null
        @Volatile var cancel = false
        fun public(): MutableMap<String, Any?> = linkedMapOf(
            "id" to id, "kind" to kind, "title" to title, "project" to project, "state" to state, "progress" to progress,
            "message" to message, "steps" to steps.map { LinkedHashMap(it) }, "result" to result, "error" to error,
            "created" to created, "started" to started, "finished" to finished)
    }

    private val lock = Object()
    private val jobs = LinkedHashMap<String, Job>()
    private val queue = ArrayList<String>()
    private var version = 0L
    /** Called with the running job whenever someone asks to cancel it (to stop native work quickly). */
    var onCancel: (() -> Unit)? = null

    fun now() = System.currentTimeMillis() / 1000.0

    private fun bump() { version++; lock.notifyAll() }

    fun submit(kind: String, title: String, project: String? = null, dedupe: String? = null, fn: (Say) -> Any?): Map<String, Any?> = synchronized(lock) {
        if (dedupe != null) jobs.values.firstOrNull { it.dedupe == dedupe && it.state in listOf("queued", "running") }?.let { return it.public() }
        val j = Job(UUID.randomUUID().toString().replace("-", "").take(12), kind, title, project, fn, dedupe)
        jobs[j.id] = j; queue.add(j.id)
        while (jobs.size > 200) {
            val old = jobs.values.first(); if (old.state in listOf("queued", "running")) break
            jobs.remove(old.id)
        }
        bump(); j.public()
    }

    fun get(id: String): Map<String, Any?> = synchronized(lock) { (jobs[id] ?: throw NotFound()).public() }

    fun all(): List<Map<String, Any?>> = synchronized(lock) {
        jobs.values.reversed().map { j -> j.public().also { it["position"] = queue.indexOf(j.id).let { p -> if (p >= 0) p + 1 else null } } }
    }

    fun cancel(id: String): Map<String, Any?> {
        val r = synchronized(lock) {
            val j = jobs[id] ?: throw NotFound()
            var running = false
            if (j.state == "queued") { queue.remove(id); j.state = "cancelled"; j.finished = now(); j.message = "Cancelled before it started" }
            else if (j.state == "running") { j.cancel = true; j.message = "Stopping after the current step"; running = true }
            bump(); j.public() to running
        }
        if (r.second) onCancel?.invoke()
        return r.first
    }

    fun wait(id: String, timeoutMs: Long): Map<String, Any?> = synchronized(lock) {
        val end = System.currentTimeMillis() + timeoutMs
        while (jobs[id]!!.state in listOf("queued", "running")) {
            val left = end - System.currentTimeMillis(); if (left <= 0) break
            lock.wait(left)
        }
        jobs[id]!!.public()
    }

    fun changes(since: Long, timeoutMs: Long = 15000): Long = synchronized(lock) {
        if (version == since) lock.wait(timeoutMs)
        version
    }

    /** True when the running job has been asked to stop. */
    fun cancelled(): Boolean = synchronized(lock) { current?.cancel == true }
    private var current: Job? = null

    private fun say(j: Job): Say = { frac, msg ->
        synchronized(lock) {
            if (j.cancel) throw Cancelled()
            j.progress = frac.coerceIn(0.0, 1.0)
            if (msg.isNotEmpty() && msg != j.message) {
                val t = now()
                if (j.steps.isNotEmpty() && j.steps.last()["state"] == "running") { j.steps.last()["state"] = "done"; j.steps.last()["ended"] = t }
                j.steps.add(linkedMapOf("label" to msg, "state" to "running", "started" to t, "ended" to null))
                j.message = msg
            }
            bump()
        }
    }

    private fun worker() {
        while (true) {
            val j = synchronized(lock) {
                while (queue.isEmpty()) lock.wait()
                jobs[queue.removeAt(0)]!!.also { it.state = "running"; it.started = now(); it.message = "Starting"; current = it; bump() }
            }
            try {
                val r = j.fn(say(j))
                synchronized(lock) { j.state = "done"; j.result = r; j.progress = 1.0; j.message = "Finished" }
            } catch (e: Cancelled) {
                synchronized(lock) { j.state = "cancelled"; j.error = e.message; j.message = "Cancelled" }
            } catch (e: Throwable) {
                val cancelledNative = j.cancel && (e.message ?: "").contains("Cancelled")
                synchronized(lock) {
                    if (cancelledNative) { j.state = "cancelled"; j.error = Cancelled().message; j.message = "Cancelled" }
                    else {
                        j.state = "failed"; j.message = "Failed"
                        j.error = when (e) {
                            is UserError -> e.message
                            is OutOfMemoryError -> "The phone ran out of memory. Close other apps, or choose a smaller model."
                            is java.io.IOException -> e.message ?: "A file could not be read or written."
                            else -> if (e is RuntimeException && e.message != null && e.javaClass == RuntimeException::class.java) e.message
                                    else "Unexpected problem: ${e.javaClass.simpleName}: ${e.message}"
                        }
                        if (e !is UserError) e.printStackTrace()
                    }
                }
            }
            synchronized(lock) {
                val t = now(); j.finished = t; current = null
                for (s in j.steps) if (s["state"] == "running") { s["state"] = if (j.state == "done") "done" else j.state; s["ended"] = t }
                bump()
            }
        }
    }

    init { Thread(::worker, "localslide-worker").apply { isDaemon = true; start() } }
}
