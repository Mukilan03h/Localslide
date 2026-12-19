package app.localslide.core

import org.w3c.dom.Document
import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.ByteArrayInputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import javax.xml.parsers.DocumentBuilderFactory

object NS {
    const val P = "http://schemas.openxmlformats.org/presentationml/2006/main"
    const val A = "http://schemas.openxmlformats.org/drawingml/2006/main"
    const val R = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"
    const val PR = "http://schemas.openxmlformats.org/package/2006/relationships"
    const val CT = "http://schemas.openxmlformats.org/package/2006/content-types"
    const val P14 = "http://schemas.microsoft.com/office/powerpoint/2010/main"
    const val DECL = "xmlns:a=\"$A\" xmlns:p=\"$P\" xmlns:r=\"$R\""
}

/** DOM helpers and a serializer that writes exactly the tree it was given (no namespace rewriting). */
object Xml {
    private val factory = DocumentBuilderFactory.newInstance().apply {
        isNamespaceAware = true
        for (f in listOf("http://apache.org/xml/features/disallow-doctype-decl" to true,
                         "http://xml.org/sax/features/external-general-entities" to false,
                         "http://xml.org/sax/features/external-parameter-entities" to false)) {
            try { setFeature(f.first, f.second) } catch (_: Exception) {}
        }
        try { isExpandEntityReferences = false } catch (_: Exception) {}
    }

    fun parse(b: ByteArray): Document = synchronized(factory) { factory.newDocumentBuilder() }.parse(ByteArrayInputStream(b))

    /** Parse a fragment (with its own xmlns declarations) and adopt it into `doc`. */
    fun frag(doc: Document, xml: String): Element = doc.importNode(parse(xml.toByteArray()).documentElement, true) as Element

    fun write(doc: Document): ByteArray {
        val b = StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\r\n")
        node(b, doc.documentElement)
        return b.toString().toByteArray(Charsets.UTF_8)
    }

    private fun node(b: StringBuilder, n: Node) {
        when (n.nodeType) {
            Node.ELEMENT_NODE -> {
                b.append('<').append(n.nodeName)
                val at = n.attributes
                for (i in 0 until at.length) { val a = at.item(i); b.append(' ').append(a.nodeName).append("=\""); esc(b, a.nodeValue, true); b.append('"') }
                if (!n.hasChildNodes()) { b.append("/>"); return }
                b.append('>')
                var c = n.firstChild
                while (c != null) { node(b, c); c = c.nextSibling }
                b.append("</").append(n.nodeName).append('>')
            }
            Node.TEXT_NODE -> esc(b, n.nodeValue, false)
            Node.CDATA_SECTION_NODE -> esc(b, n.nodeValue, false)
            else -> {}
        }
    }

    private fun esc(b: StringBuilder, s: String, attr: Boolean) {
        for (c in s) when (c) {
            '&' -> b.append("&amp;"); '<' -> b.append("&lt;"); '>' -> b.append("&gt;")
            '"' -> if (attr) b.append("&quot;") else b.append(c)
            '\n' -> if (attr) b.append("&#10;") else b.append(c)
            '\r' -> b.append("&#13;"); '\t' -> if (attr) b.append("&#9;") else b.append(c)
            else -> b.append(c)
        }
    }

    fun esc(s: String): String = StringBuilder().also { esc(it, s, true) }.toString()

    fun kids(e: Node, ns: String, local: String): List<Element> {
        val out = ArrayList<Element>(); var c = e.firstChild
        while (c != null) { if (c is Element && c.namespaceURI == ns && c.localName == local) out.add(c); c = c.nextSibling }
        return out
    }
    fun kid(e: Node, ns: String, local: String): Element? = kids(e, ns, local).firstOrNull()
    fun all(e: Node, ns: String, local: String): List<Element> {
        val l = if (e is Document) e.getElementsByTagNameNS(ns, local) else (e as Element).getElementsByTagNameNS(ns, local)
        return (0 until l.length).map { l.item(it) as Element }
    }
    fun elements(e: Node): List<Element> {
        val out = ArrayList<Element>(); var c = e.firstChild
        while (c != null) { if (c is Element) out.add(c); c = c.nextSibling }
        return out
    }
    fun isA(e: Node?, ns: String, local: String) = e is Element && e.namespaceURI == ns && e.localName == local
}

/** An Office Open XML package held in memory: parts by name (without the leading slash). */
class Pkg(val parts: LinkedHashMap<String, ByteArray>) {
    private val docs = HashMap<String, Document>()

    class Rel(val id: String, val type: String, val target: String, val external: Boolean)

    companion object {
        const val MAX_UNZIPPED = 2_000_000_000L
        fun load(f: File): Pkg {
            val parts = LinkedHashMap<String, ByteArray>()
            ZipFile(f).use { z ->
                var total = 0L
                for (e in z.entries()) {
                    if (e.isDirectory) continue
                    total += maxOf(0, e.size); if (total > MAX_UNZIPPED) throw UserError("This presentation is too large to open safely.")
                    parts[e.name.trimStart('/')] = z.getInputStream(e).use { it.readBytes() }
                }
            }
            return Pkg(parts)
        }
    }

    fun has(name: String) = parts.containsKey(name)
    fun doc(name: String): Document = docs.getOrPut(name) { Xml.parse(parts[name] ?: throw UserError("The presentation is missing $name.")) }
    fun put(name: String, d: Document) { docs[name] = d }
    fun putBytes(name: String, b: ByteArray) { docs.remove(name); parts[name] = b }
    fun remove(name: String) { docs.remove(name); parts.remove(name) }

