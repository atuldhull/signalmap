"""Session(s) -> results JSON (contracts/results_v1.schema.json).

gate -> time-join + visit-spots -> grid masked to the walkable polygon -> interpolation (value/SD for the heatmap)
-> per-cell evidence (spots near the cell, not across a wall) -> 5-class engine -> zones.
One run = one floor + one network target + one metric. Every run is logged with its parameters and code version.
"""
import json
import subprocess
import uuid
from datetime import datetime, timezone
from pathlib import Path

import numpy as np
from jsonschema import Draft202012Validator
from scipy.spatial.distance import cdist
from scipy.stats import norm

from . import store
from .classify import METRIC_LABEL, classify
from .gate import clean_session
from .geometry import Floor, make_grid, wall_crossings
from .interp import ALGORITHMS, predict
from .profiles import CONTRACTS, load_profile, weak_below
from .spots import build_spots, parse_target, session_origin
from .zones import build_zones

_RESULTS_SCHEMA = Draft202012Validator(json.loads((CONTRACTS / "results_v1.schema.json").read_text(encoding="utf-8")))


def code_version() -> str:
    try:
        root = Path(__file__).resolve().parents[2]
        h = subprocess.run(["git", "rev-parse", "--short", "HEAD"], cwd=root, capture_output=True, text=True, timeout=5)
        dirty = subprocess.run(["git", "status", "--porcelain"], cwd=root, capture_output=True, text=True, timeout=5)
        if h.returncode != 0:
            return "uncommitted"
        return h.stdout.strip() + ("-dirty" if dirty.stdout.strip() else "")
    except (OSError, subprocess.SubprocessError):
        return "unknown"


def grid_params(mode: str, profile: dict) -> dict:
    g = profile["grid"]
    indoor = mode == "indoor"
    return {"cell_m": g["indoor_m"] if indoor else g["outdoor_m"], "R": g["idw_R_indoor_m"] if indoor else g["idw_R_outdoor_m"],
            "idw_p": g["idw_p"], "idw_k": g["idw_k"], "wall_gamma": g["wall_gamma"]}


def prepare(sessions: list[dict], target: str, metric: str, profile: dict) -> dict:
    """Everything up to the spots: shared by analysis runs, spatial CV and device-offset estimation."""
    if not sessions:
        raise ValueError("no sessions given")
    kind, name = parse_target(target, metric)
    modes = {s["session"]["mode"] for s in sessions}
    floors = {s["session"]["floor_id"] for s in sessions}
    if len(modes) > 1 or len(floors) > 1:
        raise ValueError(f"one run = one floor: got modes {sorted(modes)} and floors {sorted(map(str, floors))}")
    mode = modes.pop()
    cleaned, gate = [], {}
    for s in sessions:
        c, rep = clean_session(s, profile)
        cleaned.append(c)
        gate[s["session"]["session_id"]] = rep
    origin = session_origin(cleaned) if mode == "outdoor" else None
    gp_ = grid_params(mode, profile)
    max_unc = profile["position"]["max_unc_cells"] * gp_["cell_m"]
    spots, metas, dropped_unc = [], [], 0
    for c in cleaned:
        sp, meta = build_spots(c, target, metric, profile, origin)
        dropped_unc += sum(s.unc > max_unc for s in sp)
        spots += [s for s in sp if s.unc <= max_unc]
        metas.append(meta)
    floor = Floor.from_session(next((c["floor"] for c in cleaned if c["floor"]), None)) if mode == "indoor" else Floor(None)
    max_tx = {}
    if kind == "wifi":
        for c in cleaned:
            tx = [r["tx_mbps"] for r in c["wifi"] if r["src"] == "connected" and r["ssid"] == name and r["tx_mbps"]]
            max_tx[c["session"]["session_id"]] = max(tx) if tx else None
    nr_any = [m["nr_reported_any"] for m in metas if m["nr_reported_any"] is not None]
    ctx = {"max_tx": max_tx, "nr_not_reported": metric == "nr_ss_rsrp" and bool(nr_any) and not any(nr_any)}
    return {"kind": kind, "name": name, "mode": mode, "floor": floor, "origin": origin, "grid": gp_, "spots": spots,
            "metas": metas, "gate": gate, "dropped_unc": dropped_unc, "ctx": ctx,
            "session_ids": [s["session"]["session_id"] for s in sessions]}


