"""Survey comparison (doc 05 §B.3): per-cell difference of evidence medians between two runs (before/after, or
Jio vs Airtel on the same metric). Delta is significant only if |delta| > se_mult * SE_diff and both cells passed
the evidence gate. Wi-Fi and cellular, or LTE and NR, are never compared."""
import math

from analysis.profiles import load_profile


def compare_runs(a: dict, b: dict, profile: dict | None = None) -> dict:
    profile = profile or load_profile()
    ra, rb = a["result"], b["result"]
    if ra["metric"] != rb["metric"]:
        raise ValueError(f"cannot compare {ra['metric']} with {rb['metric']}: different metrics never share a scale")
    if ra["cell_m"] != rb["cell_m"] or ra["floor_id"] != rb["floor_id"]:
        raise ValueError("runs must be on the same floor with the same cell size")
    k = profile["compare"]["se_mult"]
    eb = {(e["x"], e["y"]): e for e in b["evidence"]}
    cells, summary = [], {"improved": 0, "deteriorated": 0, "unchanged": 0, "not_comparable": 0}
    for ea in a["evidence"]:
        e2 = eb.get((ea["x"], ea["y"]))
        status, delta, se = "not_comparable", None, None
        if e2 and ea["median"] is not None and e2["median"] is not None:
            delta = round(e2["median"] - ea["median"], 2)
            gated = ea["class"] != "INSUFFICIENT" and e2["class"] != "INSUFFICIENT"
            if gated and ea["sd"] is not None and e2["sd"] is not None:
                se = round(math.sqrt(ea["sd"] ** 2 / ea["n"] + e2["sd"] ** 2 / e2["n"]), 2)
                status = ("improved" if delta > k * se else "deteriorated" if delta < -k * se else "unchanged")
        summary[status] += 1
        cells.append({"x": ea["x"], "y": ea["y"], "a": ea["median"], "b": e2["median"] if e2 else None,
                      "delta": delta, "se_diff": se, "status": status})
    return {"run_a": a["run_id"], "run_b": b["run_id"], "target_a": ra["target"], "target_b": rb["target"],
            "metric": ra["metric"], "cell_m": ra["cell_m"], "floor_id": ra["floor_id"], "se_mult": k,
            "summary": summary, "cells": cells}
