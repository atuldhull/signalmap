"""PDF report (doc 10, B3): map, zones, validation table, device offset, limitations.
Numbers come only from logged records (run, validation run, offset records) - nothing is typed by hand."""
import textwrap

import matplotlib

matplotlib.use("Agg")
import matplotlib.pyplot as plt  # noqa: E402
import numpy as np  # noqa: E402
from matplotlib.backends.backend_pdf import PdfPages  # noqa: E402
from matplotlib.colors import BoundaryNorm, ListedColormap  # noqa: E402
from matplotlib.patches import Patch, Polygon, Rectangle  # noqa: E402

from analysis.profiles import load_profile, thresholds  # noqa: E402

# Okabe-Ito (colour-blind safe). Grey hatch = INSUFFICIENT ("we refuse to guess").
CLASS_COLOURS = {"OUTAGE": "#D55E00", "WEAK": "#E69F00", "POOR_QUALITY": "#CC79A7", "PERF_SUSPECT": "#56B4E9",
                 "OK": "#009E73", "INSUFFICIENT": "#DDDDDD"}

LIMITATIONS = [
    "Wi-Fi SNR cannot be measured on Android (no noise floor); Wi-Fi POOR_QUALITY is inferred from co-channel APs and link rate.",
    "NR metrics are hidden on many phones in NSA mode; 'NR not reported' is a phone limitation, not a coverage gap.",
    "Wi-Fi scans are throttled to 4 per 2 min in the foreground; the connected-AP RSSI (about every 3 s) is the primary signal.",
    "Indoor positions come from manual taps with straight-line interpolation; uncertainty grows away from each tap.",
    "PERF_SUSPECT means probes to the laptop were slow; the cause (congestion, backhaul, server) is not determined.",
    "Device offsets are reported, not applied; raw values are never modified.",
    "Thresholds are profile v1 (TRAI 2026 for cellular, Cisco/Mist for Wi-Fi); TRAI bands are defined for outdoor busy hour.",
]


def _value_cmap(metric: str, profile: dict):
    t = thresholds(metric, profile)
    if metric == "wifi_rssi":
        bounds = [-100, t["unusable"], t["fair"], t["good"], t["excellent"], -20]
        names = ["< %d" % t["unusable"], "%d..%d" % (t["unusable"], t["fair"]), "%d..%d" % (t["fair"], t["good"]),
                 "%d..%d" % (t["good"], t["excellent"]), ">= %d" % t["excellent"]]
    else:
        bounds = [-150, t["fair"], t["good"], t["excellent"], -30]
        names = ["Limited/No < %d" % t["fair"], "Fair %d..%d" % (t["fair"], t["good"]),
                 "Good %d..%d" % (t["good"], t["excellent"]), "Excellent >= %d" % t["excellent"]]
    colours = plt.get_cmap("cividis")(np.linspace(0.05, 0.95, len(names)))
    return ListedColormap(colours), BoundaryNorm(bounds, len(names)), names


def _draw_floor(ax, run):
    fl = run.get("floor") or {}
    if fl.get("accessible"):
        ax.add_patch(Polygon(fl["accessible"], closed=True, fill=False, ec="black", lw=1))
    for x1, y1, x2, y2 in fl.get("walls", []):
        ax.plot([x1, x2], [y1, y2], color="black", lw=2.2, solid_capstyle="butt")
    for rid, pts in fl.get("rooms", []):
        xs, ys = zip(*pts)
        ax.text(np.mean(xs[:-1]), np.mean(ys[:-1]), rid, ha="center", va="center", fontsize=7, color="#555555")


def _map(ax, run, mode: str, profile: dict):
    res = run["result"]
    h = res["cell_m"] / 2
    cmap, norm, names = _value_cmap(res["metric"], profile)
    for c in res["cells"]:
        if mode == "value":
            if c["value"] is None:
                ax.add_patch(Rectangle((c["x"], c["y"]), 2 * h, 2 * h, fc="#EEEEEE", ec="#BBBBBB", hatch="///", lw=0))
            else:
                ax.add_patch(Rectangle((c["x"], c["y"]), 2 * h, 2 * h, fc=cmap(norm(c["value"])), lw=0))
        else:
            hatch = "///" if c["class"] == "INSUFFICIENT" else None
            ax.add_patch(Rectangle((c["x"], c["y"]), 2 * h, 2 * h, fc=CLASS_COLOURS[c["class"]],
                                   ec="#BBBBBB" if hatch else None, hatch=hatch, lw=0))
    _draw_floor(ax, run)
    for z in res["zones"]:
        ax.add_patch(Polygon(z["polygon"], closed=True, fill=False, ec="black", lw=1.5, ls="--"))
        xs, ys = zip(*z["polygon"])
        ax.text(np.mean(xs), np.mean(ys), z["id"], ha="center", va="center", fontsize=8, weight="bold")
    if mode == "value":
        sp = [s for s in run.get("spots", []) if s["median"] is not None]
        ax.scatter([s["x"] for s in sp], [s["y"] for s in sp], s=4, c="black", alpha=0.5, label="visit-spots")
        handles = [Patch(fc=cmap(i / (len(names) - 1) * 0.999), label=n) for i, n in enumerate(names)]
        handles.append(Patch(fc="#EEEEEE", ec="#BBBBBB", hatch="///", label="no data"))
    else:
        handles = [Patch(fc=v, hatch="///" if k == "INSUFFICIENT" else None, label=k) for k, v in CLASS_COLOURS.items()]
    ax.legend(handles=handles, loc="upper left", bbox_to_anchor=(1.01, 1), fontsize=7, frameon=False)
    ax.set_aspect("equal")
    ax.autoscale_view()
    if "origin" not in res:      # indoor: floor metres follow the image, y grows downwards
        ax.invert_yaxis()
    ax.set_xlabel("x (m)")
    ax.set_ylabel("y (m)")


