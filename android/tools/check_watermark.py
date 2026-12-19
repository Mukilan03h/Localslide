# Prints the PerTh watermark score (1.0 = marked, 0.0 = not) of each audio file: python tools/check_watermark.py a.wav ...
import sys, soundfile as sf, numpy as np, librosa
from perth.perth_net.perth_net_implicit.perth_watermarker import PerthImplicitWatermarker
w = PerthImplicitWatermarker()
for p in sys.argv[1:]:
    a, sr = sf.read(p, dtype="float32")
    if a.ndim > 1: a = a.mean(1)
    print(f"{w.get_watermark(a, sr).mean():.3f}  {len(a)/sr:5.1f}s  {p.split('/')[-1]}")
