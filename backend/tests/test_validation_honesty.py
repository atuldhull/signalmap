"""Pitch-deck pass criteria on the team demo floor: every method with an SD keeps +-1 SD honest (60-75 % of held-out
spots inside), and the nearest-neighbour baseline is in the table."""
import json
from pathlib import Path

import pytest

from smart.cv import validate

DEMO = Path(__file__).resolve().parents[2] / "contracts" / "fixtures" / "session_demo.json"


@pytest.mark.parametrize("target,metric", [("wifi:Hostel-Net", "wifi_rssi"), ("cell:Jio", "nr_ss_rsrp"),
                                           ("cell:Airtel", "lte_rsrp")])
def test_uncertainty_is_honest_and_nn_baseline_present(target, metric):
    rec = validate([json.loads(DEMO.read_text(encoding="utf-8"))], target, metric, n_boot=50)
    rows = {r["algorithm"]: r for r in rec["schemes"][0]["rows"]}
    assert "nn" in rows and "within_1sd" not in rows["idw"]
    for a in ("kriging", "gp"):
        assert rows[a]["sd_honest"], (a, rows[a]["within_1sd"])
    assert "within +-1 SD" in rec["decision"]
