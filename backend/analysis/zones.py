"""Zones = 4-connected groups of grid cells with the same problem class. Each zone carries the six fields
(class, evidence, period, severity, confidence, reason), recomputed over the union of its cells' spots."""
from shapely.geometry import MultiPolygon, box
from shapely.ops import unary_union

from .classify import classify

PROBLEM = ("OUTAGE", "WEAK", "POOR_QUALITY", "PERF_SUSPECT")
SEV_RANK = {None: 0, "minor": 1, "moderate": 2, "severe": 3}
CONF_RANK = {None: 0, "LOW": 1, "MEDIUM": 2, "HIGH": 3}


def _iso(dt) -> str:
    return dt.strftime("%Y-%m-%dT%H:%M:%SZ")


def build_zones(cells: list[dict], cell_m: float, metric: str, profile: dict, ctx: dict) -> list[dict]:
    """cells: dicts with keys i, j, x, y, class, severity, confidence, reason, spots."""
    at = {(c["i"], c["j"]): c for c in cells if c["class"] in PROBLEM}
    seen, zones = set(), []
    for key, c0 in at.items():
        if key in seen:
            continue
        comp, stack = [], [key]
        seen.add(key)
        while stack:
            i, j = stack.pop()
            comp.append(at[(i, j)])
            for nb in ((i + 1, j), (i - 1, j), (i, j + 1), (i, j - 1)):
                if nb in at and nb not in seen and at[nb]["class"] == c0["class"]:
                    seen.add(nb)
                    stack.append(nb)
        h = cell_m / 2
        shape = unary_union([box(c["x"], c["y"], c["x"] + 2 * h, c["y"] + 2 * h) for c in comp]).simplify(0)
        if isinstance(shape, MultiPolygon):
            shape = max(shape.geoms, key=lambda g: g.area)
        polygon = [[round(x, 3), round(y, 3)] for x, y in list(shape.exterior.coords)[:-1]]

        spots = list({s.id: s for c in comp for s in c["spots"]}.values())
        z = classify(spots, metric, profile, ctx)
        if z["class"] != c0["class"]:   # union of cells did not reproduce the class: keep the most severe cell's verdict
            worst = max(comp, key=lambda c: (SEV_RANK[c["severity"]], -CONF_RANK[c["confidence"]]))
            z = {**z, "class": c0["class"], "severity": worst["severity"],
                 "confidence": min((c["confidence"] for c in comp), key=lambda v: CONF_RANK[v]),
                 "reason": f"{ctx.get('prefix', '')}{len(comp)} cells; worst cell: {worst['reason']}"}
        zones.append({
            "class": c0["class"], "polygon": polygon, "n_spots": z["n_spots"], "n_samples": z["n_samples"],
            "n_sessions": z["n_sessions"],
            "period": [_iso(min(s.utc0 for s in spots)), _iso(max(s.utc1 for s in spots))],
            "severity": z["severity"], "confidence": z["confidence"],
            "reason": z["reason"].strip().rstrip("."), "_cells": len(comp)})   # a phrase, like cell reasons

    order = {"OUTAGE": 0, "WEAK": 1, "POOR_QUALITY": 2, "PERF_SUSPECT": 3}
    zones.sort(key=lambda z: (order[z["class"]], -SEV_RANK[z["severity"]], -z["_cells"]))
    for n, z in enumerate(zones, 1):
        z.pop("_cells")
        zones[n - 1] = {"id": f"Z{n}", **z}
    return zones
