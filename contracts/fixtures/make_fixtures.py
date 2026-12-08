"""Regenerate the shared fixtures (deterministic). Run: py contracts/fixtures/make_fixtures.py

These are stand-ins so A (dashboard) and B (backend) can work before real data exists.
The result files use a plain IDW, not B's engine; replace them once the engine runs.
"""
import json, math, random
from pathlib import Path
from PIL import Image, ImageDraw

OUT = Path(__file__).parent
PROFILE = json.loads((OUT.parent / "profiles_v1.json").read_text())
MPP = 0.02                       # metres per pixel
W_M, H_M = 48, 30
WALLS = ([[[x, 0], [x, 13]] for x in (10, 20, 30, 40)] + [[[x, 17], [x, 30]] for x in (10, 20, 30, 40)]
         + [[[0, 13], [3, 13]], [[5, 13], [23, 13]], [[25, 13], [48, 13]], [[0, 17], [48, 17]]])
AP = (8.0, 6.0)                  # Wi-Fi AP inside room R1 (behind the y=13 wall)
# corridor walk at 1 m/s, with detours into rooms R1 and R3 through their doorways (x=4, x=24)
TAPS = [(2, 15), (4, 15), (4, 6), (4, 15), (12, 15), (24, 15), (24, 6), (24, 15), (36, 15), (46, 15)]
rng = random.Random(7)


def draw_floor():
    img = Image.new("RGB", (int(W_M / MPP), int(H_M / MPP)), "white")
    d = ImageDraw.Draw(img)
    px = lambda p: (p[0] / MPP, p[1] / MPP)
    d.rectangle([0, 0, img.width - 1, img.height - 1], outline="black", width=8)
    for a, b in WALLS:
        d.line([px(a), px(b)], fill="black", width=6)
    img.save(OUT / "floor_demo.png")
    return img.size


def walk():
    """Anchors at each tap (1 m/s), positions at 1 Hz between them."""
    anchors, positions, t = [], [], 0
    for i, (x, y) in enumerate(TAPS):
        if i:
            px_, py_ = TAPS[i - 1]
            seg = math.dist((px_, py_), (x, y))
            t0 = t
            t += int(seg * 1000)
            for tt in range(t0 + 1000, t, 1000):
                f = (tt - t0) / (t - t0)
                d = min(f, 1 - f) * seg
                positions.append({"t_ms": tt, "src": "interp", "x_m": px_ + f * (x - px_), "y_m": py_ + f * (y - py_),
                                  "lat": None, "lon": None, "acc_m": None, "unc_m": round(1 + 0.1 * d, 2)})
        anchors.append({"t_ms": t, "x_m": x, "y_m": y, "kind": "tap"})
        positions.append({"t_ms": t, "src": "tap", "x_m": x, "y_m": y, "lat": None, "lon": None, "acc_m": None, "unc_m": 1.0})
    return anchors, sorted(positions, key=lambda p: p["t_ms"]), t


def pos_at(positions, t):
    return min(positions, key=lambda p: abs(p["t_ms"] - t))


def wifi_rssi(x, y):
    d = max(math.dist((x, y), AP), 1)
    return round(-30 - 35 * math.log10(d) - 4 + rng.gauss(0, 2))


def jio_rsrp(x, y):
    return round(-90 - 0.55 * x + rng.gauss(0, 2))


def airtel_rsrp(x, y):          # Airtel is weak at the west end, the opposite of Jio
    return round(-116 + 0.6 * x + rng.gauss(0, 2))


def session():
    w, h = draw_floor()
    anchors, positions, t_end = walk()
    wifi = [{"t_ms": t, "src": "connected", "bssid_h": "a1b2c3", "ssid": "Hostel-Net", "freq_mhz": 5180, "tx_mbps": None,
             "scan_age_ms": None, "rssi": wifi_rssi(pos_at(positions, t)["x_m"], pos_at(positions, t)["y_m"])}
            for t in range(0, t_end + 1, 3000)]
    cell = []
    for t in range(0, t_end + 1, 2000):
        p = pos_at(positions, t)
        cell.append({"t_ms": t, "modem_ts_ms": t, "sub_id": 1, "mcc_mnc": "405857", "operator": "Jio", "rat": "NR",
                     "mode": "NR_SA", "serving": True, "rsrp": None, "rsrq": None, "sinr": None,
                     "ss_rsrp": jio_rsrp(p["x_m"], p["y_m"]), "ss_rsrq": -11, "ss_sinr": 8, "pci": 101,
                     "arfcn": 636666, "band": "n78", "nr_reported": True, "flags": []})
        # Airtel runs 5G NSA: many phones report only the 4G anchor, so NR is "not reported", not missing coverage
        cell.append({"t_ms": t, "modem_ts_ms": t, "sub_id": 2, "mcc_mnc": "40410", "operator": "Airtel", "rat": "LTE",
                     "mode": "NR_NSA", "serving": True, "rsrp": airtel_rsrp(p["x_m"], p["y_m"]), "rsrq": -12, "sinr": 6,
                     "ss_rsrp": None, "ss_rsrq": None, "ss_sinr": None, "pci": 212, "arfcn": 1650, "band": "B3",
                     "nr_reported": False, "flags": []})
    return {
        "schema_version": "1.0",
        "session": {"session_id": "fixture-0001", "app_version": "0.1.0",
                    "device": {"anon_id": "fixture-device", "manufacturer": "Google", "model": "Pixel 8", "android": "16"},
                    "started_utc": "2026-12-09T01:00:00Z", "mode": "indoor", "protocol": "S2", "floor_id": "demo-f1",
                    "scan_throttle_disabled": True,
                    "targets": [{"kind": "wifi", "ssid": "Hostel-Net"}, {"kind": "cell", "sub_id": 1, "operator": "Jio"},
                                {"kind": "cell", "sub_id": 2, "operator": "Airtel"}]},
        "floor": {"floor_id": "demo-f1", "image": "floor_demo.png", "w_px": w, "h_px": h,
                  "calibration": {"points": [], "affine": [MPP, 0, 0, 0, MPP, 0], "rmse_m": None},
                  "accessible_area": [[0, 0], [W_M, 0], [W_M, H_M], [0, H_M]], "walls": WALLS, "rooms": []},
        "anchors": anchors, "positions": positions, "wifi": wifi, "cell": cell, "service": [], "probes": []}


