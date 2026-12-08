"""Spatial cross-validation (doc 05 §A.4-A.5).

Schemes: buffered leave-one-spot-out (hold out a spot and drop all training spots within r) and leave-room-out.
Methods: idw, idw_wall, kriging, gp - each with the same display parameters as the map.
Metrics on held-out visit-spot medians; 95 % CIs from a spatial block bootstrap (resample blocks, not points).
Decision rule: a method beats IDW only if the CI of its paired dRMSE (method - idw) lies entirely below 0.
Every validation run is logged; reports read the logged record, never hand-typed numbers.
"""
import uuid
from datetime import datetime, timezone

import numpy as np

from analysis import store
from analysis.interp import ALGORITHMS, predict
from analysis.pipeline import code_version, prepare
from analysis.profiles import load_profile
from analysis.stats import rmse

from .models import NotEnoughData


def _folds(xy, rooms, scheme: str, buffer_m: float, max_folds: int, seed: int):
    n = len(xy)
    if scheme == "buffered_loo":
        d = np.hypot(xy[:, None, 0] - xy[None, :, 0], xy[:, None, 1] - xy[None, :, 1])
        held = np.arange(n) if n <= max_folds else np.sort(np.random.default_rng(seed).choice(n, max_folds, replace=False))
        for i in held:
            yield np.array([i]), np.flatnonzero(d[i] > buffer_m)
    else:
        for rid in sorted({r for r in rooms if r}):
            test = np.flatnonzero(rooms == rid)
            yield test, np.flatnonzero(rooms != rid)


def _predict_all(xy, z, rooms, scheme, buffer_m, max_folds, gpar, walls, seed):
    preds = {a: np.full(len(z), np.nan) for a in ALGORITHMS}
    failures = {a: 0 for a in ALGORITHMS}
    tested = np.zeros(len(z), dtype=bool)
    for test, train in _folds(xy, rooms, scheme, buffer_m, max_folds, seed):
        tested[test] = True
        if len(train) < 3:
            continue
        for a in ALGORITHMS:
            try:
                mu, _ = predict(a, xy[train], z[train], xy[test], gpar, walls, seed=seed, gp_restarts=0)
                preds[a][test] = mu
            except (NotEnoughData, np.linalg.LinAlgError, ValueError):
                failures[a] += 1
    return preds, failures, tested


def _block_ids(xy, block_m):
    b = np.floor(xy / block_m).astype(int)
    _, ids = np.unique(b, axis=0, return_inverse=True)
    return ids.ravel()


def _table(z, preds, tested, xy, block_m, n_boot, seed):
    common = np.all([~np.isnan(p) for p in preds.values()], axis=0) & tested
    rows = []
    if common.sum() < 3:
        return rows, int(common.sum())
    zc, xyc = z[common], xy[common]
    blocks = _block_ids(xyc, block_m)
    uniq = np.unique(blocks)
    rng = np.random.default_rng(seed)
    boot = {a: [] for a in preds}
    for _ in range(n_boot):
        pick = rng.choice(uniq, size=len(uniq), replace=True)
        idx = np.concatenate([np.flatnonzero(blocks == b) for b in pick])
        for a, p in preds.items():
            boot[a].append(rmse(p[common][idx] - zc[idx]))
    base = np.array(boot["idw"])
    for a, p in preds.items():
        e = p[common] - zc
        ss_tot = float(np.sum((zc - zc.mean()) ** 2))
        d = np.array(boot[a]) - base
        rows.append({
            "algorithm": a, "n_test": int(common.sum()), "coverage": round(float(np.mean(~np.isnan(p[tested]))), 3),
            "rmse_db": round(rmse(e), 2), "ci95": [round(float(np.percentile(boot[a], 2.5)), 2), round(float(np.percentile(boot[a], 97.5)), 2)],
            "mae_db": round(float(np.mean(np.abs(e))), 2), "bias_db": round(float(np.mean(e)), 2),
            "r2": round(1 - float(np.sum(e ** 2)) / ss_tot, 3) if ss_tot > 0 else None,
            "d_rmse_vs_idw": round(rmse(e) - rmse(preds["idw"][common] - zc), 2),
            "d_ci95": [round(float(np.percentile(d, 2.5)), 2), round(float(np.percentile(d, 97.5)), 2)],
        })
    for r in rows:
        r["beats_idw"] = r["algorithm"] != "idw" and r["d_ci95"][1] < 0
    return rows, int(common.sum())


