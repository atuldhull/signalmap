"""Quick check of a real walk, right after it is uploaded: did each part of the phone pipeline do its job?

  .venv/Scripts/python -m tools.walkcheck <walk id> [<walk id> ...]      (ids from GET /walks or the dashboard)
  .venv/Scripts/python -m tools.walkcheck --file <session.json>

Prints one line per check with OK / CHECK and the numbers behind it:
Wi-Fi rows reach the positions (the laptop joins within staleness_ms.position_join), scan throttling, the speed
probe at S1 stops, stops long enough for outage evidence, cellular streams and NR reporting, and the quality gate.
"""
import argparse
import json
import statistics
from collections import Counter
from pathlib import Path

from analysis import walks
from analysis.gate import clean_session
from analysis.profiles import load_profile


def _gaps_s(ts: list[int]) -> list[float]:
    ts = sorted(ts)
    return [(b - a) / 1000 for a, b in zip(ts, ts[1:])]


def _scan_events(ts: list[int], gap_ms: int = 2000) -> int:
    """Rows of one scan carry each AP's own timestamp: rows within 2 s of each other count as one scan."""
    n, last = 0, None
    for t in sorted(ts):
        if last is None or t - last > gap_ms:
            n += 1
        last = t
    return n


def check(session: dict, profile: dict | None = None) -> list[tuple[str, str, str]]:
    """[(check, OK|CHECK|INFO, detail)]"""
    profile = profile or load_profile()
    out = []
    head = session["session"]
    pos_t = sorted(p["t_ms"] for p in session["positions"])
    all_t = [r["t_ms"] for k in ("positions", "wifi", "cell") for r in session[k]]
    dur_s = (max(all_t) - min(all_t)) / 1000 if all_t else 0
    out.append(("walk", "INFO", f"{head['mode']} {head['protocol']}, {dur_s:.0f} s, {len(session['positions'])} position fixes, "
                                f"device {head['device'].get('model')}"))

    # Wi-Fi connected rows: steady signal must still repeat (every 2 s) so each lands next to a position fix.
    con = [r for r in session["wifi"] if r["src"] == "connected"]
    if con:
        join = profile["staleness_ms"]["position_join"]
        joined = sum(any(abs(p - r["t_ms"]) <= join for p in pos_t) for r in con) if pos_t else 0
        gaps = _gaps_s([r["t_ms"] for r in con])
        worst = max(gaps) if gaps else 0
        nulls = sum(r["rssi"] is None for r in con)
        ok = joined / len(con) >= 0.8 and worst <= 5
        out.append(("wifi rows", "OK" if ok else "CHECK",
                    f"{len(con)} rows ({len(con) / max(dur_s, 1) * 60:.0f}/min), longest gap {worst:.1f} s, "
                    f"{joined}/{len(con)} within {join} ms of a position, {nulls} 'not connected'"))
    else:
        out.append(("wifi rows", "CHECK", "no connected-Wi-Fi rows: was the phone on the surveyed Wi-Fi?"))

    # Scan throttling: about 4 scans per 2 min when the developer toggle is on.
    scans = _scan_events([r["t_ms"] for r in session["wifi"] if r["src"] == "scan"])
    per2 = scans / max(dur_s, 1) * 120
    thr = head.get("scan_throttle_disabled")
    hint = ("looks throttled (about 4 per 2 min)" if per2 <= 4.5 else "more than the throttled budget")
    status = "INFO" if scans else "CHECK"
    out.append(("wifi scans", status, f"{scans} scans ({per2:.1f} per 2 min): {hint}; header scan_throttle_disabled={thr}"
                                      if scans else "no scan rows: location on and Precise? (scans need it)"))

    # S1 stops: dwells, the speed probe at each stop, and stops long enough to count as outage evidence.
    anchors = sorted(session["anchors"], key=lambda a: a["t_ms"])
    kinds = Counter(a["kind"] for a in anchors)
    dwells, start = [], None
    for a in anchors:
        if a["kind"] == "dwell_start":
            start = a["t_ms"]
        elif a["kind"] == "dwell_end" and start is not None:
            dwells.append((a["t_ms"] - start) / 1000)
            start = None
    need = profile["evidence"]["outage_dwell_s"]
    long_ = sum(d >= need for d in dwells)
    out.append(("stops (S1)", "INFO" if dwells or head["protocol"] != "S1" else "CHECK",
                f"{kinds.get('tap', 0)} taps, {len(dwells)} stops"
                + (f" (median {statistics.median(dwells):.0f} s), {long_} of {need} s or more: outage evidence needs "
                   f"{profile['evidence']['outage_min_sessions']} walks with such stops" if dwells else "")))
    probes = session["probes"]
    if dwells or probes:
        ok_p = [p for p in probes if p["ok"]]
        rtts = [p["rtt_med_ms"] for p in ok_p if p["rtt_med_ms"] is not None]
        status = "OK" if probes and len(probes) >= len(dwells) and ok_p else "CHECK"
        out.append(("speed probe", status,
                    f"{len(probes)} probes for {len(dwells)} stops, {len(ok_p)} answered"
                    + (f", median RTT {statistics.median(rtts):.0f} ms" if rtts else "")
                    + ("" if probes else ": laptop address set in Settings, and phone on the same Wi-Fi?")))

    # Cellular: one stream per SIM, NR reporting by mode ("NR not reported" is a phone limitation).
    serving = [r for r in session["cell"] if r["serving"]]
    if serving:
        for sub, rows in sorted({r["sub_id"]: [x for x in serving if x["sub_id"] == r["sub_id"]] for r in serving}.items()):
            modes = Counter(r["mode"] for r in rows)
            nr = sum(r["ss_rsrp"] is not None for r in rows)
            lte = sum(r["rsrp"] is not None for r in rows)
            op = rows[0]["operator"] or f"SIM {sub}"
            # an LTE-mode row should carry LTE RSRP; SS-RSRP alone there means the reader mixed up the cells
            mixed = sum(r["mode"] == "LTE" and r["rsrp"] is None and r["ss_rsrp"] is not None for r in rows)
            out.append((f"cell {op}", "OK" if (nr or lte) and not mixed else "CHECK",
                        f"{len(rows)} serving rows, modes {dict(modes)}, NR SS-RSRP on {nr}, LTE RSRP on {lte}"
                        + (", NR not reported (phone limitation)" if not nr and any(m.startswith("NR") for m in modes) else "")
                        + (f", {mixed} LTE-mode rows carry only SS-RSRP: check the cell reader" if mixed else "")))
    else:
        out.append(("cell", "CHECK", "no serving-cell rows: phone-state permission granted? SIMs active?"))

    _, gate = clean_session(session, profile)
    out.append(("quality gate", "INFO", json.dumps(gate)))
    return out


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("walks", nargs="*")
    ap.add_argument("--file")
    a = ap.parse_args()
    items = [(a.file, json.loads(Path(a.file).read_text(encoding="utf-8")))] if a.file else \
            [(w, json.loads((walks.folder(w) / "session.json").read_text(encoding="utf-8"))) for w in a.walks]
    if not items:
        ap.error("give walk ids or --file")
    for name, session in items:
        print(f"== {name}")
        for what, status, detail in check(session):
            print(f"  {status:<5} {what:<14} {detail}")


if __name__ == "__main__":
    main()
