"""A project folder holds everything for one presentation, so work resumes after a crash or cancel.

Audio is linked to a slide's stable id (`uid`), never to its position, so adding, deleting or reordering
slides in a topic deck keeps the narration that still fits. A clip remembers the script it was made from;
when the script changes, the clip is marked outdated and export waits until it is made again.
"""
import hashlib, json, re, shutil, time, uuid
from pathlib import Path
from . import PROJECTS
from . import audio as A, check, deck, engines, narrate, video, voices, write

VERSION = "v3"


def clean(n): return re.sub(r"\s+", " ", re.sub(r"[^\w .-]", " ", n)).strip(" .")[:60] or "presentation"
def load(d): return json.loads((Path(d) / "project.json").read_text("utf8"))
def store(d, p): p["updated"] = time.time(); t = Path(d) / "project.tmp"; t.write_text(json.dumps(p, ensure_ascii=False, indent=1), "utf8"); t.replace(Path(d) / "project.json")


def folder(pid):
    """Project ids are folder names; refuse anything that could leave the projects folder (H8)."""
    if not pid or "/" in pid or "\\" in pid or pid.startswith(".") or not (PROJECTS / pid / "project.json").exists():
        raise RuntimeError("Unknown project.")
    return PROJECTS / pid


def recent():
    out = []
    for f in sorted(PROJECTS.glob("*/project.json"), key=lambda q: -q.stat().st_mtime)[:50]:
        try: p = json.loads(f.read_text("utf8"))
        except ValueError: continue
        out.append(dict(id=f.parent.name, name=p.get("name"), source=p.get("source", "file"), slides=len(p.get("slides", [])),
                        updated=f.stat().st_mtime, narrated=sum(1 for s in p.get("slides", []) if status(p, s) == "ready")))
    return out


def _ids(path):
    from pptx import Presentation
    return [str(s.slide_id) for s in Presentation(str(path)).slides]


def _new(name, fill, source, outline=None, meta=None):
    d = PROJECTS / f"{clean(name)} {time.strftime('%Y%m%d-%H%M%S')} {uuid.uuid4().hex[:6]}"; d.mkdir(parents=True)
    try:
        fill(d / "source.pptx"); slides = deck.read(d / "source.pptx"); ids = _ids(d / "source.pptx")
    except Exception:
        shutil.rmtree(d); raise
    for s, i in zip(slides, ids):
        s.update(uid=(outline["slides"][s["n"] - 2]["uid"] if outline and s["n"] > 1 else f"s{i}"), script="" if s["hidden"] else s["notes"], flag="")
    p = dict(name=clean(name), source=source, slides=slides, clips={}, created=time.time(), **(meta or {}))
    if outline: p["outline"] = outline
    store(d, p); return d.name


def from_file(path, name=None):
    deck.open_deck(path)
    return _new(name or Path(path).stem, lambda dst: shutil.copy(path, dst), "file")


def from_topic(writer, topic, audience, count, notes=""):
    if len(A.words(topic or "")) < 1: raise RuntimeError("Type or speak a topic first.")
    if len(topic) > 3000: raise RuntimeError("The topic is too long. Keep it under 3,000 characters, or put details in the notes.")
    count = int(count)
    if not 1 <= count <= 30: raise RuntimeError("Choose between 1 and 30 slides.")
    title, sl = write.outline(writer, topic, audience, count, notes)
    for s in sl: s["uid"] = uuid.uuid4().hex[:10]
    outline = dict(title=title, slides=sl)
    return _new(title, lambda dst: deck.create(title, sl, dst), "topic", outline, dict(topic=topic, audience=audience))


# ---------- review ----------

def _words(t): return set(re.findall(r"[a-z]{3,}", (t or "").lower()))


def review(p):
    """Notes for the reviewer, per slide uid: repeats (C9), numbers and references to check (C2), long scripts (C8)."""
    out = {}
    vis = [s for s in p["slides"] if not s.get("hidden")]
    for i, s in enumerate(vis):
        notes = []
        for o in vis[:i]:
            same_title = s["title"].strip().lower() == o["title"].strip().lower() and not s["title"].startswith("Slide ")
            a, b = _words(s.get("script")), _words(o.get("script"))
            if same_title or (len(a) > 12 and len(a & b) / len(a | b) > .55):
                notes.append(f"repeats slide {o['n']}"); break
        sc = s.get("script", "")
        if re.search(r"\d|percent|per cent|according to|study|survey|research shows", sc, re.I): notes.append("check numbers and sources")
        w = len(sc.split())
        if w > 300: notes.append(f"about {w // 150} min long, consider splitting")
        if s.get("flag"): notes.insert(0, s["flag"])
        out[s["uid"]] = notes
    return out


# ---------- editing ----------

