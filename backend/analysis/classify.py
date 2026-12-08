"""5-class dead-zone engine (doc 04 §E.2-E.4). Rules run in order, first match wins, all behind the evidence gate:
INSUFFICIENT -> OUTAGE -> WEAK -> POOR_QUALITY -> PERF_SUSPECT -> OK.
The evidence is a set of visit-spots; every count below is a count of spots, not of raw readings."""
from .profiles import band_label, family, weak_below
from .spots import Spot
from .stats import median, wilson_lb

METRIC_LABEL = {"wifi_rssi": "Wi-Fi RSSI", "lte_rsrp": "LTE RSRP", "nr_ss_rsrp": "NR SS-RSRP"}


def _fmt(v, unit="dBm"):
    if v is None:
        return "n/a"
    return f"{v:.1f} {unit}" if v != int(v) else f"{int(v)} {unit}"


def _severity(delta: float, profile: dict) -> str:
    s = profile["severity_db"]
    return "severe" if delta >= s["severe"] else "moderate" if delta >= s["moderate"] else "minor"


def _confidence(lb: float, spots: list[Spot], profile: dict) -> str:
    sessions = len({s.session_id for s in spots})
    models = len({s.device_model for s in spots})
    if lb >= profile["evidence"]["confidence_high_lb"] and sessions >= 2 and models >= 2:
        return "HIGH"
    return "MEDIUM" if sessions >= 2 else "LOW"


def _result(cls, spots, reason, severity=None, confidence=None, lb=None, med=None):
    return {"class": cls, "severity": severity, "confidence": confidence, "reason": reason, "lb": lb,
            "median": med, "n_spots": len(spots), "n_sessions": len({s.session_id for s in spots}),
            "n_samples": sum(s.n for s in spots)}


