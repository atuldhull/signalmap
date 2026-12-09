"""Spatial CV, comparison, device offset, report and the HTTP API end to end (on a temporary data folder)."""
import copy

import pytest
from fastapi.testclient import TestClient

from analysis import store
from api.main import app
from smart.compare import compare_runs
from smart.cv import validate
from smart.offset import device_offset
from analysis.pipeline import run_analysis


def test_spatial_cv_table_and_decision_rule(mock_sessions):
    v = validate(mock_sessions, "cell:Jio", "nr_ss_rsrp", n_boot=100, max_folds=15)
    sc = v["schemes"][0]
    assert sc["scheme"].startswith("buffered_LOO") and sc["n_tested"] == 15
    algos = {r["algorithm"]: r for r in sc["rows"]}
    assert set(algos) == {"idw", "idw_wall", "kriging", "gp", "nn"}   # nn: baseline, never adopted
    for r in sc["rows"]:
        assert r["ci95"][0] <= r["rmse_db"] <= r["ci95"][1]
        assert r["beats_idw"] == (r["algorithm"] != "idw" and r["d_ci95"][1] < 0)
    assert v["decision"] and v["recommended_algorithm"] in algos
    assert any(s["scheme"] == "leave_room_out" for s in v["schemes"])


def test_compare_runs(mock_sessions):
    a = run_analysis(mock_sessions[:2], "cell:Airtel", "lte_rsrp")
    b = run_analysis(mock_sessions[2:], "cell:Airtel", "lte_rsrp")
    c = compare_runs(a, b)
    assert sum(c["summary"].values()) == len(c["cells"]) and c["summary"]["unchanged"] > 0
    nr = run_analysis(mock_sessions, "cell:Jio", "nr_ss_rsrp")
    with pytest.raises(ValueError):
        compare_runs(a, nr)              # LTE RSRP vs NR SS-RSRP: never on one scale


def test_device_offset_side_by_side(mock_sessions):
    ref = mock_sessions[1]
    other = copy.deepcopy(ref)
    other["session"]["session_id"] = "mock-other-phone"
    other["session"]["device"]["model"] = "Redmi Note 13"
    for r in other["wifi"]:
        if r["rssi"] is not None:
            r["rssi"] -= 4
    o = device_offset(ref, other, "wifi:Lab-Net", "wifi_rssi")
    assert o["n_pairs"] >= 3 and o["offset_db"] == -4


def test_api_end_to_end(fixture_sessions, mock_sessions):
    c = TestClient(app)
    assert c.get("/health").json()["status"] == "ok"
    assert c.get("/ping").json() == {"ok": True}
    for s in mock_sessions:
        r = c.post("/ingest", json=s)
        assert r.status_code == 200, r.text
    assert c.post("/ingest", json=mock_sessions[0]).json()["replaced"] is True
    bad = copy.deepcopy(fixture_sessions[0])
    bad["wifi"][0]["rssi"] = "strong"
    assert c.post("/ingest", json=bad).status_code == 422
    assert len(c.get("/sessions").json()) == 4

    ids = [s["session"]["session_id"] for s in mock_sessions]
    r = c.post("/analysis/run", json={"session_ids": ids, "target": "cell:Airtel", "metric": "lte_rsrp"})
    assert r.status_code == 200, r.text
    run_id = r.json()["run_id"]
    assert c.get(f"/runs/{run_id}/grid").json()["cells"]
    assert {z["class"] for z in c.get(f"/runs/{run_id}/zones").json()} >= {"OUTAGE", "POOR_QUALITY"}
    assert c.post("/analysis/run", json={"session_ids": ids, "target": "wifi:Lab-Net", "metric": "lte_rsrp"}).status_code == 422

    v = c.post("/analysis/validate", json={"session_ids": ids, "target": "cell:Airtel", "metric": "lte_rsrp", "n_boot": 50})
    assert v.status_code == 200, v.text
    r2 = c.post("/analysis/run", json={"session_ids": ids, "target": "cell:Airtel", "metric": "lte_rsrp"}).json()
    assert r2["validation"]["rmse_db"] is not None          # filled from the logged validation run
    assert c.post("/compare", json={"run_a": run_id, "run_b": r2["run_id"]}).json()["summary"]["unchanged"] > 0

    pdf = c.get(f"/report/{r2['run_id']}")
    assert pdf.status_code == 200 and pdf.content[:4] == b"%PDF"
    assert c.get("/runs/does-not-exist/grid").status_code == 404


