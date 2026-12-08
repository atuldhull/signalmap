"""Pre-computed results bundle (doc 10 v4): the demo survives a dead laptop server.

The output folder opens in the dashboard like a walk (index.json + session files + plan picture + one results file
per target, the contracts/fixtures/ layout), and also holds, per target, the validation run, the full run record and
the PDF report, plus validation_table.md for the results slides (every number comes from the logged runs).

  .venv/Scripts/python -m tools.bundle --out ../experiments/bundle-final --walks <walk id> [<walk id> ...]
  .venv/Scripts/python -m tools.bundle --out ../experiments/bundle-final --sessions <id> ...   (ids in backend/data)
  .venv/Scripts/python -m tools.bundle --out ../experiments/bundle-mock --mock                (synthetic, for testing)

Decision rule applied: the map uses kriging/GP only if the validation run says it beats IDW (CI excludes 0).
"""
import argparse
import json
import shutil
from datetime import datetime, timezone
from pathlib import Path

from analysis import store, walks
from analysis.pipeline import code_version, run_analysis
from report.pdf import build_report
from smart.cv import result_field, validate


def targets_of(sessions: list[dict]) -> list[tuple[str, str]]:
    """One map per target, chosen the same way as the walk analysis (5G map only if the phones reported NR)."""
    out = []
    for s in sessions:
        for t in s["session"]["targets"]:
            if t["kind"] == "wifi":
                out.append((f"wifi:{t['ssid']}", "wifi_rssi"))
            elif t.get("operator"):
                metric = walks.cell_metric(sessions, t["operator"])
                if metric:
                    out.append((f"cell:{t['operator']}", metric))
    return list(dict.fromkeys(out))


def _ci(v) -> str:
    return f"[{v[0]:.2f}, {v[1]:.2f}]" if v else "n/a"


def validation_table(entries: list[tuple[str, str, dict]]) -> str:
    """Markdown tables straight from the validation runs (no hand-typed numbers)."""
    lines = ["# Validation: spatial cross-validation of the interpolation methods", "",
             f"Generated {datetime.now(timezone.utc):%Y-%m-%d %H:%M UTC} by `tools.bundle`, code `{code_version()}`. "
             "RMSE in dB on held-out spots; 95 % CIs from a spatial block bootstrap. A method is adopted over IDW only "
             "if its ΔRMSE CI is entirely below 0.", ""]
    for target, metric, val in entries:
        lines += [f"## {target} · {metric}", "", f"**Decision:** {val['decision']}", ""]
        if val.get("noise_floor_db") is not None:
            lines += [f"Repeat-measurement noise floor (median within-spot SD): {val['noise_floor_db']:.2f} dB.", ""]
        for sch in val["schemes"]:
            lines += [f"*{sch['scheme']}*: {sch['n_spots']} spots, {sch['n_tested']} held out, "
                      f"{sch['n_common']} scored by every method.", ""]
            if not sch["rows"]:
                lines += ["Not enough held-out spots for a comparison.", ""]
                continue
            lines += ["| Method | RMSE (dB) | 95 % CI | ΔRMSE vs IDW | 95 % CI | Beats IDW | Coverage | Within ±1 SD |",
                      "|---|---|---|---|---|---|---|---|"]
            for r in sch["rows"]:
                w = f"{r['within_1sd']:.0%} ({'honest' if r['sd_honest'] else 'off target'})" if "within_1sd" in r else "no SD"
                lines.append(f"| {r['algorithm']} | {r['rmse_db']:.2f} | {_ci(r['ci95'])} | {r['d_rmse_vs_idw']:+.2f} | "
                             f"{_ci(r['d_ci95'])} | {'yes' if r['beats_idw'] else 'no'} | {r['coverage']:.0%} | {w} |")
            lines.append("")
    return "\n".join(lines)


def load_walks(ids: list[str]) -> tuple[list[dict], list[Path]]:
    sessions, plans = [], []
    for wid in ids:
        d = walks.folder(wid)
        s = json.loads((d / "session.json").read_text(encoding="utf-8"))
        sessions.append(s)
        image = (s.get("floor") or {}).get("image")
        if image and (d / image).is_file():
            plans.append(d / image)
    return sessions, plans


def build(sessions: list[dict], out: Path, plans: list[Path] = (), n_boot: int | None = None,
          max_folds: int | None = None) -> list[dict]:
    out.mkdir(parents=True, exist_ok=True)
    session_files = []
    for i, s in enumerate(sessions, 1):
        name = "session.json" if len(sessions) == 1 else f"session_{i}.json"
        (out / name).write_text(json.dumps(s), encoding="utf-8")
        session_files.append(name)
    for p in plans:
        shutil.copyfile(p, out / p.name)

    summary, results, tables = [], [], []
    for target, metric in targets_of(sessions):
        tag = walks.slug(f"{target}_{metric}")
        try:
            val = validate(sessions, target, metric, n_boot=n_boot, max_folds=max_folds)
        except ValueError as e:
            print(f"skip {target} {metric}: {e}")
            continue
        algo = val["recommended_algorithm"] if val["recommended_algorithm"] in ("kriging", "gp") else "idw_wall"
        rec = run_analysis(sessions, target, metric, algo, validation=result_field(val, algo))
        (out / f"result_{tag}.json").write_text(json.dumps(rec["result"], indent=1), encoding="utf-8")
        (out / f"validation_{tag}.json").write_text(json.dumps(val, indent=1), encoding="utf-8")
        (out / f"run_{tag}.json").write_text(json.dumps(rec), encoding="utf-8")
        build_report(rec, out / f"report_{tag}.pdf", val, [])
        results.append(f"result_{tag}.json")
        tables.append((target, metric, val))
        zones = [f"{z['id']} {z['class']}" for z in rec["result"]["zones"]]
        summary.append({"target": target, "metric": metric, "algorithm": algo, "run_id": rec["run_id"],
                        "decision": val["decision"], "zones": zones, "code_version": rec["provenance"]["code_version"]})
        print(f"{target:<20} {metric:<11} {algo:<9} zones={zones}  | {val['decision']}")

    # The dashboard opens this folder like a walk: index.json lists the sessions and one results file per target.
    (out / "index.json").write_text(json.dumps({"sessions": session_files, "results": results}, indent=1), encoding="utf-8")
    (out / "summary.json").write_text(json.dumps(summary, indent=1), encoding="utf-8")
    (out / "validation_table.md").write_text(validation_table(tables), encoding="utf-8")
    return summary


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--out", required=True)
    g = ap.add_mutually_exclusive_group(required=True)
    g.add_argument("--mock", action="store_true")
    g.add_argument("--sessions", nargs="+")
    g.add_argument("--walks", nargs="+")
    ap.add_argument("--n-boot", type=int, default=None)
    ap.add_argument("--max-folds", type=int, default=None)
    a = ap.parse_args()

    plans: list[Path] = []
    if a.mock:
        from analysis.mock import make_all
        sessions = make_all(1)
    elif a.walks:
        sessions, plans = load_walks(a.walks)
    else:
        sessions = [store.load("sessions", sid) for sid in a.sessions]
    out = Path(a.out)
    build(sessions, out, plans, a.n_boot, a.max_folds)
    print(f"bundle in {out.resolve()}: open it in the dashboard (Open > files); slides use validation_table.md")


if __name__ == "__main__":
    main()