def classify(spots: list[Spot], metric: str, profile: dict, ctx: dict | None = None) -> dict:
    """ctx: {"prefix": str, "nr_not_reported": bool, "max_tx": {session_id: int}}"""
    ctx = ctx or {}
    ev, prefix = profile["evidence"], ctx.get("prefix", "")
    z, need, gate_lb = ev["wilson_z"], ev["min_spots"], ev["wilson_lb"]
    thr = weak_below(metric, profile)
    label = METRIC_LABEL[metric]
    nr_note = (" NR not reported by this phone (a phone limitation, not a coverage gap)."
               if metric == "nr_ss_rsrp" and ctx.get("nr_not_reported") else "")

    if len(spots) < need:
        what = f"Only {len(spots)} measurement spot{'s' if len(spots) != 1 else ''} (minimum {need})"
        return _result("INSUFFICIENT", spots, f"{prefix}{what}; not enough evidence to classify.{nr_note}")

    # 1. OUTAGE: out of service for a >= 30 s dwell, at a Wilson-confirmed share of spots, in >= 2 sessions.
    known = [s for s in spots if s.out_frac is not None]
    out_any = [s for s in known if s.out_frac >= 0.5 and not s.seen_in_scan]
    out_long = [s for s in out_any if s.dwell and s.dwell_s >= ev["outage_dwell_s"]]
    base = len(known) - (len(out_any) - len(out_long))     # brief outages are unconfirmed: counted neither way
    lb_out = wilson_lb(len(out_long), base, z)
    out_sessions = len({s.session_id for s in out_long})
    if out_long and lb_out > gate_lb and out_sessions >= ev["outage_min_sessions"]:
        what = "out of service" if family(metric) == "cell" else "not connected and target SSID not seen in scans"
        return _result("OUTAGE", spots,
                       f"{prefix}{what.capitalize()} at {len(out_long)}/{base} spots (each a dwell of at least "
                       f"{ev['outage_dwell_s']} s) across {out_sessions} sessions; Wilson LB {lb_out:.2f}.",
                       "severe", _confidence(lb_out, spots, profile), lb_out)
    out_note = ""
    if out_any:
        secs = sum(s.dwell_s * s.out_frac for s in out_any)
        out_note = (f" Out of service for about {secs:.0f} s in {len({s.session_id for s in out_any})} session(s) - "
                    f"OUTAGE needs {ev['outage_min_sessions']} sessions with dwells of at least {ev['outage_dwell_s']} s to confirm.")

    # 2. WEAK: share of spots whose median is below the weak threshold, Wilson LB > 0.5.
    valued = [s for s in spots if s.values]
    if len(valued) < need:
        return _result("INSUFFICIENT", spots, f"{prefix}Only {len(valued)} spot(s) with {label} readings "
                                              f"(minimum {need}).{nr_note}{out_note}")
    meds = [s.median for s in valued]
    med = median(meds)
    k_weak = sum(m < thr for m in meds)
    lb_w = wilson_lb(k_weak, len(valued), z)
    if lb_w > gate_lb:
        conf = _confidence(lb_w, valued, profile)
        prov = " Provisional: single session." if conf == "LOW" else ""
        return _result("WEAK", spots,
                       f"{prefix}{label} median {_fmt(med)}; {k_weak}/{len(valued)} spots below {thr} dBm "
                       f"({band_label(metric, thr - 1, profile)}); Wilson LB {lb_w:.2f}.{out_note}{prov}",
                       _severity(thr - med, profile), conf, lb_w, med)

    # 3. POOR_QUALITY: strength fine, quality poor (cellular: RSRQ/SINR; Wi-Fi: inferred, no SNR on Android).
    ok_strength = [s for s in valued if s.median >= thr]
    if family(metric) == "cell":
        rsrq_poor, sinr_poor = profile["lte_rsrq_poor"], profile["sinr_poor"]
        info, poor, by = [], [], {"SINR": 0, "RSRQ": 0}
        for s in ok_strength:
            sinr, rsrq = s.qmed("sinr"), (s.qmed("rsrq") if metric == "lte_rsrp" else None)
            if sinr is None and rsrq is None:
                continue
            info.append(s)
            bad_sinr = sinr is not None and sinr < sinr_poor
            bad_rsrq = rsrq is not None and rsrq < rsrq_poor
            by["SINR"] += bad_sinr
            by["RSRQ"] += bad_rsrq
            if bad_sinr or bad_rsrq:
                poor.append(s)
        lb_q = wilson_lb(len(poor), len(info), z)
        if len(info) >= need and lb_q > gate_lb:
            q = "SINR" if by["SINR"] >= by["RSRQ"] else "RSRQ"
            qthr, unit = (sinr_poor, "dB") if q == "SINR" else (rsrq_poor, "dB")
            qmed = median(s.qmed(q.lower()) for s in info)
            return _result("POOR_QUALITY", spots,
                           f"{prefix}{label} median {_fmt(med)} (adequate) but {q} median {_fmt(qmed, unit)}; "
                           f"{len(poor)}/{len(info)} spots with poor quality; Wilson LB {lb_q:.2f}.",
                           _severity(qthr - qmed, profile), _confidence(lb_q, info, profile), lb_q, med)
    else:
        wq = profile["wifi_quality"]
        info, poor = [], []
        for s in ok_strength:
            tx, mx = s.qmed("tx"), (ctx.get("max_tx") or {}).get(s.session_id)
            low_rate = tx is not None and mx and s.median >= wq["only_if_rssi_at_least"] and tx <= wq["tx_link_fraction_max"] * mx
            crowded = s.cochannel is not None and s.cochannel >= wq["cochannel_min_aps"]
            if (tx is not None and mx) or s.cochannel is not None:
                info.append(s)
                if low_rate or crowded:
                    poor.append(s)
        lb_q = wilson_lb(len(poor), len(info), z)
        if len(info) >= need and lb_q > gate_lb:
            return _result("POOR_QUALITY", spots,
                           f"{prefix}Poor quality suspected (interference or low link rate): {len(poor)}/{len(info)} spots "
                           f"with >= {wq['cochannel_min_aps']} co-channel APs at >= {wq['cochannel_rssi_dbm']} dBm or a link "
                           f"rate <= {int(wq['tx_link_fraction_max'] * 100)} % of the maximum; RSSI median {_fmt(med)} "
                           f"(adequate). Wi-Fi SNR cannot be measured on Android.",
                           None, _confidence(lb_q, info, profile), lb_q, med)

    # 4. PERF_SUSPECT: radio fine but RTT probes fail at >= 2 spots and in >= 2 runs.
    pf = profile["perf"]

    def failed(p):
        loss = 100.0 * (p["n"] - p["ok"]) / p["n"] if p["n"] else 100.0
        return p["ok"] == 0 or loss > pf["loss_pct"] or (p["rtt_med_ms"] is not None and p["rtt_med_ms"] > pf["rtt_med_ms"])
    probed = [s for s in ok_strength if s.probes]
    runs = [p for s in probed for p in s.probes]
    bad_runs = [p for p in runs if failed(p)]
    bad_spots = [s for s in probed if sum(failed(p) for p in s.probes) * 2 >= len(s.probes)]
    if len(bad_spots) >= pf["min_spots"] and len(bad_runs) >= pf["min_runs"] and len(bad_spots) * 2 > len(probed):
        rtts = [p["rtt_med_ms"] for p in bad_runs if p["rtt_med_ms"] is not None]
        rtt_txt = f"median RTT {median(rtts):.0f} ms" if rtts else "no replies"
        sessions = len({s.session_id for s in bad_spots})
        return _result("PERF_SUSPECT", spots,
                       f"{prefix}Radio OK ({label} median {_fmt(med)}) but {len(bad_runs)}/{len(runs)} probe runs failed "
                       f"({rtt_txt}) at {len(bad_spots)} spots; suspected performance bottleneck (cause not determined).",
                       None, "MEDIUM" if sessions >= 2 else "LOW", None, med)

    # 5. OK (with "at risk" / "borderline" notes).
    notes = ""
    if k_weak and k_weak / len(valued) >= ev["at_risk_fraction"]:
        notes += f" At risk: {k_weak}/{len(valued)} spots below threshold, Wilson LB {lb_w:.2f} (not enough to call WEAK)."
    if abs(med - thr) <= ev["borderline_db"]:
        notes += f" Borderline: within {ev['borderline_db']} dB of the weak threshold."
    return _result("OK", spots, f"{prefix}{label} median {_fmt(med)} ({band_label(metric, med, profile)}); "
                                f"{k_weak}/{len(valued)} spots below {thr} dBm.{notes}{out_note}{nr_note}",
                   None, None, lb_w, med)
