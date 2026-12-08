"""Loads contracts/profiles_v1.json. Every threshold in the backend comes from here (CLAUDE.md rule)."""
import json
from functools import lru_cache
from pathlib import Path

CONTRACTS = Path(__file__).resolve().parents[2] / "contracts"

# metric -> (family, profile block). Wi-Fi and cellular never share a block or a colour scale.
METRICS = {
    "wifi_rssi": ("wifi", "wifi_rssi"),
    "lte_rsrp": ("cell", "lte_rsrp"),
    "nr_ss_rsrp": ("cell", "nr_ss_rsrp"),
}


@lru_cache
def load_profile(name: str = "profiles_v1.json") -> dict:
    return json.loads((CONTRACTS / name).read_text(encoding="utf-8"))


def family(metric: str) -> str:
    if metric not in METRICS:
        raise ValueError(f"unknown metric {metric!r}; expected one of {sorted(METRICS)}")
    return METRICS[metric][0]


def thresholds(metric: str, profile: dict | None = None) -> dict:
    p = profile or load_profile()
    return p[METRICS[metric][1]]


def weak_below(metric: str, profile: dict | None = None) -> float:
    """Below 'fair' = weak: Wi-Fi Poor (< -80, Cisco CHD) and cellular TRAI Limited/No coverage (< -110)."""
    return thresholds(metric, profile)["fair"]


def band_label(metric: str, value: float, profile: dict | None = None) -> str:
    """Human label for a strength value: Cisco/Mist bands for Wi-Fi, TRAI 2026 classes for cellular."""
    t = thresholds(metric, profile)
    if family(metric) == "wifi":
        if value >= t["excellent"]:
            return "Excellent"
        if value >= t["good"]:
            return "Good"
        if value >= t["fair"]:
            return "Fair"
        return "Poor" if value >= t["unusable"] else "Unusable"
    if value >= t["excellent"]:
        return "TRAI Excellent"
    if value >= t["good"]:
        return "TRAI Good"
    if value >= t["fair"]:
        return "TRAI Fair"
    return "TRAI Limited/No coverage"
