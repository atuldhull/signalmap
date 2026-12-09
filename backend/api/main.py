"""SignalMap laptop server. Run: .venv/Scripts/python -m uvicorn api.main:app --host 0.0.0.0 --port 8000

Data stays on this laptop (DPDP): sessions, runs, validation runs and offsets are JSON files under backend/data/.
The dashboard is served too: open http://<laptop>:8000/web/ (A's API for it: web/SERVER_API.md).
"""
import json
import time
from email.parser import BytesParser
from email.policy import HTTP
from functools import lru_cache
from threading import Lock
from typing import Literal

from fastapi import Body, FastAPI, HTTPException, Request
from fastapi.exceptions import RequestValidationError
from fastapi.middleware.cors import CORSMiddleware
from fastapi.responses import FileResponse, JSONResponse, RedirectResponse
from fastapi.staticfiles import StaticFiles
from jsonschema import Draft202012Validator
from pydantic import BaseModel, Field, ValidationError
from starlette.exceptions import HTTPException as StarletteHTTPException

from analysis import store, walks
from analysis.gate import clean_session
from analysis.pipeline import run_and_store
from analysis.profiles import CONTRACTS, load_profile

MAX_UPLOAD = 25 * 1024 * 1024
LIVE_TTL_S = 60

app = FastAPI(title="SignalMap", version="0.3.0")
# A's dashboard is a static page on the LAN; there is no auth or cookie state to protect.
app.add_middleware(CORSMiddleware, allow_origins=["*"], allow_methods=["*"], allow_headers=["*"])


@app.exception_handler(StarletteHTTPException)
async def _http_error(_req, exc):
    """Errors carry both FastAPI's "detail" and the "error" text the dashboard shows."""
    d = exc.detail
    return JSONResponse({"detail": d, "error": d if isinstance(d, str) else d.get("message", str(d)) if isinstance(d, dict) else str(d)},
                        status_code=exc.status_code)


@app.exception_handler(RequestValidationError)
async def _validation_error(_req, exc):
    return JSONResponse({"detail": exc.errors(), "error": "request does not match the API"}, status_code=422)

Metric = Literal["wifi_rssi", "lte_rsrp", "nr_ss_rsrp"]
Algorithm = Literal["idw", "idw_wall", "kriging", "gp"]


@lru_cache
def _session_validator():
    return Draft202012Validator(json.loads((CONTRACTS / "session_v1.schema.json").read_text(encoding="utf-8")))


def _load(kind: str, item_id: str) -> dict:
    try:
        return store.load(kind, item_id)
    except (KeyError, ValueError) as e:
        raise HTTPException(404, str(e))


@app.get("/health")
def health() -> dict:
    return {"ok": True, "status": "ok", "schema_version": "1.0", "profile_version": load_profile()["version"]}


@app.get("/ping")
def ping() -> dict:
    """Tiny response for the phone's RTT probe (5 requests per S1 stop)."""
    return {"ok": True}


def _multipart(ctype: str, raw: bytes) -> dict[str, bytes]:
    msg = BytesParser(policy=HTTP).parsebytes(f"Content-Type: {ctype}\r\n\r\n".encode() + raw)
    if not msg.is_multipart():
        raise ValueError("malformed multipart body")
    return {p.get_param("name", header="content-disposition"): p.get_payload(decode=True) for p in msg.iter_parts()}


@app.post("/ingest")
async def ingest(request: Request) -> dict:
    """Store one walk. Body: multipart form with `session` (contracts/session_v1.schema.json) and `plan` (the plan
    picture named in floor.image; outdoor walks have none), or the bare session JSON. Idempotent on session_id."""
    raw = await request.body()
    if not raw or len(raw) > MAX_UPLOAD:
        raise HTTPException(413 if raw else 422, f"body must be 1 byte to {MAX_UPLOAD // 2**20} MB")
    plan = None
    try:
        ctype = request.headers.get("content-type", "")
        if ctype.startswith("multipart/form-data"):
            parts = _multipart(ctype, raw)
            if "session" not in parts:
                raise ValueError("the 'session' part is required")
            session, plan = json.loads(parts["session"]), parts.get("plan")
        else:
            session = json.loads(raw)
    except ValueError as e:
        raise HTTPException(422, f"could not read the upload: {e}")
    if not isinstance(session, dict):
        raise HTTPException(422, "session must be a JSON object")
    errors = sorted(_session_validator().iter_errors(session), key=lambda e: list(e.path))
    if errors:
        raise HTTPException(422, {"message": "session does not match session_v1.schema.json",
                                  "errors": [f"{'/'.join(map(str, e.path))}: {e.message}" for e in errors[:10]]})
    sid = session["session"]["session_id"]
    existed = store.exists("sessions", sid)
    try:
        store.save("sessions", sid, session)
    except ValueError as e:
        raise HTTPException(422, str(e))
    try:
        wid = walks.create(session, plan)
    except ValueError as e:
        raise HTTPException(422, str(e))
    _, gate = clean_session(session, load_profile())
    return {"id": wid, "session_id": sid, "stored": True, "replaced": existed, "quality": gate,
            "counts": {k: len(session[k]) for k in ("anchors", "positions", "wifi", "cell", "service", "probes")}}


