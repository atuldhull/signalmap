"""Validate the cellular evidence that SignalMap actually exports or logs."""

from bisect import bisect_left
from collections import defaultdict
from datetime import datetime
import csv
import json
from math import hypot, isfinite
from pathlib import Path
import re
from statistics import median

ROOT = Path(__file__).resolve().parents[2]
MODES = {"NR_SA", "NR_NSA", "LTE", "2G"}
RATS = {"NR", "LTE", "GSM", "WCDMA"}
STATES = {"IN_SERVICE", "OUT_OF_SERVICE", "EMERGENCY_ONLY", "POWER_OFF"}
METRICS = ("rsrp", "rsrq", "sinr", "ss_rsrp", "ss_rsrq", "ss_sinr")
NR_METRICS = METRICS[3:]
CELL_KEYS = dict.fromkeys((*METRICS, "t_ms", "modem_ts_ms", "sub_id", "mcc_mnc",
                          "operator", "rat", "mode", "serving", "pci", "arfcn", "band",
                          "nr_reported", "flags"))
SERVICE_KEYS = {"t_ms", "sub_id", "state"}
SECRET_FIELDS = {"imei", "imsi", "msisdn", "phonenumber", "iccid", "subscriberid",
                 "cellid", "rawcellid", "nci", "eci", "bssid"}


def read_json(path):
    return json.loads(Path(path).read_text(encoding="utf-8-sig"))


def check(state, detail):
    return {"status": state, "detail": detail}


def observed(condition, detail, missing):
    return check("pass", detail) if condition else check("pending", missing)


def number(value):
    return type(value) in (int, float) and isfinite(value)


def rows(data, key):
    items = data.get(key)
    if not isinstance(items, list) or any(not isinstance(row, dict) for row in items):
        raise ValueError(f"{key} must be an array of objects")
    return items


def parse_logcat(text):
    captured = {"cell": [], "service": []}
    for kind, payload in re.findall(r"\b(CellSample|ServiceSample)\((.*)\)\r?$", text, re.MULTILINE):
        collection, fields = ("cell", CELL_KEYS) if kind == "CellSample" else ("service", SERVICE_KEYS)
        # Split only before field names. A value such as flags=[A, B] contains commas.
        parts = re.split(r", (?=[a-zA-Z]\w*=)", payload)
        sample = {}
        for part in parts:
            name, separator, value = part.partition("=")
            key = re.sub(r"(?<!^)([A-Z])", r"_\1", name).lower()
            if not separator or key not in fields:
                continue
            if key == "flags":
                sample[key] = [flag for flag in value.strip("[]").split(", ") if flag]
            elif value == "null":
                sample[key] = None
            elif key in {"serving", "nr_reported"}:
                sample[key] = {"true": True, "false": False}.get(value, value)
            elif key in (*METRICS, "t_ms", "modem_ts_ms", "sub_id", "pci", "arfcn"):
                sample[key] = int(value) if re.fullmatch(r"-?\d+", value) else value
            else:
                sample[key] = value
        captured[collection].append(sample)
    return captured


