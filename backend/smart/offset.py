"""Device offset between two phones measured side by side (doc 03 §C.5; doc 08 checkpoint v3: 2 phones at 3 spots,
2 min each). offset = median(other - reference) over paired dwell spots; slope reported when the spots span >= 5 dB.
Offsets are reported, not applied: raw values are never overwritten."""
import uuid
from datetime import datetime, timezone

import numpy as np

from analysis.pipeline import code_version, prepare
from analysis.profiles import load_profile

PAIR_M = 2.0


def device_offset(ref: dict, other: dict, target: str, metric: str, profile: dict | None = None) -> dict:
    profile = profile or load_profile()
    a = [s for s in prepare([ref], target, metric, profile)["spots"] if s.dwell and s.values]
    b = [s for s in prepare([other], target, metric, profile)["spots"] if s.dwell and s.values]
    pairs = []
    for sa in a:
        cands = [sb for sb in b if np.hypot(sa.x - sb.x, sa.y - sb.y) <= PAIR_M
                 and sb.utc0 <= sa.utc1 and sa.utc0 <= sb.utc1]
        if cands:
            sb = min(cands, key=lambda s: np.hypot(sa.x - s.x, sa.y - s.y))
            pairs.append({"x": round(sa.x, 2), "y": round(sa.y, 2), "ref": sa.median, "other": sb.median,
                          "n_ref": sa.n, "n_other": sb.n})
    diffs = [p["other"] - p["ref"] for p in pairs]
    refs = [p["ref"] for p in pairs]
    slope = None
    if len(pairs) >= 3 and np.ptp(refs) >= 5:
        slope = round(float(np.polyfit(refs, [p["other"] for p in pairs], 1)[0]), 3)
    return {"offset_id": f"off-{datetime.now(timezone.utc):%Y%m%d-%H%M%S}-{uuid.uuid4().hex[:6]}",
            "target": target, "metric": metric,
            "ref_session": ref["session"]["session_id"], "ref_model": ref["session"]["device"]["model"],
            "other_session": other["session"]["session_id"], "other_model": other["session"]["device"]["model"],
            "n_pairs": len(pairs), "offset_db": round(float(np.median(diffs)), 2) if diffs else None,
            "slope": slope, "pairs": pairs, "code_version": code_version(),
            "created_utc": datetime.now(timezone.utc).isoformat()}
