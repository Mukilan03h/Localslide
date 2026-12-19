package app.localslide.core

import org.w3c.dom.Document
import org.w3c.dom.Element
import java.io.File
import java.util.zip.ZipFile
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong

/** Port of deck.py: read, create and narrate .pptx files. The uploaded file is never changed. */
object Deck {
    const val TAG = "Narrator audio"
    const val TAIL = 0.9
    val DECOR = setOf("Footer", "Slide number", "Subtitle", "Narrator label")
    const val INK = "151311"; const val MUTED = "8A847A"; const val ACCENT = "FF4F1F"; const val ACCENT2 = "E8E2D5"
    private const val SLIDE_CT = "application/vnd.openxmlformats-officedocument.presentationml.slide+xml"
    private const val NOTES_CT = "application/vnd.openxmlformats-officedocument.presentationml.notesSlide+xml"
    private const val NOTESM_CT = "application/vnd.openxmlformats-officedocument.presentationml.notesMaster+xml"
    private const val THEME_CT = "application/vnd.openxmlformats-officedocument.theme+xml"
    private const val RT = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"

    class Slide(val part: String, val id: String)

    // ---------- opening ----------

    fun openDeck(f: File, name: String = f.name): Pkg {
        if (!name.lowercase().endsWith(".pptx")) throw UserError("Save the file as .pptx in PowerPoint first. Old .ppt, .pptm, PDF and Google Slides files are not accepted.")
        val head = f.inputStream().use { val b = ByteArray(8); val n = it.read(b); b.copyOf(max(0, n)) }
        if (head.size >= 4 && head[0] == 0xd0.toByte() && head[1] == 0xcf.toByte() && head[2] == 0x11.toByte() && head[3] == 0xe0.toByte())
            throw UserError("This file is password-protected or in the old PowerPoint format. Remove the password or save it as .pptx.")
        try { ZipFile(f).close() } catch (e: Exception) { throw UserError("This file is damaged or is not a real .pptx file.") }
        val pkg = try { Pkg.load(f) } catch (e: UserError) { throw e } catch (e: Exception) { throw UserError("PowerPoint content could not be read (${e.javaClass.simpleName}).") }
        try { if (slides(pkg).isEmpty()) throw UserError("This presentation has no slides.") }
        catch (e: UserError) { throw e } catch (e: Exception) { throw UserError("PowerPoint content could not be read (${e.javaClass.simpleName}).") }
        return pkg
    }

    fun presPart(pkg: Pkg) = pkg.relByType("", "/officeDocument") ?: "ppt/presentation.xml"

    fun slides(pkg: Pkg): List<Slide> {
        val pres = presPart(pkg); val d = pkg.doc(pres)
        val lst = Xml.kid(d.documentElement, NS.P, "sldIdLst") ?: return emptyList()
        return Xml.kids(lst, NS.P, "sldId").mapNotNull { e ->
            pkg.relTarget(pres, e.getAttributeNS(NS.R, "id"))?.let { Slide(it, e.getAttribute("id")) }
        }
    }

    fun slideIds(f: File) = slides(Pkg.load(f)).map { it.id }

    // ---------- text ----------

    private fun paraText(p: Element): String {
        val b = StringBuilder()
        for (c in Xml.elements(p)) when {
            Xml.isA(c, NS.A, "r") || Xml.isA(c, NS.A, "fld") -> b.append(Xml.kid(c, NS.A, "t")?.textContent ?: "")
            Xml.isA(c, NS.A, "br") -> b.append('\u000b')
        }
        return b.toString()
    }

    fun frameText(txBody: Element?): String = txBody?.let { Xml.kids(it, NS.A, "p").joinToString("\n") { p -> paraText(p) } } ?: ""

    private fun shapeName(e: Element): String = Xml.all(e, NS.P, "cNvPr").firstOrNull()?.getAttribute("name") ?: ""
    private fun shapeId(e: Element): String = Xml.all(e, NS.P, "cNvPr").firstOrNull()?.getAttribute("id") ?: ""

    private fun shapes(tree: Element): List<Element> = Xml.elements(tree).filter {
        it.namespaceURI == NS.P && it.localName in setOf("sp", "grpSp", "graphicFrame", "cxnSp", "pic", "contentPart")
    }

    private fun placeholderType(sp: Element): String? {
        val nv = Xml.kid(sp, NS.P, "nvSpPr") ?: return null
        val ph = Xml.kid(Xml.kid(nv, NS.P, "nvPr") ?: return null, NS.P, "ph") ?: return null
        return ph.getAttribute("type").ifEmpty { "obj" }
    }

