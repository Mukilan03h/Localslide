"""One worker runs every heavy task in order, so only one large model is in memory at a time.

A job reports progress through `say(fraction, message)`. Each new message becomes a step in the job's log,
which the interface shows as a live run. Cancelling sets a flag that the next `say` call turns into
`Cancelled`, so work stops between two safe points and nothing finished is lost.
"""
import itertools, threading, time, traceback, uuid
from collections import OrderedDict


class Cancelled(RuntimeError):
    pass


_lock = threading.Condition()
_jobs: "OrderedDict[str, dict]" = OrderedDict()
_queue: list = []
_version = itertools.count(1)
state = {"version": 0}


def _bump():
    state["version"] = next(_version); _lock.notify_all()


def public(j):
    return {k: v for k, v in j.items() if not k.startswith("_")}


def submit(kind, title, fn, project=None, dedupe=None):
    """Queue fn(say). With `dedupe`, a second identical request joins the running job instead (H3)."""
    with _lock:
        if dedupe:
            for j in _jobs.values():
                if j.get("_dedupe") == dedupe and j["state"] in ("queued", "running"): return public(j)
        j = dict(id=uuid.uuid4().hex[:12], kind=kind, title=title, project=project, state="queued", progress=0.0, message="Waiting",
                 steps=[], result=None, error=None, created=time.time(), started=None, finished=None, _fn=fn, _cancel=False, _dedupe=dedupe)
        _jobs[j["id"]] = j; _queue.append(j["id"])
        while len(_jobs) > 200:
            old = next(iter(_jobs))
            if _jobs[old]["state"] in ("queued", "running"): break
            _jobs.pop(old)
        _bump(); return public(j)


def get(jid):
    with _lock:
        if jid not in _jobs: raise KeyError(jid)
        return public(_jobs[jid])


def all_jobs():
    with _lock:
        q = [x for x in _queue]
        out = []
        for j in reversed(_jobs.values()):
            p = public(j); p["position"] = q.index(j["id"]) + 1 if j["id"] in q else None; out.append(p)
        return out


def cancel(jid):
    with _lock:
        j = _jobs.get(jid)
        if not j: raise KeyError(jid)
        if j["state"] == "queued":
            _queue.remove(jid); j.update(state="cancelled", finished=time.time(), message="Cancelled before it started")
        elif j["state"] == "running":
            j["_cancel"] = True; j["message"] = "Stopping after the current step"
        _bump(); return public(j)


def wait(jid, timeout=None, since=0):
    """Block until the job ends (used by short tasks such as transcription)."""
    end = None if timeout is None else time.time() + timeout
    with _lock:
        while _jobs[jid]["state"] in ("queued", "running"):
            left = None if end is None else end - time.time()
            if left is not None and left <= 0: break
            _lock.wait(left if left is not None else 1)
        return public(_jobs[jid])


def changes(since, timeout=15):
    """Wait for any job to change; returns the new version."""
    with _lock:
        if state["version"] == since: _lock.wait(timeout)
        return state["version"]


def _say(j):
    def say(frac, msg):
        with _lock:
            if j["_cancel"]: raise Cancelled("Cancelled. Finished slides are kept.")
            j["progress"] = max(0.0, min(1.0, float(frac)))
            if msg and msg != j["message"]:
                now = time.time()
                if j["steps"] and j["steps"][-1]["state"] == "running": j["steps"][-1].update(state="done", ended=now)
                j["steps"].append(dict(label=msg, state="running", started=now, ended=None))
                j["message"] = msg
            _bump()
    return say


def _worker():
    while True:
        with _lock:
            while not _queue: _lock.wait()
            j = _jobs[_queue.pop(0)]; j.update(state="running", started=time.time(), message="Starting"); _bump()
        try:
            r = j["_fn"](_say(j))
            with _lock: j.update(state="done", result=r, progress=1.0, message="Finished")
        except Cancelled as e:
            with _lock: j.update(state="cancelled", error=str(e), message="Cancelled")
        except (RuntimeError, OSError, ValueError) as e:
            with _lock: j.update(state="failed", error=str(e), message="Failed")
        except Exception as e:
            traceback.print_exc()
            with _lock: j.update(state="failed", error=f"Unexpected problem: {type(e).__name__}: {e}", message="Failed")
        with _lock:
            now = time.time(); j["finished"] = now
            for s in j["steps"]:
                if s["state"] == "running": s.update(state="done" if j["state"] == "done" else j["state"], ended=now)
            _bump()


threading.Thread(target=_worker, daemon=True, name="localslide-worker").start()
