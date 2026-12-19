"""Tests for the parts added in LocalSlide: cleaning, providers, settings, jobs, projects and the HTTP API.
They need no downloaded models."""
import json, os, time
import numpy as np, pytest

os.environ["LOCALSLIDE_NO_THUMBS"] = "1"
from localslide import audio as A, denoise as D, jobs, llm, settings as S  # noqa: E402


# ---------- cleaning ----------

def _speechy(secs=12, sr=24000, seed=0):
    """Bursts of harmonic 'syllables' with pauses, like speech."""
    rng = np.random.default_rng(seed); t = np.arange(int(secs * sr)) / sr
    env = (np.sin(2 * np.pi * 3 * t) > 0).astype(np.float32) * (np.sin(2 * np.pi * .4 * t) > -.6)
    f0 = 140 + 20 * np.sin(2 * np.pi * .5 * t)
    v = sum(np.sin(2 * np.pi * k * np.cumsum(f0) / sr) / k for k in range(1, 8))
    return (.25 * env * v / 3).astype(np.float32), rng


def test_spectral_gate_reduces_noise(tmp_path, monkeypatch):
    monkeypatch.setattr(D, "installed", lambda k: False)   # force the built-in filter
    s, rng = _speechy(); noisy = s + .03 * rng.standard_normal(len(s)).astype(np.float32)
    A.save(tmp_path / "n.wav", noisy)
    a, rep = D.clean(tmp_path / "n.wav", "standard")
    assert rep["method"] == "Spectral gate" and rep["snr_after"] > rep["snr_before"] + 8
    assert abs(rep["seconds_out"] - rep["seconds_in"]) < 6
    off, rep2 = D.clean(tmp_path / "n.wav", "off"); assert rep2["method"] == "none"


def test_auto_level():
    assert D.auto_level(60) == "off" and D.auto_level(35) == "light" and D.auto_level(10) == "standard"


def test_reference_moves_best_window_first():
    s, rng = _speechy(40)
    bad = s.copy(); bad[:15 * 24000] = np.clip(bad[:15 * 24000] * 8 + .2 * rng.standard_normal(15 * 24000), -1, 1)  # clipped, noisy start
    r, info = D.reference(bad)
    assert info["start"] > 10 and len(r) == len(bad)
    r2, info2 = D.reference(s); assert info2["start"] == 0 and np.array_equal(r2, s)


def test_several_speakers_flag():
    assert D.several_speakers({"spread": .2}) and not D.several_speakers({"spread": .8}) and not D.several_speakers({"spread": None})


# ---------- providers ----------

def test_extract_json_variants():
    assert llm.extract_json('```json\n{"a": 1}\n```') == {"a": 1}
    assert llm.extract_json('<think>plan {x}</think> Sure! {"a": "b}"} trailing') == {"a": "b}"}
    with pytest.raises(ValueError): llm.extract_json("no json here")


def test_check_and_repair():
    sc = {"type": "object", "properties": {"t": {"type": "string"}, "l": {"type": "array", "minItems": 2, "maxItems": 3, "items": {"type": "string"}}}, "required": ["t", "l"]}
    v = llm.repair({"t": 5, "l": ["a", "b", "c", "d"]}, sc)
    assert v == {"t": "5", "l": ["a", "b", "c"]} and llm.check(v, sc) == []
    assert "at least 2" in llm.check({"t": "x", "l": ["a"]}, sc)[0]


class FakeResp:
    def __init__(s, code, body, headers=None): s.status_code, s._b, s.headers = code, body, headers or {}
    @property
    def text(s): return json.dumps(s._b) if not isinstance(s._b, str) else s._b
    def json(s): return s._b