    private fun texts(tree: Element, out: MutableList<String>) {
        for (s in shapes(tree)) {
            if (shapeName(s) in DECOR) continue
            when (s.localName) {
                "grpSp" -> texts(s, out)
                "sp" -> { val t = frameText(Xml.kid(s, NS.P, "txBody")); if (t.isNotBlank()) out.add(t.replace('\u000b', '\n').trim()) }
                "graphicFrame" -> Xml.all(s, NS.A, "tbl").firstOrNull()?.let { tbl ->
                    out.add(Xml.kids(tbl, NS.A, "tr").joinToString("\n") { tr -> Xml.kids(tr, NS.A, "tc").joinToString(" | ") { tc -> frameText(Xml.kid(tc, NS.A, "txBody")) } })
                }
            }
        }
    }

    private fun tree(d: Document): Element = Xml.kid(Xml.kid(d.documentElement, NS.P, "cSld")!!, NS.P, "spTree")!!

    private fun titleShape(tree: Element) = shapes(tree).firstOrNull { it.localName == "sp" && placeholderType(it) in setOf("title", "ctrTitle") }

    fun notesBody(pkg: Pkg, slidePart: String): Element? {
        val np = pkg.relByType(slidePart, "/notesSlide") ?: return null
        val nd = pkg.doc(np)
        return shapes(tree(nd)).firstOrNull { it.localName == "sp" && placeholderType(it) == "body" }
    }

    fun read(f: File, name: String = f.name): List<MutableMap<String, Any?>> {
        val pkg = openDeck(f, name)
        return slides(pkg).mapIndexed { i0, sl ->
            val i = i0 + 1; val d = pkg.doc(sl.part); val t = tree(d)
            val title = titleShape(t)?.let { frameText(Xml.kid(it, NS.P, "txBody")).trim() } ?: ""
            val body = ArrayList<String>().also { texts(t, it) }.filter { it != title }
            val notes = notesBody(pkg, sl.part)?.let { frameText(Xml.kid(it, NS.P, "txBody")).trim() } ?: ""
            val warn = ArrayList<String>()
            if (Xml.kid(d.documentElement, NS.P, "timing") != null && Xml.all(d, NS.P, "cTn").any { it.getAttribute("nodeType") == "clickEffect" })
                warn.add("has click animations that the timer will not wait for")
            if (shapes(t).any { s -> (Xml.all(s, NS.A, "audioFile").isNotEmpty() || Xml.all(s, NS.A, "videoFile").isNotEmpty()) && shapeName(s) != TAG })
                warn.add("already has audio or video, which may overlap")
            if (body.isEmpty() && title.isEmpty()) warn.add("has no readable text, so write its script yourself")
            val show = d.documentElement.getAttribute("show")
            linkedMapOf("n" to i, "title" to title.ifEmpty { "Slide $i" }, "text" to body.joinToString("\n"), "notes" to notes,
                "hidden" to (show == "0" || show == "false"), "warn" to warn)
        }
    }

    // ---------- creating a deck from an outline ----------

    private fun emu(inches: Double) = (inches * 914400).roundToLong()
    private const val W = 12192000L; private const val H = 6858000L
    private const val STYLE = "<p:style><a:lnRef idx=\"1\"><a:schemeClr val=\"accent1\"/></a:lnRef><a:fillRef idx=\"3\"><a:schemeClr val=\"accent1\"/></a:fillRef><a:effectRef idx=\"2\"><a:schemeClr val=\"accent1\"/></a:effectRef><a:fontRef idx=\"minor\"><a:schemeClr val=\"lt1\"/></a:fontRef></p:style><p:txBody><a:bodyPr rtlCol=\"0\" anchor=\"ctr\"/><a:lstStyle/><a:p><a:pPr algn=\"ctr\"/></a:p></p:txBody>"

    private fun xfrm(x: Long, y: Long, w: Long, h: Long) = "<a:xfrm><a:off x=\"$x\" y=\"$y\"/><a:ext cx=\"$w\" cy=\"$h\"/></a:xfrm>"

    private fun rect(id: Int, name: String, x: Long, y: Long, w: Long, h: Long, color: String, geom: String = "rect") =
        "<p:sp><p:nvSpPr><p:cNvPr id=\"$id\" name=\"${Xml.esc(name)}\"/><p:cNvSpPr/><p:nvPr/></p:nvSpPr><p:spPr>${xfrm(x, y, w, h)}<a:prstGeom prst=\"$geom\"><a:avLst/></a:prstGeom><a:solidFill><a:srgbClr val=\"$color\"/></a:solidFill><a:ln><a:noFill/></a:ln>${if (geom == "rect") "<a:effectLst/>" else ""}</p:spPr>$STYLE</p:sp>"

