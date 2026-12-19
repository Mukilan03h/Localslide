"""HTTP API for the web interface. Binds to this computer only; every heavy task runs through the job queue."""
import asyncio, json, os, platform, random, re, shutil, tempfile, time, uuid
from pathlib import Path
from fastapi import FastAPI, File, Form, HTTPException, Request, UploadFile
from fastapi.responses import FileResponse, JSONResponse, StreamingResponse
from fastapi.staticfiles import StaticFiles
from pydantic import BaseModel
from . import HOME, PROJECTS, __version__
from . import audio as A, catalog as C, engines, jobs, llm, project as P, settings as S, voices as V

from contextlib import asynccontextmanager


@asynccontextmanager
async def _life(_):
    _housekeeping(); yield


app = FastAPI(title="LocalSlide", version=__version__, docs_url="/api/docs", openapi_url="/api/openapi.json", lifespan=_life)
UPLOADS = HOME / "uploads"; UPLOADS.mkdir(parents=True, exist_ok=True)
COMPARE = HOME / "compare"; COMPARE.mkdir(parents=True, exist_ok=True)
MAX_UPLOAD = 300 * 1024 * 1024


@app.exception_handler(RuntimeError)
async def _runtime(_, e): return JSONResponse({"detail": str(e)}, 400)


@app.exception_handler(KeyError)
async def _missing(_, e): return JSONResponse({"detail": "Not found."}, 404)


async def _save(f: UploadFile, allowed):
    ext = Path(f.filename or "").suffix.lower()
    if ext not in allowed: raise RuntimeError(f"This file type is not accepted. Use {', '.join(sorted(allowed))}.")
    dst = UPLOADS / f"{uuid.uuid4().hex}{ext}"; size = 0
    with open(dst, "wb") as out:
        while chunk := await f.read(1 << 20):
            size += len(chunk)
            if size > MAX_UPLOAD: out.close(); dst.unlink(); raise RuntimeError("The file is larger than 300 MB.")
            out.write(chunk)
    return dst


AUDIO = {".wav", ".mp3", ".m4a", ".ogg", ".webm", ".flac", ".aac", ".opus", ".mp4"}


async def _done(job, timeout=600):
    """Wait for a short job without blocking the server."""
    j = await asyncio.to_thread(jobs.wait, job["id"], timeout)
    if j["state"] == "failed": raise RuntimeError(j["error"])
    if j["state"] == "cancelled": raise RuntimeError("Cancelled.")
    if j["state"] != "done": raise RuntimeError("Still working. Check the activity panel.")
    return j["result"]


def _file(path, name=None, media=None):
    return FileResponse(path, filename=name, media_type=media, headers={"Cache-Control": "no-store"})


# ---------- system ----------

def _ram_gb():
    try:
        if hasattr(os, "sysconf"): return round(os.sysconf("SC_PAGE_SIZE") * os.sysconf("SC_PHYS_PAGES") / 1e9, 1)
    except (ValueError, OSError): pass
    return None


@app.get("/api/status")
def status():
    from . import video
    return dict(version=__version__, home=str(HOME), cpu=os.cpu_count(), ram_gb=_ram_gb(), os=platform.system(),
                slides_renderer="PowerPoint or LibreOffice" if os.name == "nt" else ("LibreOffice" if video._soffice() else None),
                writer=llm.describe(), models=models(), voices=len(V.all_names()), projects=len(P.recent()))


@app.get("/api/models")
def models():
    return [dict(key=k, label=v["label"], kind=v["kind"], licence=v["licence"], installed=C.installed(k)) for k, v in C.CATALOG.items()]


@app.post("/api/models/{key}/download")
def download(key: str):
    if key not in C.CATALOG: raise KeyError(key)
    keys = [k for k in dict.fromkeys(["checker", "listener", "cleaner", key]) if not C.installed(k)]
    def run(say):
        for i, k in enumerate(keys):
            say(i / max(1, len(keys)), f"Downloading {C.CATALOG[k]['label']}"); C.download(k)
        return models()
    return jobs.submit("download", f"Download {C.CATALOG[key]['label']}", run, dedupe=f"dl:{key}")


@app.delete("/api/models/{key}")
def remove_model(key: str):
    if key not in C.CATALOG: raise KeyError(key)
    engines.unload(); C.remove(key); return models()


# ---------- settings and providers ----------

@app.get("/api/settings")
def get_settings(): return S.public()


@app.put("/api/settings")
def put_settings(body: dict): S.save(body); return dict(settings=S.public(), writer=llm.describe())