def audit(data, expected_sims=1, expected_operators=()):
    cell, service = rows(data, "cell"), rows(data, "service")
    problems, per_sim, service_states = [], defaultdict(list), defaultdict(list)
    seen = set()
    for collection, items, fields in (("cell", cell, CELL_KEYS), ("service", service, SERVICE_KEYS)):
        for index, row in enumerate(items):
            label = f"{collection}[{index}]"
            missing = set(fields) - row.keys()
            if missing:
                problems.append(f"{label}: missing {', '.join(sorted(missing))}")
                continue
            if any(re.sub(r"[^a-z]", "", key.lower()) in SECRET_FIELDS for key in row):
                problems.append(f"{label}: contains a raw identifier field")
            if any(type(row[k]) is not int or row[k] < 0 for k in ("sub_id", "t_ms")):
                problems.append(f"{label}: invalid subscription or session timestamp")
                continue
            if collection == "service":
                if not isinstance(row["state"], str) or row["state"] not in STATES:
                    problems.append(f"{label}: invalid service state")
                else:
                    service_states[row["sub_id"]].append((row["t_ms"], row["state"]))
                continue
            if not all(isinstance(row[k], str) for k in ("mode", "rat")) or row["mode"] not in MODES or row["rat"] not in RATS:
                problems.append(f"{label}: invalid mode or RAT")
                continue
            if any(type(row[k]) is not bool for k in ("serving", "nr_reported")):
                problems.append(f"{label}: invalid serving or NR reporting flag")
            if row["nr_reported"] is False and any(row[k] is not None for k in NR_METRICS):
                problems.append(f"{label}: NR metrics present with nr_reported=false")
            metrics_ok = all(row[k] is None or type(row[k]) is int for k in METRICS)
            if not metrics_ok or any(row[k] == 2147483647 for k in (*METRICS, "pci", "arfcn")):
                problems.append(f"{label}: invalid numeric metric or unavailable sentinel")
            if row["rsrp"] == 0 or row["ss_rsrp"] == 0:
                problems.append(f"{label}: zero is not a valid RSRP reading")
            if not isinstance(row["flags"], list) or any(not isinstance(flag, str) for flag in row["flags"]):
                problems.append(f"{label}: invalid quality flags")
            for k in ("pci", "arfcn", "modem_ts_ms"):
                if row[k] is not None and (type(row[k]) is not int or row[k] < 0):
                    problems.append(f"{label}: invalid {k}")
            if any(row[k] is not None and not isinstance(row[k], str) for k in ("operator", "band", "mcc_mnc")):
                problems.append(f"{label}: invalid operator, band or MCC-MNC")
                continue
            stamp = (row["sub_id"], row["rat"], row["pci"], row["arfcn"], row["modem_ts_ms"])
            if type(row["modem_ts_ms"]) is int and all(type(v) is int for v in stamp[:1] + stamp[2:4]):
                if stamp in seen:
                    problems.append(f"{label}: repeated modem timestamp for the same channel and PCI")
                seen.add(stamp)
            if row["serving"] is True:
                per_sim[row["sub_id"]].append(row)

    operators = {r["operator"] for group in per_sim.values() for r in group if r["operator"]}
    ranges = [(min(r["t_ms"] for r in group), max(r["t_ms"] for r in group))
              for group in per_sim.values()]
    changing = any(len({r[k] for r in group if type(r[k]) is int}) > 1
                   for group in per_sim.values() for k in ("rsrp", "ss_rsrp"))
    losing = STATES - {"IN_SERVICE"}
    recovered = [sub for sub, events in service_states.items()
                 if any(s in losing and any(t2 > t and s2 == "IN_SERVICE" for t2, s2 in events)
                        for t, s in events)]
    missing_nr = [r for group in per_sim.values() for r in group
                  if r["mode"] == "NR_NSA" and r["nr_reported"] is False and type(r["rsrp"]) is int]
    band_rows = [r for group in per_sim.values() for r in group if r["band"] and
                 type(r["pci"]) is int and type(r["arfcn"]) is int]
    flags = sorted({flag for r in cell if isinstance(r.get("flags"), list)
                    for flag in r["flags"] if isinstance(flag, str)})
    return {
        "cell_rows": len(cell), "service_rows": len(service),
        "expected_sims": expected_sims, "expected_operators": list(expected_operators),
        "samples_per_sim": {sub: len(group) for sub, group in sorted(per_sim.items())},
        "operators": sorted(operators),
        "observed_modes": sorted({r["mode"] for group in per_sim.values()
                                  for r in group if isinstance(r["mode"], str)}),
        "checks": {
            "sample_format": check("fail", problems) if problems else
                observed(cell or service, "Observed rows match the checked cellular fields.",
                         "No cellular rows or service events were observed."),
            "rsrp_variation": observed(changing, "Serving-cell RSRP varied within a subscription.",
                                       "Capture changing LTE RSRP or NR SS-RSRP during a walk."),
            "sim_streams": observed(len(ranges) >= expected_sims and
                                    (expected_sims == 1 or max(a for a, _ in ranges) < min(b for _, b in ranges)),
                                    f"{len(ranges)} serving subscription streams observed.",
                                    f"Need {expected_sims} serving subscription stream(s) with overlapping times when multiple SIMs are checked."),
            "operator_labels": observed(bool(operators) and set(expected_operators) <= operators,
                                        "Observed " + ", ".join(sorted(operators)) + ".",
                                        "The requested operator labels have yet to be observed."),
            "nsa_missing_nr": observed(missing_nr, f"{len(missing_nr)} NSA rows kept LTE RSRP with NR unavailable.",
                                        "Capture an NSA session where Android withholds NR metrics."),
            "service_recovery": observed(per_sim and set(per_sim) <= set(recovered),
                                         f"Loss and subsequent recovery observed for SIM IDs {sorted(recovered)}.",
                                         "Need individual service loss and recovery events for every observed SIM."),
            "band_channel_pci": observed(band_rows, f"{len(band_rows)} rows included band, channel and PCI.",
                                        "No rows included all three band, channel and PCI fields."),
            "quirk_flags": observed(flags, ", ".join(flags), "No flagged reading was observed."),
        },
    }