def _text_page(pdf, title, lines, size=8):
    fig = plt.figure(figsize=(8.27, 11.69))
    fig.text(0.06, 0.96, title, fontsize=13, weight="bold", va="top")
    y = 0.92
    for line in lines:
        wrapped = textwrap.wrap(line, 120) or [""]
        for w in wrapped:
            fig.text(0.06, y, w, fontsize=size, family="monospace" if line.startswith("|") else None, va="top")
            y -= 0.016
        if y < 0.05:
            pdf.savefig(fig)
            plt.close(fig)
            fig = plt.figure(figsize=(8.27, 11.69))
            y = 0.95
    pdf.savefig(fig)
    plt.close(fig)


def validation_lines(val: dict | None) -> list[str]:
    if not val:
        return ["Spatial cross-validation: not run for these sessions (POST /analysis/validate)."]
    out = [f"Validation run {val['validation_id']} (code {val['code_version']}, {val['created_utc'][:19]}Z), "
           f"{val['params']['n_boot']} block-bootstrap replicates, block {val['params']['block_m']} m, seed {val['params']['seed']}.",
           f"Within-spot noise floor (median SD): {val['noise_floor_db']} dB - no interpolator can beat this.", ""]
    for sc in val["schemes"]:
        out.append(f"Scheme: {sc['scheme']} ({sc['n_common']} held-out spots predicted by every method)")
        out.append("| method    | RMSE dB | 95% CI         | MAE  | bias  | dRMSE vs IDW [95% CI]   | beats IDW | within 1 SD |")
        for r in sc["rows"]:
            w = f"{r['within_1sd']:.0%}" if "within_1sd" in r else "-"
            out.append(f"| {r['algorithm']:<9} | {r['rmse_db']:>7} | {str(r['ci95']):<14} | {r['mae_db']:>4} | {r['bias_db']:>5} "
                       f"| {r['d_rmse_vs_idw']:>5} {str(r['d_ci95']):<17} | {'yes' if r['beats_idw'] else 'no':<9} | {w:>11} |")
        out.append("")
    out.append("Decision rule: adopt kriging/GP only if its dRMSE CI versus IDW excludes 0. " + val["decision"])
    return out


def offset_lines(offsets: list[dict]) -> list[str]:
    if not offsets:
        return ["Device offset: not measured (2 phones side by side at 3 spots, 2 min each; POST /analysis/device_offset)."]
    out = ["| reference      | other          | metric      | pairs | offset dB | slope |"]
    for o in offsets:
        out.append(f"| {o['ref_model'][:14]:<14} | {o['other_model'][:14]:<14} | {o['metric']:<11} | {o['n_pairs']:>5} "
                   f"| {str(o['offset_db']):>9} | {str(o['slope']):>5} |")
    return out


def build_report(run: dict, out_path, validation: dict | None = None, offsets: list[dict] | None = None,
                 profile: dict | None = None):
    profile = profile or load_profile()
    res, prov = run["result"], run["provenance"]
    with PdfPages(out_path) as pdf:
        fig, axes = plt.subplots(2, 1, figsize=(8.27, 11.69))
        fig.suptitle(f"SignalMap coverage report - {res['target']} ({prov['metric_label']})", fontsize=13, weight="bold")
        fig.text(0.06, 0.935, f"Run {res['run_id']} | floor {res['floor_id']} | algorithm {res['algorithm']} | "
                              f"profile {res['profile_version']} | code {prov['code_version']} | sessions: {', '.join(prov['session_ids'])}",
                 fontsize=7)
        _map(axes[0], run, "value", profile)
        axes[0].set_title("Signal map (separate scale per network type)", fontsize=10)
        _map(axes[1], run, "class", profile)
        axes[1].set_title("Dead-zone classes (grey hatch = insufficient data)", fontsize=10)
        fig.tight_layout(rect=(0, 0, 1, 0.93))
        pdf.savefig(fig)
        plt.close(fig)

        counts = {k: sum(c["class"] == k for c in res["cells"]) for k in CLASS_COLOURS}
        lines = [f"Cells: {len(res['cells'])} ({', '.join(f'{k} {v}' for k, v in counts.items() if v)}); "
                 f"visit-spots {prov['n_spots']} ({prov['n_valued_spots']} with readings).", ""]
        if not res["zones"]:
            lines.append("No problem zones passed the evidence gate.")
        for z in res["zones"]:
            lines += [f"{z['id']}  {z['class']}  severity {z['severity']}  confidence {z['confidence']}  "
                      f"spots {z['n_spots']}  samples {z['n_samples']}  sessions {z['n_sessions']}  "
                      f"period {z['period'][0]} .. {z['period'][1]}", f"    {z['reason']}", ""]
        _text_page(pdf, "Zones (each with class, evidence, period, severity, confidence and reason)", lines)

        lines = validation_lines(validation) + ["", "Device offset (reported, not applied):"] + offset_lines(offsets or [])
        lines += ["", "Data quality gate (values flagged and excluded, never silently dropped):"]
        for sid, rep in prov["gate"].items():
            lines.append(f"  {sid}: " + (", ".join(f"{k} {v}" for k, v in rep.items()) or "no issues"))
        lines += ["", "Limitations:"] + [f"  - {t}" for t in LIMITATIONS]
        _text_page(pdf, "Validation, device offset and limitations", lines)
    return out_path
