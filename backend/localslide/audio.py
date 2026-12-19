import re, subprocess
import numpy as np, soundfile as sf
from math import gcd
from . import THREADS
from .catalog import need

def ffmpeg():
    import imageio_ffmpeg
    return imageio_ffmpeg.get_ffmpeg_exe()

def run_ffmpeg(*args):
    r = subprocess.run([ffmpeg(), "-y", "-hide_banner", "-loglevel", "error", *map(str, args)], capture_output=True, text=True, errors="replace")
    if r.returncode: raise RuntimeError("FFmpeg failed: " + r.stderr[-500:])

def load(path, sr=24000):
    """Decode any audio file to a mono float array at one rate."""
    r = subprocess.run([ffmpeg(), "-hide_banner", "-loglevel", "error", "-i", str(path), "-vn", "-ac", "1", "-ar", str(sr), "-f", "f32le", "-"], capture_output=True)
    a = np.frombuffer(r.stdout, dtype=np.float32).copy()
    if r.returncode or not len(a): raise RuntimeError("This audio file could not be read. Use WAV, MP3 or M4A.")
    return a

def save(path, a, sr=24000): sf.write(str(path), np.clip(a, -1, 1), sr)

def resample(a, sr, to):
    if sr == to: return a
    from scipy.signal import resample_poly
    g = gcd(sr, to)
    return resample_poly(a, to // g, sr // g).astype(np.float32)

def levels(a, sr=24000):
    n = int(.03 * sr); f = a[:len(a) // n * n].reshape(-1, n)
    return 20 * np.log10(np.sqrt((f ** 2).mean(1)) + 1e-9)

def trim(a, sr=24000, pad=.08):
    if not len(a): return a
    db = levels(a, sr)
    if not len(db): return a
    on = np.where(db > max(db.max() - 40, -60))[0]
    if not len(on): return a[:0]
    n = int(.03 * sr); p = int(pad * sr)
    return a[max(0, on[0] * n - p):min(len(a), (on[-1] + 1) * n + p)]

def loudness(a, target=-20.0, sr=24000):
    """Level speech to the same RMS on every slide, without clipping."""
    db = levels(a, sr); v = db[db > db.max() - 30]
    if not len(v): return a
    g = 10 ** ((target - 10 * np.log10(np.mean(10 ** (v / 10)))) / 20)
    return a * min(g, .97 / (np.abs(a).max() + 1e-9))

def tighten(a, longest=.22, sr=24000):
    """Shorten every silence to at most `longest` seconds by cutting its middle. Speech is not touched."""
    n = int(.01 * sr); f = a[:len(a) // n * n].reshape(-1, n)
    if len(f) < 10: return a
    e = np.convolve((f ** 2).mean(1), np.ones(3) / 3, "same"); db = 10 * np.log10(e + 1e-12)
    loud = db >= db.max() - 31; k = 0
    while k < len(loud):      # a breath or click shorter than 70 ms does not end a pause
        if loud[k]:
            m = k
            while m < len(loud) and loud[m]: m += 1
            if m - k < 7 and k > 5 and m < len(loud) - 5 and db[k:m].max() < db.max() - 22: loud[k:m] = False
            k = m
        else: k += 1
    q = np.append(~loud, False)
    out, at, i, x = [], 0, 0, int(.01 * sr)
    while i < len(q):
        if not q[i]: i += 1; continue
        j = i
        while q[j]: j += 1
        if (j - i) * .01 > longest + .03:
            keep = int(longest * sr / 2); l, r = i * n + keep, j * n - keep; ramp = np.linspace(0, 1, x, dtype=np.float32)
            out += [a[at:l - x], a[l - x:l] * (1 - ramp) + a[r - x:r] * ramp]; at = r
        i = j
    return np.concatenate(out + [a[at:]])

def quality(a, sr=24000):
    """Return (blocking problems, warnings) for a voice sample."""
    bad, warn = [], []
    s = trim(a, sr); secs = len(s) / sr
    if secs < 10: bad.append(f"Only {secs:.0f} s of speech. Record at least 10 s; 30 to 60 s is better.")
    if not len(s): return bad, warn
    db = levels(s, sr)
    if np.percentile(db, 90) < -42: bad.append("The recording is too quiet. Move closer to the microphone.")
    if (np.abs(a) > .99).mean() > .001: warn.append("Some peaks are distorted. Lower the microphone level and record again.")
    if np.percentile(db, 95) - np.percentile(db, 5) < 20: warn.append("Background noise or echo is high. A quiet room with curtains or clothes nearby helps.")
    return bad, warn

_spk = _asr = None
def embed(a, sr=24000):
    global _spk
    import sherpa_onnx as so
    if _spk is None:
        _spk = so.SpeakerEmbeddingExtractor(so.SpeakerEmbeddingExtractorConfig(
            model=str(need("checker") / "nemo_en_titanet_large.onnx"), num_threads=min(THREADS, 4)))
    s = _spk.create_stream(); s.accept_waveform(16000, resample(np.asarray(a, np.float32), sr, 16000)); s.input_finished()
    if not _spk.is_ready(s): return None
    e = np.array(_spk.compute(s)); return e / np.linalg.norm(e)

def match(e1, a, sr=24000):
    e2 = embed(a, sr)
    return 0.0 if e1 is None or e2 is None else float(e1 @ e2)

def transcribe(a, sr=24000):
    global _asr
    if _asr is None:
        from faster_whisper import WhisperModel
        _asr = WhisperModel(str(need("listener")), device="cpu", compute_type="int8", cpu_threads=THREADS)
    seg, _ = _asr.transcribe(resample(np.asarray(a, np.float32), sr, 16000), language="en", condition_on_previous_text=False)
    return " ".join(s.text.strip() for s in seg).strip()

def words(t):
    from num2words import num2words
    t = re.sub(r"\bc ?(\+\+|plus plus)", "cplusplus", t.lower()); t = re.sub(r"\b(see|c|sea)[ -]?(out|in)\b", r"c\2", t)
    t = re.sub(r"\d+", lambda m: " " + num2words(int(m[0])) + " ", t.lower().replace("'", "").replace("\u2019", ""))
    return re.sub(r"[^a-z]+", " ", t).split()

def word_errors(want, got):
    """Share of words that were skipped, added or changed. Spacing differences (cout / c out) are ignored."""
    r, h = words(want), words(got)
    if not r: return 0.0
    if "".join(r) == "".join(h): return 0.0
    d = list(range(len(h) + 1))
    for i, x in enumerate(r, 1):
        p, d[0] = d[0], i
        for j, y in enumerate(h, 1):
            p, d[j] = d[j], min(d[j] + 1, d[j - 1] + 1, p + (x != y))
    return d[-1] / len(r)
