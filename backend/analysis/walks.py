"""Walk folders for A's dashboard (web/SERVER_API.md).

$SIGNALMAP_DATA/walks/<id>/ is laid out like contracts/fixtures/: session.json, the plan picture named in floor.image,
index.json, and one results file per target once the walk is analysed. The session is also kept in the sessions store,
so runs, validation, comparison and the PDF report work on it as before.
"""
import json
import re
import time
from datetime import datetime
from pathlib import Path

from analysis import store
from analysis.pipeline import run_and_store
from analysis.spots import resolve_sub

PLAN_EXT = (".png", ".jpg", ".jpeg", ".webp")


def walks_dir() -> Path:
    return store.data_dir() / "walks"


def folder(wid: str) -> Path:
    d = walks_dir() / wid
    if not store.valid_id(wid) or not (d / "index.json").is_file():
        raise KeyError(f"walk {wid} not found")
    return d


def _read(p: Path) -> dict:
    return json.loads(p.read_text(encoding="utf-8"))


def _write(p: Path, obj: dict) -> None:
    tmp = p.with_suffix(".tmp")
    tmp.write_text(json.dumps(obj), encoding="utf-8")
    tmp.replace(p)


def _all() -> list[Path]:
    d = walks_dir()
    return [w for w in d.iterdir() if (w / "index.json").is_file()] if d.exists() else []


def _session_id(d: Path) -> str | None:
    try:
        return _read(d / "session.json")["session"]["session_id"]
    except (OSError, ValueError, KeyError):
        return None


def create(session: dict, plan: bytes | None) -> str:
    """Store a schema-valid session (+ plan picture) as a walk. Re-uploading the same session_id replaces that walk."""
    image = None
    if plan is not None:
        floor = session.get("floor")
        if not floor:
            raise ValueError("a plan picture was sent but the session has no floor (outdoor walk?)")
        image = Path(str(floor.get("image") or "")).name
        if not store.valid_id(image) or Path(image).suffix.lower() not in PLAN_EXT:
            raise ValueError("floor.image must be a plain .png/.jpg/.webp file name")
    sid = session["session"]["session_id"]
    wid = next((w.name for w in _all() if _session_id(w) == sid), None)
    if wid is None:
        wid = base = time.strftime("walk-%Y%m%d-%H%M%S")
        n = 2
        while (walks_dir() / wid).exists():
            wid, n = f"{base}-{n}", n + 1
    d = walks_dir() / wid
    d.mkdir(parents=True, exist_ok=True)
    for old in d.glob("result_*.json"):          # a replaced walk must not show the old analysis
        old.unlink()
    if image:
        (d / image).write_bytes(plan)
    _write(d / "session.json", session)
    _write(d / "index.json", {"sessions": ["session.json"], "results": []})
    return wid


def summary(d: Path) -> dict:
    idx, sess = _read(d / "index.json"), _read(d / "session.json")
    t = [r["t_ms"] for k in ("positions", "wifi", "cell") for r in sess.get(k, [])]
    started = datetime.fromisoformat(sess["session"]["started_utc"].replace("Z", "+00:00"))
    targets = []
    for name in idx.get("results", []):
        try:
            targets.append(_read(d / name)["target"])
        except (OSError, ValueError, KeyError):
            pass
    return {"id": d.name, "floor_id": (sess.get("floor") or {}).get("floor_id"), "started_ms": int(started.timestamp() * 1000),
            "duration_s": round(max(t) / 1000) if t else 0, "targets": targets}


def list_walks() -> list[dict]:
    out = []
    for d in sorted(_all(), key=lambda p: (p / "index.json").stat().st_mtime, reverse=True):
        try:
            out.append(summary(d))
        except (OSError, ValueError, KeyError):
            pass                                # half-written or broken folder: leave it out
    return out


def cell_metric(sessions: list[dict], operator: str) -> str | None:
    """5G map if the phones reported SS-RSRP on at least as many serving rows as LTE RSRP, else the LTE map.
    (NSA phones that hide NR get the LTE anchor map: "NR not reported" is a phone limitation, not a coverage gap.)"""
    nr = lte = 0
    for session in sessions:
        sub = resolve_sub(session, operator)
        rows = [r for r in session["cell"] if r["serving"] and r["sub_id"] == sub]
        nr += sum(r.get("ss_rsrp") is not None for r in rows)
        lte += sum(r.get("rsrp") is not None for r in rows)
    if nr == 0 and lte == 0:
        return None
    return "nr_ss_rsrp" if nr >= lte else "lte_rsrp"


def slug(s: str) -> str:
    return re.sub(r"[^A-Za-z0-9-]+", "_", s).strip("_").lower() or "x"


def analyse(wid: str) -> tuple[list[str], list[str]]:
    """Run the default analysis for every target of the walk; write one results file per target into its folder.
    Returns (results file names, notes on targets that were skipped)."""
    d = folder(wid)
    session = _read(d / "session.json")
    sid = session["session"]["session_id"]
    if not store.exists("sessions", sid):
        store.save("sessions", sid, session)
    results, notes, seen = [], [], set()
    for t in session["session"]["targets"]:
        if t["kind"] == "wifi":
            target, metric = f"wifi:{t['ssid']}", "wifi_rssi"
        else:
            target = f"cell:{t.get('operator') or ''}"
            metric = cell_metric([session], t.get("operator") or "")
        if target in seen:
            continue
        seen.add(target)
        if metric is None:
            notes.append(f"{target}: no serving-cell signal readings")
            continue
        try:
            rec = run_and_store([sid], target, metric)
        except ValueError as e:
            notes.append(f"{target}: {e}")
            continue
        name = f"result_{t['kind']}_{slug(target.split(':', 1)[1])}.json"
        _write(d / name, rec["result"])
        results.append(name)
    _write(d / "index.json", {"sessions": ["session.json"], "results": results})
    return results, notes