def test_walk_api_for_the_dashboard():
    """web/SERVER_API.md: multipart upload -> walk folder -> analysis of every target -> files the dashboard opens."""
    import json
    from analysis.profiles import CONTRACTS
    c = TestClient(app)
    assert c.get("/health").json()["ok"] is True
    session = (CONTRACTS / "fixtures" / "session_demo.json").read_bytes()
    plan = bytes([0x89]) + b"PNG" + bytes([13, 10, 26, 10]) + bytes(range(256)) * 4            # binary with CR/LF inside must survive
    image = json.loads(session)["floor"]["image"]
    r = c.post("/ingest", files={"session": ("session.json", session, "application/json"), "plan": (image, plan, "image/png")})
    assert r.status_code == 200, r.text
    wid = r.json()["id"]
    assert [w["id"] for w in c.get("/walks").json()] == [wid]
    assert c.get(f"/walks/{wid}/index.json").json() == {"sessions": ["session.json"], "results": []}
    assert c.get(f"/walks/{wid}/{image}").content == plan

    r = c.post("/analysis/run", json={"walk_id": wid})
    assert r.status_code == 200, r.text
    names = r.json()["results"]
    assert c.get(f"/walks/{wid}/index.json").json()["results"] == names
    got = {c.get(f"/walks/{wid}/{n}").json()["target"]: c.get(f"/walks/{wid}/{n}").json() for n in names}
    assert set(got) == {"wifi:Hostel-Net", "cell:Jio", "cell:Airtel"}
    assert all(res["cells"] for res in got.values())
    # Reasons are phrases: the dashboard appends its own full stop (no "..").
    assert not [t for res in got.values() for t in [c["reason"] for c in res["cells"]] + [z["reason"] for z in res["zones"]]
                if t.rstrip().endswith(".")]
    w = c.get("/walks").json()[0]
    assert set(w["targets"]) == set(got) and w["floor_id"] and w["started_ms"] > 0 and w["duration_s"] > 0

    # Same session again replaces the walk and drops its old analysis.
    assert c.post("/ingest", files={"session": ("session.json", session, "application/json")}).json()["id"] == wid
    assert c.get(f"/walks/{wid}/index.json").json()["results"] == []
    assert c.get("/walks/../index.json").status_code == 404
    assert c.get(f"/walks/{wid}/%2e%2e").status_code == 404          # encoded: reaches the route as ".."
    assert c.post("/analysis/run", json={"walk_id": "nope"}).status_code == 404
    bad = c.post("/ingest", files={"plan": (image, plan, "image/png")})
    assert bad.status_code == 422 and "session" in bad.json()["error"]

    # Live readings: newest per device; junk values become null.
    assert c.post("/live", json={"device": "Pixel", "t_ms": 1, "wifi": {"ssid": "Hostel-Net", "rssi": -58},
                                 "cells": [{"operator": "Jio", "mode": "5G SA", "dbm": 5, "note": ""}]}).json() == {"ok": True}
    dev = c.get("/live").json()["devices"][0]
    assert dev["device"] == "Pixel" and dev["wifi"]["rssi"] == -58 and dev["cells"][0]["dbm"] is None

    # The dashboard itself and the profile it reads.
    assert c.get("/web/").status_code == 200
    assert c.get("/contracts/profiles_v1.json").json()["version"]


def test_one_address_opens_the_site():
    c = TestClient(app)
    for old in ("/", "/web/", "/web/index.html"):
        r = c.get(old, follow_redirects=False)
        assert r.status_code == 307 and r.headers["location"] == "/web/site/", old
    assert c.get("/web/house.html").status_code == 200        # still served: the site's 3D tab embeds it