def validate(sessions: list[dict], target: str, metric: str, profile: dict | None = None,
             buffer_m: float | None = None, block_m: float | None = None, n_boot: int | None = None,
             seed: int | None = None, max_folds: int | None = None) -> dict:
    profile = profile or load_profile()
    v = profile["validation"]
    max_folds = v["max_folds"] if max_folds is None else max_folds
    buffer_m = v["buffer_m"] if buffer_m is None else buffer_m
    block_m = v["block_m"] if block_m is None else block_m
    n_boot = v["n_boot"] if n_boot is None else n_boot
    seed = v["seed"] if seed is None else seed
    P = prepare(sessions, target, metric, profile)
    valued = [s for s in P["spots"] if s.values]
    xy = np.array([[s.x, s.y] for s in valued], dtype=float).reshape(-1, 2)
    z = np.array([s.median for s in valued], dtype=float)
    rooms = P["floor"].room_of(xy) if len(xy) else np.array([], dtype=object)
    within = [s.sd for s in valued if s.sd is not None]

    schemes = [("buffered_loo", f"buffered_LOO r={buffer_m:g}m")]
    if len({r for r in rooms if r}) >= 2:
        schemes.append(("leave_room_out", "leave_room_out"))
    results = []
    for key, label in schemes:
        preds, failures, tested = _predict_all(xy, z, rooms, key, buffer_m, max_folds, P["grid"], P["floor"].walls, seed)
        rows, n_common = _table(z, preds, tested, xy, block_m, n_boot, seed)
        results.append({"scheme": label, "n_spots": int(len(z)), "n_tested": int(tested.sum()), "n_common": n_common,
                        "fold_failures": failures, "rows": rows})

    main = results[0]["rows"]
    winners = sorted((r for r in main if r["beats_idw"]), key=lambda r: r["rmse_db"])
    smart = [r for r in winners if r["algorithm"] in ("kriging", "gp")]
    if smart:
        default, decision = smart[0]["algorithm"], (f"Adopt {smart[0]['algorithm']}: dRMSE vs IDW {smart[0]['d_rmse_vs_idw']} dB, "
                                                     f"95 % CI {smart[0]['d_ci95']} excludes 0.")
    else:
        default = "idw_wall" if any(r["algorithm"] == "idw_wall" for r in winners) else "idw"
        decision = ("Keep IDW: no kriging/GP dRMSE CI excludes 0." if main else
                    "Not enough held-out spots for a comparison; keep IDW.")
        if default == "idw_wall":
            decision += " Wall-penalised IDW beats plain IDW (CI excludes 0)."

    vid = f"val-{datetime.now(timezone.utc):%Y%m%d-%H%M%S}-{uuid.uuid4().hex[:6]}"
    return {"validation_id": vid, "target": target, "metric": metric, "session_ids": P["session_ids"],
            "params": {"buffer_m": buffer_m, "block_m": block_m, "n_boot": n_boot, "seed": seed, "max_folds": max_folds, "grid": P["grid"],
                       "profile_version": profile["version"]},
            "code_version": code_version(), "created_utc": datetime.now(timezone.utc).isoformat(),
            "noise_floor_db": round(float(np.median(within)), 2) if within else None,
            "schemes": results, "recommended_algorithm": default, "decision": decision}


def validate_and_store(session_ids, target, metric, **kw) -> dict:
    rec = validate([store.load("sessions", s) for s in session_ids], target, metric, **kw)
    store.save("validation", rec["validation_id"], rec)
    return rec


def latest_for(session_ids, target, metric) -> dict | None:
    for vid in reversed(store.list_ids("validation")):
        rec = store.load("validation", vid)
        if rec["target"] == target and rec["metric"] == metric and sorted(rec["session_ids"]) == sorted(session_ids):
            return rec
    return None


def result_field(rec: dict | None, algorithm: str) -> dict:
    """The results-JSON 'validation' object for one algorithm, taken from a logged validation run."""
    if not rec or not rec["schemes"] or not rec["schemes"][0]["rows"]:
        return {"scheme": None, "rmse_db": None, "ci95": None}
    s = rec["schemes"][0]
    row = next((r for r in s["rows"] if r["algorithm"] == algorithm), None)
    if row is None:
        return {"scheme": s["scheme"], "rmse_db": None, "ci95": None}
    return {"scheme": s["scheme"], "rmse_db": row["rmse_db"], "ci95": row["ci95"]}
