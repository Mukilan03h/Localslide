"""Make one clip per slide, checking every sentence for skipped words and voice match."""
import numpy as np
from . import audio as A
from .speech import speakable, chunks
MAX_ERR = .12

def sentence(eng, print_, text, seed, takes):
    best = None
    for k in range(takes + 2):
        a = A.trim(eng.say(text, seed * 100 + k + 1))
        if len(a) < 2400: continue
        err = A.word_errors(text, A.transcribe(a)); m = A.match(print_, a)
        ok = err <= MAX_ERR or len(A.words(text)) * err <= 1.01
        cand = (ok, m - 2 * err if not ok else m, a, err, m)
        if best is None or cand[:2] > best[:2]: best = cand
        if best[0] and k + 1 >= takes: break
    if best is None: raise RuntimeError("No usable audio was produced for: " + text[:80])
    return best[2], best[3], best[4], best[0]

def slide(eng, print_, script, seed=1, takes=1, custom=None, pause=.22):
    parts, errs, ms, oks, gap = [], [], [], [], np.zeros(int(.22 * 24000), np.float32)
    for c in chunks(speakable(script, custom)):
        a, err, m, ok = sentence(eng, print_, c, seed, takes)
        f = 240; a = a.copy(); a[:f] *= np.linspace(0, 1, f); a[-f:] *= np.linspace(1, 0, f)
        if parts: parts.append(gap)
        parts.append(A.loudness(a)); errs.append(err); ms.append(m); oks.append(ok)
    if not parts: raise RuntimeError("The script has no words to speak.")
    return A.tighten(np.concatenate(parts), pause), dict(word_errors=float(np.mean(errs)), match=float(np.mean(ms)), ok=all(oks))
