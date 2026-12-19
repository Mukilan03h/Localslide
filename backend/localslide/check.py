"""Re-open the finished files and test them independently of the code that wrote them."""
import io, re, tempfile
from pathlib import Path
from pptx import Presentation
from pptx.oxml.ns import qn
from . import audio as A
from .deck import TAG, TAIL

def deck(path, scripts, original):
    bad, secs = [], {}
    prs, old = Presentation(str(path)), Presentation(str(original))
    if len(prs.slides) != len(old.slides): bad.append("The number of slides changed.")
    for i, (s, o) in enumerate(zip(prs.slides, old.slides), 1):
        ids = [x.get("id") for x in s._element.iter(qn("p:cNvPr"))]
        if len(ids) != len(set(ids)) and len({x.get("id") for x in o._element.iter(qn("p:cNvPr"))}) == len(list(o._element.iter(qn("p:cNvPr")))): bad.append(f"Slide {i}: duplicate object IDs.")
        mine = [x for x in s.shapes if x.name == TAG]
        was = [x.name for x in o.shapes if x.name not in (TAG, "Narrator label")]
        if was != [x.name for x in s.shapes if x.name not in (TAG, "Narrator label")]: bad.append(f"Slide {i}: original objects changed.")
        if i not in scripts:
            if mine: bad.append(f"Slide {i}: unexpected audio.")
            continue
        if len(mine) != 1: bad.append(f"Slide {i}: expected one audio clip, found {len(mine)}."); continue
        e = mine[0]._element; rid = e.find(".//" + qn("a:audioFile")).get(qn("r:link")); blob = s.part.rels[rid].target_part.blob
        with tempfile.TemporaryDirectory() as t:
            f = Path(t) / "c.m4a"; f.write_bytes(blob); secs[i] = len(A.load(f)) / 24000
        adv = [int(t.get("advTm", 0)) / 1000 for t in s._element.iter(qn("p:transition"))]
        if not adv or any(abs(a - secs[i] - TAIL) > .05 for a in adv): bad.append(f"Slide {i}: timing does not match its audio.")
        if not s._element.xpath(f'.//p:cmd[@cmd="playFrom(0.0)"]//p:spTgt[@spid="{mine[0].shape_id}"]'): bad.append(f"Slide {i}: audio is not set to start by itself.")
        if s.notes_slide.notes_text_frame is not None and s.notes_slide.notes_text_frame.text != scripts[i]: bad.append(f"Slide {i}: notes do not match the script.")
    return bad, secs

def video(path, shown):
    import subprocess
    r = subprocess.run([A.ffmpeg(), "-hide_banner", "-i", str(path)], capture_output=True, text=True, errors="replace").stderr
    m = re.search(r"Duration: (\d+):(\d+):([\d.]+)", r)
    if not m: return ["The video cannot be read."], 0
    d = int(m[1]) * 3600 + int(m[2]) * 60 + float(m[3]); want = sum(shown.values())
    bad = [] if abs(d - want) < .15 else [f"Video length is {d:.1f} s but the slides add up to {want:.1f} s."]
    if "Audio:" not in r: bad.append("The video has no sound.")
    return bad, d
