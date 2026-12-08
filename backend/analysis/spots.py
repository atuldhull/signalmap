"""Time-join + visit-spot aggregation (doc 04 §C.1, §E.4).

A visit-spot is one S1 dwell (dwell_start..dwell_end anchors) or one short stretch of an S2 walk (positions within
about 1 m and 10 s). It is the unit of evidence: Wilson counts spots, never raw readings, because consecutive
readings are autocorrelated. Samples join the nearest position fix within staleness_ms.position_join; samples with
no fix that close are unlocated and not used.
"""
from dataclasses import dataclass, field
from datetime import datetime, timedelta, timezone

import numpy as np

from .geometry import project
from .profiles import family
from .stats import median, sd

IN, OUT = "in", "out"
CELL_OUT = {"OUT_OF_SERVICE", "EMERGENCY_ONLY"}


@dataclass
class Spot:
    id: str
    session_id: str
    device_model: str
    x: float
    y: float
    unc: float
    t0: int
    t1: int
    started: datetime
    dwell: bool
    values: list = field(default_factory=list)
    q: dict = field(default_factory=dict)           # quality series: rsrq, sinr, tx
    out_frac: float | None = None                    # share of time out of service (None = state unknown)
    seen_in_scan: bool = False                       # Wi-Fi: target SSID heard in a scan during the spot
    cochannel: int | None = None                     # Wi-Fi: co-channel APs >= cochannel_rssi_dbm (None = no scan)
    probes: list = field(default_factory=list)

    @property
    def median(self):
        return median(self.values)

    @property
    def sd(self):
        return sd(self.values)

    @property
    def n(self) -> int:
        return len(self.values)

    @property
    def dwell_s(self) -> float:
        return (self.t1 - self.t0) / 1000.0

    @property
    def utc0(self) -> datetime:
        return self.started + timedelta(milliseconds=self.t0)

    @property
    def utc1(self) -> datetime:
        return self.started + timedelta(milliseconds=self.t1)

    def qmed(self, k):
        return median(self.q.get(k, []))


def parse_target(target: str, metric: str) -> tuple[str, str]:
    kind, _, name = target.partition(":")
    if kind not in ("wifi", "cell") or not name:
        raise ValueError(f"target must look like wifi:<ssid> or cell:<operator>, got {target!r}")
    if kind != family(metric):
        raise ValueError(f"metric {metric} cannot be used with target {target}: Wi-Fi and cellular are never mixed")
    return kind, name


def resolve_sub(session: dict, operator: str) -> int | None:
    for t in session["session"]["targets"]:
        if t["kind"] == "cell" and (t.get("operator") or "").lower() == operator.lower():
            return t["sub_id"]
    subs = [r["sub_id"] for r in session["cell"] if (r["operator"] or "").lower() == operator.lower()]
    return max(set(subs), key=subs.count) if subs else None


def session_origin(sessions: list[dict]) -> tuple[float, float] | None:
    lat = [p["lat"] for s in sessions if s["session"]["mode"] == "outdoor" for p in s["positions"] if p["lat"] is not None]
    lon = [p["lon"] for s in sessions if s["session"]["mode"] == "outdoor" for p in s["positions"] if p["lon"] is not None]
    return (float(np.mean(lat)), float(np.mean(lon))) if lat else None


def _fixes(s: dict, origin) -> tuple[np.ndarray, np.ndarray, np.ndarray]:
    pos = sorted(s["positions"], key=lambda p: p["t_ms"])
    if s["session"]["mode"] == "outdoor":
        pos = [p for p in pos if p["lat"] is not None and p["lon"] is not None]
        xy = project(np.array([p["lat"] for p in pos]), np.array([p["lon"] for p in pos]), origin) if pos else np.zeros((0, 2))
        unc = np.array([p["acc_m"] if p["acc_m"] is not None else p["unc_m"] for p in pos], dtype=float)
    else:
        pos = [p for p in pos if p["x_m"] is not None and p["y_m"] is not None]
        xy = np.array([[p["x_m"], p["y_m"]] for p in pos], dtype=float).reshape(-1, 2)
        unc = np.array([p["unc_m"] for p in pos], dtype=float)
    t = np.array([p["t_ms"] for p in pos], dtype=np.int64)
    return t, xy, unc


def _dwells(s: dict) -> list[tuple[int, int, float, float]]:
    out, start = [], None
    for a in sorted(s["anchors"], key=lambda a: a["t_ms"]):
        if a["kind"] == "dwell_start":
            start = a
        elif a["kind"] == "dwell_end" and start is not None:
            out.append((start["t_ms"], a["t_ms"], start["x_m"], start["y_m"]))
            start = None
    return out


def _state_fn(s: dict, kind: str, name: str, sub: int | None):
    """Returns state_at(t) -> 'in' | 'out' | None for the target (service state for cell, association for Wi-Fi)."""
    if kind == "cell":
        ev = sorted((r["t_ms"], OUT if r["state"] in CELL_OUT else (IN if r["state"] == "IN_SERVICE" else None))
                    for r in s["service"] if r["sub_id"] == sub)
    else:
        ev = []
        for r in sorted((r for r in s["wifi"] if r["src"] == "connected"), key=lambda r: r["t_ms"]):
            if r["ssid"] == name and r["rssi"] is not None:
                ev.append((r["t_ms"], IN))
            elif r["ssid"] is None and r["rssi"] is None and r.get("null_reason") in (None, "NO_SERVICE"):
                ev.append((r["t_ms"], OUT))
            else:
                ev.append((r["t_ms"], None))
    ts = np.array([e[0] for e in ev], dtype=np.int64)

    def state_at(t: int):
        i = np.searchsorted(ts, t, side="right") - 1
        return ev[i][1] if i >= 0 else None
    return state_at