    fun relsName(part: String): String { val i = part.lastIndexOf('/'); return part.substring(0, i + 1) + "_rels/" + part.substring(i + 1) + ".rels" }

    fun rels(part: String): List<Rel> {
        val n = relsName(part); if (!has(n)) return emptyList()
        return Xml.all(doc(n), NS.PR, "Relationship").map { Rel(it.getAttribute("Id"), it.getAttribute("Type"), it.getAttribute("Target"), it.getAttribute("TargetMode") == "External") }
    }

    fun resolve(from: String, target: String): String {
        if (target.startsWith("/")) return target.trimStart('/')
        val base = from.substringBeforeLast('/', "").split('/').filter { it.isNotEmpty() }.toMutableList()
        for (p in target.split('/')) when (p) { "", "." -> {}; ".." -> if (base.isNotEmpty()) base.removeAt(base.size - 1); else -> base.add(p) }
        return base.joinToString("/")
    }

    fun relTarget(part: String, id: String): String? = rels(part).firstOrNull { it.id == id && !it.external }?.let { resolve(part, it.target) }
    fun relByType(part: String, typeEnd: String): String? = rels(part).firstOrNull { it.type.endsWith(typeEnd) && !it.external }?.let { resolve(part, it.target) }

    fun relsDoc(part: String): Document {
        val n = relsName(part)
        if (!has(n)) { parts[n] = ByteArray(0); put(n, Xml.parse("<Relationships xmlns=\"${NS.PR}\"/>".toByteArray())) }
        return doc(n)
    }

    fun addRel(part: String, type: String, targetPart: String): String {
        val d = relsDoc(part); val ids = Xml.all(d, NS.PR, "Relationship").map { it.getAttribute("Id") }.toSet()
        var k = 1; while ("rId$k" in ids) k++
        val e = d.createElementNS(NS.PR, "Relationship")
        e.setAttribute("Id", "rId$k"); e.setAttribute("Type", type); e.setAttribute("Target", relative(part, targetPart))
        d.documentElement.appendChild(e)
        return "rId$k"
    }

    fun dropRel(part: String, id: String) {
        val d = relsDoc(part)
        Xml.all(d, NS.PR, "Relationship").filter { it.getAttribute("Id") == id }.forEach { it.parentNode.removeChild(it) }
    }

    fun relative(from: String, to: String): String {
        val a = from.substringBeforeLast('/', "").split('/').filter { it.isNotEmpty() }; val b = to.split('/')
        var i = 0; while (i < a.size && i < b.size - 1 && a[i] == b[i]) i++
        return (List(a.size - i) { ".." } + b.drop(i)).joinToString("/")
    }

    fun contentType(partName: String, type: String) {
        val d = doc("[Content_Types].xml")
        if (Xml.all(d, NS.CT, "Override").any { it.getAttribute("PartName") == "/$partName" }) return
        val e = d.createElementNS(NS.CT, "Override"); e.setAttribute("PartName", "/$partName"); e.setAttribute("ContentType", type)
        d.documentElement.appendChild(e)
    }

    fun defaultType(ext: String, type: String) {
        val d = doc("[Content_Types].xml")
        if (Xml.all(d, NS.CT, "Default").any { it.getAttribute("Extension").equals(ext, true) }) return
        val e = d.createElementNS(NS.CT, "Default"); e.setAttribute("Extension", ext); e.setAttribute("ContentType", type)
        d.documentElement.insertBefore(e, d.documentElement.firstChild)
    }

    fun freeName(prefix: String, ext: String): String { var k = 1; while (has("$prefix$k.$ext")) k++; return "$prefix$k.$ext" }

    /** Remove media parts nothing points to any more (old narration clips and icons). */
    private fun dropOrphanMedia() {
        val used = HashSet<String>()
        for (n in parts.keys.toList()) if (n.endsWith(".rels")) {
            val owner = n.replace("_rels/", "").removeSuffix(".rels")
            Xml.all(doc(n), NS.PR, "Relationship").filter { it.getAttribute("TargetMode") != "External" }.forEach { used.add(resolve(owner, it.getAttribute("Target"))) }
        }
        for (n in parts.keys.toList()) if (n.startsWith("ppt/media/") && n !in used) remove(n)
    }

    fun save(f: File) {
        dropOrphanMedia()
        for ((n, d) in docs) parts[n] = Xml.write(d)
        val t = File(f.parentFile, f.name + ".tmp")
        ZipOutputStream(t.outputStream().buffered()).use { z ->
            val order = listOf("[Content_Types].xml") + parts.keys.filter { it != "[Content_Types].xml" }
            for (n in order) {
                val b = parts[n] ?: continue
                val e = ZipEntry(n)
                val stored = n.endsWith(".m4a") || n.endsWith(".png") || n.endsWith(".jpeg") || n.endsWith(".jpg") || n.endsWith(".mp4")
                if (stored) { e.method = ZipEntry.STORED; e.size = b.size.toLong(); e.compressedSize = b.size.toLong(); e.crc = java.util.zip.CRC32().also { it.update(b) }.value }
                z.putNextEntry(e); z.write(b); z.closeEntry()
            }
        }
        if (!t.renameTo(f)) { f.delete(); if (!t.renameTo(f)) throw UserError("Could not save ${f.name}.") }
    }
}
