"""Role C handoff checks for the live feed and offline analyzed walk files."""

import json
from pathlib import Path
from shutil import copyfile
from tempfile import TemporaryDirectory
from urllib.error import URLError
from urllib.parse import urlsplit
from urllib.request import Request, urlopen

from evidence import audit, check, dashboard_points, number, observed, read_json, rows

OPERATORS = ("Jio", "Airtel")
TARGETS = {f"cell:{name}" for name in OPERATORS}
CELL_METRICS = {"lte_rsrp", "nr_ss_rsrp"}


def audit_live(feed):
    phones = rows(feed, "devices")
    seen = set()
    dual = 0
    missing_nr = 0
    for phone in phones:
        cells = rows(phone, "cells")
        operators = set()
        for cell in cells:
            name = cell.get("operator")
            if name not in OPERATORS:
                continue
            signal = cell.get("dbm")
            note = cell.get("note")
            if signal is not None and (not number(signal) or signal in (0, 2147483647)):
                return check("fail", "A live operator reading contained an invalid dBm value."), {}
            if number(signal):
                operators.add(name)
            if (name == "Airtel" and cell.get("mode") == "5G NSA" and isinstance(note, str)
                    and "nr not reported" in note.lower() and number(signal)):
                missing_nr += 1
        seen.update(operators)
        dual += all(operator in operators for operator in OPERATORS)
    detail = {"devices_seen": len(phones), "operators_with_dbm": sorted(seen),
              "devices_with_both_operators": dual, "airtel_nsa_lte_fallback_rows": missing_nr}
    return observed(dual, "Both operators have readings in one live handset post.",
                    "Wait for a live dual-SIM post with readings for Jio and Airtel."), detail


def live_feed(base_url):
    url = urlsplit(base_url)
    if (url.scheme not in {"http", "https"} or not url.hostname or url.username is not None
            or url.password is not None or url.path not in {"", "/"} or url.query or url.fragment):
        raise ValueError("Use the agreed laptop base URL, for example http://LAPTOP:8000")
    try:
        with urlopen(Request(base_url.rstrip("/") + "/live", headers={"Accept": "application/json"}),
                     timeout=5) as response:
            data = response.read(1_000_001)
    except URLError as error:
        raise ValueError("The laptop live feed could not be reached. Check its address and Wi-Fi.") from error
    if len(data) > 1_000_000:
        raise ValueError("Live feed exceeds one megabyte")
    return audit_live(json.loads(data))


def safe_plan_name(name):
    if (not isinstance(name, str) or not name or name in {".", ".."}
            or any(ch in name for ch in "/\\:?%<>|*\"#") or name.endswith((" ", "."))):
        raise ValueError("Use a floor plan image with a plain filename")
    if Path(name).suffix.lower() not in {".png", ".jpg", ".jpeg", ".webp"}:
        raise ValueError("Expected a PNG, JPEG, or WebP floor plan")
    return name


def write_bundle(output, section_paths, plan, result_paths):
    """Package only existing result grids, with one verified metric and floor per comparison."""
    sessions = [read_json(p) for p in section_paths]
    results = [read_json(p) for p in result_paths]
    if len(sessions) != 2 or len(results) != 2:
        raise ValueError("Pass two session exports and one result for each operator")
    left, right = sessions
    floor = left.get("floor")
    other_floor = right.get("floor")
    if not floor or not other_floor or not floor.get("calibration"):
        raise ValueError("Both sessions need an indoor calibrated floor plan")
    floor_key = ("floor_id", "image", "calibration", "w_px", "h_px")
    if any(floor[k] != other_floor[k] for k in floor_key):
        raise ValueError("The sessions must share the floor, calibration and plan image")
    plan_name = safe_plan_name(floor["image"])
    if not plan.is_file() or plan.name != plan_name:
        raise ValueError(f"Supply the original plan image named {plan_name}")
    if any(session["session"]["floor_id"] != floor["floor_id"] for session in sessions):
        raise ValueError("Session metadata and floor plan IDs disagree")
    ids = {session["session"]["session_id"] for session in sessions}
    if len(ids) != 2:
        raise ValueError("The exports must have distinct session IDs")
    if any(audit(session)["checks"]["sample_format"]["status"] != "pass" for session in sessions):
        raise ValueError("Audit both session exports before bundling")
    if {run["target"] for run in results} != TARGETS or len({run["run_id"] for run in results}) != 2:
        raise ValueError("Supply distinct Jio and Airtel analysis runs")
    metric = results[0].get("metric")
    if metric not in CELL_METRICS or results[1].get("metric") != metric:
        raise ValueError("Select the same LTE RSRP or NR SS-RSRP metric for both comparison maps")
    views = []
    for run in sorted(results, key=lambda r: r["target"]):
        if run["floor_id"] != floor["floor_id"]:
            raise ValueError("An analysis result uses a different floor")
        operator = run["target"].split(":", 1)[1]
        eligible = {s["session"]["session_id"] for s in sessions if dashboard_points(s, operator)}
        sources = set(run.get("session_ids") or [])
        if not sources or not sources <= ids or not sources & eligible:
            raise ValueError(f"{operator} result must name its matching session in session_ids")
        cells = rows(run, "cells")
        rows(run, "zones")
        if (not number(run.get("cell_m")) or run["cell_m"] <= 0
                or not any(number(row.get("value")) for row in cells)):
            raise ValueError(f"{operator} result has no measured grid cells")
        views.append({"target": run["target"], "run_id": run["run_id"], "session_ids": sorted(sources)})
    if output.exists():
        raise ValueError("Choose a new data directory so existing walks stay intact")
    output.parent.mkdir(parents=True, exist_ok=True)
    with TemporaryDirectory(dir=output.parent) as temporary:
        staging = Path(temporary) / "walk"
        staging.mkdir()
        index = {"sessions": ["session-1.json", "session-2.json"],
                 "results": ["result-1.json", "result-2.json"]}
        for names, items in ((index["sessions"], sessions), (index["results"], results)):
            for name, item in zip(names, items):
                write_json(staging / name, item)
        copyfile(plan, staging / plan_name)
        write_json(staging / "index.json", index)
        staging.rename(output)
    return {"directory": str(output), "metric": metric, "targets": views}


def write_json(path, value):
    path.write_text(json.dumps(value, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