@app.get("/sessions")
def sessions() -> list[dict]:
    out = []
    for sid in store.list_ids("sessions"):
        s = store.load("sessions", sid)["session"]
        out.append({"session_id": sid, "started_utc": s["started_utc"], "mode": s["mode"], "protocol": s["protocol"],
                    "floor_id": s["floor_id"], "device_model": s["device"]["model"], "targets": s["targets"]})
    return out


@app.get("/sessions/{session_id}")
def session(session_id: str) -> dict:
    return _load("sessions", session_id)


class RunRequest(BaseModel):
    session_ids: list[str] = Field(min_length=1)
    target: str = Field(description="wifi:<ssid> or cell:<operator>")
    metric: Metric
    algorithm: Algorithm = "idw_wall"
    seed: int = 0


@app.post("/analysis/run")
def analysis_run(body: dict = Body(...)) -> dict:
    """{"walk_id"}: analyse every target of an uploaded walk into its folder (the dashboard and the phone use this).
    Otherwise a RunRequest: one target over chosen sessions, returning its results JSON."""
    if "walk_id" in body:
        wid = str(body["walk_id"])
        try:
            results, notes = walks.analyse(wid)
        except KeyError as e:
            raise HTTPException(404, str(e.args[0]))
        if not results:
            raise HTTPException(422, "no target could be analysed: " + "; ".join(notes))
        return {"walk_id": wid, "results": results, "skipped": notes}
    try:
        req = RunRequest.model_validate(body)
    except ValidationError as e:
        raise HTTPException(422, {"message": "send {walk_id} or {session_ids, target, metric}", "errors": [f"{'/'.join(map(str, x['loc']))}: {x['msg']}" for x in e.errors()]})
    from smart.cv import latest_for, result_field
    for sid in req.session_ids:
        _load("sessions", sid)
    val = result_field(latest_for(req.session_ids, req.target, req.metric), req.algorithm)
    try:
        rec = run_and_store(req.session_ids, req.target, req.metric, req.algorithm, req.seed, validation=val)
    except ValueError as e:
        raise HTTPException(422, str(e))
    return rec["result"]


@app.get("/runs")
def runs() -> list[dict]:
    out = []
    for rid in store.list_ids("runs"):
        r = store.load("runs", rid)["result"]
        out.append({"run_id": rid, "target": r["target"], "metric": r["metric"], "algorithm": r["algorithm"],
                    "floor_id": r["floor_id"], "session_ids": r.get("session_ids", []), "zones": len(r["zones"])})
    return out


@app.get("/walks")
def walk_list() -> list[dict]:
    """Uploaded walks, newest first: [{id, floor_id, started_ms, duration_s, targets}]."""
    return walks.list_walks()


@app.get("/walks/{walk_id}/{name}")
def walk_file(walk_id: str, name: str) -> FileResponse:
    """index.json, session.json, a results file or the plan picture of one walk (folder laid out like contracts/fixtures/)."""
    try:
        f = walks.folder(walk_id) / name
    except KeyError as e:
        raise HTTPException(404, str(e.args[0]))
    if not store.valid_id(name) or name.endswith(".tmp") or not f.is_file():
        raise HTTPException(404, f"{walk_id}/{name} not found")
    return FileResponse(f, headers={"Cache-Control": "no-store"})


# Live readings: newest post per device, in memory only, forgotten after 60 s. No BSSID, cell ID or phone identity.
_live: dict[str, dict] = {}
_live_lock = Lock()


def _dbm(v):
    return v if isinstance(v, (int, float)) and not isinstance(v, bool) and -200 < v < 0 else None


@app.post("/live")
def live_post(d: dict = Body(...)) -> dict:
    dev = str(d.get("device") or "")[:60]
    wifi, cells = d.get("wifi"), d.get("cells") or []
    if not dev:
        raise HTTPException(422, "device is required")
    if not isinstance(cells, list) or len(cells) > 4 or (wifi is not None and not isinstance(wifi, dict)):
        raise HTTPException(422, "wifi must be an object or null; cells a list of up to 4")
    clean = {"device": dev, "t_ms": d.get("t_ms"),
             "wifi": None if wifi is None else {"ssid": str(wifi.get("ssid") or "")[:64], "rssi": _dbm(wifi.get("rssi"))},
             "cells": [{"operator": str(c.get("operator") or "")[:40], "mode": str(c.get("mode") or "")[:20],
                        "dbm": _dbm(c.get("dbm")), "note": str(c.get("note") or "")[:60]} for c in cells if isinstance(c, dict)]}
    with _live_lock:
        _live[dev] = {**clean, "_at": time.time()}
    return {"ok": True}


