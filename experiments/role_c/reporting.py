"""Make the optional evidence slide, chart and handoff bundle from supplied files."""

from collections import Counter
from hashlib import sha256
from html import escape
from math import ceil, floor
from pathlib import Path
import json
from tempfile import TemporaryDirectory
from zipfile import ZIP_DEFLATED, ZipFile

from evidence import ROOT, number, read_json, rows, session_start


def walk_summary(data, operator):
    samples = [r for r in rows(data, "cell") if r["serving"] and r["operator"] == operator]
    modes = dict(sorted(Counter(r["mode"] for r in samples).items()))
    nv = sum(r["mode"] == "NR_NSA" and r["nr_reported"] is False for r in samples)
    session = data["session"]
    return {"operator": operator, "session_id": session["session_id"],
            "device_model": session.get("device", {}).get("model"),
            "modes": modes, "serving_rows": len(samples), "nsa_nr_missing_rows": nv,
            "lte_rsrp_rows": sum(number(r["rsrp"]) for r in samples),
            "nr_ss_rsrp_rows": sum(number(r["ss_rsrp"]) for r in samples)}


def write_demo(folder, left, right, comparison, targets, fixture):
    folder.mkdir(parents=True, exist_ok=True)
    sources = ((left, "Jio"), (right, "Airtel"))
    summaries = [walk_summary(s, op) for s, op in sources]
    profile = read_json(ROOT / "contracts/profiles_v1.json")
    thresholds = {name: profile[name] for name in ("lte_rsrp", "nr_ss_rsrp")}
    rows_for_chart = []
    for data, operator in sources:
        start = session_start(data)
        rows_for_chart.append([(start + r["t_ms"]/1000, r["rsrp"], r["ss_rsrp"])
                               for r in rows(data, "cell") if r["serving"] and r["operator"] == operator])
    write_chart(folder / "corridor.svg", rows_for_chart, summaries, thresholds, fixture)
    heading = "Fixture illustration. No field measurements." if fixture else "Comparison from the supplied session exports."
    lines = ["# India 5G Reality", "", heading, "", "![Serving-cell readings](corridor.svg)", "",
             "| Operator | Session | Phone | Observed mode counts | LTE rows | NR rows | NSA rows with NR unavailable |",
             "|---|---|---|---|---:|---:|---:|"]
    def md(value):
        return escape(str(value or "Unknown")).replace("|", "&#124;").replace("\n", " ")

    for summary in summaries:
        mode_counts = ", ".join(f"{mode} ({n})" for mode, n in summary["modes"].items())
        lines.append(f"| {summary['operator']} | {md(summary['session_id'])} | {md(summary['device_model'])} | "
                     f"{md(mode_counts)} | {summary['lte_rsrp_rows']} | {summary['nr_ss_rsrp_rows']} | "
                     f"{summary['nsa_nr_missing_rows']} |")
    lines += ["", f"Exported walk times overlap by {comparison['joint_time_s']:.1f} s.",
              "LTE and NR points share a dBm scale. A missing point remains a gap.",
              "An NSA display label can coexist with an LTE reading and unavailable NR measurements.", "",
              "## Dashboard result references", ""]
    for item in targets:
        lines.append(f"- {md(item['target'])} · {md(item['run_id'])} · {item['joinable_points']} position-linked points")
    if not targets:
        lines.append("Dashboard results are pending.")
    lines += ["", "## Presenter cue", "",
              "Describe the observed modes on these phones. Point to valid LTE and NR readings and explain "
              "any reporting gaps using the actual counts. Use the project's shared TRAI legend.", ""]
    (folder / "slide.md").write_text("\n".join(lines), encoding="utf-8")
    return summaries