class ProviderBody(BaseModel):
    provider: str
    base_url: str = ""
    api_key: str = ""
    model: str = ""


def _cloud(b: ProviderBody):
    if b.provider not in ("nim", "openai"): raise RuntimeError("Only cloud providers can be tested here.")
    key = b.api_key if b.api_key and "•" not in b.api_key else S.key_for(b.provider)
    return llm.Cloud(b.base_url or (llm.NIM_URL if b.provider == "nim" else ""), key, b.model or "-", .2,
                     "NVIDIA NIM" if b.provider == "nim" else "The endpoint", timeout=60)


@app.post("/api/providers/models")
def provider_models(b: ProviderBody): return dict(models=_cloud(b).models())


@app.post("/api/providers/test")
def provider_test(b: ProviderBody):
    if not b.model: raise RuntimeError("Choose a model first.")
    t = time.time(); r = _cloud(b).ask("Reply with ok set to the word ready.", {"type": "object", "properties": {"ok": {"type": "string"}}, "required": ["ok"]}, 30)
    return dict(ok=True, reply=r.get("ok"), seconds=round(time.time() - t, 2))


# ---------- jobs ----------

@app.get("/api/jobs")
def list_jobs(): return jobs.all_jobs()


@app.get("/api/jobs/{jid}")
def get_job(jid: str): return jobs.get(jid)


@app.post("/api/jobs/{jid}/cancel")
def cancel_job(jid: str): return jobs.cancel(jid)


@app.get("/api/events")
async def events(request: Request):
    async def stream():
        v = -1
        while not await request.is_disconnected():
            nv = await asyncio.to_thread(jobs.changes, v, 15)
            if nv != v:
                v = nv; yield f"data: {json.dumps(jobs.all_jobs())}\n\n"
            else:
                yield ": keep-alive\n\n"
    return StreamingResponse(stream(), media_type="text/event-stream", headers={"Cache-Control": "no-store", "X-Accel-Buffering": "no"})


# ---------- speech to text ----------

@app.post("/api/transcribe")
async def transcribe(file: UploadFile = File(...)):
    src = await _save(file, AUDIO)
    def run(say):
        try:
            say(.1, "Listening"); a = A.load(src)
            if len(A.trim(a)) < 24000 * .5 or A.levels(a).max() < -50: raise RuntimeError("Nothing was heard. Check the microphone and try again.")
            return A.transcribe(a)
        finally: src.unlink(missing_ok=True)
    return dict(text=await _done(jobs.submit("transcribe", "Transcribe the spoken topic", run)))


# ---------- voices ----------

@app.get("/api/voices")
def list_voices(): return [V.summary(n) for n in V.all_names()]


@app.get("/api/consent-line")
def consent_line(): return dict(line=V.consent_line())


@app.post("/api/voices/drafts")
async def new_draft(file: UploadFile = File(...), level: str = Form("auto")):
    src = await _save(file, AUDIO)
    def run(say):
        try: say(.2, "Removing background noise"); return V.draft(src, level)
        finally: src.unlink(missing_ok=True)
    return await _done(jobs.submit("clean", "Clean the voice sample", run))


@app.post("/api/voices/drafts/{did}/clean")
async def reclean(did: str, body: dict):
    return await _done(jobs.submit("clean", "Clean the voice sample again", lambda say: (say(.2, "Removing background noise"), V.reclean(did, body.get("level", "auto")))[1]))


@app.get("/api/voices/drafts/{did}/{which}.wav")
def draft_audio(did: str, which: str): return _file(V.draft_file(did, which), media="audio/wav")


@app.post("/api/voices")
async def create_voice(name: str = Form(...), draft_id: str = Form(...), use: str = Form("cleaned"), line: str = Form(...),
                       adult: bool = Form(False), consent: UploadFile = File(...)):
    src = await _save(consent, AUDIO)
    def run(say):
        try: say(.3, "Checking the consent recording"); return V.create(name, draft_id, use, src, line, adult)
        finally: src.unlink(missing_ok=True)
    n, warn = await _done(jobs.submit("voice", f"Save voice {name}", run))
    eng = S.load()["voice"]["engine"]; pj = None
    if C.installed(eng): pj = jobs.submit("preview", f"Sample clips for {n}", lambda say: V.previews(n, eng, say=say), dedupe=f"pv:{n}")
    return dict(voice=V.summary(n), warnings=warn, preview_job=pj)


@app.delete("/api/voices/{name}")
def delete_voice(name: str):
    if name not in V.all_names(): raise KeyError(name)
    removed = P.forget_voice(name); V.delete(name); return dict(deleted=name, clips_removed=removed)