def session_start(data):
    start = datetime.fromisoformat(data["session"]["started_utc"].replace("Z", "+00:00"))
    if start.utcoffset() is None:
        raise ValueError("session.started_utc needs an explicit time zone")
    return start.timestamp()


def floor_positions(data):
    return sorted((p["t_ms"], p["x_m"], p["y_m"]) for p in rows(data, "positions")
                  if all(number(p.get(k)) for k in ("t_ms", "x_m", "y_m")))


def dashboard_points(data, operator):
    positions = floor_positions(data)
    times = [p[0] for p in positions]
    count = 0
    for row in rows(data, "cell"):
        if not row.get("serving") or row.get("operator") != operator or not number(row.get("t_ms")):
            continue
        if not any(number(row.get(k)) for k in ("rsrp", "ss_rsrp")):
            continue
        t = row["t_ms"]
        i = bisect_left(times, t)
        if any(abs(t - candidate) <= 1000 for candidate in times[max(0, i-1):i+1]):
            count += 1
    return count


def inside(folder, name):
    path = (folder / name).resolve()
    if not path.is_relative_to(folder.resolve()):
        raise ValueError("Dashboard index contains a path outside the data folder")
    return path


def dashboard(folder):
    index = read_json(folder / "index.json")
    sessions = [read_json(inside(folder, name)) for name in index["sessions"]]
    results = [read_json(inside(folder, name)) for name in index["results"]]
    targets = []
    for result in results:
        target = result["target"]
        if not target.startswith("cell:"):
            continue
        matching = [s for s in sessions if s["session"]["floor_id"] == result["floor_id"]]
        position_counts = [(s["session"]["session_id"], dashboard_points(s, target.split(":", 1)[1]))
                           for s in matching]
        points = sum(count for _, count in position_counts)
        valid_grid = number(result["cell_m"]) and result["cell_m"] > 0 and bool(rows(result, "cells"))
        floor_image = all(inside(folder, s["floor"]["image"]).is_file() for s in matching)
        targets.append({"target": target, "run_id": result["run_id"], "floor_id": result["floor_id"],
                        "joinable_points": points, "session_ids": [id for id, count in position_counts if count],
                        "grid": valid_grid, "floor_image": floor_image})
    return targets


def compare_walks(left, right, tolerance_m):
    operators = ("Jio", "Airtel")
    starts = [session_start(s) for s in (left, right)]
    traces = [floor_positions(s) for s in (left, right)]
    ends = [start + trace[-1][0] / 1000 if trace else start for start, trace in zip(starts, traces)]
    overlap = max(0, min(ends) - max(starts))
    same_floor = left["session"]["floor_id"] == right["session"]["floor_id"] and \
        left.get("floor", {}).get("calibration") == right.get("floor", {}).get("calibration")
    near = []
    if same_floor and all(len({(x, y) for _, x, y in t}) >= 2 for t in traces):
        for a, b in (traces, traces[::-1]):
            near.append(round(sum(min(hypot(x-bx, y-by) for _, bx, by in b) <= tolerance_m
                                  for _, x, y in a) / len(a), 3))
    counts = [dashboard_points(s, op) for s, op in zip((left, right), operators)]
    return {"joint_time_s": round(overlap, 3), "shared_floor_calibration": same_floor,
            "route_near_fraction_by_operator": dict(zip(operators, near)),
            "route_tolerance_m": tolerance_m, "joinable_points": dict(zip(operators, counts)),
            "checks": {
                "same_floor": observed(same_floor, "Both exports share the floor and calibration.",
                                       "Shared floor and calibration were not established."),
                "overlap": observed(overlap, "Wall-clock survey intervals overlap.",
                                    "No overlap in the exported survey times."),
                "route": observed(near and min(near) >= 0.8,
                                  "At least 80% of fix locations in each walk are close to the other route.",
                                  "Review route alignment and the per-operator fractions."),
                "both_operators": observed(all(counts), "Both operators have position-linked serving readings.",
                                           "Expected Jio in the first export and Airtel in the second."),
            }}