def write_chart(path, panels, summaries, thresholds, fixture):
    all_points = [point for panel in panels for point in panel]
    values = [v for _, lte, nr in all_points for v in (lte, nr) if number(v)]
    marks = sorted({p[k] for p in thresholds.values() for k in ("fair", "good", "excellent")})
    lo_db = floor(min(values + marks)/10)*10 - 10
    hi_db = ceil(max(values + marks)/10)*10 + 10
    t0 = min((t for t, _, _ in all_points), default=0)
    duration = max(1, max((t for t, _, _ in all_points), default=0) - t0)
    width, height, panel_w, top, chart_h = 1030, 430, 418, 101, 222
    lte_color, nr_color = "#1d5e93", "#a24319"
    svg = [f'<svg xmlns="http://www.w3.org/2000/svg" width="{width}" height="{height}" viewBox="0 0 {width} {height}">',
           '<rect width="100%" height="100%" fill="#fff"/>',
           '<g font-family="Arial,sans-serif" fill="#182739">',
           '<text x="54" y="37" font-size="24" font-weight="bold">Serving-cell signal on the comparison walk</text>']
    if fixture:
        svg.append('<text x="54" y="61" fill="#9a3412" font-size="14">FIXTURE ILLUSTRATION — no field measurements</text>')
    for index, (points, summary) in enumerate(zip(panels, summaries)):
        x = 84 + index * 490
        label = escape(summary["operator"] + " · " + (", ".join(summary["modes"]) or "No observations"))
        svg.append(f'<text x="{x}" y="89" font-size="17" font-weight="bold">{label}</text>')
        svg.append(f'<rect x="{x}" y="{top}" width="{panel_w}" height="{chart_h}" fill="#f6f8fb" stroke="#a9b7c7"/>')
        def y_at(dbm):
            return top + (hi_db-dbm)/(hi_db-lo_db)*chart_h
        for mark in sorted(set(marks + [lo_db, hi_db])):
            y = y_at(mark)
            svg.append(f'<line x1="{x}" y1="{y:.2f}" x2="{x+panel_w}" y2="{y:.2f}" stroke="#c3cfdb" stroke-dasharray="4 4"/>')
            svg.append(f'<text x="{x-8}" y="{y+4:.2f}" text-anchor="end" font-size="11">{mark}</text>')
        if not any(number(v) for _, a, b in points for v in (a, b)):
            svg.append(f'<text x="{x+panel_w/2}" y="{top+chart_h/2}" text-anchor="middle" font-size="15">No measured samples</text>')
        for stamp, lte, nr in points:
            px = x + (stamp-t0)/duration*panel_w
            if number(lte):
                svg.append(f'<circle cx="{px:.2f}" cy="{y_at(lte):.2f}" r="3" fill="{lte_color}"/>')
            if number(nr):
                svg.append(f'<rect x="{px-2.6:.2f}" y="{y_at(nr)-2.6:.2f}" width="5.2" height="5.2" fill="{nr_color}"/>')
        svg.append(f'<text x="{x}" y="344" font-size="11">0 s</text>')
        svg.append(f'<text x="{x+panel_w}" y="344" text-anchor="end" font-size="11">{duration:.1f} s</text>')
    svg += ['<text transform="translate(35 213) rotate(-90)" text-anchor="middle" font-size="13">Signal strength (dBm)</text>',
            '<text x="515" y="367" text-anchor="middle" font-size="13">Seconds since first plotted reading across the two sessions</text>',
            f'<circle cx="341" cy="398" r="4" fill="{lte_color}"/><text x="354" y="402" font-size="13">LTE RSRP</text>',
            f'<rect x="461" y="394" width="8" height="8" fill="{nr_color}"/><text x="477" y="402" font-size="13">NR SS-RSRP</text>',
            '<text x="599" y="402" font-size="13">Dashed lines: shared profile cutoffs</text>', '</g></svg>']
    path.write_text("\n".join(svg), encoding="utf-8")


def package(output, files):
    output = output.resolve()
    files = [p.resolve(strict=True) for p in files]
    names = [p.name for p in files]
    if len(set(n.casefold() for n in names)) != len(names) or "manifest.json" in [n.casefold() for n in names]:
        raise ValueError("Bundle input base names must be unique and cannot be manifest.json")
    if output in files:
        raise ValueError("The bundle cannot include itself")
    manifest = []
    for p in files:
        if not p.is_file():
            raise ValueError("Only explicit files can be included in a bundle")
        with p.open("rb") as handle:
            digest = sha256()
            for block in iter(lambda: handle.read(1024 * 1024), b""):
                digest.update(block)
        manifest.append({"name": p.name, "bytes": p.stat().st_size, "sha256": digest.hexdigest()})
    output.parent.mkdir(parents=True, exist_ok=True)
    with TemporaryDirectory(dir=output.parent) as scratch:
        local = Path(scratch) / "bundle.zip"
        with ZipFile(local, "w", compression=ZIP_DEFLATED) as bundle:
            for p in files:
                bundle.write(p, p.name)
            bundle.writestr("manifest.json", json.dumps(manifest, indent=2) + "\n")
        local.replace(output)
    return manifest
