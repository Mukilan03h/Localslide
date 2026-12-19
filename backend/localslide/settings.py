"""App settings in one JSON file. API keys stay on this computer and are never sent back to the browser in full."""
import copy, json, os
from . import HOME

FILE = HOME / "settings.json"
DEFAULTS = {
    "writer": {
        "provider": "local",            # local | nim | openai
        "local_model": "gemma",
        "temperature": .5,
        "nim": {"base_url": "https://integrate.api.nvidia.com/v1", "api_key": "", "model": ""},
        "openai": {"base_url": "https://api.openai.com/v1", "api_key": "", "model": ""},
    },
    "voice": {"engine": "turbo", "clean_level": "auto", "takes": 1, "pause": .22, "tail": .9},
    "deck": {"label": True, "video": True, "silent_seconds": 5.0},
}
ENV = {"nim": "NVIDIA_API_KEY", "openai": "OPENAI_API_KEY"}


def _merge(base, over):
    out = copy.deepcopy(base)
    for k, v in (over or {}).items():
        out[k] = _merge(out[k], v) if isinstance(out.get(k), dict) and isinstance(v, dict) else v
    return out


def load():
    try: return _merge(DEFAULTS, json.loads(FILE.read_text("utf8")))
    except (OSError, ValueError): return copy.deepcopy(DEFAULTS)


def save(new):
    cur = load()
    for p in ("nim", "openai"):   # a masked or empty key in the form means "keep the stored key"
        k = (((new or {}).get("writer") or {}).get(p) or {}).get("api_key")
        if k is not None and (k == "" or "•" in k): new["writer"][p]["api_key"] = cur["writer"][p]["api_key"]
    s = _merge(cur, new)
    if s["writer"]["provider"] not in ("local", "nim", "openai"): raise RuntimeError("Unknown provider.")
    t = FILE.with_suffix(".tmp"); t.write_text(json.dumps(s, indent=1), "utf8")
    try: os.chmod(t, 0o600)
    except OSError: pass
    t.replace(FILE); return s


def key_for(p):
    return load()["writer"][p]["api_key"] or os.environ.get(ENV[p], "")


def public():
    """Settings for the browser, with keys masked."""
    s = load()
    for p in ("nim", "openai"):
        k = s["writer"][p]["api_key"]
        s["writer"][p]["api_key"] = ("••••" + k[-4:]) if k else ""
        s["writer"][p]["key_from_env"] = not k and bool(os.environ.get(ENV[p]))
    return s
