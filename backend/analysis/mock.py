"""Mock-session generator so analysis work never waits on the phone (doc 10, B2 v1).

Physics: log-distance path loss + a fixed loss per wall crossed + Gaussian noise. Planted problems (the synthetic
truth used by tests/test_synthetic_truth.py):
  Wi-Fi "Lab-Net"   WEAK in room N3 (extra attenuation); PERF_SUSPECT in room N1 (slow RTT probes)
  Jio  (NR SA)      WEAK in room S3
  Airtel (LTE, NSA) OUTAGE in the east of S3 (x > 34, y < 6); POOR_QUALITY (SINR < 0) in room N2
  Room S1 is never visited -> must come out INSUFFICIENT.

Usage: python -m analysis.mock --out <dir> [--seed 1]
"""
import argparse
import hashlib
import hmac
import json
import math
import random
from pathlib import Path

import numpy as np

from .geometry import Floor, wall_crossings

KEY = b"mock-project-key"
SSID = "Lab-Net"
AP = (20.0, 10.0)
W, H = 40.0, 20.0

ROOMS = {"S1": (0, 0, 13, 8), "S2": (13, 0, 27, 8), "S3": (27, 0, 40, 8),
         "N1": (0, 12, 13, 20), "N2": (13, 12, 27, 20), "N3": (27, 12, 40, 20)}
WALLS = [[[0, 12], [5, 12]], [[7, 12], [19, 12]], [[21, 12], [33, 12]], [[35, 12], [40, 12]],
         [[0, 8], [5, 8]], [[7, 8], [19, 8]], [[21, 8], [33, 8]], [[35, 8], [40, 8]],
         [[13, 0], [13, 8]], [[27, 0], [27, 8]], [[13, 12], [13, 20]], [[27, 12], [27, 20]]]
FLOOR = {
    "floor_id": "mock-f1", "image": "mock-f1.png", "w_px": 2000, "h_px": 1000,
    "calibration": {"points": [{"px": 0, "py": 1000, "x_m": 0, "y_m": 0}, {"px": 2000, "py": 0, "x_m": 40, "y_m": 20}],
                    "affine": [0.02, 0.0, 0.0, -0.02, 0.0, 20.0], "rmse_m": None},
    "accessible_area": [[0, 0], [W, 0], [W, H], [0, H]],
    "walls": WALLS,
    "rooms": [{"id": k, "poly": [[x0, y0], [x1, y0], [x1, y1], [x0, y1]]} for k, (x0, y0, x1, y1) in ROOMS.items()],
}
_FLOOR = Floor.from_session(FLOOR)

# S2 route: corridor (y = 10) with a loop through every room except S1. Doors at x = 6, 20, 34.
ROUTE = [(2, 10), (6, 10), (6, 15), (2, 15), (2, 18), (11, 18), (11, 15), (6, 15), (6, 10),
         (20, 10), (20, 15), (15, 15), (15, 18), (25, 18), (25, 15), (20, 15), (20, 10),
         (20, 5), (15, 5), (15, 2), (25, 2), (25, 5), (20, 5), (20, 10),
         (34, 10), (34, 15), (29, 15), (29, 18), (38, 18), (38, 15), (34, 15), (34, 10),
         (34, 5), (29, 5), (29, 2), (33, 2), (33, 5), (34, 5), (34, 10), (39, 10)]
# S1 / S4 stops: (x, y, seconds). Two 35 s dwells in the Airtel outage, two stops in N1 (slow probes).
DWELLS = [(4.0, 16.0, 12), (5.5, 17.0, 12), (33.0, 16.0, 12), (20.0, 16.0, 12), (31.0, 4.0, 12),
          (36.5, 3.0, 35), (37.5, 4.0, 35)]

PLANTED = {  # target -> (class, room or box) for the synthetic-truth test
    ("wifi:Lab-Net", "wifi_rssi"): [("WEAK", ROOMS["N3"]), ("PERF_SUSPECT", ROOMS["N1"])],
    ("cell:Jio", "nr_ss_rsrp"): [("WEAK", ROOMS["S3"])],
    ("cell:Airtel", "lte_rsrp"): [("OUTAGE", (34, 0, 40, 6)), ("POOR_QUALITY", ROOMS["N2"])],
}


def in_box(x, y, b) -> bool:
    return b[0] < x < b[2] and b[1] < y < b[3]


def walls_between(a, b) -> int:
    return int(wall_crossings(np.array([a], float), np.array([b], float), _FLOOR.walls)[0, 0])


def wifi_mean(x, y) -> float:
    d = max(1.0, math.dist((x, y), AP))
    v = -38 - 25 * math.log10(d) - 4 * walls_between(AP, (x, y))
    return v - 12 if in_box(x, y, ROOMS["N3"]) else v