@app.get("/live")
def live_get() -> dict:
    now = time.time()
    with _live_lock:
        for k in [k for k, v in _live.items() if now - v["_at"] > LIVE_TTL_S]:
            del _live[k]
        return {"devices": [{**{k: v for k, v in d.items() if k != "_at"}, "age_s": round(now - d["_at"], 1)} for d in _live.values()]}


@app.get("/runs/{run_id}")
def run(run_id: str) -> dict:
    """Full run record: result + parameters + provenance (code version, gate counts) + per-cell evidence."""
    return _load("runs", run_id)


@app.get("/runs/{run_id}/grid")
def run_grid(run_id: str) -> dict:
    """The results JSON (contracts/results_v1.schema.json)."""
    return _load("runs", run_id)["result"]


@app.get("/runs/{run_id}/zones")
def run_zones(run_id: str) -> list[dict]:
    return _load("runs", run_id)["result"]["zones"]


class ValidateRequest(BaseModel):
    session_ids: list[str] = Field(min_length=1)
    target: str
    metric: Metric
    buffer_m: float | None = None
    block_m: float | None = None
    n_boot: int | None = Field(default=None, ge=50, le=5000)
    seed: int | None = None


@app.post("/analysis/validate")
def analysis_validate(req: ValidateRequest) -> dict:
    """Spatial CV of idw / idw_wall / kriging / gp with block-bootstrap CIs. Logged; the report reads the log."""
    from smart.cv import validate_and_store
    for sid in req.session_ids:
        _load("sessions", sid)
    try:
        return validate_and_store(req.session_ids, req.target, req.metric, buffer_m=req.buffer_m,
                                  block_m=req.block_m, n_boot=req.n_boot, seed=req.seed)
    except ValueError as e:
        raise HTTPException(422, str(e))


@app.get("/validation")
def validations() -> list[dict]:
    return [store.load("validation", v) for v in store.list_ids("validation")]


class CompareRequest(BaseModel):
    run_a: str
    run_b: str


@app.post("/compare")
def compare(req: CompareRequest) -> dict:
    """Per-cell delta of medians between two runs (before/after, or Jio vs Airtel on the same metric)."""
    from smart.compare import compare_runs
    try:
        return compare_runs(_load("runs", req.run_a), _load("runs", req.run_b))
    except ValueError as e:
        raise HTTPException(422, str(e))


class OffsetRequest(BaseModel):
    ref_session: str
    other_session: str
    target: str
    metric: Metric


@app.post("/analysis/device_offset")
def analysis_device_offset(req: OffsetRequest) -> dict:
    from smart.offset import device_offset
    try:
        rec = device_offset(_load("sessions", req.ref_session), _load("sessions", req.other_session), req.target, req.metric)
    except ValueError as e:
        raise HTTPException(422, str(e))
    store.save("offsets", rec["offset_id"], rec)
    return rec


@app.get("/report/{run_id}")
def report(run_id: str, validation_id: str | None = None) -> FileResponse:
    """PDF: map, zones, validation table (latest logged CV for the same sessions/target/metric), device offsets, limits."""
    from report.pdf import build_report
    from smart.cv import latest_for
    rec = _load("runs", run_id)
    res = rec["result"]
    val = _load("validation", validation_id) if validation_id else latest_for(res.get("session_ids", []), res["target"], res["metric"])
    fam = "wifi" if res["metric"] == "wifi_rssi" else "cell"
    offsets = [o for o in (store.load("offsets", i) for i in store.list_ids("offsets"))
               if ("wifi" if o["metric"] == "wifi_rssi" else "cell") == fam]
    out = store.data_dir() / "reports"
    out.mkdir(parents=True, exist_ok=True)
    path = build_report(rec, out / f"{run_id}.pdf", val, offsets)
    return FileResponse(path, media_type="application/pdf", filename=f"signalmap-{run_id}.pdf")


# One address for everything: http://<laptop>:8000/ opens the site (all pages are tabs in it); the old
# dashboard addresses forward there too. Declared before the /web mount so they win over the static files.
SITE = "/web/site/"


@app.get("/", include_in_schema=False)
@app.get("/web/", include_in_schema=False)
@app.get("/web/index.html", include_in_schema=False)
def site_home() -> RedirectResponse:
    return RedirectResponse(SITE)


# The site, the 3D files it reuses and the contracts it reads (profiles_v1.json).
app.mount("/web", StaticFiles(directory=CONTRACTS.parent / "web", html=True, check_dir=False), name="web")
app.mount("/contracts", StaticFiles(directory=CONTRACTS, check_dir=False), name="contracts")