def status(p, s):
    """none | ready | outdated | silent | hidden for one slide."""
    if s.get("hidden"): return "hidden"
    if not s.get("script", "").strip(): return "silent"
    c = p.get("clips", {}).get(s["uid"])
    if not c: return "none"
    return "ready" if c.get("script") == s["script"] else "outdated"


def view(pid):
    p = load(folder(pid))
    for s in p["slides"]:
        s["status"] = status(p, s); c = p["clips"].get(s["uid"])
        s["clip"] = {k: c[k] for k in ("seconds", "match", "word_errors", "ok") if k in c} if c else None
        s["audio_version"] = c["key"] if c else None
    rv = review(p)
    for s in p["slides"]: s["review"] = rv.get(s["uid"], [])
    p["id"] = pid; p["has_output"] = bool(list(folder(pid).glob("*narrated.pptx")))
    return p


def update_scripts(pid, scripts):
    """scripts: {uid: text}. Edited scripts lose their review flag."""
    d = folder(pid); p = load(d)
    for s in p["slides"]:
        if s["uid"] in scripts:
            new = str(scripts[s["uid"]] or "")[:6000]
            if new != s["script"]: s["script"], s["flag"] = new, ""
    store(d, p); return view(pid)


def update_outline(pid, title, slides):
    """Rebuild a topic deck after its titles or bullets change. Scripts and audio follow each slide's uid."""
    d = folder(pid); p = load(d)
    if p.get("source") != "topic": raise RuntimeError("Slides from an uploaded file keep their original design. Edit them in PowerPoint and upload again.")
    if not slides: raise RuntimeError("Keep at least one slide.")
    if len(slides) > 30: raise RuntimeError("At most 30 slides.")
    old = {s["uid"]: s for s in p["slides"]}
    clean_sl = []
    for s in slides:
        uid = s.get("uid") or uuid.uuid4().hex[:10]
        bl = [str(b).strip()[:160] for b in (s.get("bullets") or []) if str(b).strip()][:6]
        clean_sl.append(dict(uid=uid, title=str(s.get("title") or "Untitled").strip()[:120], bullets=bl, code=str(s.get("code") or "")[:2000]))
    title = str(title or p["outline"]["title"]).strip()[:120]
    deck.create(title, clean_sl, d / "source.tmp.pptx"); (d / "source.tmp.pptx").replace(d / "source.pptx")
    read, ids = deck.read(d / "source.pptx"), _ids(d / "source.pptx")
    first_uid = p["slides"][0]["uid"] if p["slides"] else f"s{ids[0]}"
    for s, i in zip(read, ids):
        s["uid"] = first_uid if s["n"] == 1 else clean_sl[s["n"] - 2]["uid"]
        prev = old.get(s["uid"])
        s["script"], s["flag"] = (prev["script"], prev.get("flag", "")) if prev else ("", "")
        if prev and prev.get("title") != s["title"] and prev["script"]: s["flag"] = "slide changed, check that the script still fits"
    p["slides"], p["outline"], p["name"] = read, dict(title=title, slides=clean_sl), clean(title)
    p["clips"] = {k: v for k, v in p["clips"].items() if k in {s["uid"] for s in read}}
    store(d, p); return view(pid)


def write_scripts(pid, writer, run=False, overwrite=False, only=None, say=lambda f, m: None):
    d = folder(pid); p = load(d); prev = ""; todo = [s for s in p["slides"] if not s["hidden"]]
    for k, s in enumerate(todo):
        if (only is None or s["uid"] in only) and (overwrite or not s["script"].strip()):
            if s["text"] or not s["title"].startswith("Slide "):
                say(k / len(todo), f"Writing slide {s['n']} of {len(p['slides'])}")
                s["script"], s["flag"] = write.script(writer, s, s["n"], len(p["slides"]), p["name"], prev, run, p.get("audience", ""))
                store(d, p)
            else:
                s["flag"] = "script needed: this slide has no readable text"; store(d, p)
        prev = s["script"][-300:]
    return view(pid)


# ---------- narration ----------

def _key(script, voice, stamp, engine, takes, custom, seed, pause):
    return hashlib.sha256(json.dumps([script, voice, stamp, engine, takes, custom, seed, pause, VERSION]).encode()).hexdigest()[:16]


