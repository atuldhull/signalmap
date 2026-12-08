"""Server-side quality gate (doc 03 §C.4). The stored session is never modified: this returns an analysis copy in
which unusable values are set to None (or rows dropped for duplicates), plus counts of every reason."""
import copy
from collections import Counter

CELL_FIELDS = {"rsrp": "rsrp", "ss_rsrp": "rsrp", "rsrq": "rsrq", "ss_rsrq": "rsrq", "sinr": "sinr", "ss_sinr": "sinr"}
PHONE_DROP_FLAGS = {"OUT_OF_RANGE", "STALE", "DUPLICATE"}
STUCK_MIN_ROWS = 10


def _in_range(v, rng) -> bool:
    return rng[0] <= v <= rng[1]


def clean_session(s: dict, profile: dict) -> tuple[dict, dict]:
    s = copy.deepcopy(s)
    rep: Counter = Counter()
    ranges, stale = profile["ranges"], profile["staleness_ms"]

    wifi, seen = [], set()
    for r in s["wifi"]:
        flags = set(r.get("flags") or [])
        if r["src"] == "scan" and r.get("scan_age_ms") is not None and r["scan_age_ms"] > stale["scan"]:
            rep["wifi_scan_stale"] += 1
            continue
        key = (r["src"], r["bssid_h"], r["t_ms"], r["rssi"])
        if r["src"] == "connected" and (key in seen or "DUPLICATE" in flags):
            rep["wifi_duplicate"] += 1
            continue
        seen.add(key)
        if r["rssi"] is not None and (flags & PHONE_DROP_FLAGS or not _in_range(r["rssi"], ranges["wifi_rssi"])):
            rep["wifi_rssi_rejected"] += 1
            r["rssi"] = None
        wifi.append(r)
    s["wifi"] = wifi

    cells, seen = [], set()
    for r in s["cell"]:
        flags = set(r.get("flags") or [])
        key = (r["sub_id"], r["modem_ts_ms"], r["rsrp"], r["ss_rsrp"])
        if r["modem_ts_ms"] is not None and (key in seen or "DUPLICATE" in flags):
            rep["cell_duplicate"] += 1
            continue
        seen.add(key)
        is_stale = "STALE" in flags or (r["modem_ts_ms"] is not None and r["t_ms"] - r["modem_ts_ms"] > stale["cell"])
        for f, rk in CELL_FIELDS.items():
            v = r[f]
            if v is None:
                continue
            if is_stale or "OUT_OF_RANGE" in flags or not _in_range(v, ranges[rk]):
                rep[f"cell_{f}_rejected"] += 1
                r[f] = None
        cells.append(r)
    s["cell"] = cells

    # Stuck values (e.g. SINR = 30 on every sample): keep the strength, drop the stuck quality field.
    for f in ("sinr", "ss_sinr", "rsrq", "ss_rsrq"):
        by_sub: dict[int, list] = {}
        for r in cells:
            if r["serving"] and r[f] is not None:
                by_sub.setdefault(r["sub_id"], []).append(r)
        for rows in by_sub.values():
            stuck = len(rows) >= STUCK_MIN_ROWS and len({r[f] for r in rows}) == 1
            if stuck or any("SUSPECT_CONSTANT" in (r.get("flags") or []) for r in rows):
                for r in rows:
                    r[f] = None
                rep[f"cell_{f}_suspect_constant"] += len(rows)

    if s["session"]["mode"] == "outdoor":
        max_acc = profile["position"]["outdoor_reject_acc_m"]
        keep = [p for p in s["positions"] if p["acc_m"] is None or p["acc_m"] <= max_acc]
        rep["position_rejected_accuracy"] += len(s["positions"]) - len(keep)
        s["positions"] = keep

    return s, dict(rep)
