"""Read, create and narrate .pptx files. The uploaded file is never changed."""
import copy, io, re, zipfile
from pathlib import Path
from lxml import etree
from pptx import Presentation
from pptx.dml.color import RGBColor
from pptx.media import Video
from pptx.parts.media import MediaPart
from pptx.opc.constants import RELATIONSHIP_TYPE as RT
from pptx.oxml.ns import qn
from pptx.util import Inches, Pt, Emu
TAG, TAIL = "Narrator audio", 0.9
P = "http://schemas.openxmlformats.org/presentationml/2006/main"
NS = {"p": P, "a": "http://schemas.openxmlformats.org/drawingml/2006/main", "r": "http://schemas.openxmlformats.org/officeDocument/2006/relationships"}
def xp(e, q): return etree.XPath(q, namespaces=NS)(e)
MAX_UNZIPPED = 2_000_000_000

def open_deck(path):
    path = str(path)
    if not path.lower().endswith(".pptx"): raise RuntimeError("Save the file as .pptx in PowerPoint first. Old .ppt, .pptm, PDF and Google Slides files are not accepted.")
    head = open(path, "rb").read(8)
    if head.startswith(b"\xd0\xcf\x11\xe0"): raise RuntimeError("This file is password-protected or in the old PowerPoint format. Remove the password or save it as .pptx.")
    if not zipfile.is_zipfile(path): raise RuntimeError("This file is damaged or is not a real .pptx file.")
    with zipfile.ZipFile(path) as z:
        if sum(i.file_size for i in z.infolist()) > MAX_UNZIPPED: raise RuntimeError("This presentation is too large to open safely.")
    try: prs = Presentation(path)
    except Exception as e: raise RuntimeError(f"PowerPoint content could not be read ({type(e).__name__}).")
    if not len(prs.slides): raise RuntimeError("This presentation has no slides.")
    return prs

def _texts(shapes):
    for s in shapes:
        if s.shape_type == 6: yield from _texts(s.shapes)
        elif s.has_text_frame and s.text_frame.text.strip(): yield s.text_frame.text.replace("\x0b", "\n").strip()
        elif getattr(s, "has_table", False) and s.has_table: yield "\n".join(" | ".join(c.text for c in r.cells) for r in s.table.rows)

def read(path):
    out = []
    for i, s in enumerate(open_deck(path).slides, 1):
        title = s.shapes.title.text_frame.text.strip() if s.shapes.title is not None else ""
        body = [t for t in _texts(s.shapes) if t != title]
        notes = s.notes_slide.notes_text_frame.text.strip() if s.has_notes_slide and s.notes_slide.notes_text_frame else ""
        x = s._element; warn = []
        if x.find(".//" + qn("p:timing")) is not None:
            if xp(x, './/p:cTn[@nodeType="clickEffect"]'): warn.append("has click animations that the timer will not wait for")
        if any(sh.shape_type == 16 or (xp(sh._element, ".//a:audioFile|.//a:videoFile") and sh.name != TAG) for sh in s.shapes): warn.append("already has audio or video, which may overlap")
        if not body and not title: warn.append("has no readable text, so write its script yourself")
        out.append(dict(n=i, title=title or f"Slide {i}", text="\n".join(body), notes=notes, hidden=x.get("show") == "0", warn=warn))
    return out

