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
    assert set(algos) == {"idw", "idw_wall", "kriging", "gp"}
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

    # Dashboard feed (same layout as contracts/fixtures/): newest run per target + the sessions it used.
    idx = c.get("/dashboard/index.json").json()
    assert idx["results"] == [f"runs/{r2['run_id']}.json"]
    assert sorted(idx["sessions"]) == sorted(f"sessions/{s}.json" for s in ids)
    res = c.get("/dashboard/" + idx["results"][0]).json()
    assert res["target"] == "cell:Airtel" and res["cells"] and "polygon" in res["zones"][0]
    floor = c.get("/dashboard/" + idx["sessions"][0]).json()["floor"]
    assert floor["calibration"]["affine"]
    assert c.get("/dashboard/" + floor["image"]).status_code == 404          # plan not copied to data/floors yet
    (store.data_dir() / "floors").mkdir(parents=True, exist_ok=True)
    (store.data_dir() / "floors" / floor["image"]).write_bytes(b"\x89PNG\r\n\x1a\n")
    assert c.get("/dashboard/" + floor["image"]).content.startswith(b"\x89PNG")
    assert c.get("/dashboard/..").status_code == 404