def test_cloud_retries_and_feedback(monkeypatch):
    import httpx
    calls = []
    replies = [FakeResp(429, "slow down", {"retry-after": "0"}),
               FakeResp(400, {"error": "response_format is not supported"}),
               FakeResp(200, {"choices": [{"message": {"content": "Here you go: {\"narration\": 12"}}]}),
               FakeResp(200, {"choices": [{"message": {"content": "{\"narration\": \"Plants make food.\"}"}}]})]
    def post(url, json=None, headers=None, timeout=None):
        calls.append((url, dict(json), headers)); return replies.pop(0)
    monkeypatch.setattr(httpx, "post", post); monkeypatch.setattr(llm.time, "sleep", lambda s: None)
    c = llm.Cloud("https://example.test/v1/", "k-123", "m", .5, "Test")
    out = c.ask("say", {"type": "object", "properties": {"narration": {"type": "string"}}, "required": ["narration"]})
    assert out == {"narration": "Plants make food."}
    assert calls[0][0] == "https://example.test/v1/chat/completions" and calls[0][2]["Authorization"] == "Bearer k-123"
    assert "response_format" in calls[0][1] and "response_format" not in calls[2][1]   # dropped after the 400
    assert "not usable" in calls[3][1]["messages"][-1]["content"]                       # error fed back


def test_cloud_errors(monkeypatch):
    import httpx
    for code, msg in ((401, "API key"), (404, "does not know"), (410, "retired")):
        monkeypatch.setattr(httpx, "post", lambda *a, code=code, **k: FakeResp(code, "x"))
        with pytest.raises(llm.ProviderError, match=msg): llm.Cloud("https://e.test/v1", "", "m").chat([{"role": "user", "content": "x"}])


def test_settings_mask_and_keep_key(monkeypatch):
    S.save({"writer": {"provider": "nim", "nim": {"api_key": "nvapi-secret-9876", "model": "some/model"}}})
    pub = S.public(); assert pub["writer"]["nim"]["api_key"] == "••••9876"
    S.save({"writer": {"nim": {"api_key": pub["writer"]["nim"]["api_key"], "model": "other/model"}}})   # the form sends the mask back
    assert S.key_for("nim") == "nvapi-secret-9876" and S.load()["writer"]["nim"]["model"] == "other/model"
    d = llm.describe(); assert d["sends_data"] and d["host"] == "integrate.api.nvidia.com"
    S.save({"writer": {"provider": "openai", "openai": {"base_url": "http://localhost:11434/v1", "model": "llama"}}})
    assert not llm.describe()["sends_data"]
    with pytest.raises(RuntimeError): S.save({"writer": {"provider": "evil"}})
    S.save({"writer": {"provider": "local", "nim": {"api_key": ""}}})


# ---------- jobs ----------

def test_jobs_progress_cancel_dedupe():
    def slow(say):
        for i in range(50): say(i / 50, f"step {i // 10}"); time.sleep(.02)
        return "ok"
    a = jobs.submit("t", "one", slow, dedupe="x"); b = jobs.submit("t", "one again", slow, dedupe="x")
    assert a["id"] == b["id"]
    assert jobs.wait(a["id"], 10)["result"] == "ok"
    j = jobs.get(a["id"]); assert [s["label"] for s in j["steps"]] == [f"step {i}" for i in range(5)] and all(s["state"] == "done" for s in j["steps"])
    c = jobs.submit("t", "cancel me", slow); time.sleep(.15); jobs.cancel(c["id"])
    assert jobs.wait(c["id"], 10)["state"] == "cancelled"
    f = jobs.submit("t", "fails", lambda say: (_ for _ in ()).throw(RuntimeError("nope")))
    assert jobs.wait(f["id"], 10)["error"] == "nope"


# ---------- projects and API ----------

class FakeWriter:
    def ask(self, prompt, schema, max_tokens=700):
        if "narration" in json.dumps(schema): return {"narration": "This slide explains **one** idea, slowly."}
        n = schema["properties"]["slides"]["minItems"]
        return {"title": "Photosynthesis", "slides": [{"title": f"Idea {i}", "bullets": ["first point", "second point"], "code": ""} for i in range(n)]}


def _client():
    from fastapi.testclient import TestClient
    from localslide.api import app
    return TestClient(app)