@app.post("/api/voices/{name}/previews")
def make_previews(name: str, body: dict):
    if name not in V.all_names(): raise KeyError(name)
    eng = body.get("engine") or S.load()["voice"]["engine"]
    lines = [str(x)[:400] for x in (body.get("lines") or [])] or None
    return jobs.submit("preview", f"Sample clips for {name}", lambda say: V.previews(name, eng, lines, say), dedupe=f"pv:{name}")


@app.get("/api/voices/{name}/previews/{n}.wav")
def preview_audio(name: str, n: int): return _file(V.preview_file(name, n), media="audio/wav")


@app.get("/api/voices/{name}/{which}.wav")
def voice_audio(name: str, which: str): return _file(V.sample_file(name, which), media="audio/wav")


@app.post("/api/compare")
async def compare(voice: str = Form(...), text: str = Form(...), other: UploadFile | None = File(None)):
    """Blind listening test: every downloaded voice model, plus an optional clip from another tool."""
    if voice not in V.all_names(): raise RuntimeError("Choose a voice first.")
    eng = [k for _, k in C.ready("voice")]
    if not eng: raise RuntimeError("Download a voice model first.")
    up = await _save(other, AUDIO) if other and other.filename else None
    def run(say):
        import numpy as np
        from .narrate import slide
        d = COMPARE / uuid.uuid4().hex[:12]; d.mkdir(); pr = np.load(HOME / "voices" / voice / "print.npy"); rows = []
        try:
            for i, k in enumerate(eng):
                say(i / (len(eng) + 1), f"Speaking with {C.CATALOG[k]['label']}"); e, _ = V.prepare(voice, k); t = time.time()
                a, info = slide(e, pr, text[:600]); rows.append(dict(model=C.CATALOG[k]["label"], a=a, match=info["match"], word_errors=info["word_errors"], speed=(time.time() - t) / (len(a) / 24000)))
            engines.unload()
            if up:
                a = A.loudness(A.trim(A.load(up))); rows.append(dict(model="Your uploaded clip", a=a, match=A.match(pr, a), word_errors=A.word_errors(text, A.transcribe(a)), speed=None))
        finally:
            if up: up.unlink(missing_ok=True)
        random.shuffle(rows); out = []
        for i, r in enumerate(rows):
            A.save(d / f"{i}.wav", r.pop("a")); out.append(dict(r, clip="ABCDE"[i], url=f"/api/compare/{d.name}/{i}.wav"))
        return out
    return jobs.submit("compare", "Blind voice comparison", run)


@app.get("/api/compare/{cid}/{i}.wav")
def compare_audio(cid: str, i: int):
    if not re.fullmatch(r"[0-9a-f]{12}", cid): raise KeyError(cid)
    return _file(COMPARE / cid / f"{i}.wav", media="audio/wav")


# ---------- projects ----------

@app.get("/api/projects")
def list_projects(): return P.recent()


@app.post("/api/projects/upload")
async def upload_project(file: UploadFile = File(...)):
    src = await _save(file, {".pptx", ".ppt", ".pptm", ".odp", ".pdf", ".key"})
    try:
        pid = P.from_file(src, Path(file.filename or "presentation").stem)
    finally: src.unlink(missing_ok=True)
    _thumbs(pid); return P.view(pid)


class TopicBody(BaseModel):
    topic: str
    audience: str = ""
    count: int = 6
    notes: str = ""


@app.post("/api/projects/topic")
def topic_project(b: TopicBody):
    def run(say):
        say(.05, "Connecting to the writing model"); w = llm.current()
        say(.15, f"Planning {b.count} slides"); pid = P.from_topic(w, b.topic, b.audience, b.count, b.notes)
        say(.6, "Writing the narration"); P.write_scripts(pid, w, say=lambda f, m: say(.6 + .4 * f, m))
        return dict(id=pid)
    j = jobs.submit("topic", f"Create slides: {b.topic[:60]}", run, dedupe=f"topic:{b.topic}:{b.count}")
    return j


@app.get("/api/projects/{pid}")
def get_project(pid: str): return P.view(pid)


@app.delete("/api/projects/{pid}")
def delete_project(pid: str): P.delete(pid); return dict(deleted=pid)


@app.patch("/api/projects/{pid}/scripts")
def patch_scripts(pid: str, body: dict): return P.update_scripts(pid, body.get("scripts") or {})


@app.put("/api/projects/{pid}/outline")
def put_outline(pid: str, body: dict):
    v = P.update_outline(pid, body.get("title"), body.get("slides") or []); _thumbs(pid); return v