def result(sess, target, samples, key, weak_below, label):
    pts = [(pos_at(sess["positions"], s["t_ms"]), s[key]) for s in samples if s[key] is not None]
    pts = [(p["x_m"], p["y_m"], v) for p, v in pts]
    g, r, k = PROFILE["grid"]["indoor_m"], PROFILE["grid"]["idw_R_indoor_m"], PROFILE["grid"]["idw_k"]
    cells = []
    for gx in range(0, W_M, g):
        for gy in range(0, H_M, g):
            cx, cy = gx + g / 2, gy + g / 2
            near = sorted((math.dist((cx, cy), (x, y)), v) for x, y, v in pts)[:k]
            if not near or near[0][0] > r:
                cells.append({"x": gx, "y": gy, "value": None, "sd": None, "n_spots": 0, "n_sessions": 0,
                              "class": "INSUFFICIENT", "severity": None, "confidence": None, "reason": "Not visited (no sample within 6 m)"})
                continue
            wsum = sum(1 / max(d, 0.5) ** 2 for d, _ in near)
            val = round(sum(v / max(d, 0.5) ** 2 for d, v in near) / wsum, 1)
            n = sum(1 for d, _ in near if d <= r)
            weak = val < weak_below
            cells.append({"x": gx, "y": gy, "value": val, "sd": None, "n_spots": n, "n_sessions": 1,
                          "class": "WEAK" if weak else "OK", "severity": "minor" if weak else None,
                          "confidence": "LOW" if weak else None,
                          "reason": f"IDW {val} dBm below {weak_below} dBm ({label})" if weak else f"IDW {val} dBm"})
    weak = [c for c in cells if c["class"] == "WEAK"]
    zones = []
    if weak:
        x0, y0 = min(c["x"] for c in weak), min(c["y"] for c in weak)
        x1, y1 = max(c["x"] for c in weak) + g, max(c["y"] for c in weak) + g
        zones.append({"id": "Z1", "class": "WEAK", "polygon": [[x0, y0], [x1, y0], [x1, y1], [x0, y1]],
                      "n_spots": len(weak), "period": [sess["session"]["started_utc"], sess["session"]["started_utc"]],
                      "reason": f"{len(weak)} cells below {weak_below} dBm ({label}); fixture, single session"})
    return {"run_id": f"fixture-{target.replace(':', '-')}", "floor_id": "demo-f1", "target": target,
            "algorithm": "idw", "cell_m": g, "cells": cells, "zones": zones,
            "validation": {"scheme": None, "rmse_db": None, "ci95": None}}


if __name__ == "__main__":
    s = session()
    (OUT / "session_demo.json").write_text(json.dumps(s, indent=1))
    rw = result(s, "wifi:Hostel-Net", s["wifi"], "rssi", PROFILE["wifi_rssi"]["unusable"], "Wi-Fi unusable")
    rc = result(s, "cell:Jio", [c for c in s["cell"] if c["operator"] == "Jio"], "ss_rsrp", PROFILE["nr_ss_rsrp"]["fair"], "TRAI Limited/No")
    ra = result(s, "cell:Airtel", [c for c in s["cell"] if c["operator"] == "Airtel"], "rsrp", PROFILE["lte_rsrp"]["fair"], "TRAI Limited/No")
    (OUT / "result_cell_airtel.json").write_text(json.dumps(ra, indent=1))
    (OUT / "result_wifi.json").write_text(json.dumps(rw, indent=1))
    (OUT / "result_cell_jio.json").write_text(json.dumps(rc, indent=1))
    (OUT / "index.json").write_text(json.dumps(
        {"sessions": ["session_demo.json"], "results": ["result_wifi.json", "result_cell_jio.json", "result_cell_airtel.json"]}, indent=1))
    print("fixtures written:", sorted(p.name for p in OUT.iterdir() if p.suffix in (".json", ".png")))
    print("weak cells wifi/jio:", sum(c["class"] == "WEAK" for c in rw["cells"]), sum(c["class"] == "WEAK" for c in rc["cells"]))