def dwells(data):
    anchors = sorted(rows(data, "anchors"), key=lambda a: a["t_ms"])
    active, explicit = None, []
    for anchor in anchors:
        if anchor["kind"] == "dwell_start":
            active = anchor
        elif anchor["kind"] == "dwell_end" and active is not None:
            if anchor["t_ms"] - active["t_ms"] >= 120_000:
                explicit.append((active, anchor))
            active = None
    if explicit:
        yield from explicit
        return
    # The normal app stops its dwell timer after 10 seconds. The offset
    # protocol also accepts two consecutive taps recorded at a fixed spot.
    for first, last in zip(anchors, anchors[1:]):
        if (first["kind"] == last["kind"] == "tap" and last["t_ms"] - first["t_ms"] >= 120_000
                and hypot(first["x_m"]-last["x_m"], first["y_m"]-last["y_m"]) <= 0.5):
            yield first, last


def compare_offsets(left, right, operator, metric, tolerance_m):
    start_left, start_right = session_start(left), session_start(right)
    if (left["session"]["floor_id"] != right["session"]["floor_id"] or
            left.get("floor", {}).get("calibration") != right.get("floor", {}).get("calibration")):
        return [], check("pending", "Device offset requires the same floor and calibration.")
    spots, used = [], set()
    rat = "LTE" if metric == "rsrp" else "NR"
    for a, a_end in dwells(left):
        for index, (b, b_end) in enumerate(dwells(right)):
            if index in used or hypot(a["x_m"]-b["x_m"], a["y_m"]-b["y_m"]) > tolerance_m:
                continue
            low = max(start_left + a["t_ms"]/1000, start_right + b["t_ms"]/1000)
            high = min(start_left + a_end["t_ms"]/1000, start_right + b_end["t_ms"]/1000)
            if high - low < 110:
                continue
            def bands(data, start):
                values = defaultdict(list)
                for row in rows(data, "cell"):
                    if (row["serving"] and row["operator"] == operator and row["rat"] == rat and
                            row["band"] and number(row[metric]) and
                            low <= start + row["t_ms"]/1000 <= high):
                        values[row["band"]].append(row[metric])
                return values
            av, bv = bands(left, start_left), bands(right, start_right)
            shared = [band for band in sorted(av.keys() & bv.keys()) if min(len(av[band]), len(bv[band])) >= 3]
            if shared:
                used.add(index)
                spots.append({"x_m": a["x_m"], "y_m": a["y_m"], "overlap_s": round(high-low, 3),
                              "offsets": [{"band": band, "right_minus_left_db": median(bv[band])-median(av[band]),
                                           "samples_left": len(av[band]), "samples_right": len(bv[band])}
                                          for band in shared]})
                break
    return spots, observed(len(spots) >= 3, f"{len(spots)} matched same-band stationary spots.",
                           "Need three shared 2-minute stationary spots with same-operator, same-band evidence.")


def compare_reference(data, path, tolerance_ms):
    """Compare manual app exports aligned to the SignalMap session clock."""
    groups = defaultdict(list)
    for row in rows(data, "cell"):
        if row.get("serving"):
            for metric in ("rsrp", "ss_rsrp"):
                if number(row.get(metric)):
                    groups[(row["operator"], row["rat"], metric)].append((row["t_ms"], row[metric]))
    matches, unmatched = [], 0
    with path.open(newline="", encoding="utf-8-sig") as source:
        reader = csv.DictReader(source)
        required = {"t_ms", "operator", "rat", "metric", "value_dbm"}
        if not required <= set(reader.fieldnames or []):
            raise ValueError("Reference CSV needs t_ms, operator, rat, metric and value_dbm")
        for row in reader:
            at, dbm = int(row["t_ms"]), float(row["value_dbm"])
            if at < 0 or not number(dbm):
                raise ValueError("Reference observations require a session timestamp and finite dBm")
            samples = groups[(row["operator"], row["rat"], row["metric"])]
            nearest = min(samples, key=lambda item: abs(item[0]-at), default=None)
            if nearest is None or abs(nearest[0]-at) > tolerance_ms:
                unmatched += 1
                continue
            matches.append({"operator": row["operator"], "rat": row["rat"], "metric": row["metric"],
                            "time_difference_ms": nearest[0]-at, "signalmap_minus_reference_db": nearest[1]-dbm})
    return matches, unmatched
