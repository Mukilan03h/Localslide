"""Voice profiles: cleaning, consent, and sample clips in the cloned voice.

A voice is made in two steps. First the raw recording becomes a *draft*: it is cleaned and checked, and the
user compares the original with the cleaned version. Then the same person reads a random consent sentence
live, and the voice is saved from the version they chose. Preview clips are made right after.
"""
import json, random, re, shutil, time, uuid
import numpy as np
from . import HOME, VOICES
from . import audio as A, denoise as D, engines

DRAFTS = HOME / "drafts"
DRAFTS.mkdir(parents=True, exist_ok=True)
CODES = "river apple seven orange window garden silver monday yellow bridge candle planet".split()
PREVIEW_LINES = [
    "Hello all! Welcome to today's lesson. Let's begin with a quick look at what we will cover.",
    "Notice how the first step leads straight into the second. Take a moment and think about why.",
    "In 2024, about forty-two percent of the class chose this option. That number will matter later.",
]


def consent_line(): return "I agree to this computer making a copy of my voice. My code words are " + " ".join(random.sample(CODES, 3)) + "."
def all_names(): return sorted(p.parent.name for p in VOICES.glob("*/voice.json"))
def info(n): return json.loads((VOICES / n / "voice.json").read_text("utf8"))
def _store(n, d): t = VOICES / n / "voice.tmp"; t.write_text(json.dumps(d, ensure_ascii=False, indent=1), "utf8"); t.replace(VOICES / n / "voice.json")


def _safe_id(x):
    if not re.fullmatch(r"[0-9a-f]{32}", x or ""):
        raise RuntimeError("Unknown draft. Upload the recording again.")
    return x


# ---------- drafts ----------

def draft(src, level="auto"):
    """Clean an uploaded recording. Returns the draft summary."""
    did = uuid.uuid4().hex; d = DRAFTS / did; d.mkdir(parents=True)
    try:
        raw = A.trim(A.load(src)); A.save(d / "original.wav", raw)
        return _clean(did, level)
    except Exception:
        shutil.rmtree(d, ignore_errors=True); raise


def reclean(did, level):
    return _clean(_safe_id(did), level)


def _clean(did, level):
    d = DRAFTS / did
    if not (d / "original.wav").exists():
        raise RuntimeError("This draft has expired. Upload the recording again.")
    raw = A.load(d / "original.wav")
    bad, warn = A.quality(raw)
    a, rep = D.clean(d / "original.wav", level)
    ref, ri = D.reference(a, _embed_or_none)
    if D.several_speakers(ri):
        bad.append("More than one voice was heard. Record one speaker only, with no TV or other people talking.")
    if ri.get("start"):
        rep["note"] = (rep.get("note", "") + f" The clearest 15 s (from {ri['start']:.0f} s) was moved to the front, because the model listens to the start most closely.").strip()
    if rep["seconds_out"] > 90:
        warn.append("The recording is longer than 90 s. 30 to 60 s of steady speech is enough.")
    if rep["snr_after"] < 25:
        warn.append("Some noise remains even after cleaning. A quieter room will give a closer voice.")
    A.save(d / "cleaned.wav", ref)
    out = dict(id=did, report=rep, problems=bad, warnings=warn, created=time.time())
    (d / "draft.json").write_text(json.dumps(out), "utf8")
    return out


def _embed_or_none(a):
    try: return A.embed(a)
    except RuntimeError: return None  # speaker checker not downloaded yet


def draft_file(did, which):
    if which not in ("original", "cleaned"): raise RuntimeError("Unknown file.")
    f = DRAFTS / _safe_id(did) / f"{which}.wav"
    if not f.exists(): raise RuntimeError("This draft has expired. Upload the recording again.")
    return f


def purge_drafts(days=1):
    """Drafts are raw voice data: never keep them longer than needed."""
    cut = time.time() - days * 86400
    for d in DRAFTS.iterdir():
        if d.is_dir() and d.stat().st_mtime < cut: shutil.rmtree(d, ignore_errors=True)


