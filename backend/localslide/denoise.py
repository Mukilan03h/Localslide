"""Clean a voice sample before cloning.

The clone copies whatever it hears, noise and room echo included, so the sample is cleaned first:

1. rumble below 70 Hz is filtered out;
2. background noise is removed by DPDFNet-2 (48 kHz, full band) when it is downloaded, otherwise by a
   built-in spectral gate, with an attenuation limit so speech never sounds "underwater";
3. silence at both ends is trimmed and long pauses are shortened;
4. speech is levelled to one loudness without clipping.

Chatterbox Turbo conditions its decoder on only the first 10 s of the reference and its speech prompt on
the first 15 s; only the speaker embedding sees the whole clip. `reference()` therefore moves the cleanest,
most typical 15 s window to the front.
"""
import numpy as np
from . import THREADS, audio as A
from .catalog import installed, path

SR = 48000
# Attenuation limit in dB: how far noise may be pushed down. Measured on a noisy classroom-style sample
# (11 dB SNR): "standard" kept the clone's speaker match equal to the raw recording while cutting the noise
# copied into the narration by 12 dB; "strong" cleaned more but lowered speaker match, so it is opt-in only.
LEVELS = {
    "off": 0,
    "light": 12,
    "standard": 24,
    "strong": 40,
}


def _highpass(a, sr, hz=70):
    from scipy.signal import butter, sosfiltfilt
    if len(a) < sr // 10:
        return a
    sos = butter(4, hz, "highpass", fs=sr, output="sos")
    return sosfiltfilt(sos, a - a.mean()).astype(np.float32)


def snr(a, sr=24000):
    """Rough signal-to-noise ratio in dB: loud speech frames against the quietest frames."""
    db = A.levels(a, sr)
    if len(db) < 10:
        return 0.0
    return float(np.percentile(db, 95) - np.percentile(db, 10))


_dn = {}


def _dpdfnet(a, sr, limit):
    import sherpa_onnx as so
    if limit not in _dn:
        f = path("cleaner") / "onnx" / "dpdfnet2_48khz_hr.onnx"
        cfg = so.OfflineSpeechDenoiserConfig(model=so.OfflineSpeechDenoiserModelConfig(
            dpdfnet=so.OfflineSpeechDenoiserDpdfNetModelConfig(model=str(f), attenuation_limit_db=float(limit)),
            num_threads=min(THREADS, 4), provider="cpu"))
        if not cfg.validate():
            raise RuntimeError("The noise remover model is damaged. Remove it on the Models page and download it again.")
        _dn.clear(); _dn[limit] = so.OfflineSpeechDenoiser(cfg)
    out = _dn[limit].run(np.ascontiguousarray(a, np.float32), sr)
    return A.resample(np.asarray(out.samples, np.float32), out.sample_rate, sr)


def spectral_gate(a, sr, limit=24):
    """Stationary-noise gate: learn the noise from the quietest frames and lower it by up to `limit` dB."""
    from scipy.ndimage import uniform_filter
    from scipy.signal import istft, stft
    n = 2048 if sr >= 32000 else 1024
    _, _, Z = stft(a, sr, nperseg=n, noverlap=n * 3 // 4)
    mag = np.abs(Z)
    if mag.shape[1] < 8:
        return a
    e = mag.mean(0)
    quiet = e <= np.percentile(e, 15)
    noise = mag[:, quiet].mean(1) + 1.5 * mag[:, quiet].std(1)
    snr_bin = mag / (noise[:, None] + 1e-9)
    mask = np.clip((snr_bin - 1.0) / 2.0, 0, 1)            # soft knee between 1x and 3x the noise
    mask = uniform_filter(mask, size=(5, 5))              # smooth to avoid "musical noise"
    floor = 10 ** (-limit / 20)
    _, out = istft(Z * (floor + (1 - floor) * mask), sr, nperseg=n, noverlap=n * 3 // 4)
    return out[:len(a)].astype(np.float32)


def auto_level(s):
    """Pick a level from the measured SNR: leave studio recordings alone, clean noisy ones."""
    return "off" if s >= 45 else "light" if s >= 32 else "standard"


def clean(src, level="auto", longest_pause=.35):
    """Clean an audio file. Returns (24 kHz float array, report dict)."""
    raw = A.load(src, SR)
    before = A.resample(raw, SR, 24000)
    rep = dict(seconds_in=len(raw) / SR, snr_before=snr(before), method="none")
    if level == "auto":
        level = auto_level(rep["snr_before"])
    rep["level"] = level
    a = _highpass(raw, SR)
    limit = LEVELS.get(level, 24)
    if limit:
        if installed("cleaner"):
            try:
                a = _dpdfnet(a, SR, limit); rep["method"] = "DPDFNet-2 48 kHz"
            except Exception as e:  # never block a user on the optional model
                rep["note"] = f"Noise model failed ({type(e).__name__}); used the built-in filter."
                a = spectral_gate(a, SR, limit); rep["method"] = "Spectral gate"
        else:
            a = spectral_gate(a, SR, limit); rep["method"] = "Spectral gate"
    a = A.resample(a, SR, 24000)
    a = A.trim(a)
    if len(a) > 24000:
        a = A.tighten(a, longest_pause)
    a = A.loudness(a)
    rep.update(seconds_out=len(a) / 24000, snr_after=snr(a))
    rep["clipped"] = float((np.abs(raw) > .99).mean())
    return a, rep


def windows(a, size=15.0, hop=1.5, sr=24000):
    n, h = int(size * sr), int(hop * sr)
    if len(a) <= n:
        return [(0, len(a))]
    return [(s, s + n) for s in range(0, len(a) - n + 1, h)] + [(len(a) - n, len(a))]


def reference(a, embed=None, sr=24000, size=15.0, margin=.15):
    """Order the sample so the best window comes first. Returns (array, info).

    A window scores well when it is mostly speech, not clipped, steady in level and, when a speaker
    model is available, close to the speaker's average voice (so one cough or laugh does not lead).
    """
    ws = windows(a, size, sr=sr)
    info = dict(windows=len(ws), start=0.0, spread=None)
    if len(ws) == 1:
        return a, info
    whole = embed(a) if embed else None
    best, scores, sims = None, [], []
    for s, e in ws:
        w = a[s:e]
        db = A.levels(w, sr)
        speech = float((db > db.max() - 30).mean())
        steady = -float(np.std(db[db > db.max() - 30])) / 10
        clip = float((np.abs(w) > .98).mean()) * 50
        sim = 0.0
        if whole is not None:
            ew = embed(w)
            sim = float(whole @ ew) if ew is not None else 0.0
            sims.append(sim)
        score = speech + .5 * steady - clip + 2 * sim
        scores.append(score)
        if best is None or score > best[0]:
            best = (score, s, e)
    _, s, e = best
    info.update(spread=(float(min(sims)) if sims else None))
    if best[0] < scores[0] + margin:      # the start is already as good: keep the natural order
        return a, info
    info["start"] = s / sr
    return np.concatenate([a[s:e], a[:s], a[e:]]), info


def several_speakers(info, limit=.35):
    """True when some part of the sample sounds like a different person (edge case D9)."""
    return info.get("spread") is not None and info["spread"] < limit