def build_spots(s: dict, target: str, metric: str, profile: dict, origin=None) -> tuple[list[Spot], dict]:
    kind, name = parse_target(target, metric)
    meta = {"session_id": s["session"]["session_id"], "device_model": s["session"]["device"]["model"],
            "unlocated": 0, "nr_reported_any": None, "note": None}
    sub = resolve_sub(s, name) if kind == "cell" else None
    if kind == "cell" and sub is None:
        meta["note"] = f"no SIM for operator {name} in this session"
        return [], meta
    if kind == "cell":
        rows = [r for r in s["cell"] if r["sub_id"] == sub]
        meta["nr_reported_any"] = any(r["nr_reported"] for r in rows)

    vs, tol = profile["visit_spot"], profile["staleness_ms"]["position_join"]
    started = datetime.fromisoformat(s["session"]["started_utc"].replace("Z", "+00:00")).astimezone(timezone.utc)
    sid = meta["session_id"]
    ft, fxy, func = _fixes(s, origin)
    dwells = _dwells(s) if s["session"]["mode"] == "indoor" else []

    # 1. Spots from the position track.
    spots: list[Spot] = []
    fix_spot = np.full(len(ft), -1)
    dwell_spot = []
    for t0, t1, x, y in dwells:
        inside = (ft >= t0) & (ft <= t1)
        unc = float(np.median(func[inside])) if inside.any() else 0.5
        fix_spot[inside] = len(spots)
        dwell_spot.append(len(spots))
        spots.append(Spot(f"{sid}#{len(spots)}", sid, meta["device_model"], x, y, unc, t0, t1, started, True))
    cur, first = None, None
    for i in range(len(ft)):
        if fix_spot[i] >= 0:
            cur = None
            continue
        if cur is None or np.hypot(*(fxy[i] - fxy[first])) > 2 * vs["radius_m"] or ft[i] - ft[first] > vs["window_s"] * 1000:
            cur, first = len(spots), i
            spots.append(Spot(f"{sid}#{cur}", sid, meta["device_model"], 0, 0, 0, int(ft[i]), int(ft[i]), started, False))
        fix_spot[i] = cur
        spots[cur].t1 = int(ft[i])
    for k, sp in enumerate(spots):
        if not sp.dwell:
            m = fix_spot == k
            sp.x, sp.y = (float(v) for v in np.median(fxy[m], axis=0))
            sp.unc = float(np.max(func[m]))

    def locate(t: int) -> int:
        for k, (t0, t1, _, _) in zip(dwell_spot, dwells):
            if t0 <= t <= t1:
                return k
        if len(ft) == 0:
            return -1
        i = int(np.clip(np.searchsorted(ft, t), 1, len(ft) - 1)) if len(ft) > 1 else 0
        j = i - 1 if i > 0 and abs(ft[i - 1] - t) <= abs(ft[i] - t) else i
        return int(fix_spot[j]) if abs(int(ft[j]) - t) <= tol else -1

    # 2. Metric values and quality series.
    if kind == "wifi":
        series = [(r["t_ms"], r["rssi"], {"tx": r["tx_mbps"], "freq": r["freq_mhz"], "bssid": r["bssid_h"]})
                  for r in s["wifi"] if r["src"] == "connected" and r["ssid"] == name and r["rssi"] is not None]
    elif metric == "lte_rsrp":
        series = [(r["t_ms"], r["rsrp"], {"rsrq": r["rsrq"], "sinr": r["sinr"]})
                  for r in rows if r["serving"] and r["rat"] == "LTE" and r["rsrp"] is not None]
    else:
        series = [(r["t_ms"], r["ss_rsrp"], {"sinr": r["ss_sinr"]})
                  for r in rows if r["serving"] and r["ss_rsrp"] is not None]
    for t, v, q in series:
        k = locate(t)
        if k < 0:
            meta["unlocated"] += 1
            continue
        spots[k].values.append(float(v))
        for qk, qv in q.items():
            if qv is not None:
                spots[k].q.setdefault(qk, []).append(qv)

    # 3. In/out-of-service share, sampled every second over the spot.
    state_at = _state_fn(s, kind, name, sub)
    for sp in spots:
        states = [state_at(t) for t in range(sp.t0, sp.t1 + 1, 1000)]
        known = [st for st in states if st is not None]
        sp.out_frac = (sum(st == OUT for st in known) / len(known)) if known else None

    # 4. Wi-Fi only: scans (target heard? co-channel count) and RTT probes (probes go over Wi-Fi to the laptop).
    if kind == "wifi":
        wq = profile["wifi_quality"]
        scans: dict[int, list] = {}
        for r in s["wifi"]:
            if r["src"] == "scan":
                scans.setdefault(r["t_ms"], []).append(r)
        for t, group in scans.items():
            k = locate(t)
            if k < 0:
                continue
            sp = spots[k]
            if any(r["ssid"] == name and r["rssi"] is not None for r in group):
                sp.seen_in_scan = True
            freq = median(sp.q.get("freq", [])) or median(r["freq_mhz"] for r in group if r["ssid"] == name)
            own = set(sp.q.get("bssid", []))
            if freq is not None:
                n = len({r["bssid_h"] for r in group if r["freq_mhz"] == freq and r["bssid_h"] not in own
                         and r["rssi"] is not None and r["rssi"] >= wq["cochannel_rssi_dbm"]})
                sp.cochannel = max(sp.cochannel or 0, n)
        for p in s["probes"]:
            k = locate(p["t_ms"])
            if k >= 0 and state_at(p["t_ms"]) == IN:
                spots[k].probes.append(p)

    spots = [sp for sp in spots if sp.values or sp.out_frac is not None]
    return spots, meta
