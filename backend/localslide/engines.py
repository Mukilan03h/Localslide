"""Voice cloning engines behind one interface. Only one heavy model is kept in memory."""
import multiprocessing as mp, tempfile
from pathlib import Path
import numpy as np
from . import THREADS
from .catalog import need, CATALOG
from . import audio as A

class Remote:
    """Runs a model in its own process. Ending the process returns all of its memory, which matters on 8 GB laptops."""
    def __init__(s, key):
        ctx = mp.get_context("spawn"); s.pipe, child = ctx.Pipe()
        s.p = ctx.Process(target=_serve, args=(child, key, str(need(key))), daemon=True); s.p.start(); child.close(); s._wait()
    def _wait(s):
        try: ok, v = s.pipe.recv()
        except (EOFError, OSError):
            _loaded.update(key=None, obj=None)
            raise RuntimeError("The model stopped, most likely because the computer ran out of memory. Close other programs, or choose a smaller model such as Nano.")
        if not ok: raise RuntimeError(v)
        return v
    def _call(s, name, *a): s.pipe.send((name, a)); return s._wait()
    def set_voice(s, a): return s._call("set_voice", a)
    def say(s, text, seed): return s._call("say", text, seed)
    def ask(s, prompt, schema, max_tokens=700): return s._call("ask", prompt, schema, max_tokens)
    def close(s):
        try: s.pipe.send(None); s.p.join(5)
        except (OSError, ValueError): pass
        if s.p.is_alive(): s.p.kill(); s.p.join()

def _serve(pipe, key, d):
    import contextlib, os, warnings
    warnings.filterwarnings("ignore")
    with open(os.devnull, "w") as null, contextlib.redirect_stdout(null):
        try: o = Writer(Path(d), key) if CATALOG[key]["kind"] == "writer" else Chatterbox(Path(d), key); pipe.send((True, None))
        except Exception as e: pipe.send((False, f"The model could not start ({type(e).__name__}: {e}). Remove it and download it again.")); return
        while True:
            try: m = pipe.recv()
            except EOFError: return
            if m is None: return
            try: pipe.send((True, getattr(o, m[0])(*m[1])))
            except RuntimeError as e: pipe.send((False, str(e)))
            except Exception as e: pipe.send((False, f"{type(e).__name__}: {e}"))

_loaded = {"key": None, "obj": None}
def unload():
    if _loaded["obj"]: _loaded["obj"].close()
    _loaded.update(key=None, obj=None)

def get(key):
    if _loaded["key"] != key:
        unload(); _loaded.update(obj=Remote(key), key=key)
    return _loaded["obj"]

class Writer:
    def __init__(s, d, key):
        from llama_cpp import Llama
        s.m = Llama(str(next(d.glob("*.gguf"))), n_ctx=8192, n_threads=THREADS, verbose=False)
    def ask(s, prompt, schema, max_tokens=700):
        import json
        for t in (.4, .6, .2):
            r = s.m.create_chat_completion([{"role": "user", "content": prompt}], response_format={"type": "json_object", "schema": schema}, max_tokens=max_tokens, temperature=t)
            try: return json.loads(r["choices"][0]["message"]["content"])
            except ValueError: continue
        raise RuntimeError("The writing model did not return a usable answer. Try again or write the script yourself.")

class Chatterbox:
    def __init__(s, d, key):
        import torch
        torch.set_num_threads(THREADS); s.t = torch; s.key = key
        from chatterbox.tts_turbo import ChatterboxTurboTTS; s.m = ChatterboxTurboTTS.from_local(Path(d), "cpu", nano=key == "nano")
    def set_voice(s, a):
        with tempfile.TemporaryDirectory() as t:
            p = Path(t) / "ref.wav"; A.save(p, a); s.m.prepare_conditionals(str(p))
    def say(s, text, seed):
        s.t.manual_seed(seed); w = s.m.generate(text).squeeze(0).numpy()
        return A.resample(w, s.m.sr, 24000)
