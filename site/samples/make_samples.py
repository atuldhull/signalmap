"""Sample walks on different floor layouts, for trying the site. Deterministic; the readings are made up.

Run from the repo root:  py site/samples/make_samples.py
Each layout gets a plan picture and a schema-valid session; the backend's own analysis (in a throw-away data
folder, so nothing lands in your walk list) writes the results. Output: site/public/samples/<slug>/, which the
site lists as "Sample: ...".

Signal model: Wi-Fi = log-distance from the access point minus a loss for every wall the straight line crosses
(light walls 5 dB, heavy walls 12 dB; brick in the apartment); mobile = strongest at the facade facing the tower, falling with depth into
the building, minus a loss inside heavy-walled rooms. Plus a little noise.
"""
import json, math, os, random, shutil, sys, tempfile
from pathlib import Path
from PIL import Image, ImageDraw, ImageFont

ROOT = Path(__file__).resolve().parents[2]
OUT = ROOT / "site" / "public" / "samples"
MPP = 0.02   # metres per pixel


def doors(a, b, gaps):
    """A straight wall from a to b with door gaps given as (start, end) along its axis; returns the solid pieces."""
    (x0, y0), (x1, y1) = a, b
    horiz = y0 == y1
    lo, hi = (x0, x1) if horiz else (y0, y1)
    pieces, s = [], lo
    for g0, g1 in sorted(gaps):
        if g0 > s:
            pieces.append((s, g0))
        s = max(s, g1)
    if s < hi:
        pieces.append((s, hi))
    return [([p, y0], [q, y0]) if horiz else ([x0, p], [x0, q]) for p, q in pieces]


def cross(p, q, a, b):
    """True if segment p-q crosses segment a-b."""
    def o(u, v, w):
        return (v[0] - u[0]) * (w[1] - u[1]) - (v[1] - u[1]) * (w[0] - u[0])
    return o(p, q, a) * o(p, q, b) < 0 and o(a, b, p) * o(a, b, q) < 0


# ---------------------------------------------------------------- layouts
def office():
    W, H = 36, 24
    light = []
    light += doors([0, 6], [36, 6], [(3, 4.5), (11, 12.5), (19, 20.5), (27, 28.5)])
    light += [([x, 0], [x, 6]) for x in (8, 16, 24, 32)]
    heavy = [([14, 10], [22, 10]), ([22, 10], [22, 15]), ([22, 15], [14, 15]), ([14, 15], [14, 10])]   # lift core
    return dict(
        slug="office", label="Sample: open-plan office", floor_id="sample-office", W=W, H=H,
        blurb="A 36 × 24 m office: open desks, four meeting rooms and a concrete lift core. Wi-Fi from one corner.",
        area=[[0, 0], [W, 0], [W, H], [0, H]], light=light, heavy=heavy, heavy_rooms=[(14, 10, 22, 15)],
        labels=[(4, 2.5, "Meeting 1"), (12, 2.5, "Meeting 2"), (20, 2.5, "Meeting 3"), (28, 2.5, "Meeting 4"),
                (18, 12.5, "Lift core"), (8, 21, "Open desks")],
        ap=(5, 20), ssid="Office-5G",
        jio=dict(base=-86, facade="east", slope=0.6, rat="LTE"), airtel=dict(base=-90, facade="south", slope=1.25, rat="LTE"),
        taps=[(2, 20), (12, 20), (12, 8), (3.7, 8), (3.7, 3), (3.7, 8), (19.7, 8), (19.7, 3), (19.7, 8), (27.7, 8),
              (27.7, 3), (27.7, 8), (34, 8), (34, 20), (26, 20), (26, 12), (26, 20), (18, 20), (18, 17), (8, 17)],
        started="2026-12-08T10:15:00Z")


def apartment():
    W, H = 14, 10
    light = [([8, 0], [8, 1.5])]
    light += doors([8, 4], [14, 4], [(9, 10)])
    light += doors([0, 5.5], [14, 5.5], [(2, 3), (6.5, 7.3), (11, 12)])
    heavy = [([5.5, 5.5], [5.5, 10]), ([8.5, 5.5], [8.5, 10])]   # tiled bathroom walls
    return dict(
        slug="apartment", label="Sample: two-bedroom apartment", floor_id="sample-apartment", W=W, H=H,
        blurb="A 14 × 10 m flat in a tower block: the router sits in a corner of the living room.",
        area=[[0, 0], [W, 0], [W, H], [0, H]], light=light, heavy=heavy, heavy_rooms=[(5.5, 5.5, 8.5, 10)],
        labels=[(3.5, 2.6, "Living"), (11.5, 2, "Kitchen"), (2.7, 8, "Bed 1"), (7, 8, "Bath"), (11.3, 8, "Bed 2")],
        ap=(1, 1), ssid="Home-WiFi",
        jio=dict(base=-94, facade="west", slope=1.0, rat="LTE"), airtel=dict(base=-103, facade="west", slope=1.2, rat="LTE"),
        loss=(8, 16),   # brick walls
        taps=[(1.5, 2.5), (6, 2.5), (9.5, 2.5), (12.5, 2), (9.5, 2.5), (9.5, 4.8), (11.5, 4.8), (11.5, 8), (13, 8.5),
              (11.5, 8), (11.5, 4.8), (6.9, 4.8), (6.9, 8), (6.9, 4.8), (2.5, 4.8), (2.5, 8), (1, 9)],
        started="2026-12-07T19:40:00Z", mpp=0.01)