def jio_mean(x, y) -> float:
    return -90 - 0.4 * x - (22 if in_box(x, y, ROOMS["S3"]) else 0)


def airtel_mean(x, y) -> float:
    return -92 - 0.3 * x


def airtel_out(x, y) -> bool:
    return in_box(x, y, (34, 0, 40, 6))


def bssid_h(mac: str) -> str:
    return hmac.new(KEY, mac.encode(), hashlib.sha256).hexdigest()


def _track(points, speed=1.0):
    """Waypoints -> list of (t_ms, x, y, is_tap, dist_from_tap_m) at 1 Hz; taps at every waypoint."""
    out, t = [(0, points[0][0], points[0][1], True, 0.0)], 0
    for (x0, y0), (x1, y1) in zip(points[:-1], points[1:]):
        L = math.dist((x0, y0), (x1, y1))
        steps = max(1, round(L / speed))
        for k in range(1, steps + 1):
            f = k / steps
            t += 1000
            out.append((t, x0 + f * (x1 - x0), y0 + f * (y1 - y0), k == steps, min(f, 1 - f) * L))
    return out


def make_session(sid: str, started: str, protocol: str, model: str, seed: int, dwells: bool) -> dict:
    rng = random.Random(seed)
    if dwells:   # walk from stop to stop (through doors), dwelling at each
        path, stops, prev, t = [(0, 2.0, 10.0, True, 0.0)], [], (2.0, 10.0), 0
        for x, y, secs in DWELLS:
            for lt, lx, ly, tap, dd in _route_via_doors(prev, (x, y))[1:]:
                path.append((t + lt, lx, ly, tap, dd))
            t = path[-1][0]
            stops.append((t, t + secs * 1000, x, y))
            path += [(t + k * 1000, x, y, False, 0.0) for k in range(1, secs + 1)]
            t, prev = path[-1][0], (x, y)
    else:
        path, stops = _track(ROUTE), []

    s = {"schema_version": "1.0",
         "session": {"session_id": sid, "app_version": "mock-0.1",
                     "device": {"anon_id": f"mock-{model.replace(' ', '-').lower()}", "manufacturer": "Mock", "model": model, "android": "16"},
                     "started_utc": started, "elapsed_realtime_start_ms": 1_000_000 + seed, "mode": "indoor",
                     "protocol": protocol, "floor_id": FLOOR["floor_id"], "scan_throttle_disabled": True,
                     "targets": [{"kind": "wifi", "ssid": SSID}, {"kind": "cell", "sub_id": 1, "operator": "Jio"},
                                 {"kind": "cell", "sub_id": 2, "operator": "Airtel"}]},
         "floor": FLOOR, "anchors": [], "positions": [], "wifi": [], "cell": [], "service": [], "probes": []}

    in_stop = {}
    for t0, t1, x, y in stops:
        s["anchors"] += [{"t_ms": t0, "x_m": x, "y_m": y, "kind": "dwell_start"}, {"t_ms": t1, "x_m": x, "y_m": y, "kind": "dwell_end"}]
        in_stop[(t0, t1)] = (x, y)
        slow = in_box(x, y, ROOMS["N1"])
        rtts = [rng.gauss(420 if slow else 40, 20) for _ in range(5)]
        s["probes"].append({"t_ms": t0 + 3000, "n": 5, "ok": 5, "rtt_med_ms": round(float(np.median(rtts)), 1),
                            "jitter_ms": round(float(np.std(rtts)), 1)})
    last_rssi, airtel_state = None, None
    s["service"].append({"t_ms": 0, "sub_id": 1, "state": "IN_SERVICE"})
    for t, x, y, tap, dd in path:
        if tap:
            s["anchors"].append({"t_ms": t, "x_m": round(x, 2), "y_m": round(y, 2), "kind": "tap"})
        s["positions"].append({"t_ms": t, "src": "tap" if tap else "interp", "x_m": round(x, 2), "y_m": round(y, 2),
                               "lat": None, "lon": None, "acc_m": None, "unc_m": round(0.5 + 0.05 * dd, 2)})
        out = airtel_out(x, y)
        if out != airtel_state:
            s["service"].append({"t_ms": t, "sub_id": 2, "state": "OUT_OF_SERVICE" if out else "IN_SERVICE"})
            airtel_state = out
        if t % 3000 == 0:   # connected-AP RSSI refreshes about every 3 s; store only changes
            v = round(wifi_mean(x, y) + rng.gauss(0, 2))
            if v != last_rssi:
                s["wifi"].append({"t_ms": t + 100, "src": "connected", "bssid_h": bssid_h("02:11:22:33:44:01"), "ssid": SSID,
                                  "rssi": v, "freq_mhz": 2437, "tx_mbps": 72 if v > -75 else 26, "scan_age_ms": None, "flags": []})
                last_rssi = v
        if t % 30000 == 0:  # throttled scan: target AP + one weak co-channel neighbour
            s["wifi"] += [
                {"t_ms": t + 500, "src": "scan", "bssid_h": bssid_h("02:11:22:33:44:01"), "ssid": SSID,
                 "rssi": round(wifi_mean(x, y) + rng.gauss(0, 2)), "freq_mhz": 2437, "tx_mbps": None, "scan_age_ms": 800, "flags": []},
                {"t_ms": t + 500, "src": "scan", "bssid_h": bssid_h("02:11:22:33:44:99"), "ssid": None,
                 "rssi": round(-88 + rng.gauss(0, 2)), "freq_mhz": 2437, "tx_mbps": None, "scan_age_ms": 800, "flags": []}]
        if t % 2000 == 0:   # cell refresh about every 2 s, per SIM
            jv = round(jio_mean(x, y) + rng.gauss(0, 2))
            s["cell"].append(_cell(t + 300, 1, "405857", "Jio", "NR", "NR_SA", True, None, None, None,
                                   jv, round(-11 + rng.gauss(0, 1)), round(14 - 0.2 * x + rng.gauss(0, 1.5)), 311, 636666, "n78"))
            if not out:
                poor = in_box(x, y, ROOMS["N2"])
                s["cell"].append(_cell(t + 350, 2, "40445", "Airtel", "LTE", "NR_NSA", False,
                                       round(airtel_mean(x, y) + rng.gauss(0, 2)), round(-9 + rng.gauss(0, 1)),
                                       round((-4 if poor else 10) + rng.gauss(0, 1.5)), None, None, None, 142, 1850, "B3"))
    for k in ("anchors", "wifi", "cell", "service", "probes"):
        s[k].sort(key=lambda r: r["t_ms"])
    return s


