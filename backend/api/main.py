"""SignalMap laptop server. Run: .venv/Scripts/python -m uvicorn api.main:app --host 0.0.0.0 --port 8000

Data stays on this laptop (DPDP): sessions, runs, validation runs and offsets are JSON files under backend/data/.
"""
import json
from functools import lru_cache
from typing import Literal

from fastapi import Body, FastAPI, HTTPException
from fastapi.middleware.cors import CORSMiddleware
from fastapi.responses import FileResponse
from jsonschema import Draft202012Validator
from pydantic import BaseModel, Field

from analysis import store
from analysis.gate import clean_session
from analysis.pipeline import run_and_store
from analysis.profiles import CONTRACTS, load_profile

app = FastAPI(title="SignalMap", version="0.3.0")
# A's dashboard is a static page on the LAN; there is no auth or cookie state to protect.
app.add_middleware(CORSMiddleware, allow_origins=["*"], allow_methods=["*"], allow_headers=["*"])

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
    return {"status": "ok", "schema_version": "1.0", "profile_version": load_profile()["version"]}


@app.get("/ping")
def ping() -> dict:
    """Tiny response for the phone's RTT probe (5 requests per S1 stop)."""
    return {"ok": True}


@app.post("/ingest")
def ingest(session: dict = Body(...)) -> dict:
    """Store one session JSON (contracts/session_v1.schema.json). Idempotent on session_id."""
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
    _, gate = clean_session(session, load_profile())
    return {"session_id": sid, "stored": True, "replaced": existed, "quality": gate,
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
def analysis_run(req: RunRequest) -> dict:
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


# A's dashboard reads a folder laid out like contracts/fixtures/ (index.json + one file per session/result).
# Point it at the laptop with web/index.html?data=http://<laptop>:8000/dashboard/
@app.get("/dashboard/index.json")
def dashboard_index() -> dict:
    latest: dict[str, str] = {}                      # newest run per target (the dashboard picks results by target)
    for rid in store.list_ids("runs"):
        latest[store.load("runs", rid)["result"]["target"]] = rid
    sids: list[str] = []
    for rid in latest.values():
        for sid in store.load("runs", rid)["result"].get("session_ids", []):
            if sid not in sids and store.exists("sessions", sid):
                sids.append(sid)
    if not sids:
        sids = store.list_ids("sessions")[-1:]
    return {"sessions": [f"sessions/{s}.json" for s in sids], "results": [f"runs/{r}.json" for r in latest.values()]}


@app.get("/dashboard/sessions/{session_id}.json")
def dashboard_session(session_id: str) -> dict:
    return _load("sessions", session_id)


@app.get("/dashboard/runs/{run_id}.json")
def dashboard_run(run_id: str) -> dict:
    return _load("runs", run_id)["result"]


@app.get("/dashboard/{image}")
def dashboard_floor_image(image: str) -> FileResponse:
    """Plan image named in the session's floor.image (the phone names it <floor_id>.<ext>). The phone does not
    upload the picture: copy the plan once into $SIGNALMAP_DATA/floors/ under that name."""
    if not store.valid_id(image):
        raise HTTPException(404, "invalid image name")
    path = store.data_dir() / "floors" / image
    if not path.is_file():
        raise HTTPException(404, f"floor image {image} not found: copy the plan to {path}")
    return FileResponse(path)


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