def narrate_slides(pid, voice, engine, takes=1, custom=None, pause=.22, redo=(), only=None, say=lambda f, m: None):
    """Make (or reuse) one clip per narrated slide. Finished clips are saved one by one, so a failure or a
    cancel never loses them (F12, H2, H4). Returns the list of failures."""
    d = folder(pid); p = load(d); au = d / "audio"; au.mkdir(exist_ok=True)
    todo = [s for s in p["slides"] if not s["hidden"] and s["script"].strip() and (only is None or s["uid"] in only)]
    if not todo: raise RuntimeError("Every script is empty. Write at least one script first.")
    if voice not in voices.all_names(): raise RuntimeError("Choose a voice first.")
    stamp = voices.info(voice)["consent"]["at"]; eng = pr = None; failed = []
    cache = p.setdefault("clips", {})
    for k, s in enumerate(todo):
        u = s["uid"]; c = cache.get(u)
        seed = (c or {}).get("seed", 1) + (1 if u in redo else 0)
        key = _key(s["script"], voice, stamp, engine, takes, custom, seed, pause)
        if c and c["key"] == key and (au / c["file"]).exists(): continue
        say(k / len(todo), f"Narrating slide {s['n']} ({k + 1} of {len(todo)})")
        try:
            if eng is None: eng, pr = voices.prepare(voice, engine)
            a, info = narrate.slide(eng, pr, s["script"], seed, takes, custom, pause)
            wav, f = au / f"{u}.wav", f"{u}_{key}.m4a"; A.save(wav, a)
            A.run_ffmpeg("-i", wav, "-c:a", "aac", "-b:a", "160k", "-ar", 48000, "-ac", 1, au / f); wav.unlink()
            for old in au.glob(f"{u}_*.m4a"):
                if old.name != f: old.unlink()
            p = load(d); cache = p.setdefault("clips", {})   # the user may have edited while we worked
            cache[u] = dict(key=key, seed=seed, file=f, script=s["script"], seconds=len(A.load(au / f)) / 24000, voice=voice, engine=engine, **info)
            store(d, p)
        except RuntimeError as e:
            if type(e).__name__ == "Cancelled": raise
            failed.append(f"Slide {s['n']}: {e}")
    return failed


def clip_file(pid, uid):
    d = folder(pid); c = load(d).get("clips", {}).get(uid)
    if not c or not (d / "audio" / c["file"]).exists(): raise RuntimeError("This slide has no audio yet.")
    return d / "audio" / c["file"]


def build(pid, label=True, with_video=True, silent=5.0, say=lambda f, m: None):
    """Assemble the narrated .pptx (and MP4) from finished clips. Refuses while any clip is outdated (C11)."""
    d = folder(pid); p = load(d); started = time.time()
    st = {s["uid"]: status(p, s) for s in p["slides"]}
    stale = [str(s["n"]) for s in p["slides"] if st[s["uid"]] in ("outdated", "none")]
    if stale: raise RuntimeError(f"Narrate slide {', '.join(stale)} first: the audio is missing or older than the script.")
    clips = {s["n"]: dict(file=d / "audio" / p["clips"][s["uid"]]["file"], seconds=p["clips"][s["uid"]]["seconds"], script=s["script"])
             for s in p["slides"] if st[s["uid"]] == "ready"}
    if not clips: raise RuntimeError("Nothing is narrated yet.")
    engines.unload(); out = d / f"{p['name']} narrated.pptx"
    say(.1, "Building the PowerPoint"); shown = deck.narrate(d / "source.pptx", out, clips, label, silent)
    say(.3, "Checking the PowerPoint"); bad, _ = check.deck(out, {n: c["script"] for n, c in clips.items()}, d / "source.pptx")
    mp4, note = None, ""
    if with_video:
        try:
            say(.4, "Drawing slides for the video"); img = d / "images"; shutil.rmtree(img, ignore_errors=True)
            how = video.render(out, img, list(shown), len(p["slides"]))
            say(.75, "Making the MP4"); mp4 = d / f"{p['name']} narrated.mp4"; video.build(img, clips, shown, mp4, p["name"])
            vb, _ = check.video(mp4, shown); bad += vb; note = f"Slides drawn with {how}."
        except RuntimeError as e:
            mp4, note = None, f"No MP4: {e}"
    quiet = [n for n in shown if n not in clips]
    t = sum(shown.values())
    p = load(d); p["output"] = dict(pptx=out.name, mp4=mp4.name if mp4 else None, ok=not bad, problems=bad, note=note, seconds=t,
                                   silent=quiet, made=time.time(), took=time.time() - started, slides=len(clips))
    store(d, p); return p["output"]


def output_file(pid, kind):
    d = folder(pid); o = load(d).get("output") or {}
    name = o.get("pptx" if kind == "pptx" else "mp4")
    if not name or not (d / name).exists(): raise RuntimeError("Create the presentation first.")
    return d / name


def delete(pid): shutil.rmtree(folder(pid))


def forget_voice(name):
    """Delete every narration clip made with a voice (F13, D3). Finished downloads cannot be recalled."""
    n = 0
    for f in PROJECTS.glob("*/project.json"):
        d = f.parent
        try: p = load(d)
        except ValueError: continue
        gone = [u for u, c in p.get("clips", {}).items() if c.get("voice") == name]
        for u in gone:
            (d / "audio" / p["clips"][u]["file"]).unlink(missing_ok=True); p["clips"].pop(u); n += 1
        if gone: store(d, p)
    return n
