"""Writing models behind one `ask(prompt, schema, max_tokens)` interface.

Three kinds of provider:
- local: a GGUF model through llama.cpp, nothing leaves the computer;
- nim: NVIDIA NIM (build.nvidia.com or a self-hosted NIM), which speaks the OpenAI API;
- openai: any OpenAI-compatible endpoint (OpenAI, OpenRouter, Groq, Together, Ollama, LM Studio, vLLM ...).

Cloud answers are parsed defensively: code fences and <think> blocks are stripped, the first JSON object is
taken, and it is checked against the schema. A failed check is sent back to the model once with the reason.
"""
import json, re, time
from . import engines, settings

NIM_URL = "https://integrate.api.nvidia.com/v1"


class ProviderError(RuntimeError):
    pass


# ---------- JSON helpers ----------

def extract_json(text):
    """Find the JSON object in a model reply."""
    t = re.sub(r"<think>.*?</think>", "", text or "", flags=re.S).strip()
    t = re.sub(r"^```(?:json)?\s*|\s*```$", "", t.strip(), flags=re.M)
    try:
        return json.loads(t)
    except ValueError:
        pass
    start = t.find("{")
    while start != -1:
        depth, quote, esc = 0, False, False
        for i in range(start, len(t)):
            ch = t[i]
            if quote:
                if esc: esc = False
                elif ch == "\\": esc = True
                elif ch == '"': quote = False
            elif ch == '"': quote = True
            elif ch == "{": depth += 1
            elif ch == "}":
                depth -= 1
                if depth == 0:
                    try: return json.loads(t[start:i + 1])
                    except ValueError: break
        start = t.find("{", start + 1)
    raise ValueError("no JSON object in the reply")


def check(v, schema, where="answer"):
    """Small JSON-schema check for the subset used here. Returns a list of problems."""
    k = schema.get("type"); bad = []
    if k == "object":
        if not isinstance(v, dict): return [f"{where} must be an object"]
        for r in schema.get("required", []):
            if r not in v: bad.append(f"{where} is missing \"{r}\"")
        for n, s in schema.get("properties", {}).items():
            if n in v: bad += check(v[n], s, f"{where}.{n}")
    elif k == "array":
        if not isinstance(v, list): return [f"{where} must be a list"]
        if len(v) < schema.get("minItems", 0): bad.append(f"{where} needs at least {schema['minItems']} items, got {len(v)}")
        if "maxItems" in schema and len(v) > schema["maxItems"]: bad.append(f"{where} allows at most {schema['maxItems']} items, got {len(v)}")
        for i, x in enumerate(v): bad += check(x, schema.get("items", {}), f"{where}[{i}]")
    elif k == "string" and not isinstance(v, str):
        bad.append(f"{where} must be text")
    return bad


def repair(v, schema):
    """Fix what can be fixed without asking again: None to empty string, numbers to strings, trim long lists."""
    k = schema.get("type")
    if k == "string": return "" if v is None else v if isinstance(v, str) else str(v)
    if k == "array" and isinstance(v, list):
        v = [repair(x, schema.get("items", {})) for x in v]
        return v[:schema["maxItems"]] if "maxItems" in schema else v
    if k == "object" and isinstance(v, dict):
        out = dict(v)
        for n, s in schema.get("properties", {}).items():
            if n in out: out[n] = repair(out[n], s)
            elif s.get("type") == "string" and n not in schema.get("required", []): out[n] = ""
        return out
    return v


# ---------- providers ----------