def ward():
    light, heavy = [], []
    centres_a = [2 + 4 * i for i in range(7)]                     # wing A rooms, 4 m wide, x 0-28
    light += doors([0, 5], [28, 5], [(c - 0.6, c + 0.6) for c in centres_a])
    light += doors([0, 7], [28, 7], [(c - 0.6, c + 0.6) for c in centres_a])
    light += [([x, 0], [x, 5]) for x in range(4, 28, 4)] + [([x, 7], [x, 12]) for x in range(4, 28, 4)]
    centres_b = [14 + 4 * i for i in range(5)]                    # wing B rooms, y 12-32
    light += doors([33, 12], [33, 34], [(c - 0.6, c + 0.6) for c in centres_b])
    light += doors([35, 12], [35, 34], [(c - 0.6, c + 0.6) for c in centres_b])
    light += [([28, y], [33, y]) for y in range(16, 34, 4)] + [([35, y], [40, y]) for y in range(16, 34, 4)]
    heavy += [([0, 12], [28, 12]), ([28, 12], [28, 34])]          # the inside corner of the L is outside wall
    return dict(
        slug="ward", label="Sample: L-shaped hospital ward", floor_id="sample-ward", W=40, H=34,
        blurb="Two wings of patient rooms around a nurses' station; one access point at the far end of wing A.",
        area=[[0, 0], [40, 0], [40, 34], [28, 34], [28, 12], [0, 12]], light=light, heavy=heavy, heavy_rooms=[],
        labels=[(14, 2.5, "Wing A"), (34, 6, "Nurses' station"), (37.5, 30, "Wing B")],
        ap=(4, 6), ssid="Ward-Guest",
        jio=dict(base=-88, facade="north", slope=0.5, rat="NR"), airtel=dict(base=-94, facade="west", slope=0.55, rat="LTE"),
        taps=[(2, 6), (10, 6), (10, 2), (10, 6), (18, 6), (18, 10), (18, 6), (34, 6), (34, 18), (30.5, 18), (34, 18),
              (34, 26), (37.5, 26), (34, 26), (34, 32)],
        started="2026-12-08T15:05:00Z")