def _hex(c): return RGBColor.from_string(c)
def create(title, slides, path):
    """Plain, editable 16:9 deck."""
    prs = Presentation(); prs.slide_width, prs.slide_height = Inches(13.333), Inches(7.5)
    lay = prs.slide_layouts[5]
    def add(t, size, top, h):
        s = prs.slides.add_slide(lay); x = s.shapes.title
        x.left, x.top, x.width, x.height = Inches(.8), Inches(top), Inches(11.7), Inches(h)
        x.text_frame.word_wrap = True; x.text = t; para = x.text_frame.paragraphs[0]; para.alignment = 1
        para.font.size, para.font.bold, para.font.name, para.font.color.rgb = Pt(size), True, "Calibri", _hex("14304F"); return s
    add(title, 44, 2.7, 1.8)
    for d in slides:
        s = add(d["title"], 32, .5, 1.0); code = (d.get("code") or "").strip("\n"); bl = d.get("bullets") or []
        w = 5.4 if code else 11.7
        tf = s.shapes.add_textbox(Inches(.8), Inches(1.8), Inches(w), Inches(5)).text_frame; tf.word_wrap = True
        for i, b in enumerate(bl):
            q = tf.paragraphs[0] if i == 0 else tf.add_paragraph(); r = q.add_run(); r.text = b
            r.font.size, r.font.name, r.font.color.rgb = Pt(22), "Calibri", _hex("262626"); q.space_after = Pt(12)
            pp = q._p.get_or_add_pPr(); pp.set("marL", "285750"); pp.set("indent", "-285750")
            etree.SubElement(pp, qn("a:buFont")).set("typeface", "Arial"); etree.SubElement(pp, qn("a:buChar")).set("char", "\u2022")
        if code:
            lines = code.split("\n"); size = max(11, min(18, int(340 / max(len(lines), 1)), int(620 / max(map(len, lines)))))
            b = s.shapes.add_textbox(Inches(6.6), Inches(1.8), Inches(5.9), Inches(max(1, min(5, len(lines) * size * 1.25 / 72 + .4))))
            b.fill.solid(); b.fill.fore_color.rgb = _hex("F1F4F8"); t = b.text_frame; t.word_wrap = False
            for i, l in enumerate(lines):
                q = t.paragraphs[0] if i == 0 else t.add_paragraph(); r = q.add_run(); r.text = l
                r.font.size, r.font.name, r.font.color.rgb = Pt(size), "Consolas", _hex("14304F")
    prs.core_properties.title = title; prs.save(str(path))

def _icon():
    from PIL import Image
    b = io.BytesIO(); Image.new("RGBA", (8, 8), (0, 0, 0, 0)).save(b, "PNG"); b.seek(0); return b

def _remove_old(slide):
    for sh in [s for s in slide.shapes if s.name == TAG]:
        sid = str(sh.shape_id); x = slide._element
        for t in xp(x, f'.//p:spTgt[@spid="{sid}"]'):
            n = t
            while n is not None and not (n.tag == qn("p:audio") or (n.tag == qn("p:par") and n.getparent().getparent().get("nodeType") == "mainSeq")): n = n.getparent()
            if n is not None and n.getparent() is not None: n.getparent().remove(n)
        for rid in {v for e in sh._element.iter() for k, v in e.attrib.items() if k.startswith("{" + NS["r"]) and v}: slide.part.drop_rel(rid)
        sh._element.getparent().remove(sh._element)

def _timing(slide, spid, ms):
    x = slide._element; t = x.find(qn("p:timing"))
    if t is None:
        t = etree.fromstring(f'<p:timing xmlns:p="{P}"><p:tnLst><p:par><p:cTn id="1" dur="indefinite" restart="never" nodeType="tmRoot"><p:childTnLst/></p:cTn></p:par></p:tnLst></p:timing>')
        ext = x.find(qn("p:extLst")); ext.addprevious(t) if ext is not None else x.append(t)
    root = xp(t, './/p:cTn[@nodeType="tmRoot"]')[0].find(qn("p:childTnLst"))
    nid = max(int(i) for i in xp(t, ".//p:cTn/@id")) + 1
    main = xp(t, './/p:cTn[@nodeType="mainSeq"]')
    if not main:
        root.insert(0, etree.fromstring(f'<p:seq xmlns:p="{P}" concurrent="1" nextAc="seek"><p:cTn id="{nid}" dur="indefinite" nodeType="mainSeq"><p:childTnLst/></p:cTn><p:prevCondLst><p:cond evt="onPrev" delay="0"><p:tgtEl><p:sldTgt/></p:tgtEl></p:cond></p:prevCondLst><p:nextCondLst><p:cond evt="onNext" delay="0"><p:tgtEl><p:sldTgt/></p:tgtEl></p:cond></p:nextCondLst></p:seq>'))
        main = [root[0].find(qn("p:cTn"))]; nid += 1
    seq = main[0].get("id")
    main[0].find(qn("p:childTnLst")).insert(0, etree.fromstring(f'''<p:par xmlns:p="{P}"><p:cTn id="{nid}" fill="hold"><p:stCondLst><p:cond delay="indefinite"/><p:cond evt="onBegin" delay="0"><p:tn val="{seq}"/></p:cond></p:stCondLst><p:childTnLst><p:par><p:cTn id="{nid+1}" fill="hold"><p:stCondLst><p:cond delay="0"/></p:stCondLst><p:childTnLst><p:par><p:cTn id="{nid+2}" presetID="1" presetClass="mediacall" presetSubtype="0" fill="hold" nodeType="afterEffect"><p:stCondLst><p:cond delay="0"/></p:stCondLst><p:childTnLst><p:cmd type="call" cmd="playFrom(0.0)"><p:cBhvr><p:cTn id="{nid+3}" dur="{ms}" fill="hold"/><p:tgtEl><p:spTgt spid="{spid}"/></p:tgtEl></p:cBhvr></p:cmd></p:childTnLst></p:cTn></p:par></p:childTnLst></p:cTn></p:par></p:childTnLst></p:cTn></p:par>'''))
    root.append(etree.fromstring(f'<p:audio xmlns:p="{P}"><p:cMediaNode vol="100000" showWhenStopped="0"><p:cTn id="{nid+4}" fill="hold" display="0"><p:stCondLst><p:cond delay="indefinite"/></p:stCondLst><p:endCondLst><p:cond evt="onStopAudio" delay="0"><p:tgtEl><p:sldTgt/></p:tgtEl></p:cond></p:endCondLst></p:cTn><p:tgtEl><p:spTgt spid="{spid}"/></p:tgtEl></p:cMediaNode></p:audio>'))