@app.post("/api/projects/{pid}/scripts")
def write_scripts(pid: str, body: dict):
    P.folder(pid)
    def run(say):
        say(.02, "Connecting to the writing model")
        return P.write_scripts(pid, llm.current(), bool(body.get("run_code")), bool(body.get("overwrite")), body.get("only"), say)
    return jobs.submit("scripts", "Write narration scripts", run, project=pid, dedupe=f"scripts:{pid}")


def _pron(t): return {a.strip(): b.strip() for a, _, b in (l.partition("=") for l in (t or "").splitlines()) if a.strip() and b.strip()}


@app.post("/api/projects/{pid}/narrate")
def narrate(pid: str, body: dict):
    """Narrate (only the slides that need it) and, unless `only` is given, build the deck too."""
    P.folder(pid); vs = S.load()["voice"]
    voice, eng = body.get("voice"), body.get("engine") or vs["engine"]
    takes, pause = int(body.get("takes") or vs["takes"]), float(body.get("pause") or vs["pause"])
    only, redo = body.get("only"), set(body.get("redo") or [])
    custom = _pron(body.get("pronunciations")); ds = S.load()["deck"]
    build = body.get("build", only is None)
    def run(say):
        failed = P.narrate_slides(pid, voice, eng, takes, custom or None, pause, redo, only, lambda f, m: say(f * (.8 if build else 1), m))
        if failed: raise RuntimeError("Finished slides are saved. Retry to make the rest.\n" + "\n".join(failed))
        if not build: return dict(project=P.view(pid))
        out = P.build(pid, body.get("label", ds["label"]), body.get("video", ds["video"]), float(body.get("silent", ds["silent_seconds"])), lambda f, m: say(.8 + .2 * f, m))
        return dict(project=P.view(pid), output=out)
    title = "Narrate slide" if only and len(only) == 1 else "Create narrated presentation" if build else "Narrate slides"
    return jobs.submit("narrate", title, run, project=pid, dedupe=f"narrate:{pid}:{json.dumps(only)}")


@app.get("/api/projects/{pid}/audio/{uid}")
def slide_audio(pid: str, uid: str): return _file(P.clip_file(pid, uid), media="audio/mp4")


@app.get("/api/projects/{pid}/download/{kind}")
def download_output(pid: str, kind: str):
    if kind not in ("pptx", "mp4"): raise KeyError(kind)
    f = P.output_file(pid, kind); return _file(f, f.name)


def _thumbs(pid):
    def run(say):
        from . import video
        d = P.folder(pid); out = d / "thumbs"; tmp = d / "thumbs.tmp"; shutil.rmtree(tmp, ignore_errors=True)
        n = len(P.load(d)["slides"]); say(.1, "Drawing slide previews")
        try: video.render(d / "source.pptx", tmp, list(range(1, n + 1)), n)
        except RuntimeError: shutil.rmtree(tmp, ignore_errors=True); return dict(ok=False)
        shutil.rmtree(out, ignore_errors=True); tmp.replace(out); return dict(ok=True, version=time.time())
    if os.environ.get("LOCALSLIDE_NO_THUMBS"): return None
    return jobs.submit("thumbs", "Slide previews", run, project=pid, dedupe=f"thumbs:{pid}:{time.time()}")


@app.post("/api/projects/{pid}/thumbs")
def make_thumbs(pid: str): P.folder(pid); return _thumbs(pid)


@app.get("/api/projects/{pid}/thumbs/{n}.png")
def thumb(pid: str, n: int):
    f = P.folder(pid) / "thumbs" / f"{int(n)}.png"
    if not f.exists(): raise KeyError(n)
    return _file(f, media="image/png")


# ---------- web interface ----------

WEB = Path(os.environ.get("LOCALSLIDE_WEB", Path(__file__).resolve().parents[2] / "frontend" / "dist"))
if (WEB / "index.html").exists():
    app.mount("/assets", StaticFiles(directory=WEB / "assets"), name="assets")

    @app.get("/{path:path}", include_in_schema=False)
    def spa(path: str):
        if path.startswith("api/") or path == "api": raise KeyError(path)
        f = (WEB / path).resolve()
        if path and f.is_file() and WEB.resolve() in f.parents: return FileResponse(f)
        return FileResponse(WEB / "index.html", headers={"Cache-Control": "no-store"})


def _housekeeping():
    V.purge_drafts(); shutil.rmtree(UPLOADS, ignore_errors=True); UPLOADS.mkdir(exist_ok=True)
    for d in COMPARE.iterdir():
        if d.stat().st_mtime < time.time() - 86400: shutil.rmtree(d, ignore_errors=True)