def _r(v, nd=1):
    return None if v is None or (isinstance(v, float) and np.isnan(v)) else round(float(v), nd)


def run_analysis(sessions: list[dict], target: str, metric: str, algorithm: str = "idw_wall",
                 profile: dict | None = None, seed: int = 0, validation: dict | None = None) -> dict:
    """Returns the run record: {"run_id", "result" (schema-valid), "params", "provenance", "evidence"}."""
    if algorithm not in ALGORITHMS:
        raise ValueError(f"unknown algorithm {algorithm!r}")
    profile = profile or load_profile()
    P = prepare(sessions, target, metric, profile)
    floor, gpar, spots, ctx = P["floor"], P["grid"], P["spots"], P["ctx"]
    ctx["prefix"] = ""
    cell_m, R = gpar["cell_m"], gpar["R"]
    thr = weak_below(metric, profile)
    smart = algorithm in ("kriging", "gp")

    valued = [s for s in spots if s.values]
    vxy = np.array([[s.x, s.y] for s in valued], dtype=float).reshape(-1, 2)
    vz = np.array([s.median for s in valued], dtype=float)
    axy = np.array([[s.x, s.y] for s in spots], dtype=float).reshape(-1, 2)

    grid = make_grid(floor, axy, cell_m, R)
    nx = len(grid.xs)
    C = grid.centres[grid.inside]
    ij = np.argwhere(grid.inside.reshape(len(grid.ys), nx))[:, ::-1]  # (i, j) per inside cell

    # Heatmap value + SD.
    mu, sdv = (np.full(len(C), np.nan), None)
    if len(valued):
        mu, sdv = predict(algorithm, vxy, vz, C, gpar, floor.walls, seed=seed)

    # Display coverage: a valued spot within R, in line of sight (not for the plain-IDW baseline), same room.
    los = algorithm != "idw" and len(floor.walls) > 0
    covered = np.zeros(len(C), dtype=bool)
    why = np.full(len(C), "", dtype=object)
    if len(valued):
        dv = cdist(C, vxy)
        near = dv <= R
        if los:
            near &= wall_crossings(C, vxy, floor.walls) == 0
        covered = near.any(axis=1)
        why[~covered & (dv <= R).any(axis=1)] = "behind a wall from every measured spot"
    why[(why == "") & ~covered] = f"no measurement within {R:g} m"
    if floor.rooms:
        c_room, s_room = floor.room_of(C), floor.room_of(axy) if len(axy) else np.array([])
        visited = set(s_room.tolist())
        for k, rid in enumerate(c_room):
            if rid and rid not in visited:
                covered[k], why[k] = False, f"room {rid} was not surveyed"

    # Per-cell evidence: spots within one cell radius of the cell (inflated by their position uncertainty), no wall between.
    if len(spots):
        da = cdist(C, axy)
        unc = np.array([s.unc for s in spots])
        ev_mask = da <= cell_m + unc[None, :]
        if len(floor.walls):
            ev_mask &= wall_crossings(C, axy, floor.walls) == 0
    cells, zone_input, evidence = [], [], []
    for k, (x, y) in enumerate(C):
        ev = [spots[n] for n in np.flatnonzero(ev_mask[k])] if len(spots) else []
        if not covered[k] and why[k].startswith("room"):
            ev = []
        c = classify(ev, metric, profile, ctx)
        value = _r(mu[k]) if covered[k] else None
        sd = _r(sdv[k], 2) if (sdv is not None and covered[k]) else None
        p_weak = None
        if smart and covered[k]:   # SD 0 (kriging exactly at a spot): P(weak) is 0 or 1
            p_weak = _r(norm.cdf((thr - mu[k]) / sdv[k]) if sdv[k] > 0 else float(mu[k] < thr), 3)
        reason = c["reason"]
        if c["class"] == "INSUFFICIENT":
            reason += " Value shown is interpolated." if value is not None else f" No value shown: {why[k]}."
        elif smart and sd is not None and sd > profile["smart"]["sd_insufficient_db"]:
            c = {**c, "class": "INSUFFICIENT", "severity": None, "confidence": None}
            reason = f"Model SD {sd:.1f} dB exceeds {profile['smart']['sd_insufficient_db']} dB. " + reason
        elif smart and c["class"] == "OK" and p_weak is not None and p_weak > profile["smart"]["p_weak_min"]:
            reason += f" Model P(weak) {p_weak:.2f}: likely weak between the measured spots."
        cell = {"x": _r(x - cell_m / 2, 3), "y": _r(y - cell_m / 2, 3), "value": value, "sd": sd}   # top-left corner
        if smart:
            cell["p_weak"] = p_weak
        cell.update({"n_spots": c["n_spots"], "n_sessions": c["n_sessions"], "class": c["class"],
                     "severity": c["severity"], "confidence": c["confidence"],
                     "reason": reason.strip().rstrip(".")})   # a phrase: the dashboard adds its own full stop
        cells.append(cell)
        zone_input.append({**cell, "i": int(ij[k, 0]), "j": int(ij[k, 1]), "spots": ev})
        vals = [s.median for s in ev if s.values]
        evidence.append({"x": cell["x"], "y": cell["y"], "class": c["class"], "n": len(vals),
                         "median": _r(np.median(vals), 2) if vals else None,
                         "sd": _r(np.std(vals, ddof=1), 2) if len(vals) >= 2 else None})

    label = P["name"] if P["kind"] == "cell" else f"Wi-Fi {P['name']}"
    zones = build_zones(zone_input, cell_m, metric, profile, {**ctx, "prefix": f"{label}: "})

    run_id = f"run-{datetime.now(timezone.utc):%Y%m%d-%H%M%S}-{uuid.uuid4().hex[:6]}"
    result = {"schema_version": "1.0", "run_id": run_id,
              "floor_id": floor.floor_id if P["mode"] == "indoor" else None,
              "target": target, "metric": metric, "profile_version": profile["version"], "algorithm": algorithm,
              "cell_m": cell_m, "session_ids": P["session_ids"]}
    if P["origin"]:
        result["origin"] = {"lat": P["origin"][0], "lon": P["origin"][1]}
    result.update({"cells": cells, "zones": zones,
                   "validation": validation or {"scheme": None, "rmse_db": None, "ci95": None}})
    errors = list(_RESULTS_SCHEMA.iter_errors(result))
    if errors:
        raise RuntimeError(f"results JSON violates the contract: {errors[0].message} at {list(errors[0].path)}")

    return {"run_id": run_id, "result": result,
            "params": {"target": target, "metric": metric, "algorithm": algorithm, "grid": gpar, "seed": seed,
                       "profile_version": profile["version"]},
            "provenance": {"code_version": code_version(), "created_utc": datetime.now(timezone.utc).isoformat(),
                           "session_ids": P["session_ids"], "n_spots": len(spots), "n_valued_spots": len(valued),
                           "spots_dropped_position_uncertainty": P["dropped_unc"], "gate": P["gate"],
                           "sessions": P["metas"], "metric_label": METRIC_LABEL[metric]},
            "evidence": evidence,
            "spots": [{"id": s.id, "session_id": s.session_id, "x": round(s.x, 2), "y": round(s.y, 2), "n": s.n,
                       "median": s.median, "dwell": s.dwell, "out_frac": s.out_frac} for s in spots],
            "floor": {"walls": floor.walls.tolist(),
                      "accessible": list(floor.accessible.exterior.coords) if floor.accessible is not None else None,
                      "rooms": [(rid, list(p.exterior.coords)) for rid, p in floor.rooms]}}


def run_and_store(session_ids: list[str], target: str, metric: str, algorithm: str = "idw_wall", seed: int = 0,
                  validation: dict | None = None) -> dict:
    sessions = [store.load("sessions", sid) for sid in session_ids]
    rec = run_analysis(sessions, target, metric, algorithm, seed=seed, validation=validation)
    store.save("runs", rec["run_id"], rec)
    return rec
