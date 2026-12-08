"""tools.walkcheck reads a walk and says whether each part of the phone pipeline did its job."""
import json

from analysis.mock import make_all
from analysis.profiles import CONTRACTS
from tools.walkcheck import check


def _by_name(rows):
    return {what: (status, detail) for what, status, detail in rows}


def test_demo_walk():
    s = json.loads((CONTRACTS / "fixtures" / "session_demo.json").read_text(encoding="utf-8"))
    r = _by_name(check(s))
    assert r["wifi rows"][0] == "OK"
    assert r["wifi scans"][0] == "CHECK"                       # the demo has no scan rows
    assert "NR not reported (phone limitation)" in r["cell Airtel"][1]
    assert "NR not reported" not in r["cell Jio"][1]


def test_stop_and_go_walk_and_a_wifi_gap():
    s = make_all(1)[1]                                         # S1 walk: stops, probes, scans
    r = _by_name(check(s))
    assert r["speed probe"][0] == "OK" and "7 probes for 7 stops" in r["speed probe"][1]
    assert "2 of 30 s or more" in r["stops (S1)"][1]
    assert r["wifi scans"][0] == "INFO"
    s["wifi"] = [w for w in s["wifi"] if not (w["src"] == "connected" and 60_000 < w["t_ms"] < 80_000)]
    assert _by_name(check(s))["wifi rows"][0] == "CHECK"       # a 20 s hole in the Wi-Fi rows is flagged
