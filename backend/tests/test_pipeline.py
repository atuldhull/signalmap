"""Pipeline on the contract fixtures, the mock data (synthetic truth) and a wall-leak case."""
import copy
import json

import numpy as np
import pytest
from jsonschema import Draft202012Validator
from shapely.geometry import Polygon, box

from analysis import mock
from analysis.pipeline import run_analysis
from analysis.profiles import CONTRACTS, load_profile

RESULTS = Draft202012Validator(json.loads((CONTRACTS / "results_v1.schema.json").read_text(encoding="utf-8")))
P = load_profile()


def cells_in(res, b):
    h = res["cell_m"] / 2      # cells report their top-left corner; test the centre
    return [c for c in res["cells"] if b[0] < c["x"] + h < b[2] and b[1] < c["y"] + h < b[3]]


def test_fixture_run_is_contract_valid(fixture_sessions):
    rec = run_analysis(fixture_sessions, "cell:Airtel", "lte_rsrp")
    res = rec["result"]
    assert not list(RESULTS.iter_errors(res))
    # Unvisited room R201 -> INSUFFICIENT, no colour.
    r201 = cells_in(res, (0, 0, 10, 12))
    assert r201 and all(c["class"] == "INSUFFICIENT" and c["value"] is None for c in r201)
    # Airtel was out of service in one session only: never OUTAGE.
    assert not any(c["class"] == "OUTAGE" for c in res["cells"])
    assert any("needs 2 sessions" in c["reason"] for c in res["cells"])


def test_every_zone_has_the_six_fields(fixture_sessions):
    res = run_analysis(fixture_sessions, "wifi:Hostel-Net", "wifi_rssi")["result"]
    for z in res["zones"]:
        assert z["class"] and z["n_spots"] >= 3 and len(z["period"]) == 2 and z["reason"]
        assert "severity" in z and "confidence" in z


def test_nr_not_reported_is_labelled_not_a_gap(fixture_sessions):
    res = run_analysis(fixture_sessions, "cell:Airtel", "nr_ss_rsrp")["result"]
    assert all(c["class"] == "INSUFFICIENT" for c in res["cells"])
    assert any("phone limitation" in c["reason"] for c in res["cells"])


def test_no_colour_through_walls():
    """A closed room next to a measured corridor: wall-aware runs leave it uncoloured; plain IDW would leak."""
    s = copy.deepcopy(mock.make_all(3)[0])
    s["floor"]["walls"] = [[[0, 12], [40, 12]]]          # no doors at all into the north half
    s["floor"]["rooms"] = []
    s["positions"] = [p for p in s["positions"] if p["y_m"] <= 11]
    res = run_analysis([s], "wifi:Lab-Net", "wifi_rssi", "idw_wall")["result"]
    north = cells_in(res, (0, 12, 40, 20))
    assert north and all(c["value"] is None and c["class"] == "INSUFFICIENT" for c in north)
    leak = run_analysis([s], "wifi:Lab-Net", "wifi_rssi", "idw")["result"]
    assert any(c["value"] is not None for c in cells_in(leak, (0, 12, 40, 20)))


@pytest.mark.parametrize("target,metric", list(mock.PLANTED))
def test_synthetic_truth_planted_problems_are_found(mock_sessions, target, metric):
    res = run_analysis(mock_sessions, target, metric)["result"]
    assert not list(RESULTS.iter_errors(res))
    for cls, b in mock.PLANTED[(target, metric)]:
        hit = [z for z in res["zones"] if z["class"] == cls and Polygon(z["polygon"]).intersects(box(*b))]
        assert hit, f"planted {cls} in {b} not found; zones: {[(z['class'], z['polygon']) for z in res['zones']]}"
    # Room S1 was never visited.
    s1 = cells_in(res, mock.ROOMS["S1"])
    assert s1 and all(c["class"] == "INSUFFICIENT" and c["value"] is None for c in s1)


def test_synthetic_truth_no_false_weak_or_outage(mock_sessions):
    """Precision: every WEAK cell is truly weak (within the borderline margin); OUTAGE only where planted."""
    truth = {"wifi_rssi": mock.wifi_mean, "nr_ss_rsrp": mock.jio_mean, "lte_rsrp": mock.airtel_mean}
    for target, metric in mock.PLANTED:
        res = run_analysis(mock_sessions, target, metric)["result"]
        thr = P[metric]["fair"]
        for c in res["cells"]:
            if c["class"] == "WEAK":
                assert truth[metric](c["x"] + 1, c["y"] + 1) < thr + P["evidence"]["borderline_db"], (target, c)
            if c["class"] == "OUTAGE":
                assert target == "cell:Airtel" and mock.in_box(c["x"] + 1, c["y"] + 1, (32, -2, 42, 8)), c


def test_smart_algorithms_give_sd_and_p_weak(mock_sessions):
    for algo in ("kriging", "gp"):
        res = run_analysis(mock_sessions, "cell:Jio", "nr_ss_rsrp", algo)["result"]
        assert not list(RESULTS.iter_errors(res))
        valued = [c for c in res["cells"] if c["value"] is not None]
        assert valued and all(c["sd"] is not None and 0 <= c["p_weak"] <= 1 for c in valued)
        s3 = [c for c in cells_in(res, mock.ROOMS["S3"]) if c["p_weak"] is not None]
        assert np.mean([c["p_weak"] for c in s3]) > 0.8
