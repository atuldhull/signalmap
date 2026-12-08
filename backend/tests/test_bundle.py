"""The fallback bundle opens in the dashboard like a walk and carries generated validation tables for the slides."""
import json

from analysis.profiles import CONTRACTS
from tools.bundle import build


def test_bundle_is_a_dashboard_folder(tmp_path):
    session = json.loads((CONTRACTS / "fixtures" / "session_demo.json").read_text(encoding="utf-8"))
    plan = CONTRACTS / "fixtures" / session["floor"]["image"]
    out = tmp_path / "bundle"
    summary = build([session], out, [plan], n_boot=20, max_folds=10)

    idx = json.loads((out / "index.json").read_text(encoding="utf-8"))
    assert idx["sessions"] == ["session.json"]
    results = [json.loads((out / r).read_text(encoding="utf-8")) for r in idx["results"]]
    assert {r["target"] for r in results} == {"wifi:Hostel-Net", "cell:Jio", "cell:Airtel"}   # one map per target
    assert {r["target"]: r["metric"] for r in results}["cell:Airtel"] == "lte_rsrp"           # NSA, NR not reported
    assert (out / plan.name).read_bytes() == plan.read_bytes()

    table = (out / "validation_table.md").read_text(encoding="utf-8")
    assert table.count("**Decision:**") == 3 and "| Method | RMSE (dB)" in table
    assert len(summary) == 3 and all((out / f).exists() for f in idx["results"])
    assert len(list(out.glob("report_*.pdf"))) == 3