# ---------- voices ----------

def create(name, did, use, consent, line, adult):
    name = re.sub(r"[^\w -]", "", name or "").strip()[:40]
    if not name: raise RuntimeError("Give the voice a name.")
    if name in all_names(): raise RuntimeError("That name already exists. Delete it first or choose another.")
    if not adult: raise RuntimeError("Confirm that the speaker is 18 or older and is recording this themselves.")
    if not consent: raise RuntimeError("Record the consent sentence.")
    d0 = DRAFTS / _safe_id(did); meta = json.loads((d0 / "draft.json").read_text("utf8"))
    if meta["problems"]: raise RuntimeError(" ".join(meta["problems"]))
    a = A.load(d0 / ("cleaned.wav" if use == "cleaned" else "original.wav"))
    c = A.trim(A.load(consent))
    heard = A.transcribe(c); h = A.words(heard); codes = A.words(line)[-3:]
    if sum(w in h for w in codes) < 3 or "agree" not in h:
        raise RuntimeError(f"The consent sentence was heard as: \"{heard}\". Read the shown sentence again, clearly.")
    e = A.embed(a); m = A.match(e, c)
    if m < .4: raise RuntimeError(f"The consent recording does not sound like the voice sample (match {m:.2f}). The same person must record both.")
    d = VOICES / name; d.mkdir(parents=True)
    A.save(d / "sample.wav", a); A.save(d / "consent.wav", c); np.save(d / "print.npy", e)
    if use == "cleaned": shutil.copy(d0 / "original.wav", d / "original.wav")
    _store(name, dict(name=name, seconds=len(a) / 24000, cleaned=use == "cleaned", cleaning=meta["report"],
                      consent=dict(sentence=line, heard=heard, match=m, at=time.strftime("%Y-%m-%d %H:%M:%S")),
                      previews=[]))
    shutil.rmtree(d0, ignore_errors=True)
    return name, meta["warnings"]


def delete(n):
    if n in all_names(): shutil.rmtree(VOICES / n)
    engines.unload()


def summary(n):
    i = info(n); i["has_original"] = (VOICES / n / "original.wav").exists(); return i


def prepare(name, key, say=lambda m: None):
    """Load the engine with the reference recording."""
    d = VOICES / name; eng = engines.get(key); eng.set_voice(A.load(d / "sample.wav"))
    return eng, np.load(d / "print.npy")


def previews(name, key, lines=None, say=lambda f, m: None):
    """Speak a few short lines in the cloned voice so the user can judge it before making a deck."""
    from .narrate import slide
    if name not in all_names(): raise RuntimeError("Choose a voice first.")
    lines = [l for l in (lines or PREVIEW_LINES) if l.strip()][:5]
    d = VOICES / name / "previews"; shutil.rmtree(d, ignore_errors=True); d.mkdir()
    say(.02, "Loading the voice model"); eng, pr = prepare(name, key); out = []
    for i, l in enumerate(lines):
        say(.1 + .85 * i / len(lines), f"Speaking sample {i + 1} of {len(lines)}")
        a, inf = slide(eng, pr, l, seed=i + 1)
        A.save(d / f"{i + 1}.wav", a)
        out.append(dict(n=i + 1, text=l, seconds=len(a) / 24000, match=inf["match"], word_errors=inf["word_errors"], ok=inf["ok"], engine=key))
    v = info(name); v["previews"] = out; _store(name, v)
    return out


def preview_file(name, n):
    if name not in all_names(): raise RuntimeError("Unknown voice.")
    f = VOICES / name / "previews" / f"{int(n)}.wav"
    if not f.exists(): raise RuntimeError("Make the sample clips first.")
    return f


def sample_file(name, which="sample"):
    if name not in all_names() or which not in ("sample", "original"): raise RuntimeError("Unknown voice.")
    return VOICES / name / f"{which}.wav"
