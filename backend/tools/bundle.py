"""Pre-computed results bundle (doc 10 v4): every target's results JSON, validation run and PDF report in one folder,
generated from the tagged code, so the demo survives a dead laptop server.

  .venv/Scripts/python -m tools.bundle --out ../experiments/bundle-mock --mock
  .venv/Scripts/python -m tools.bundle --out ../experiments/bundle-final --sessions <id> <id> ...   (ids in backend/data)

Decision rule applied: the default map uses kriging/GP only if the validation run says it beats IDW (CI excludes 0).
"""
import argparse
import json
from pathlib import Path

from analysis import store
from analysis.pipeline import run_analysis
from report.pdf import build_report
from smart.cv import result_field, validate


def targets_of(sessions: list[dict]) -> list[tuple[str, str]]:
    out = []
    for s in sessions:
        for t in s["session"]["targets"]:
            if t["kind"] == "wifi":
                out.append((f"wifi:{t['ssid']}", "wifi_rssi"))
            elif t.get("operator"):
                out += [(f"cell:{t['operator']}", "lte_rsrp"), (f"cell:{t['operator']}", "nr_ss_rsrp")]
    return list(dict.fromkeys(out))


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--out", required=True)
    g = ap.add_mutually_exclusive_group(required=True)
    g.add_argument("--mock", action="store_true")
    g.add_argument("--sessions", nargs="+")
    ap.add_argument("--n-boot", type=int, default=None)
    ap.add_argument("--max-folds", type=int, default=None)
    a = ap.parse_args()

    if a.mock:
        from analysis.mock import make_all
        sessions = make_all(1)
    else:
        sessions = [store.load("sessions", sid) for sid in a.sessions]
    out = Path(a.out)
    out.mkdir(parents=True, exist_ok=True)
    index = []
    for target, metric in targets_of(sessions):
        tag = f"{target.replace(':', '_')}_{metric}"
        try:
            val = validate(sessions, target, metric, n_boot=a.n_boot, max_folds=a.max_folds)
        except ValueError as e:
            print(f"skip {target} {metric}: {e}")
            continue
        algo = val["recommended_algorithm"] if val["recommended_algorithm"] in ("kriging", "gp") else "idw_wall"
        rec = run_analysis(sessions, target, metric, algo, validation=result_field(val, algo))
        (out / f"results_{tag}.json").write_text(json.dumps(rec["result"], indent=1), encoding="utf-8")
        (out / f"validation_{tag}.json").write_text(json.dumps(val, indent=1), encoding="utf-8")
        (out / f"run_{tag}.json").write_text(json.dumps(rec), encoding="utf-8")
        build_report(rec, out / f"report_{tag}.pdf", val, [])
        zones = [f"{z['id']} {z['class']}" for z in rec["result"]["zones"]]
        index.append({"target": target, "metric": metric, "algorithm": algo, "run_id": rec["run_id"],
                      "decision": val["decision"], "zones": zones, "code_version": rec["provenance"]["code_version"]})
        print(f"{target:<20} {metric:<11} {algo:<9} zones={zones}  | {val['decision']}")
    (out / "index.json").write_text(json.dumps(index, indent=1), encoding="utf-8")


if __name__ == "__main__":
    main()