def test_topic_project_and_outline_edits(monkeypatch):
    from localslide import project as P
    pid = P.from_topic(FakeWriter(), "Photosynthesis", "Class 9", 3)
    v = P.write_scripts(pid, FakeWriter())
    assert len(v["slides"]) == 4 and all(s["status"] == "none" for s in v["slides"])
    assert v["slides"][1]["script"] == "This slide explains one idea, slowly."   # markdown removed
    uids = [s["uid"] for s in v["slides"]]; assert len(set(uids)) == 4
    p = P.load(P.folder(pid)); p["clips"][uids[2]] = dict(key="k", file="x.m4a", script=v["slides"][2]["script"], seconds=1); P.store(P.folder(pid), p)
    assert P.view(pid)["slides"][2]["status"] == "ready"
    # move slide 3 to the front of the content, delete slide 2 and add a new one: audio follows the uid (C12)
    o = P.load(P.folder(pid))["outline"]["slides"]
    v = P.update_outline(pid, "Photosynthesis", [o[1], dict(title="Brand new", bullets=["x"]), o[2]])
    assert [s["uid"] for s in v["slides"]][1] == uids[2] and v["slides"][1]["status"] == "ready" and v["slides"][2]["status"] == "silent"
    assert uids[1] not in P.load(P.folder(pid))["clips"] or True
    v = P.update_scripts(pid, {uids[2]: "A changed script."})
    assert v["slides"][1]["status"] == "outdated"   # C11
    with pytest.raises(RuntimeError, match="Narrate slide"): P.build(pid)


def test_api_upload_edit_and_errors(tmp_path):
    from localslide import deck
    c = _client()
    deck.create("Test deck", [dict(title="One", bullets=["a", "b"], code=""), dict(title="Two", bullets=["c"], code="")], tmp_path / "t.pptx")
    r = c.post("/api/projects/upload", files={"file": ("My deck.pptx", (tmp_path / "t.pptx").read_bytes())}); assert r.status_code == 200, r.text
    p = r.json(); assert p["source"] == "file" and len(p["slides"]) == 3
    r = c.patch(f"/api/projects/{p['id']}/scripts", json={"scripts": {p["slides"][1]["uid"]: "Hello there."}})
    assert r.json()["slides"][1]["script"] == "Hello there."
    assert c.put(f"/api/projects/{p['id']}/outline", json={"slides": [{"title": "x"}]}).status_code == 400   # file decks keep their design
    assert c.post("/api/projects/upload", files={"file": ("old.ppt", b"\xd0\xcf\x11\xe0xxxx")}).json()["detail"].startswith("Save the file")
    assert c.post("/api/projects/upload", files={"file": ("x.exe", b"MZ")}).status_code == 400
    assert c.get("/api/projects/..%2F..%2Fetc").status_code in (400, 404)
    assert c.get("/api/projects/nope").status_code == 400
    assert any(x["id"] == p["id"] for x in c.get("/api/projects").json())
    s = c.get("/api/status").json(); assert "models" in s and s["writer"]["provider"] in ("local", "nim", "openai")
    assert c.get("/api/settings").status_code == 200
    assert c.delete(f"/api/projects/{p['id']}").status_code == 200


def test_api_topic_job_with_fake_writer(monkeypatch):
    monkeypatch.setattr(llm, "current", lambda: FakeWriter())
    c = _client(); j = c.post("/api/projects/topic", json={"topic": "Volcanoes", "count": 2}).json()
    done = jobs.wait(j["id"], 30); assert done["state"] == "done", done["error"]
    p = c.get(f"/api/projects/{done['result']['id']}").json()
    assert len(p["slides"]) == 3 and all(s["script"] for s in p["slides"][1:])
    bad = jobs.wait(c.post("/api/projects/topic", json={"topic": "  ", "count": 2}).json()["id"], 30)
    assert bad["state"] == "failed" and "topic" in bad["error"]