def _advance(slide, ms):
    x = slide._element; ts = list(x.iter(qn("p:transition")))
    if not ts:
        t = etree.SubElement(x, qn("p:transition")); x.remove(t)
        after = x.find(qn("p:clrMapOvr")); (after if after is not None else x.find(qn("p:cSld"))).addnext(t); ts = [t]
    for t in ts: t.set("advClick", "0"); t.set("advTm", str(ms))

def narrate(src, dst, clips, label=True, silent=5.0):
    """clips: {slide number: dict(file, seconds, script)}. Returns seconds shown per visible slide."""
    prs = open_deck(src); shown = {}
    for i, s in enumerate(prs.slides, 1):
        _remove_old(s)
        if s._element.get("show") == "0": continue
        c = clips.get(i); secs = c["seconds"] + TAIL if c else silent
        ms = round(secs * 1000); shown[i] = ms / 1000; _advance(s, ms)
        if not c: continue
        media = MediaPart.new(s.part._package, Video.from_blob(Path(c["file"]).read_bytes(), "audio/mp4", "narration.m4a"))
        rm, ra = s.part.relate_to(media, RT.MEDIA), s.part.relate_to(media, RT.AUDIO)
        pic = s.shapes.add_picture(_icon(), Emu(-457200), Emu(-457200), Emu(304800), Emu(304800)); pic.name = TAG
        e = pic._element; cnv = e.find(".//" + qn("p:cNvPr")); cnv.set("descr", "AI-generated narration")
        h = etree.SubElement(cnv, qn("a:hlinkClick")); h.set(qn("r:id"), ""); h.set("action", "ppaction://media")
        nv = e.find(".//" + qn("p:nvPr")); etree.SubElement(nv, qn("a:audioFile")).set(qn("r:link"), ra)
        nv.append(etree.fromstring(f'<p:extLst xmlns:p="{P}"><p:ext uri="{{DAA4B4D4-6D71-4841-9C94-3DE7FCFB9230}}"><p14:media xmlns:p14="http://schemas.microsoft.com/office/powerpoint/2010/main" xmlns:r="{NS["r"]}" r:embed="{rm}"/></p:ext></p:extLst>'))
        _timing(s, pic.shape_id, round(c["seconds"] * 1000))
        if s.notes_slide.notes_text_frame is not None: s.notes_slide.notes_text_frame.text = c["script"]
    if label and shown:
        s = prs.slides[min(shown) - 1]
        if not any(x.name == "Narrator label" for x in s.shapes):
            b = s.shapes.add_textbox(prs.slide_width - Inches(3.1), prs.slide_height - Inches(.42), Inches(3), Inches(.32)); b.name = "Narrator label"
            q = b.text_frame.paragraphs[0]; q.alignment = 3; r = q.add_run(); r.text = "AI-generated narration"; r.font.size = Pt(11); r.font.color.rgb = _hex("6B6B6B")
    if "AI-generated" not in (prs.core_properties.comments or ""): prs.core_properties.comments = ((prs.core_properties.comments or "") + " Narration is AI-generated in a cloned voice.").strip()
    for rel in prs.part.rels.values():
        if rel.reltype.endswith("/presProps"):
            x = etree.fromstring(rel.target_part.blob); sp = x.find(qn("p:showPr"))
            if sp is not None and sp.get("useTimings") in ("0", "false"): sp.set("useTimings", "1"); rel.target_part._blob = etree.tostring(x, xml_declaration=True, encoding="UTF-8", standalone=True)
    prs.save(str(dst)); return shown
