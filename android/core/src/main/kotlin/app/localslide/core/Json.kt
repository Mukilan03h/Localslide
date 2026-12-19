package app.localslide.core

/** Small JSON reader and writer: objects are LinkedHashMap, arrays are ArrayList, numbers Long or Double. */
object Json {
    fun parse(text: String): Any? = Parser(text).run { val v = value(); ws(); if (i != s.length) err("extra text"); v }

    fun write(v: Any?, indent: Boolean = false): String = StringBuilder().also { out(it, v, indent, 0) }.toString()

    private fun out(b: StringBuilder, v: Any?, pretty: Boolean, lvl: Int) {
        fun nl(l: Int) { if (pretty) { b.append('\n'); repeat(l) { b.append(' ') } } }
        when (v) {
            null -> b.append("null")
            is String -> str(b, v)
            is Boolean -> b.append(v)
            is Int, is Long, is Short, is Byte -> b.append(v.toString())
            is Number -> num(b, v.toDouble())
            is Map<*, *> -> {
                b.append('{'); var first = true
                for ((k, x) in v) {
                    if (!first) b.append(','); first = false
                    nl(lvl + 1); str(b, k.toString()); b.append(if (pretty) ": " else ":"); out(b, x, pretty, lvl + 1)
                }
                if (!first) nl(lvl); b.append('}')
            }
            is Iterable<*> -> {
                b.append('['); var first = true
                for (x in v) { if (!first) b.append(','); first = false; nl(lvl + 1); out(b, x, pretty, lvl + 1) }
                if (!first) nl(lvl); b.append(']')
            }
            is Array<*> -> out(b, v.toList(), pretty, lvl)
            is FloatArray -> out(b, v.toList(), pretty, lvl)
            is DoubleArray -> out(b, v.toList(), pretty, lvl)
            else -> str(b, v.toString())
        }
    }

    private fun num(b: StringBuilder, d: Double) {
        if (d.isNaN() || d.isInfinite()) b.append("null")
        else if (d == Math.rint(d) && Math.abs(d) < 1e15) b.append(d.toLong()).append(".0")
        else b.append(d.toString())
    }

    private fun str(b: StringBuilder, s: String) {
        b.append('"')
        for (c in s) when {
            c == '"' -> b.append("\\\""); c == '\\' -> b.append("\\\\")
            c == '\n' -> b.append("\\n"); c == '\r' -> b.append("\\r"); c == '\t' -> b.append("\\t")
            c < ' ' || c == '\u2028' || c == '\u2029' -> b.append(String.format("\\u%04x", c.code))
            else -> b.append(c)
        }
        b.append('"')
    }

    class JsonError(msg: String) : IllegalArgumentException(msg)

    private class Parser(val s: String) {
        var i = 0
        fun err(m: String): Nothing = throw JsonError("$m at $i")
        fun ws() { while (i < s.length && s[i].isWhitespace()) i++ }
        fun value(): Any? {
            ws(); if (i >= s.length) err("unexpected end")
            return when (val c = s[i]) {
                '{' -> obj(); '[' -> arr(); '"' -> string()
                't' -> lit("true", true); 'f' -> lit("false", false); 'n' -> lit("null", null)
                else -> if (c == '-' || c.isDigit()) number() else err("unexpected '$c'")
            }
        }
        fun lit(w: String, v: Any?): Any? { if (!s.startsWith(w, i)) err("bad literal"); i += w.length; return v }
        fun obj(): Map<String, Any?> {
            val m = LinkedHashMap<String, Any?>(); i++; ws()
            if (i < s.length && s[i] == '}') { i++; return m }
            while (true) {
                ws(); if (i >= s.length || s[i] != '"') err("expected key")
                val k = string(); ws(); if (i >= s.length || s[i] != ':') err("expected ':'"); i++
                m[k] = value(); ws()
                if (i >= s.length) err("unexpected end")
                if (s[i] == ',') { i++; continue }
                if (s[i] == '}') { i++; return m }
                err("expected ',' or '}'")
            }
        }
        fun arr(): List<Any?> {
            val l = ArrayList<Any?>(); i++; ws()
            if (i < s.length && s[i] == ']') { i++; return l }
            while (true) {
                l.add(value()); ws()
                if (i >= s.length) err("unexpected end")
                if (s[i] == ',') { i++; continue }
                if (s[i] == ']') { i++; return l }
                err("expected ',' or ']'")
            }
        }
        fun string(): String {
            val b = StringBuilder(); i++
            while (true) {
                if (i >= s.length) err("unterminated string")
                val c = s[i++]
                when {
                    c == '"' -> return b.toString()
                    c == '\\' -> {
                        if (i >= s.length) err("bad escape")
                        when (val e = s[i++]) {
                            '"' -> b.append('"'); '\\' -> b.append('\\'); '/' -> b.append('/')
                            'b' -> b.append('\b'); 'f' -> b.append('\u000c'); 'n' -> b.append('\n'); 'r' -> b.append('\r'); 't' -> b.append('\t')
                            'u' -> { if (i + 4 > s.length) err("bad escape"); b.append(s.substring(i, i + 4).toInt(16).toChar()); i += 4 }
                            else -> err("bad escape \\$e")
                        }
                    }
                    c < ' ' -> err("control character in string")
                    else -> b.append(c)
                }
            }
        }
        fun number(): Any {
            val st = i
            if (s[i] == '-') i++
            while (i < s.length && s[i].isDigit()) i++
            var frac = false
            if (i < s.length && s[i] == '.') { frac = true; i++; while (i < s.length && s[i].isDigit()) i++ }
            if (i < s.length && (s[i] == 'e' || s[i] == 'E')) { frac = true; i++; if (i < s.length && (s[i] == '+' || s[i] == '-')) i++; while (i < s.length && s[i].isDigit()) i++ }
            val t = s.substring(st, i); if (t == "-" || t.isEmpty()) err("bad number")
            return if (frac) t.toDouble() else t.toLongOrNull() ?: t.toDouble()
        }
    }
}

// Convenience accessors for parsed JSON.
@Suppress("UNCHECKED_CAST")
fun Any?.obj(): MutableMap<String, Any?> = (this as? MutableMap<String, Any?>) ?: (this as? Map<String, Any?>)?.toMutableMap() ?: LinkedHashMap()
fun Any?.list(): List<Any?> = (this as? List<Any?>) ?: emptyList()
fun Any?.str(def: String = ""): String = when (this) { null -> def; is String -> this; else -> this.toString() }
fun Any?.num(def: Double = 0.0): Double = when (this) { is Number -> this.toDouble(); is String -> this.toDoubleOrNull() ?: def; else -> def }
fun Any?.bool(def: Boolean = false): Boolean = when (this) { is Boolean -> this; is String -> this == "true" || this == "1" || this == "on"; is Number -> this.toDouble() != 0.0; null -> def; else -> def }
fun Any?.int(def: Int = 0): Int = when (this) { is Number -> this.toInt(); is String -> this.toDoubleOrNull()?.toInt() ?: def; else -> def }

/** Deep-copy a parsed JSON value so it can be changed safely. */
fun deepCopy(v: Any?): Any? = when (v) {
    is Map<*, *> -> LinkedHashMap<String, Any?>().also { m -> v.forEach { (k, x) -> m[k.toString()] = deepCopy(x) } }
    is List<*> -> ArrayList<Any?>().also { l -> v.forEach { l.add(deepCopy(it)) } }
    else -> v
}