class Cloud:
    def __init__(s, base_url, api_key, model, temperature=.5, name="cloud", timeout=180):
        if not base_url: raise ProviderError("Enter the endpoint URL in Settings.")
        if not model: raise ProviderError("Choose a model in Settings.")
        s.url, s.key, s.model, s.temp, s.name, s.timeout = base_url.rstrip("/"), api_key or "", model, float(temperature), name, timeout

    def _headers(s):
        h = {"Content-Type": "application/json", "Accept": "application/json"}
        if s.key: h["Authorization"] = f"Bearer {s.key}"
        return h

    def chat(s, messages, max_tokens=800, json_mode=True, temperature=None):
        import httpx
        body = dict(model=s.model, messages=messages, max_tokens=int(max_tokens), temperature=s.temp if temperature is None else temperature)
        if json_mode: body["response_format"] = {"type": "json_object"}
        wait = 2
        for attempt in range(5):
            try:
                r = httpx.post(f"{s.url}/chat/completions", json=body, headers=s._headers(), timeout=s.timeout)
            except httpx.HTTPError as e:
                if attempt == 4: raise ProviderError(f"Could not reach {s.url}: {type(e).__name__}. Check the internet connection or the URL.")
                time.sleep(wait); wait *= 2; continue
            if r.status_code == 400 and json_mode and "response_format" in r.text:
                body.pop("response_format"); json_mode = False; continue   # endpoint without JSON mode
            if r.status_code in (429, 500, 502, 503, 504) and attempt < 4:
                time.sleep(float(r.headers.get("retry-after", wait)) if r.headers.get("retry-after", "").isdigit() else wait); wait *= 2; continue
            if r.status_code in (401, 403): raise ProviderError(f"{s.name} refused the API key (HTTP {r.status_code}). Check it in Settings.")
            if r.status_code == 404: raise ProviderError(f"{s.name} does not know the model \"{s.model}\" or the URL is wrong (HTTP 404).")
            if r.status_code == 410: raise ProviderError(f"{s.name} has retired the model \"{s.model}\". Choose another in Settings.")
            if r.status_code >= 400: raise ProviderError(f"{s.name} answered HTTP {r.status_code}: {r.text[:300]}")
            try:
                d = r.json(); msg = d["choices"][0]["message"]
            except (ValueError, KeyError, IndexError):
                raise ProviderError(f"{s.name} sent an answer that is not in the OpenAI format.")
            return msg.get("content") or msg.get("reasoning_content") or ""
        raise ProviderError(f"{s.name} is busy. Try again in a minute.")

    def ask(s, prompt, schema, max_tokens=700):
        sysmsg = ("You write teaching material. Reply with exactly one JSON object and nothing else: no markdown, "
                  "no explanation. It must match this JSON Schema:\n" + json.dumps(schema))
        msgs = [{"role": "system", "content": sysmsg}, {"role": "user", "content": prompt}]
        why = ""
        for attempt in range(3):
            text = s.chat(msgs, max_tokens + 400, temperature=s.temp if attempt == 0 else max(.2, s.temp - .2))
            try:
                v = repair(extract_json(text), schema); bad = check(v, schema)
                if not bad: return v
                why = "; ".join(bad[:5])
            except ValueError as e:
                why = str(e)
            msgs = msgs[:2] + [{"role": "assistant", "content": text[:4000]},
                               {"role": "user", "content": f"That reply was not usable ({why}). Send the corrected JSON object only."}]
        raise ProviderError(f"The writing model did not return a usable answer ({why}). Try again, choose another model, or write the script yourself.")

    def models(s):
        import httpx
        try:
            r = httpx.get(f"{s.url}/models", headers=s._headers(), timeout=20)
        except httpx.HTTPError as e:
            raise ProviderError(f"Could not reach {s.url}: {type(e).__name__}.")
        if r.status_code in (401, 403): raise ProviderError(f"{s.name} refused the API key (HTTP {r.status_code}).")
        if r.status_code >= 400: raise ProviderError(f"{s.name} answered HTTP {r.status_code} for the model list.")
        try: return sorted(m["id"] for m in r.json().get("data", []) if isinstance(m, dict) and m.get("id"))
        except ValueError: raise ProviderError("The model list is not in the OpenAI format.")


class Local:
    def __init__(s, key):
        s.key = key

    def ask(s, prompt, schema, max_tokens=700):
        return engines.get(s.key).ask(prompt, schema, max_tokens)


def current():
    """The writer chosen in Settings."""
    w = settings.load()["writer"]; p = w["provider"]
    if p == "local":
        from .catalog import installed
        if not installed(w["local_model"]): raise ProviderError("Download a local writing model on the Models page, or choose NVIDIA NIM or an OpenAI-compatible endpoint in Settings.")
        return Local(w["local_model"])
    c = w[p]
    return Cloud(c["base_url"] or (NIM_URL if p == "nim" else ""), settings.key_for(p), c["model"], w.get("temperature", .5),
                 "NVIDIA NIM" if p == "nim" else "The endpoint")


def describe():
    """Where slide text goes, for the privacy notice in the interface."""
    w = settings.load()["writer"]; p = w["provider"]
    if p == "local": return dict(provider="local", label=f"Local ({w['local_model']})", sends_data=False, host=None)
    from urllib.parse import urlparse
    host = urlparse(w[p]["base_url"] or NIM_URL).hostname or ""
    local = host in ("localhost", "127.0.0.1", "::1") or host.endswith(".local")
    return dict(provider=p, label=f"{'NVIDIA NIM' if p == 'nim' else 'OpenAI-compatible'} · {w[p]['model'] or 'no model'}", sends_data=not local, host=host)