def _route_via_doors(a, b):
    """Walk a -> b through the corridor (y = 10) and the doors at x = 6, 20, 34, so no leg crosses a wall."""
    def door(p):
        if p[1] > 12 or p[1] < 8:
            return min((6.0, 20.0, 34.0), key=lambda dx: abs(dx - p[0]))
        return None
    pts = [a]
    da, db = door(a), door(b)
    same_room = da is not None and da == db and (a[1] > 12) == (b[1] > 12)
    if not same_room:
        if da is not None:
            pts += [(da, a[1]), (da, 10.0)]
        if db is not None:
            pts += [(db, 10.0), (db, b[1])]
    pts.append(b)
    return _track(pts)


def _cell(t, sub, mccmnc, op, rat, mode, nr, rsrp, rsrq, sinr, ss_rsrp, ss_rsrq, ss_sinr, pci, arfcn, band):
    return {"t_ms": t, "modem_ts_ms": t - 120, "sub_id": sub, "mcc_mnc": mccmnc, "operator": op, "rat": rat, "mode": mode,
            "serving": True, "rsrp": rsrp, "rsrq": rsrq, "sinr": sinr, "ss_rsrp": ss_rsrp, "ss_rsrq": ss_rsrq,
            "ss_sinr": ss_sinr, "pci": pci, "arfcn": arfcn, "band": band, "nr_reported": nr, "flags": []}


def make_all(seed: int = 1) -> list[dict]:
    """Two visits (different times and phones), each = one S2 walk + one S1/S4 dwell session."""
    return [make_session("mock-v1-walk", "2026-12-09T10:00:00Z", "S2", "Pixel 8", seed, False),
            make_session("mock-v1-dwell", "2026-12-09T10:20:00Z", "S1", "Pixel 8", seed + 1, True),
            make_session("mock-v2-walk", "2026-12-09T16:00:00Z", "S2", "Galaxy S24", seed + 2, False),
            make_session("mock-v2-dwell", "2026-12-09T16:20:00Z", "S1", "Galaxy S24", seed + 3, True)]


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--out", required=True)
    ap.add_argument("--seed", type=int, default=1)
    a = ap.parse_args()
    out = Path(a.out)
    out.mkdir(parents=True, exist_ok=True)
    for s in make_all(a.seed):
        (out / f"{s['session']['session_id']}.json").write_text(json.dumps(s), encoding="utf-8")
        print(s["session"]["session_id"], {k: len(v) for k, v in s.items() if isinstance(v, list)})


if __name__ == "__main__":
    main()
