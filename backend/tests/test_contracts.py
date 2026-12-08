"""Contract checks: session fixtures (the team's and B's) validate against the schema; profiles has what the engine needs."""
import json
from pathlib import Path

import pytest
from fastapi.testclient import TestClient
from jsonschema import Draft202012Validator

from analysis.pipeline import run_analysis
from api.main import app

CONTRACTS = Path(__file__).resolve().parents[2] / "contracts"
SESSIONS = [CONTRACTS / "fixtures" / "session_demo.json",
            Path(__file__).parent / "data" / "session_a_s2_walk.json",
            Path(__file__).parent / "data" / "session_b_s1_dwells.json"]


def load(p: Path):
    return json.loads(p.read_text(encoding="utf-8"))


def validator(name: str) -> Draft202012Validator:
    schema = load(CONTRACTS / name)
    Draft202012Validator.check_schema(schema)
    return Draft202012Validator(schema)


@pytest.mark.parametrize("path", SESSIONS, ids=lambda p: p.name)
def test_session_fixture_valid(path):
    errors = list(validator("session_v1.schema.json").iter_errors(load(path)))
    assert not errors, [f"{list(e.path)}: {e.message}" for e in errors[:5]]


@pytest.mark.parametrize("path", SESSIONS, ids=lambda p: p.name)
def test_session_fixture_invariants(path):
    s = load(path)
    for table in ("anchors", "positions", "wifi", "cell", "service", "probes"):
        ts = [r["t_ms"] for r in s[table]]
        assert all(t >= 0 for t in ts)
    for r in s["wifi"]:
        assert r["rssi"] != 0                           # missing = null, never 0
        assert r["bssid_h"] is None or ":" not in r["bssid_h"]   # no raw BSSIDs
    for r in s["cell"]:
        for k in ("rsrp", "rsrq", "sinr", "ss_rsrp", "ss_rsrq", "ss_sinr"):
            assert r[k] != 0


def test_team_demo_session_runs_through_the_pipeline():
    s = load(SESSIONS[0])
    for target, metric in (("wifi:Hostel-Net", "wifi_rssi"), ("cell:Jio", "nr_ss_rsrp")):
        res = run_analysis([s], target, metric)["result"]
        assert not list(validator("results_v1.schema.json").iter_errors(res))
        assert res["cells"] and all(c["value"] is None for c in res["cells"] if c["class"] == "INSUFFICIENT" and "not surveyed" in c["reason"])


def test_profiles_has_required_keys():
    p = load(CONTRACTS / "profiles_v1.json")
    for k in ("wifi_rssi", "lte_rsrp", "nr_ss_rsrp", "evidence", "wifi_quality", "perf", "grid",
              "severity_db", "visit_spot", "staleness_ms", "ranges", "position", "smart", "validation", "compare"):
        assert k in p, k
    for m in ("wifi_rssi", "lte_rsrp", "nr_ss_rsrp"):   # separate blocks, ordered strongest -> weakest
        t = p[m]
        assert t["excellent"] > t["good"] > t["fair"]


def test_health():
    r = TestClient(app).get("/health")
    assert r.status_code == 200 and r.json()["status"] == "ok"