# ---------------------------------------------------------------- model + session
def make(L):
    rng = random.Random(L["slug"])
    mpp = L.get("mpp", MPP)
    walls = [(a, b, False) for a, b in L["light"]] + [(a, b, True) for a, b in L["heavy"]]

    def wifi(x, y):
        d = max(math.dist((x, y), L["ap"]), 1)
        lo, hi = L.get("loss", (5, 12))
        loss = sum(hi if h else lo for a, b, h in walls if cross(L["ap"], (x, y), a, b))
        return max(-98, round(-32 - 30 * math.log10(d) - loss + rng.gauss(0, 2)))

    def cell(op, x, y):
        depth = {"east": L["W"] - x, "west": x, "south": L["H"] - y, "north": y}[op["facade"]]
        inside = any(x0 <= x <= x1 and y0 <= y <= y1 for x0, y0, x1, y1 in L["heavy_rooms"])
        return round(op["base"] - op["slope"] * depth - (8 if inside else 0) + rng.gauss(0, 2))

    # walk at 1 m/s through the taps, a position each second
    anchors, positions, t = [], [], 0
    for i, (x, y) in enumerate(L["taps"]):
        if i:
            px, py = L["taps"][i - 1]
            seg, t0 = math.dist((px, py), (x, y)), t
            t += int(seg * 1000)
            for tt in range(t0 + 1000, t, 1000):
                f = (tt - t0) / (t - t0)
                positions.append({"t_ms": tt, "src": "interp", "x_m": round(px + f * (x - px), 2), "y_m": round(py + f * (y - py), 2),
                                  "lat": None, "lon": None, "acc_m": None, "unc_m": round(1 + 0.1 * min(f, 1 - f) * seg, 2)})
        anchors.append({"t_ms": t, "x_m": x, "y_m": y, "kind": "tap"})
        positions.append({"t_ms": t, "src": "tap", "x_m": x, "y_m": y, "lat": None, "lon": None, "acc_m": None, "unc_m": 1.0})
    positions.sort(key=lambda p: p["t_ms"])
    at = lambda tt: min(positions, key=lambda p: abs(p["t_ms"] - tt))

    wifi_rows = [{"t_ms": tt, "src": "connected", "bssid_h": f"{L['slug'][:4]}01", "ssid": L["ssid"], "freq_mhz": 5180,
                  "tx_mbps": None, "scan_age_ms": None, "rssi": wifi(at(tt)["x_m"], at(tt)["y_m"])} for tt in range(0, t + 1, 2000)]
    cell_rows = []
    for tt in range(0, t + 1, 2000):
        p = at(tt)
        for sub, name, mccmnc, op in ((1, "Jio", "405857", L["jio"]), (2, "Airtel", "40410", L["airtel"])):
            v = cell(op, p["x_m"], p["y_m"])
            nr = op["rat"] == "NR"
            cell_rows.append({"t_ms": tt, "modem_ts_ms": tt, "sub_id": sub, "mcc_mnc": mccmnc, "operator": name,
                              "rat": op["rat"], "mode": "NR_SA" if nr else "LTE", "serving": True,
                              "rsrp": None if nr else v, "rsrq": None if nr else -12, "sinr": None if nr else 6,
                              "ss_rsrp": v if nr else None, "ss_rsrq": -11 if nr else None, "ss_sinr": 8 if nr else None,
                              "pci": 100 + sub, "arfcn": 636666 if nr else 1650, "band": "n78" if nr else "B3",
                              "nr_reported": nr, "flags": []})

    # plan picture: white sheet, black walls (heavier walls thicker), grey room names
    img = Image.new("RGB", (round(L["W"] / mpp), round(L["H"] / mpp)), "white")
    d = ImageDraw.Draw(img)
    px = lambda p: (p[0] / mpp, p[1] / mpp)
    d.polygon([px(p) for p in L["area"]], outline="black", width=10)
    for a, b, h in walls:
        d.line([px(a), px(b)], fill="black", width=12 if h else 6)
    try:
        font = ImageFont.truetype("arial.ttf", 36)
    except OSError:
        font = ImageFont.load_default()
    for x, y, text in L["labels"]:
        d.text(px((x, y)), text, fill=(150, 150, 150), font=font, anchor="mm")
    image = f"{L['floor_id']}.png"

    session = {
        "schema_version": "1.0",
        "session": {"session_id": L["floor_id"], "app_version": "0.1.0",
                    "device": {"anon_id": "sample-device", "manufacturer": "Google", "model": "Pixel 8", "android": "16"},
                    "started_utc": L["started"], "mode": "indoor", "protocol": "S2", "floor_id": L["floor_id"],
                    "scan_throttle_disabled": True,
                    "targets": [{"kind": "wifi", "ssid": L["ssid"]}, {"kind": "cell", "sub_id": 1, "operator": "Jio"},
                                {"kind": "cell", "sub_id": 2, "operator": "Airtel"}]},
        "floor": {"floor_id": L["floor_id"], "image": image, "w_px": img.width, "h_px": img.height,
                  "calibration": {"points": [], "affine": [mpp, 0, 0, 0, mpp, 0], "rmse_m": None},
                  "accessible_area": L["area"], "walls": [[a, b] for a, b, _ in walls], "rooms": []},
        "anchors": anchors, "positions": positions, "wifi": wifi_rows, "cell": cell_rows, "service": [], "probes": []}
    return session, img, image


def main():
    tmp = tempfile.mkdtemp(prefix="signalmap-samples-")
    os.environ["SIGNALMAP_DATA"] = tmp                              # the analysis writes here, not into your data
    sys.path.insert(0, str(ROOT / "backend"))
    from jsonschema import Draft202012Validator
    from analysis import walks
    check = Draft202012Validator(json.loads((ROOT / "contracts" / "session_v1.schema.json").read_text(encoding="utf-8")))
    OUT.mkdir(parents=True, exist_ok=True)
    listing = []
    for L in (office(), apartment(), ward()):
        session, img, image = make(L)
        errors = [e.message for e in check.iter_errors(session)]
        if errors:
            raise SystemExit(f"{L['slug']}: session does not match the contract: {errors[:3]}")
        tmp_png = Path(tmp) / image
        img.save(tmp_png)
        wid = walks.create(session, tmp_png.read_bytes())
        results, notes = walks.analyse(wid)
        dest = OUT / L["slug"]
        shutil.rmtree(dest, ignore_errors=True)
        shutil.copytree(walks.folder(wid), dest)
        listing.append({"id": f"sample-{L['slug']}", "folder": f"{L['slug']}/", "label": L["label"], "blurb": L["blurb"]})
        print(f"{L['slug']}: {len(results)} maps {notes or ''}")
    (OUT / "samples.json").write_text(json.dumps(listing, indent=1), encoding="utf-8")
    shutil.rmtree(tmp, ignore_errors=True)


if __name__ == "__main__":
    main()