    private fun run(text: String, size: Int, color: String, bold: Boolean? = null, font: String? = "Calibri") =
        "<a:r><a:rPr lang=\"en-US\" sz=\"${size * 100}\"${if (bold != null) " b=\"${if (bold) 1 else 0}\"" else ""} dirty=\"0\"><a:solidFill><a:srgbClr val=\"$color\"/></a:solidFill>${if (font != null) "<a:latin typeface=\"$font\"/>" else ""}</a:rPr><a:t>${Xml.esc(text)}</a:t></a:r>"

    private fun textbox(id: Int, name: String, x: Long, y: Long, w: Long, h: Long, paras: String, wrap: String = "square") =
        "<p:sp><p:nvSpPr><p:cNvPr id=\"$id\" name=\"${Xml.esc(name)}\"/><p:cNvSpPr txBox=\"1\"/><p:nvPr/></p:nvSpPr><p:spPr>${xfrm(x, y, w, h)}<a:prstGeom prst=\"rect\"><a:avLst/></a:prstGeom><a:noFill/></p:spPr><p:txBody><a:bodyPr wrap=\"$wrap\" rtlCol=\"0\"><a:spAutoFit/></a:bodyPr><a:lstStyle/>$paras</p:txBody></p:sp>"

    private fun label(id: Int, name: String, x: Long, y: Long, w: Long, h: Long, text: String, size: Int, color: String, algn: String = "l", font: String? = "Calibri", bold: Boolean? = false, wrap: String = "square") =
        textbox(id, name, x, y, w, h, "<a:p><a:pPr algn=\"$algn\"/>${run(text, size, color, bold, font)}</a:p>", wrap)

    private fun title(text: String, size: Int, x: Long, y: Long, w: Long, h: Long, color: String) =
        "<p:sp><p:nvSpPr><p:cNvPr id=\"2\" name=\"Title 1\"/><p:cNvSpPr><a:spLocks noGrp=\"1\"/></p:cNvSpPr><p:nvPr><p:ph type=\"title\"/></p:nvPr></p:nvSpPr><p:spPr>${xfrm(x, y, w, h)}</p:spPr><p:txBody><a:bodyPr wrap=\"square\" anchor=\"${if (size > 40) "b" else "ctr"}\"><a:normAutofit/></a:bodyPr><a:lstStyle/><a:p><a:pPr algn=\"l\"><a:defRPr sz=\"${size * 100}\" b=\"1\"><a:solidFill><a:srgbClr val=\"$color\"/></a:solidFill><a:latin typeface=\"Calibri\"/></a:defRPr></a:pPr>${run(text, size, color, true)}</a:p></p:txBody></p:sp>"

    private fun slideXml(shapes: String) =
        "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\r\n<p:sld ${NS.DECL}><p:cSld><p:spTree><p:nvGrpSpPr><p:cNvPr id=\"1\" name=\"\"/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr><p:grpSpPr/>$shapes</p:spTree></p:cSld><p:clrMapOvr><a:masterClrMapping/></p:clrMapOvr></p:sld>"

    private fun template(): Pkg {
        val b = Deck::class.java.getResourceAsStream("/localslide/blank.pptx")?.use { it.readBytes() } ?: throw IllegalStateException("template missing")
        val t = File.createTempFile("blank", ".pptx"); try { t.writeBytes(b); return Pkg.load(t) } finally { t.delete() }
    }

    /** A clean, editable 16:9 deck: dark title slide, then light content slides with an accent bar,
     *  styled bullets, an optional dark code panel and a footer with the slide number. */
    fun create(deckTitle: String, slides: List<Map<String, Any?>>, out: File) {
        val pkg = template(); val pres = presPart(pkg)
        val master = pkg.relTarget(pres, Xml.kids(Xml.kid(pkg.doc(pres).documentElement, NS.P, "sldMasterIdLst")!!, NS.P, "sldMasterId")[0].getAttributeNS(NS.R, "id"))!!
        val layouts = Xml.all(pkg.doc(master), NS.P, "sldLayoutId").mapNotNull { pkg.relTarget(master, it.getAttributeNS(NS.R, "id")) }
        val layout = layouts.getOrElse(5) { layouts.last() }   // "Title Only"
        val xml = ArrayList<String>()
        // title slide
        xml.add(slideXml(rect(3, "Background", 0, 0, W, H, INK) + title(deckTitle, 48, emu(.9), emu(1.6), emu(11.2), emu(2.8), "FFFFFF") +
            rect(4, "Accent", emu(.9), emu(4.55), emu(1.4), emu(.09), ACCENT) + rect(5, "Accent 2", emu(2.3), emu(4.55), emu(.7), emu(.09), ACCENT2) +
            label(6, "Subtitle", emu(.9), emu(4.85), emu(11.0), emu(.5), "Narrated lecture", 18, "A9AECB")))
        val n = slides.size + 1
        for ((k0, d) in slides.withIndex()) {
            val k = k0 + 2
            val code = d["code"].str().trim('\n')
            val bl = d["bullets"].list().map { it.str() }.filter { it.isNotBlank() }
            val sb = StringBuilder()
            sb.append(title(d["title"].str(), 34, emu(.8), emu(.45), emu(11.7), emu(1.0), INK))
            sb.append(rect(3, "Accent bar", 0, 0, emu(.14), H, ACCENT))
            sb.append(rect(4, "Divider", emu(.82), emu(1.5), emu(.9), emu(.05), ACCENT2))
            val w = if (code.isNotEmpty()) 5.6 else 11.4
            val size = if (bl.size <= 3 && code.isEmpty()) 24 else 21
            val paras = bl.joinToString("") { b ->
                "<a:p><a:pPr marL=\"342900\" indent=\"-342900\"><a:lnSpc><a:spcPct val=\"110000\"/></a:lnSpc><a:spcAft><a:spcPts val=\"1600\"/></a:spcAft><a:buClr><a:srgbClr val=\"$ACCENT\"/></a:buClr><a:buSzPct val=\"60000\"/><a:buFont typeface=\"Arial\"/><a:buChar char=\"\u25A0\"/></a:pPr>${run(b, size, "2B3045")}</a:p>"
            }.ifEmpty { "<a:p><a:endParaRPr lang=\"en-US\"/></a:p>" }
            sb.append(textbox(5, "TextBox 4", emu(.8), emu(1.95), emu(w), emu(4.6), paras))
            var id = 6
            if (code.isNotEmpty()) {
                val lines = code.split("\n")
                val cs = max(11, min(17, min(330 / max(lines.size, 1), 600 / max(1, lines.maxOf { it.length }))))
                val hh = emu(max(1.2, min(4.9, lines.size * cs * 1.3 / 72 + .55)))
                sb.append(rect(id++, "Code panel", emu(6.75), emu(1.95), emu(5.85), hh, INK))
                for ((i, c) in listOf("FF5F57", "FEBC2E", "28C840").withIndex())
                    sb.append(rect(id++, "Code dot", emu(6.95 + i * .22), emu(2.1), emu(.12), emu(.12), c, "ellipse"))
                sb.append(textbox(id++, "Code", emu(6.9), emu(2.35), emu(5.6), hh - emu(.45),
                    lines.joinToString("") { l -> "<a:p>${run(l, cs, "E6E8F5", null, "Consolas")}</a:p>" }, "none"))
            }
            sb.append(label(id++, "Footer", emu(.8), H - emu(.55), emu(8.0), emu(.35), deckTitle, 10, MUTED))
            sb.append(label(id, "Slide number", W - emu(1.6), H - emu(.55), emu(.9), emu(.35), "$k / $n", 10, MUTED, "r"))
            xml.add(slideXml(sb.toString()))
        }
        val pd = pkg.doc(pres); val lst = Xml.kid(pd.documentElement, NS.P, "sldIdLst")!!
        for ((i, x) in xml.withIndex()) {
            val part = "ppt/slides/slide${i + 1}.xml"
            pkg.putBytes(part, x.toByteArray())
            pkg.addRel(part, "$RT/slideLayout", layout)
            pkg.contentType(part, SLIDE_CT)
            val rid = pkg.addRel(pres, "$RT/slide", part)
            val e = pd.createElementNS(NS.P, "p:sldId"); e.setAttribute("id", (256 + i).toString()); e.setAttributeNS(NS.R, "r:id", rid)
            lst.appendChild(e)
        }
        setCoreText(pkg, "title", deckTitle)
        out.parentFile?.mkdirs(); pkg.save(out)
    }

    private fun setCoreText(pkg: Pkg, field: String, value: String, append: Boolean = false) {
        val core = pkg.relByType("", "/core-properties") ?: return
        val d = pkg.doc(core); val dc = "http://purl.org/dc/elements/1.1/"
        val e = Xml.all(d, dc, field).firstOrNull() ?: d.createElementNS(dc, "dc:$field").also { d.documentElement.appendChild(it) }
        if (append) { if ("AI-generated" !in e.textContent) e.textContent = (e.textContent + " " + value).trim() } else e.textContent = value
    }

    // ---------- narration ----------

    class ClipIn(val file: File, val seconds: Double, val script: String)

    private val ICON = java.util.Base64.getDecoder().decode(
        "iVBORw0KGgoAAAANSUhEUgAAAAgAAAAICAYAAADED76LAAAAD0lEQVR4nGNgGAUMDAwMAAEIAAGRKR9tAAAAAElFTkSuQmCC")

    private fun removeOld(pkg: Pkg, part: String, d: Document) {
        val t = tree(d)
        for (sh in shapes(t).filter { shapeName(it) == TAG }) {
            val sid = shapeId(sh)
            for (tg in Xml.all(d, NS.P, "spTgt").filter { it.getAttribute("spid") == sid }) {
                var n: org.w3c.dom.Node? = tg
                while (n != null && !(Xml.isA(n, NS.P, "audio") || (Xml.isA(n, NS.P, "par") && (n.parentNode?.parentNode as? Element)?.getAttribute("nodeType") == "mainSeq"))) n = n.parentNode
                if (n?.parentNode != null) n.parentNode.removeChild(n)
            }
            val ids = HashSet<String>()
            fun walk(e: Element) { val at = e.attributes; for (i in 0 until at.length) { val a = at.item(i); if (a.namespaceURI == NS.R && a.nodeValue.isNotEmpty()) ids.add(a.nodeValue) }; Xml.elements(e).forEach { walk(it) } }
            walk(sh)
            sh.parentNode.removeChild(sh)
            val still = HashSet<String>()
            fun walk2(e: Element) { val at = e.attributes; for (i in 0 until at.length) { val a = at.item(i); if (a.namespaceURI == NS.R) still.add(a.nodeValue) }; Xml.elements(e).forEach { walk2(it) } }
            walk2(d.documentElement)
            ids.filter { it !in still }.forEach { pkg.dropRel(part, it) }
        }
    }

    private fun advance(d: Document, ms: Long) {
        val root = d.documentElement
        var ts = Xml.all(d, NS.P, "transition")
        if (ts.isEmpty()) {
            val t = d.createElementNS(NS.P, "p:transition")
            val after = Xml.kid(root, NS.P, "clrMapOvr") ?: Xml.kid(root, NS.P, "cSld")!!
            root.insertBefore(t, after.nextSibling); ts = listOf(t)
        }
        for (t in ts) { t.setAttribute("advClick", "0"); t.setAttribute("advTm", ms.toString()) }
    }

    private fun timing(d: Document, spid: Int, ms: Long) {
        val x = d.documentElement; val P = NS.P
        var t = Xml.kid(x, P, "timing")
        if (t == null) {
            t = Xml.frag(d, "<p:timing xmlns:p=\"$P\"><p:tnLst><p:par><p:cTn id=\"1\" dur=\"indefinite\" restart=\"never\" nodeType=\"tmRoot\"><p:childTnLst/></p:cTn></p:par></p:tnLst></p:timing>")
            val ext = Xml.kid(x, P, "extLst"); if (ext != null) x.insertBefore(t, ext) else x.appendChild(t)
        }
        val root = Xml.kid(Xml.all(t, P, "cTn").first { it.getAttribute("nodeType") == "tmRoot" }, P, "childTnLst")!!
        var nid = Xml.all(t, P, "cTn").maxOf { it.getAttribute("id").toIntOrNull() ?: 0 } + 1
        var main = Xml.all(t, P, "cTn").firstOrNull { it.getAttribute("nodeType") == "mainSeq" }
        if (main == null) {
            val seq = Xml.frag(d, "<p:seq xmlns:p=\"$P\" concurrent=\"1\" nextAc=\"seek\"><p:cTn id=\"$nid\" dur=\"indefinite\" nodeType=\"mainSeq\"><p:childTnLst/></p:cTn><p:prevCondLst><p:cond evt=\"onPrev\" delay=\"0\"><p:tgtEl><p:sldTgt/></p:tgtEl></p:cond></p:prevCondLst><p:nextCondLst><p:cond evt=\"onNext\" delay=\"0\"><p:tgtEl><p:sldTgt/></p:tgtEl></p:cond></p:nextCondLst></p:seq>")
            root.insertBefore(seq, root.firstChild); main = Xml.kid(seq, P, "cTn"); nid++
        }
        val seqId = main!!.getAttribute("id")
        val kids = Xml.kid(main, P, "childTnLst")!!
        kids.insertBefore(Xml.frag(d, "<p:par xmlns:p=\"$P\"><p:cTn id=\"$nid\" fill=\"hold\"><p:stCondLst><p:cond delay=\"indefinite\"/><p:cond evt=\"onBegin\" delay=\"0\"><p:tn val=\"$seqId\"/></p:cond></p:stCondLst><p:childTnLst><p:par><p:cTn id=\"${nid + 1}\" fill=\"hold\"><p:stCondLst><p:cond delay=\"0\"/></p:stCondLst><p:childTnLst><p:par><p:cTn id=\"${nid + 2}\" presetID=\"1\" presetClass=\"mediacall\" presetSubtype=\"0\" fill=\"hold\" nodeType=\"afterEffect\"><p:stCondLst><p:cond delay=\"0\"/></p:stCondLst><p:childTnLst><p:cmd type=\"call\" cmd=\"playFrom(0.0)\"><p:cBhvr><p:cTn id=\"${nid + 3}\" dur=\"$ms\" fill=\"hold\"/><p:tgtEl><p:spTgt spid=\"$spid\"/></p:tgtEl></p:cBhvr></p:cmd></p:childTnLst></p:cTn></p:par></p:childTnLst></p:cTn></p:par></p:childTnLst></p:cTn></p:par>"), kids.firstChild)
        root.appendChild(Xml.frag(d, "<p:audio xmlns:p=\"$P\"><p:cMediaNode vol=\"100000\" showWhenStopped=\"0\"><p:cTn id=\"${nid + 4}\" fill=\"hold\" display=\"0\"><p:stCondLst><p:cond delay=\"indefinite\"/></p:stCondLst><p:endCondLst><p:cond evt=\"onStopAudio\" delay=\"0\"><p:tgtEl><p:sldTgt/></p:tgtEl></p:cond></p:endCondLst></p:cTn><p:tgtEl><p:spTgt spid=\"$spid\"/></p:tgtEl></p:cMediaNode></p:audio>"))
    }

    private fun ensureNotesMaster(pkg: Pkg): String {
        val pres = presPart(pkg)
        pkg.relByType(pres, "/notesMaster")?.let { return it }
        val tpl = template(); val tm = tpl.relByType(presPart(tpl), "/notesMaster")!!; val tth = tpl.relByType(tm, "/theme")!!
        val master = pkg.freeName("ppt/notesMasters/notesMaster", "xml"); val theme = pkg.freeName("ppt/theme/theme", "xml")
        pkg.putBytes(master, tpl.parts[tm]!!); pkg.putBytes(theme, tpl.parts[tth]!!)
        pkg.addRel(master, "$RT/theme", theme)
        pkg.contentType(master, NOTESM_CT); pkg.contentType(theme, THEME_CT)
        val rid = pkg.addRel(pres, "$RT/notesMaster", master)
        val pd = pkg.doc(pres).documentElement
        val lst = pkg.doc(pres).createElementNS(NS.P, "p:notesMasterIdLst")
        val id = pkg.doc(pres).createElementNS(NS.P, "p:notesMasterId"); id.setAttributeNS(NS.R, "r:id", rid); lst.appendChild(id)
        val after = Xml.kid(pd, NS.P, "sldMasterIdLst")
        pd.insertBefore(lst, after?.nextSibling ?: pd.firstChild)
        return master
    }

    private fun setNotes(pkg: Pkg, slidePart: String, text: String) {
        var body = notesBody(pkg, slidePart)
        if (body == null && pkg.relByType(slidePart, "/notesSlide") == null) {
            val master = ensureNotesMaster(pkg)
            val np = pkg.freeName("ppt/notesSlides/notesSlide", "xml")
            pkg.putBytes(np, ("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\r\n<p:notes ${NS.DECL}><p:cSld><p:spTree><p:nvGrpSpPr><p:cNvPr id=\"1\" name=\"\"/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr><p:grpSpPr><a:xfrm><a:off x=\"0\" y=\"0\"/><a:ext cx=\"0\" cy=\"0\"/><a:chOff x=\"0\" y=\"0\"/><a:chExt cx=\"0\" cy=\"0\"/></a:xfrm></p:grpSpPr>" +
                "<p:sp><p:nvSpPr><p:cNvPr id=\"2\" name=\"Slide Image Placeholder 1\"/><p:cNvSpPr><a:spLocks noGrp=\"1\" noRot=\"1\" noChangeAspect=\"1\"/></p:cNvSpPr><p:nvPr><p:ph type=\"sldImg\"/></p:nvPr></p:nvSpPr><p:spPr/></p:sp>" +
                "<p:sp><p:nvSpPr><p:cNvPr id=\"3\" name=\"Notes Placeholder 2\"/><p:cNvSpPr><a:spLocks noGrp=\"1\"/></p:cNvSpPr><p:nvPr><p:ph type=\"body\" idx=\"1\"/></p:nvPr></p:nvSpPr><p:spPr/><p:txBody><a:bodyPr/><a:lstStyle/><a:p><a:endParaRPr lang=\"en-US\"/></a:p></p:txBody></p:sp>" +
                "</p:spTree></p:cSld><p:clrMapOvr><a:masterClrMapping/></p:clrMapOvr></p:notes>").toByteArray())
            pkg.addRel(np, "$RT/notesMaster", master); pkg.addRel(np, "$RT/slide", slidePart)
            pkg.addRel(slidePart, "$RT/notesSlide", np); pkg.contentType(np, NOTES_CT)
            body = notesBody(pkg, slidePart)
        }
        if (body == null) return
        val d = body.ownerDocument
        var tx = Xml.kid(body, NS.P, "txBody")
        if (tx == null) { tx = Xml.frag(d, "<p:txBody xmlns:p=\"${NS.P}\" xmlns:a=\"${NS.A}\"><a:bodyPr/><a:lstStyle/></p:txBody>"); body.appendChild(tx) }
        Xml.kids(tx, NS.A, "p").forEach { tx.removeChild(it) }
        for (line in text.split("\n")) {
            val p = d.createElementNS(NS.A, "a:p")
            if (line.isNotEmpty()) {
                val r = d.createElementNS(NS.A, "a:r"); val t = d.createElementNS(NS.A, "a:t"); t.textContent = line
                r.appendChild(t); p.appendChild(r)
            }
            tx.appendChild(p)
        }
    }

    fun notesText(pkg: Pkg, slidePart: String): String? = notesBody(pkg, slidePart)?.let { frameText(Xml.kid(it, NS.P, "txBody")) }

    private fun nextShapeId(d: Document) = (Xml.all(d, NS.P, "cNvPr").maxOfOrNull { it.getAttribute("id").toIntOrNull() ?: 0 } ?: 1) + 1

    private fun slideSize(pkg: Pkg): Pair<Long, Long> {
        val s = Xml.kid(pkg.doc(presPart(pkg)).documentElement, NS.P, "sldSz")
        return (s?.getAttribute("cx")?.toLongOrNull() ?: W) to (s?.getAttribute("cy")?.toLongOrNull() ?: H)
    }

    /** clips: slide number -> clip. Returns seconds shown per visible slide. */
    fun narrate(src: File, dst: File, clips: Map<Int, ClipIn>, label: Boolean = true, silent: Double = 5.0): LinkedHashMap<Int, Double> {
        val pkg = openDeck(src); val shown = LinkedHashMap<Int, Double>()
        for ((i0, sl) in slides(pkg).withIndex()) {
            val i = i0 + 1; val d = pkg.doc(sl.part)
            removeOld(pkg, sl.part, d)
            val show = d.documentElement.getAttribute("show"); if (show == "0" || show == "false") continue
            val c = clips[i]; val secs = if (c != null) c.seconds + TAIL else silent
            val ms = Math.round(secs * 1000); shown[i] = ms / 1000.0; advance(d, ms)
            if (c == null) continue
            val media = pkg.freeName("ppt/media/media", "m4a"); pkg.putBytes(media, c.file.readBytes()); pkg.defaultType("m4a", "audio/mp4")
            val icon = pkg.freeName("ppt/media/image", "png"); pkg.putBytes(icon, ICON); pkg.defaultType("png", "image/png")
            val rm = pkg.addRel(sl.part, "http://schemas.microsoft.com/office/2007/relationships/media", media)
            val ra = pkg.addRel(sl.part, "$RT/audio", media)
            val ri = pkg.addRel(sl.part, "$RT/image", icon)
            val sid = nextShapeId(d)
            tree(d).appendChild(Xml.frag(d, "<p:pic ${NS.DECL}><p:nvPicPr><p:cNvPr id=\"$sid\" name=\"$TAG\" descr=\"AI-generated narration\"><a:hlinkClick r:id=\"\" action=\"ppaction://media\"/></p:cNvPr><p:cNvPicPr><a:picLocks noChangeAspect=\"1\"/></p:cNvPicPr><p:nvPr><a:audioFile r:link=\"$ra\"/><p:extLst><p:ext uri=\"{DAA4B4D4-6D71-4841-9C94-3DE7FCFB9230}\"><p14:media xmlns:p14=\"${NS.P14}\" r:embed=\"$rm\"/></p:ext></p:extLst></p:nvPr></p:nvPicPr><p:blipFill><a:blip r:embed=\"$ri\"/><a:stretch><a:fillRect/></a:stretch></p:blipFill><p:spPr><a:xfrm><a:off x=\"-457200\" y=\"-457200\"/><a:ext cx=\"304800\" cy=\"304800\"/></a:xfrm><a:prstGeom prst=\"rect\"><a:avLst/></a:prstGeom></p:spPr></p:pic>"))
            timing(d, sid, Math.round(c.seconds * 1000))
            setNotes(pkg, sl.part, c.script)
        }
        if (label && shown.isNotEmpty()) {
            val sl = slides(pkg)[shown.keys.min() - 1]; val d = pkg.doc(sl.part)
            if (shapes(tree(d)).none { shapeName(it) == "Narrator label" }) {
                val (sw, sh) = slideSize(pkg)
                tree(d).appendChild(Xml.frag(d, "<p:sp ${NS.DECL}><p:nvSpPr><p:cNvPr id=\"${nextShapeId(d)}\" name=\"Narrator label\"/><p:cNvSpPr txBox=\"1\"/><p:nvPr/></p:nvSpPr><p:spPr>${xfrm(sw - emu(3.1), sh - emu(.42), emu(3.0), emu(.32))}<a:prstGeom prst=\"rect\"><a:avLst/></a:prstGeom><a:noFill/></p:spPr><p:txBody><a:bodyPr wrap=\"none\"><a:spAutoFit/></a:bodyPr><a:lstStyle/><a:p><a:pPr algn=\"r\"/><a:r><a:rPr lang=\"en-US\" sz=\"1100\"><a:solidFill><a:srgbClr val=\"6B6B6B\"/></a:solidFill></a:rPr><a:t>AI-generated narration</a:t></a:r></a:p></p:txBody></p:sp>"))
            }
        }
        setCoreText(pkg, "description", "Narration is AI-generated in a cloned voice.", append = true)
        pkg.relByType(presPart(pkg), "/presProps")?.let { pp ->
            val sp = Xml.all(pkg.doc(pp), NS.P, "showPr").firstOrNull()
            if (sp != null && sp.getAttribute("useTimings") in listOf("0", "false")) sp.setAttribute("useTimings", "1")
        }
        dst.parentFile?.mkdirs(); pkg.save(dst)
        return shown
    }

    // ---------- checking ----------

    /** Re-open the finished file and test it independently of the code that wrote it (port of check.py). */
    fun check(path: File, scripts: Map<Int, String>, original: File, duration: (File) -> Double): List<String> {
        val bad = ArrayList<String>()
        val pkg = Pkg.load(path); val old = Pkg.load(original)
        val ns = slides(pkg); val os = slides(old)
        if (ns.size != os.size) bad.add("The number of slides changed.")
        for ((k, pair) in ns.zip(os).withIndex()) {
            val i = k + 1; val (s, o) = pair; val d = pkg.doc(s.part); val od = old.doc(o.part)
            val ids = Xml.all(d, NS.P, "cNvPr").map { it.getAttribute("id") }
            val oids = Xml.all(od, NS.P, "cNvPr").map { it.getAttribute("id") }
            if (ids.size != ids.toSet().size && oids.size == oids.toSet().size) bad.add("Slide $i: duplicate object IDs.")
            val mine = shapes(tree(d)).filter { shapeName(it) == TAG }
            val was = shapes(tree(od)).map { shapeName(it) }.filter { it != TAG && it != "Narrator label" }
            if (was != shapes(tree(d)).map { shapeName(it) }.filter { it != TAG && it != "Narrator label" }) bad.add("Slide $i: original objects changed.")
            if (i !in scripts) { if (mine.isNotEmpty()) bad.add("Slide $i: unexpected audio."); continue }
            if (mine.size != 1) { bad.add("Slide $i: expected one audio clip, found ${mine.size}."); continue }
            val rid = Xml.all(mine[0], NS.A, "audioFile").firstOrNull()?.getAttributeNS(NS.R, "link")
            val target = rid?.let { pkg.relTarget(s.part, it) }
            if (target == null || !pkg.has(target)) { bad.add("Slide $i: the audio file is missing."); continue }
            val tmp = File.createTempFile("clip", ".m4a")
            val secs = try { tmp.writeBytes(pkg.parts[target]!!); duration(tmp) } finally { tmp.delete() }
            val adv = Xml.all(d, NS.P, "transition").map { (it.getAttribute("advTm").toDoubleOrNull() ?: 0.0) / 1000 }
            if (adv.isEmpty() || adv.any { Math.abs(it - secs - TAIL) > .05 }) bad.add("Slide $i: timing does not match its audio.")
            val spid = shapeId(mine[0])
            if (Xml.all(d, NS.P, "cmd").none { c -> c.getAttribute("cmd") == "playFrom(0.0)" && Xml.all(c, NS.P, "spTgt").any { it.getAttribute("spid") == spid } })
                bad.add("Slide $i: audio is not set to start by itself.")
            val notes = notesText(pkg, s.part)
            if (notes != null && notes != scripts[i]) bad.add("Slide $i: notes do not match the script.")
        }
        return bad
    }
}
