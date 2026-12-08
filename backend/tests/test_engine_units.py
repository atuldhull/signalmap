"""Unit tests: Wilson bound, wall crossings, grid, IDW and the 5-class rules on hand-built visit-spots."""
from datetime import datetime, timezone

import numpy as np
import pytest

from analysis.classify import classify
from analysis.geometry import Floor, make_grid, wall_crossings
from analysis.interp import idw
from analysis.profiles import load_profile
from analysis.spots import Spot, parse_target
from analysis.stats import wilson_lb

P = load_profile()
T0 = datetime(2026, 12, 9, tzinfo=timezone.utc)


def spot(i, value=None, session="s1", model="Pixel 8", dwell_s=10, out=None, n=5, q=None, probes=None, cochannel=None):
    s = Spot(f"{session}#{i}", session, model, float(i), 0.0, 0.5, 0, int(dwell_s * 1000), T0, dwell_s >= 10,
             values=[float(value)] * n if value is not None else [], q=q or {}, out_frac=out, probes=probes or [],
             cochannel=cochannel)
    return s


def test_wilson_matches_doc_examples():
    assert wilson_lb(4, 4) == pytest.approx(0.51, abs=0.005)      # 4 unanimous spots -> just above 0.5
    assert wilson_lb(3, 3) < 0.5                                   # 3 spots can never reach WEAK
    assert 0.48 < wilson_lb(8, 10) < 0.5                           # doc 04 §E.4: [0.49, 0.94]
    assert wilson_lb(9, 9) >= 0.7 > wilson_lb(8, 8)
    assert wilson_lb(0, 0) == 0


def test_wall_crossings_counts_proper_intersections_only():
    walls = np.array([[10, 0, 10, 10], [20, 0, 20, 10]], float)
    a = np.array([[5, 5]], float)
    b = np.array([[15, 5], [25, 5], [8, 5], [10, 12]], float)
    assert wall_crossings(a, b, walls).tolist() == [[1, 2, 0, 0]]


def test_grid_centres_are_cell_centres_inside_mask():
    f = Floor.from_session({"floor_id": "f", "accessible_area": [[0, 0], [10, 0], [10, 4], [0, 4]], "walls": [], "rooms": []})
    g = make_grid(f, np.zeros((0, 2)), 2.0, 6.0)
    assert g.xs.tolist() == [1, 3, 5, 7, 9] and g.ys.tolist() == [1, 3] and g.inside.all()


def test_idw_exact_at_samples_radius_and_wall_penalty():
    xy = np.array([[0, 0], [4, 0]], float)
    z = np.array([-60.0, -80.0])
    mu, _ = idw(xy, z, np.array([[0, 0], [2, 0], [50, 0]], float), p=2, k=8, R=6)
    assert mu[0] == -60 and mu[1] == pytest.approx(-70) and np.isnan(mu[2])
    walls = np.array([[3, -5, 3, 5]], float)
    mu_w, _ = idw(xy, z, np.array([[2, 0]], float), p=2, k=8, R=6, walls=walls, gamma=0.3)
    assert mu_w[0] > -70          # the sample behind the wall counts less


def test_never_mix_wifi_and_cellular():
    with pytest.raises(ValueError):
        parse_target("wifi:Lab", "lte_rsrp")
    with pytest.raises(ValueError):
        parse_target("cell:Jio", "wifi_rssi")


def test_gate_two_spots_is_insufficient():
    c = classify([spot(0, -120), spot(1, -120)], "lte_rsrp", P)
    assert c["class"] == "INSUFFICIENT" and "Only 2" in c["reason"]


def test_weak_needs_four_unanimous_spots():
    assert classify([spot(i, -120) for i in range(3)], "lte_rsrp", P)["class"] == "OK"   # LB 0.44: at risk only
    c = classify([spot(i, -116) for i in range(4)], "lte_rsrp", P)
    assert c["class"] == "WEAK" and c["severity"] == "moderate" and c["confidence"] == "LOW"
    assert "Provisional" in c["reason"]


def test_weak_confidence_levels():
    two = [spot(i, -125, session=f"s{i % 2}") for i in range(4)]
    assert classify(two, "lte_rsrp", P)["confidence"] == "MEDIUM"
    many = [spot(i, -125, session=f"s{i % 2}", model=f"m{i % 2}") for i in range(9)]
    c = classify(many, "lte_rsrp", P)
    assert c["confidence"] == "HIGH" and c["severity"] == "severe"


def test_outage_needs_two_sessions_and_long_dwells():
    one_session = [spot(i, None, dwell_s=35, out=1.0) for i in range(4)]
    c = classify(one_session, "lte_rsrp", P)
    assert c["class"] != "OUTAGE" and "needs 2 sessions" in c["reason"]
    two = [spot(i, None, session=f"s{i % 2}", dwell_s=35, out=1.0) for i in range(4)]
    c = classify(two, "lte_rsrp", P)
    assert c["class"] == "OUTAGE" and c["severity"] == "severe"
    short = [spot(i, None, session=f"s{i % 2}", dwell_s=8, out=1.0) for i in range(4)]
    assert classify(short, "lte_rsrp", P)["class"] != "OUTAGE"


def test_poor_quality_cellular_and_wifi():
    cell = [spot(i, -95, q={"sinr": [-5] * 5, "rsrq": [-10] * 5}, session=f"s{i % 2}") for i in range(4)]
    c = classify(cell, "lte_rsrp", P)
    assert c["class"] == "POOR_QUALITY" and "SINR" in c["reason"] and c["severity"] == "moderate"
    wifi = [spot(i, -60, cochannel=4) for i in range(4)]
    c = classify(wifi, "wifi_rssi", P)
    assert c["class"] == "POOR_QUALITY" and "suspected" in c["reason"] and c["severity"] is None


def test_perf_suspect_needs_two_spots_and_two_runs():
    slow = {"t_ms": 0, "n": 5, "ok": 5, "rtt_med_ms": 400, "jitter_ms": 10}
    fast = {**slow, "rtt_med_ms": 40}
    c = classify([spot(0, -60, probes=[slow]), spot(1, -60, probes=[slow]), spot(2, -60)], "wifi_rssi", P)
    assert c["class"] == "PERF_SUSPECT" and "cause not determined" in c["reason"]
    c = classify([spot(0, -60, probes=[slow]), spot(1, -60, probes=[fast]), spot(2, -60)], "wifi_rssi", P)
    assert c["class"] == "OK"


def test_ok_borderline_and_nr_not_reported():
    c = classify([spot(i, -108) for i in range(3)], "lte_rsrp", P)
    assert c["class"] == "OK" and "Borderline" in c["reason"]
    c = classify([spot(i, None, out=0.0) for i in range(3)], "nr_ss_rsrp", P, {"nr_not_reported": True})
    assert c["class"] == "INSUFFICIENT" and "phone limitation" in c["reason"]
