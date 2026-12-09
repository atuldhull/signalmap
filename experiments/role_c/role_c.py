"""Run Role C cellular release checks without modifying the shared contracts."""

import argparse
import json
import os
from pathlib import Path
from statistics import mean, stdev
import subprocess
import sys
from xml.etree import ElementTree

from checkpoint_io import live_feed, write_bundle
from device import AdbError, Phone, data_switch
from evidence import ROOT, audit, check, compare_offsets, compare_reference, compare_walks, dashboard, observed, parse_logcat, read_json
from reporting import package, write_demo


def write_json(dest, data):
    dest.parent.mkdir(parents=True, exist_ok=True)
    dest.write_text(json.dumps(data, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")


def fixture_export(data):
    return str(data.get("session", {}).get("session_id", "")).lower().startswith(("fixture-", "synthetic-"))


def audit_input(args):
    if args.input.suffix.lower() == ".json":
        data = read_json(args.input)
        source = "Supplied SignalMap export"
    else:
        data = parse_logcat(args.input.read_text(encoding="utf-8-sig"))
        source = "Supplied SampleSink logcat"
    report = audit(data, args.expect_sims, args.expect_operator)
    if "active_data_before" in data:
        report["checks"]["active_data_switch"] = data_switch(data)
    report["source"] = data.get("source", source)
    report["fixture"] = args.fixture or fixture_export(data)
    return report


def phone_command(args):
    phone = Phone(args.adb, args.serial)
    if args.apk:
        phone.run("install", "-r", str(args.apk.resolve(strict=True)), timeout=120)
    actions = phone.prepare() if args.prepare else {}
    if args.command == "phone":
        return {"source": "ADB device setup", "fixture": False, "setup_actions": actions, **phone.preflight()}

    print(f"Listening for SampleSink output for {args.seconds}s.", file=sys.stderr, flush=True)
    data = phone.capture(args.seconds, args.start_walk, args.airplane_cycle)
    if args.samples:
        write_json(args.samples, data)
    report = audit(data, args.expect_sims, args.expect_operator)
    report["checks"]["active_data_switch"] = data_switch(data)
    return {"source": data["source"], "fixture": False, "setup_actions": actions, **report}


def dashboard_command(args):
    targets = dashboard(args.folder)
    complete = {r["target"] for r in targets if r["joinable_points"] and r["grid"] and r["floor_image"]}
    expected = {f"cell:{op}" for op in args.expect_operator}
    fixture = args.fixture or args.folder.resolve() == (ROOT / "contracts/fixtures").resolve()
    report = {"source": "Dashboard index and referenced files", "fixture": fixture, "targets": targets,
              "checks": {
                  "dashboard_inputs": observed(bool(complete) and expected <= complete,
                      "Cellular targets have a grid, floor image, and position-linked serving samples.",
                      "Need the requested cellular targets with results, a floor image and matched samples."),
              }}
    report["verified_targets"] = []
    if args.browser:
        from dashboard_smoke import render_check
        report["checks"]["dashboard_render"] = render_check(
            args.browser, args.folder, expected or complete, args.dashboard_root, args.require_compare,
        )
        if report["checks"]["dashboard_render"]["status"] == "pass":
            report["verified_targets"] = sorted(expected or complete)
    return report


def pair_command(args):
    left, right = read_json(args.left), read_json(args.right)
    fixture = args.fixture or fixture_export(left) or fixture_export(right)
    if any(audit(session)["checks"]["sample_format"]["status"] == "fail" for session in (left, right)):
        raise ValueError("The supplied exports failed cellular format validation. Run audit for details.")
    if args.command == "offsets":
        spots, status = compare_offsets(left, right, args.operator, args.metric, args.route_tolerance_m)
        per_band = {}
        for band in sorted({o["band"] for spot in spots for o in spot["offsets"]}):
            values = [o["right_minus_left_db"] for spot in spots for o in spot["offsets"] if o["band"] == band]
            per_band[band] = {"spots": len(values), "mean_db": round(mean(values), 2),
                              "sample_sd_db": round(stdev(values), 2) if len(values) > 1 else None}
        return {"source": "Paired stationary exports", "fixture": fixture,
                "metric": args.metric, "operator": args.operator, "spots": spots, "offsets_by_band": per_band,
                "checks": {"device_offset_spots": status}}

    report = {"source": "Paired Jio/Airtel exports", "fixture": fixture,
              **compare_walks(left, right, args.route_tolerance_m)}
    targets = []
    if args.dashboard_folder:
        evidence = {"cell:Jio": left["session"]["session_id"], "cell:Airtel": right["session"]["session_id"]}
        targets = [r for r in dashboard(args.dashboard_folder)
                   if evidence.get(r["target"]) in r["session_ids"] and
                   r["joinable_points"] and r["grid"] and r["floor_image"]]
    report["dashboard_targets"] = targets
    report["checks"]["dashboard_pairing"] = observed({r["target"] for r in targets} == {"cell:Jio", "cell:Airtel"},
        "The dashboard index includes both supplied sessions and both cellular target results.",
        "Need this pair of sessions and both operator results in the dashboard index.")
    if args.demo_dir:
        pairing = ("same_floor", "overlap", "route", "both_operators")
        aligned = all(report["checks"][key]["status"] == "pass" for key in pairing)
        if fixture or aligned:
            report["comparison_rows"] = write_demo(args.demo_dir, left, right, report, targets, fixture)
            report["demo_files"] = ["slide.md", "corridor.svg"]
        else:
            report["checks"]["demo_inputs"] = check("pending", "Resolve the time, route, floor and operator checks before generating a field slide.")
    return report


def git(*args):
    return subprocess.run(["git", *args], cwd=ROOT, capture_output=True, text=True,
                          encoding="utf-8", errors="replace", timeout=30)


def android_build():
    android = ROOT / "android"
    wrapper = ["cmd", "/d", "/c", "gradlew.bat"] if os.name == "nt" else ["./gradlew"]
    result = subprocess.run([*wrapper, "testDebugUnitTest", "assembleDebug"], cwd=android,
                            stdout=sys.stderr, stderr=sys.stderr, check=False)
    if result.returncode:
        return check("fail", f"Android test/build exited {result.returncode}. See Gradle output.")
    test_results = android / "app/build/test-results/testDebugUnitTest"
    suites = [ElementTree.parse(p).getroot() for p in test_results.glob("TEST-*.xml")]
    totals = {key: sum(int(s.attrib.get(key, 0)) for s in suites)
              for key in ("tests", "failures", "errors", "skipped")}
    apk = android / "app/build/outputs/apk/debug/app-debug.apk"
    if not totals["tests"] or totals["failures"] or totals["errors"] or not apk.is_file():
        return check("fail", f"Gradle passed but expected verification artifacts were incomplete: {totals}.")
    return check("pass", {"unit_tests": totals, "debug_apk": str(apk.relative_to(ROOT))})


def checkpoint(args):
    branch = git("branch", "--show-current")
    changed = git("status", "--porcelain", "--untracked-files=normal")
    tracked = git("rev-parse", "--verify", "refs/remotes/origin/main")
    merged = git("merge-tree", "--write-tree", "origin/main", "HEAD") if not tracked.returncode else None
    if branch.returncode or changed.returncode:
        raise ValueError("Use the tool in a SignalMap Git checkout.")
    reports = [r for r in map(read_json, args.evidence) if r.get("fixture") is False]
    expected = {
        "v1": ("rsrp_variation", "sim_streams", "dashboard_render"),
        "v2": ("sim_streams", "operator_labels", "active_data_switch", "nsa_missing_nr",
               "service_recovery", "dashboard_render"),
        "v3": ("band_channel_pci", "same_floor", "overlap", "route", "both_operators",
               "dashboard_pairing", "device_offset_spots"),
    }[args.phase]

    def qualifies(report, name):
        if report.get("checks", {}).get(name, {}).get("status") != "pass":
            return False
        if args.phase == "v2" and name == "dashboard_render":
            return {"cell:Jio", "cell:Airtel"} <= set(report.get("verified_targets", []))
        if args.phase == "v2" and name in {"sim_streams", "service_recovery"}:
            return report.get("expected_sims") == 2 and len(report.get("samples_per_sim", {})) == 2
        if args.phase == "v2" and name == "operator_labels":
            return {"Jio", "Airtel"} <= set(report.get("operators", []))
        if name == "sim_streams":
            return report.get("source") == "ADB SampleSink capture" or report.get("source") == "Supplied SignalMap export"
        return True

    missing = [name for name in expected if not any(qualifies(r, name) for r in reports)]
    return {"source": "Local Git checkout and supplied evidence", "phase": args.phase,
            "branch": branch.stdout.strip(), "origin_main": tracked.stdout.strip() or None,
            "checks": {
                "ritika_branch": check("pass" if branch.stdout.strip() == "ritikakulkarni06-art" else "fail",
                                       "Expected ritikakulkarni06-art."),
                "clean_worktree": check("fail" if changed.stdout else "pass",
                                       "Worktree is " + ("dirty." if changed.stdout else "clean.")),
                "merge_preview": check("pending", "Fetch origin/main to preview the merge.") if merged is None else
                    check("pass" if merged.returncode == 0 else "fail",
                          "Merge preview against the local origin/main reference."
                          if not merged.returncode else "The merge preview failed or found conflicts."),
                "android_build": android_build() if args.build else
                    check("pending", "Use --build to run Android tests and assemble the APK."),
                "phase_evidence": observed(not missing, "Expected checks are present in the supplied reports.",
                                           {"missing_checks": missing}),
                "team_checkpoint": check("pending", "Atul’s real-data checkpoint and team merge remain manual decisions."),
            }}


def live_command(args):
    status, observations = live_feed(args.url)
    fallback = observed(observations.get("airtel_nsa_lte_fallback_rows", 0),
                        "Airtel NSA reported the LTE fallback note and a reading.",
                        "Waiting for an Airtel NSA live reading with the NR gap label.")
    return {"source": "Read-only dashboard live feed", **observations,
            "checks": {"live_dual_sim": status, "live_nsa_fallback": fallback}}


def walk_bundle_command(args):
    report = write_bundle(args.directory, args.session, args.plan, args.result)
    return {"source": "Supplied analyzed walks", "fixture": args.fixture or
            any(fixture_export(read_json(path)) for path in args.session), **report}


def reference_command(args):
    data = read_json(args.session)
    matches, unmatched = compare_reference(data, args.csv, args.tolerance_ms)
    return {"source": "Time-aligned reference app measurements", "fixture": args.fixture or fixture_export(data),
            "matched": matches, "unmatched_rows": unmatched,
            "mean_absolute_difference_db": round(mean(abs(m["signalmap_minus_reference_db"]) for m in matches), 2)
                if matches else None,
            "checks": {"reference_pairs": observed(matches, f"{len(matches)} reference rows matched.",
                                                 "No matching operator, RAT, metric and timestamp rows.")}}


def test_options(parser):
    parser.add_argument("--expect-sims", type=int, choices=(1, 2), default=1)
    parser.add_argument("--expect-operator", action="append", default=[])


def parser():
    top = argparse.ArgumentParser(description=__doc__)
    commands = top.add_subparsers(dest="command", required=True)
    audit_parser = commands.add_parser("audit", help="Audit a session export or SampleSink logcat.")
    audit_parser.add_argument("input", type=Path)
    audit_parser.add_argument("--fixture", action="store_true")
    test_options(audit_parser)
    for name in ("phone", "capture"):
        adb_parser = commands.add_parser(name, help="Check an ADB phone." if name == "phone" else "Capture an ADB survey.")
        adb_parser.add_argument("--adb")
        adb_parser.add_argument("--serial")
        adb_parser.add_argument("--apk", type=Path, help="Install this explicit APK before checking.")
        adb_parser.add_argument("--prepare", action="store_true", help="Apply demo settings and grant required permissions.")
        if name == "capture":
            adb_parser.add_argument("--seconds", type=int, default=45)
            adb_parser.add_argument("--start-walk", action="store_true")
            adb_parser.add_argument("--airplane-cycle", action="store_true", help="Enable and restore airplane mode during capture.")
            adb_parser.add_argument("--samples", type=Path, help="Save only allowlisted cellular sample fields.")
            test_options(adb_parser)
    dashboard_parser = commands.add_parser("dashboard", help="Check the dashboard index and optionally render it.")
    dashboard_parser.add_argument("folder", type=Path)
    dashboard_parser.add_argument("--expect-operator", action="append", default=[])
    dashboard_parser.add_argument("--browser", type=Path, help="Chrome, Edge or Chromium executable for isolated diagnostics.")
    dashboard_parser.add_argument("--fixture", action="store_true")
    dashboard_parser.add_argument("--dashboard-root", type=Path, default=ROOT,
                                  help="Checkout containing the web/ and contracts/ directories to test.")
    dashboard_parser.add_argument("--require-compare", action="store_true",
                                  help="Also verify two active 2D comparison maps in the browser.")
    live = commands.add_parser("live-check", help="Read the laptop live feed and check actual dual-SIM posts.")
    live.add_argument("url", help="Atul's laptop server base URL.")
    walk = commands.add_parser("walk-bundle", help="Prepare two existing analyzed walks for Atul's dashboard.")
    walk.add_argument("directory", type=Path, help="New output directory.")
    walk.add_argument("--session", type=Path, action="append", required=True)
    walk.add_argument("--result", type=Path, action="append", required=True)
    walk.add_argument("--plan", type=Path, required=True)
    walk.add_argument("--fixture", action="store_true")
    for name in ("compare", "offsets"):
        pair = commands.add_parser(name, help="Compare matched field exports.")
        pair.add_argument("left", type=Path)
        pair.add_argument("right", type=Path)
        pair.add_argument("--route-tolerance-m", type=float, default=3 if name == "compare" else 1)
        pair.add_argument("--fixture", action="store_true")
        if name == "compare":
            pair.add_argument("--dashboard-folder", type=Path)
            pair.add_argument("--demo-dir", type=Path)
        else:
            pair.add_argument("--operator", required=True)
            pair.add_argument("--metric", choices=("rsrp", "ss_rsrp"), required=True)
    reference = commands.add_parser("reference", help="Summarize a time-aligned reference app capture.")
    reference.add_argument("session", type=Path)
    reference.add_argument("csv", type=Path)
    reference.add_argument("--fixture", action="store_true")
    reference.add_argument("--tolerance-ms", type=int, default=2000)
    bundle = commands.add_parser("pack", help="Bundle selected demo files with hashes.")
    bundle.add_argument("output", type=Path)
    bundle.add_argument("files", type=Path, nargs="+")
    gate = commands.add_parser("checkpoint", help="Preview a checkpoint locally without merging.")
    gate.add_argument("phase", choices=("v1", "v2", "v3"))
    gate.add_argument("--evidence", type=Path, action="append", default=[])
    gate.add_argument("--build", action="store_true", help="Run the project's two Android Gradle tasks.")
    for sub in commands.choices.values():
        sub.add_argument("--out", type=Path, help="Write the JSON report to this path.")
    return top


def main():
    top = parser()
    args = top.parse_args()
    if args.command == "capture" and args.seconds < (30 if args.airplane_cycle else 1):
        top.error("Use at least 30 seconds for an airplane cycle and at least 1 second otherwise.")
    if args.command in {"compare", "offsets"} and not 0 < args.route_tolerance_m <= 100:
        top.error("Route tolerance must be greater than zero with a maximum of 100 m.")
    if args.command == "reference" and not 0 <= args.tolerance_ms <= 10000:
        top.error("Use a reference time tolerance from 0 to 10000 milliseconds.")
    if args.command == "dashboard" and args.require_compare and (
            not args.browser or set(args.expect_operator) != {"Jio", "Airtel"}):
        top.error("--require-compare needs --browser and both --expect-operator Jio and --expect-operator Airtel.")
    handlers = {"live-check": live_command, "walk-bundle": walk_bundle_command,
                "audit": audit_input, "phone": phone_command, "capture": phone_command,
                "dashboard": dashboard_command, "compare": pair_command, "offsets": pair_command,
                "reference": reference_command,
                "pack": lambda a: {"bundle": str(a.output), "files": package(a.output, a.files)},
                "checkpoint": checkpoint}
    try:
        report = handlers[args.command](args)
    except (AdbError, OSError, ValueError, KeyError, TypeError, ElementTree.ParseError, subprocess.TimeoutExpired) as e:
        report = {"checks": {"input_or_execution": check("fail", str(e))}}
    if args.out:
        write_json(args.out, report)
    print(json.dumps(report, indent=2, ensure_ascii=True))
    return 1 if any(item["status"] == "fail" for item in report.get("checks", {}).values()) else 0


if __name__ == "__main__":
    raise SystemExit(main())
