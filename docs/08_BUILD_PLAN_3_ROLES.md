# SignalMap: Master Build Plan for 3 Roles
## One overnight sprint: Phase 0 → v1 → v2 → v3 → v4 demo, with parallel Claude windows

| | |
|---|---|
| **Team** | **A: Frontend + Positioning** · **B: Wi-Fi Engine + Analysis** · **C: Cellular / 5G Module** |
| **Time box** | About 24 h (one day + the night). A and B run about 3 Claude Code windows each; C runs 1–2 |
| **Principle** | Always have a working demo. Each version is a complete, runnable prototype. The next version hardens and extends it, and never breaks it |
| **Research basis** | Research pack, documents 01–07. Thresholds follow **profile v1** (document 07): **TRAI 2026** for cellular, **Cisco/Mist** for Wi-Fi |
| **Role packs** | Detailed per-person instructions are in documents 09 (A), 10 (B) and 11 (C) |

---

## 1. What we are building

An **Android app** that records three things while the user walks:
- **Wi-Fi RSSI** of the connected network (updates about every 3 s);
- **4G/5G signal**: RSRP, RSRQ and SINR, per SIM (about every 2 s);
- **service state**: in or out of service.

Each reading is tagged with a position:
- **Indoors**, the user taps their position on a floor plan at every start, stop and turn. This is the same method G-NetTrack and Hamina use.
- **Outdoors**, the position comes from GPS.

A **Python engine on the laptop** turns the walk into:
- a **heatmap masked to walls and floors**;
- a **5-class dead-zone map**: Outage, Weak, Poor quality, Suspected performance issue, and **Insufficient data**. Every zone carries evidence counts and a confidence level.

Results appear on the phone and on a **web dashboard**, and can be exported as a PDF report.

**Why it is different:**
- It covers Wi-Fi **and** per-operator cellular (Jio and Airtel side by side).
- It labels 5G honestly (SA, NSA, or "not reported").
- It uses the TRAI 2026 legend.
- It never calls an area "dead" without evidence.

---

## 2. Final role split

| | **A: Frontend + Positioning** | **B: Wi-Fi Engine + Analysis** | **C: Cellular / 5G Module** |
|---|---|---|---|
| **One-line job** | Everything the user **sees and touches**, plus **where** each reading was taken | **What** the Wi-Fi radio says, and **what it all means** | **What** the cellular radio says, labelled correctly |
| **Owns** | `android/.../ui`, `floorplan`, `position`, `outdoor`, `preview` (rendering); `web/` | `android/.../collect`, `data`, `engine`; `backend/` | `android/.../cell` |
| **Stack** | Kotlin + Jetpack Compose; Play-services Location; MapLibre; plain JS + Leaflet | Kotlin (service, Wi-Fi, Room); Python (FastAPI, NumPy, SciPy, scikit-learn, PyKrige, Shapely) | Kotlin (TelephonyManager, TelephonyCallback, SubscriptionManager); optional netmonster-core |
| **Claude windows** | 3 (A1 phone UI + floor plan · A2 positioning + outdoor + preview · A3 web dashboard) | 3 (B1 Android collectors + storage · B2 analysis engine + server · B3 smart layer + report) | 1–2 (C1 cell module · optional C2 notes/slide) |
| **Demo part** | Live walk on stage + dashboard navigation | Results, validation and accuracy story | "India 5G reality: Jio SA vs Airtel NSA" moment |

### 2.1 Parts within each role

**A: Frontend + Positioning**

| Part |
|---|
| Floor-plan screen (tap, calibrate, walls, modes) |
| Web dashboard |
| Positioning (GPS, tap anchors, interpolation, uncertainty) |
| App screens (permissions, survey, sessions, settings) |
| On-phone preview + live view |
| Outdoor map screen |

**B: Wi-Fi Engine + Analysis**

| Part |
|---|
| Analysis core (visit-spots, IDW, 5-class engine) |
| Smart layer (kriging/GP, spatial CV, comparison) |
| Survey service + Wi-Fi collector |
| Laptop server + PDF report |
| Storage + export |

**C: Cellular / 5G**

| Part |
|---|
| Cell reader + cleaning |
| Dual-SIM |
| 5G mode detector |
| Outage + labels |
| TRAI classifier + quirks |
| India 5G slide |

**Overload valve.** If B falls behind, **storage + export moves to C**.

### 2.2 How the pieces connect

```
                     ┌──────────── PHONE (one Android app) ─────────────┐
 C  cell/  ──CellSample, ServiceSample──►┐                                │
 B  collect/ (SurveyService, Wi-Fi) ─WifiSample─►  B data/ (Room, export) ─┼──session JSON──► B backend/ (engine)
 A  position/ ──PositionFix, Anchor────►┘          ▲                       │                      │
 A  ui/ floorplan/ outdoor/ preview/ ── drives ───┘  ◄── results JSON ─────┼──────────────────────┘
                     └────────────────────────────────────────────────────┘
 A  web/ dashboard ◄──────────────── results JSON / report PDF ──────────── B backend/
```

---

## 3. Phase 0: Kick-off with all three people (≈ 1 hour). Do not skip this

| # | Task | Owner |
|---|---|---|
| 0.1 | Create the repo and the folder layout (§9), and add the root `CLAUDE.md` (§10) | B |
| 0.2 | Agree **contract 1: Kotlin interfaces** in `android/.../core/` (§8.1). These are `CellSample`, `ServiceSample`, `WifiSample`, `PositionFix`, `Anchor`, `CellSource`, `PositionSource` and `SampleSink` | A + B + C |
| 0.3 | Agree **contract 2: session JSON** `contracts/session_v1.schema.json` (§8.2), and **contract 3: results JSON** (§8.4) | A + B |
| 0.4 | Agree `contracts/profiles_v1.json` (thresholds, §8.3), and commit 2 hand-written fixture sessions plus 1 fixture result | A + B + C |
| 0.5 | Prepare the phones. See the checklist below | C |
| 0.6 | Pick the survey floor and get a plan image. Tape-measure 2–3 reference distances | A |
| 0.7 | Make the laptop reachable: same hotspot/LAN, FastAPI on `0.0.0.0:8000`, `GET /health` works from a phone browser | B |
| 0.8 | Agree checkpoint times (§7) and the demo story (§11) | All |

**Phone checklist (step 0.5):**
- Developer options: **Wi-Fi scan throttling OFF**.
- **Stay awake ON**.
- Location set to **Precise**.
- App exempt from battery optimisation.
- **At least 2 phones: one with Jio (5G SA) and one with Airtel (NSA).** A dual-SIM phone with both SIMs is ideal.
- Prefer a Pixel or an Exynos/MediaTek phone for NR metrics. Qualcomm Samsungs often hide NR.

**Exit criterion.** The project compiles with stub implementations of every contract interface, and the fixtures validate against the schema.

---

## 4. v1: Walking skeleton (≈ hours 1–6)

**Goal.** One end-to-end path: walk a corridor, and see the points plus a basic heatmap on the dashboard.

| Role | v1 tasks | Done when |
|---|---|---|
| **A** | <ul><li>App shell: permissions screen (FINE + COARSE together), start/stop survey, settings with the laptop IP.</li><li>Floor-plan screen: image, pan/zoom, tap = anchor, 2-tap metres-per-pixel scale.</li><li>`PositionSource`: anchors plus straight-line interpolation at 1 Hz.</li><li>Web: Leaflet `CRS.Simple` with plan overlay, coloured points, grid layer from the fixture result.</li></ul> | Taps show on the plan. The dashboard renders the fixture result |
| **B** | <ul><li>`SurveyService`: a **location-type foreground service** started from the UI.</li><li>Wi-Fi collector on a **1 s ticker**, storing only changed RSSI values.</li><li>Room storage plus JSON export (share sheet + POST `/ingest`).</li><li>Python: `/health`, `/ingest`, the **mock-data generator**, and the pipeline: time-join → 2 m grid → IDW → threshold classes.</li></ul> | A real session JSON reaches the laptop. Mock sessions produce a grid JSON |
| **C** | <ul><li>`CellSource` for **one SIM**: `TelephonyCallback` (SignalStrengths, ServiceState, CellInfo) on a background executor.</li><li>A **2 s `requestCellInfoUpdate` ticker** that keeps only fresh timestamps.</li><li>`Int.MAX_VALUE` → `null`.</li><li>Emit `CellSample` and `ServiceSample` into `SampleSink`.</li></ul> | Logcat shows RSRP changing while walking. Samples land in B's storage |

**Checkpoint v1 (all three, about 20 min).**
- A walks one corridor with 4–6 taps, and the session goes to the laptop.
- The dashboard shows Wi-Fi and cellular on **separate colour scales**, with the heatmap only near the walked path.
- **Tag `v1`.**

**Fallback.** Use share-sheet export instead of HTTP. Show points only if IDW is not ready.

---

## 5. v2: Hardened prototype (≈ hours 6–12): the minimum shippable demo

**Goal.** Trustworthy data, and an honest 5-class dead-zone map for one full floor, per Wi-Fi network and per operator.

| Role | v2 tasks | Done when |
|---|---|---|
| **A** | <ul><li>**Calibration**: 2-point scale, with an optional 3-point affine fit that shows the RMSE.</li><li>Draw the **walkable-area polygon** and **walls**.</li><li>Survey modes: **S2 continuous** and **S1 10-second stop** (progress ring).</li><li>Live view: current RSSI/RSRP, C's **5G mode badge**, SIM/operator picker.</li><li>**On-phone preview**: render B's on-device grid with the class overlay.</li><li>Dashboard: class layer (grey hatch for INSUFFICIENT), clickable zones with reasons, Wi-Fi / per-operator toggles, TRAI legend, colour-blind-safe palette.</li></ul> | A whole-floor survey is possible on the phone. A non-expert can read why a zone is red |
| **B** | <ul><li>**Quality gate**: range checks, staleness, duplicates, `null_reason`.</li><li>`FLAG_KEEP_SCREEN_ON` handling in the service.</li><li>On-device `engine/`: grid median + IDW on `FloatArray` (A renders it).</li><li>Python: **visit-spot aggregation**; mask to the polygon; per floor; cells beyond R → INSUFFICIENT; **wall-penalised IDW**.</li><li>**5-class engine**: evidence gate ≥ 3 spots, Wilson LB > 0.5, outage only with ≥ 2 sessions + a 30 s dwell, severity, confidence, reason.</li><li>`/analysis/run`, `/runs/{id}/grid`, `/zones`.</li><li>Unit tests plus a synthetic-truth test.</li></ul> | All tests pass. Every zone has class, evidence, period, severity, confidence and reason |
| **C** | <ul><li>**Dual-SIM**: one callback per `createForSubscriptionId` with strong references; tag `sub_id`; active data SIM.</li><li>**5G mode detector**: `NR_SA / NR_NSA / LTE / 2G`. Read NR from both `CellInfoNr` **and** `SignalStrength.getCellSignalStrengths()`, and set `nr_reported`.</li><li>**Operator labels** (MCC-MNC → Jio/Airtel/Vi/BSNL).</li><li>**Outage detector** per SIM.</li></ul> | Two operators appear as separate targets. Airtel NSA shows "NR not reported" instead of a gap |

**Checkpoint v2 (about 30 min).**
- A surveys the **whole floor** in S2 mode, plus S1 dwells at 3–5 suspect spots, with a dual-SIM phone.
- B runs the analysis.
- Unvisited rooms must show as **INSUFFICIENT**, with no colour leaking through walls, and at least one weak zone found **per operator**.
- **Tag `v2`.** This is the version to fall back to.

**Fallback.** Drop walls and keep the polygon mask plus the 5 classes. Keep a single SIM if dual-SIM breaks.

---

## 6. v3: Smart & validated (≈ hours 12–18)

**Goal.** Add uncertainty, proof of accuracy and breadth: scans, outdoor, performance, and the Jio-vs-Airtel showcase.

| Role | v3 tasks | Done when |
|---|---|---|
| **A** | <ul><li>**Outdoor mode**: Fused location at 1 Hz, reject accuracy > 15 m, MapLibre + OpenFreeMap map with live coloured points.</li><li>Position **uncertainty** grows with distance from the nearest tap (shown and exported).</li><li>Dashboard: **uncertainty layer**, **before/after comparison view**, **Jio vs Airtel side-by-side view**, outdoor map, report-download button.</li></ul> | A 5 min outdoor loop renders. The comparison view works |
| **B** | <ul><li>Wi-Fi **scan layer**: passive results + scan budget, HMAC-hashed BSSIDs, **co-channel count** at ≥ −82 dBm (feeds the Wi-Fi "poor quality" class).</li><li>**Performance probe**: 5 × TCP/HTTPS RTT to the laptop `/ping` per S1 spot (feeds class 4).</li><li>**Kriging (PyKrige) and GP (scikit-learn)** with SD maps, and P(weak).</li><li>**Spatial CV** (buffered leave-one-spot-out, leave-room-out) comparing IDW, wall-IDW, kriging and GP, with **block-bootstrap 95 % CIs**.</li><li>**Survey comparison** (Δ per cell).</li><li>**PDF report**.</li></ul> | The validation table is generated from logged runs, with no hand-typed numbers |
| **C** | <ul><li>**Band / ARFCN / PCI labels**.</li><li>**Stuck-value flags** (e.g. SINR constant at 30).</li><li>Optional **netmonster-core** cross-check.</li><li>**TRAI 2026 classifier** helper (shared with B's profile).</li><li>Collect the **Jio-vs-Airtel same-corridor dataset**.</li><li>Write the **India 5G reality** slide.</li></ul> | The side-by-side operator dataset is ingested. The slide is drafted |

**Checkpoint v3 (about 30 min).**
- The report includes:
  - the validation table (IDW vs kriging vs GP, spatial CV, CIs);
  - the device offset between 2 phones (2 phones side by side at 3 spots, 2 min each);
  - one zone **confirmed across 2 sessions**.
- **Tag `v3`.**

**Decision rule.** Adopt kriging or GP as the default **only if** its ΔRMSE CI versus IDW excludes 0. Otherwise keep IDW and say so.

---

## 7. v4: Demo freeze (≈ hours 18–22) + buffer (22–24)

| Task | Owner |
|---|---|
| **Feature freeze.** Bug fixes only | All |
| Record the final demo dataset (2 floor sessions + 1 outdoor loop + the Jio/Airtel corridor), plus a **screen recording** of a full walk as backup | A (walks) + C (cell phones) |
| Final report and validation figures from tagged code | B |
| Slides (≤ 8): problem → what phones can measure → method → live demo → results with CIs → India 5G reality → limits → roadmap | B (results), C (5G slide), A (screenshots) |
| README: setup, phone checklist, how to run, limitations | A |
| Final APK on all demo phones; phones charged; power banks ready | A + C |
| **Two timed rehearsals** of §11 | All |
| Tag `v4-demo`. Sleep 1–2 h | — |

### Timeline at a glance
```
Hour:  0    1          6             12             18        22   24
       |-P0-|---- v1 ----|----- v2 -------|----- v3 -------|- v4 -|buf|
A:      kick  shell+plan    calib+walls     outdoor+uncert   demo walk
              +positions    +preview+dash   +compare views   +README
B:      kick  service+WiFi  quality+5-class scans+probe      report
              +mock+IDW     +wall-IDW+tests +kriging/GP+CV   +figures
C:      kick  1-SIM cells   dual-SIM+5G     bands+TRAI       5G slide
        +phones             mode+outage     +Jio/Airtel data
Sync:        ▲v1 (H6)       ▲v2 (H12)       ▲v3 (H18)         ▲rehearse
```

**Rule.** At each ▲, everyone stops, merges, runs the full pipeline on real data and tags the version. If a phase overruns by more than 1 h, cut that phase's lowest-priority item.

---

## 8. Contracts (written in Phase 0)

### 8.1 Kotlin interfaces: `android/app/src/main/java/org/signalmap/core/`

```kotlin
data class WifiSample(val tMs: Long, val src: String /*connected|scan*/, val bssidH: String?, val ssid: String?,
                      val rssi: Int?, val freqMhz: Int?, val txMbps: Int?, val scanAgeMs: Long?)
data class CellSample(val tMs: Long, val modemTsMs: Long?, val subId: Int, val mccMnc: String?, val operator: String?,
                      val rat: String /*LTE|NR|GSM|WCDMA*/, val mode: String /*NR_SA|NR_NSA|LTE|2G*/, val serving: Boolean,
                      val rsrp: Int?, val rsrq: Int?, val sinr: Int?, val ssRsrp: Int?, val ssRsrq: Int?, val ssSinr: Int?,
                      val pci: Int?, val arfcn: Int?, val band: String?, val nrReported: Boolean, val flags: List<String>)
data class ServiceSample(val tMs: Long, val subId: Int, val state: String /*IN_SERVICE|OUT_OF_SERVICE|EMERGENCY_ONLY|POWER_OFF*/)
data class Anchor(val tMs: Long, val xM: Double, val yM: Double, val kind: String /*tap|dwell_start|dwell_end*/)
data class PositionFix(val tMs: Long, val src: String /*tap|interp|gps*/, val xM: Double?, val yM: Double?,
                       val lat: Double?, val lon: Double?, val accM: Float?, val uncM: Float)

interface SampleSink { fun wifi(s: WifiSample); fun cell(s: CellSample); fun service(s: ServiceSample);
                       fun anchor(a: Anchor); fun position(p: PositionFix) }      // implemented by B
interface CellSource { fun start(sink: SampleSink); fun stop(); fun subscriptions(): List<Pair<Int, String>> } // by C
interface PositionSource { fun start(sink: SampleSink); fun stop(); fun tap(xM: Double, yM: Double) }        // by A
```

**Conventions.**
- `tMs` is milliseconds since session start, on the `elapsedRealtime` base.
- A missing value is `null`, never 0.
- BSSIDs and cell IDs are hashed with HMAC-SHA256 using a per-project key.

### 8.2 Session JSON: `contracts/session_v1.schema.json` (summary)

```json
{
  "schema_version": "1.0",
  "session": {"session_id":"uuid","app_version":"0.1.0",
    "device":{"anon_id":"uuid","manufacturer":"Google","model":"Pixel 8","android":"16"},
    "started_utc":"2026-12-09T01:02:03Z","mode":"indoor|outdoor","protocol":"S1|S2|S3",
    "floor_id":"bldgA-f2","scan_throttle_disabled":true,
    "targets":[{"kind":"wifi","ssid":"Hostel-Net"},{"kind":"cell","sub_id":1,"operator":"Jio"},{"kind":"cell","sub_id":2,"operator":"Airtel"}]},
  "floor": {"floor_id":"bldgA-f2","image":"bldgA-f2.png","w_px":2400,"h_px":1600,
    "calibration":{"points":[{"px":100,"py":200,"x_m":0,"y_m":0}],"affine":[0.02,0,0,-0.02,0,0],"rmse_m":0.4},
    "accessible_area":[[0,0],[48,0],[48,30],[0,30]],"walls":[[[10,0],[10,12]]],
    "rooms":[{"id":"R201","poly":[[0,0],[10,0],[10,12],[0,12]]}]},
  "anchors":[...Anchor], "positions":[...PositionFix],
  "wifi":[...WifiSample], "cell":[...CellSample], "service":[...ServiceSample],
  "probes":[{"t_ms":5000,"n":5,"ok":5,"rtt_med_ms":41,"jitter_ms":6}]
}
```

### 8.3 Thresholds: `contracts/profiles_v1.json` (A, B and C all load this one file)

```json
{
  "version": "v1",
  "wifi_rssi":  {"excellent": -67, "good": -72, "fair": -80, "unusable": -85, "source": "Cisco VoWLAN / Mist SLE / Cisco CHD"},
  "lte_rsrp":   {"excellent": -85, "good": -100, "fair": -110, "source": "TRAI Reg. 13 of 2026"},
  "nr_ss_rsrp": {"excellent": -85, "good": -100, "fair": -110, "source": "TRAI Reg. 13 of 2026"},
  "lte_rsrq_poor": -15, "sinr_poor": 0,
  "perf": {"rtt_med_ms": 150, "loss_pct": 2},
  "evidence": {"min_spots": 3, "wilson_lb": 0.5, "outage_min_sessions": 2, "outage_dwell_s": 30, "at_risk_fraction": 0.25},
  "grid": {"indoor_m": 2, "outdoor_m": 20, "idw_p": 2, "idw_k": 8, "idw_R_indoor_m": 6, "wall_gamma": 0.3}
}
```

### 8.4 Results JSON (B → A's phone preview and web dashboard)

```json
{"run_id":"…","floor_id":"bldgA-f2","target":"cell:Jio","algorithm":"idw_wall","cell_m":2,
 "cells":[{"x":4,"y":6,"value":-112.0,"sd":null,"n_spots":4,"n_sessions":2,"class":"WEAK","severity":"minor",
           "confidence":"MEDIUM","reason":"4/4 spots below -110 dBm (TRAI Limited/No); Wilson LB 0.51"}],
 "zones":[{"id":"Z1","class":"WEAK","polygon":[[…]],"n_spots":6,"period":["…","…"],"reason":"…"}],
 "validation":{"scheme":"buffered_LOO r=4m","rmse_db":null,"ci95":null}}
```

---

## 9. Repository layout and ownership

```
signalmap/
├── CLAUDE.md                           # shared rules (§10)
├── contracts/                          # all three; change only by agreement
│   ├── session_v1.schema.json  profiles_v1.json  fixtures/
├── android/app/src/main/java/org/signalmap/
│   ├── core/        (A+B+C)  shared data classes + interfaces (§8.1)
│   ├── ui/          (A)      screens, permissions, settings, sessions
│   ├── floorplan/   (A)      plan view, calibration, walls, survey modes
│   ├── position/    (A)      PositionSource: GPS, anchors, interpolation, uncertainty
│   ├── outdoor/     (A)      MapLibre screen
│   ├── preview/     (A)      renders on-device grid + classes
│   ├── collect/     (B)      SurveyService, WifiCollector, Probe, QualityGate
│   ├── data/        (B)      Room, SampleSink impl, export, upload
│   ├── engine/      (B)      on-device grid median + IDW + rules (pure Kotlin)
│   └── cell/        (C)      CellSource impl, dual-SIM, mode detector, labels, TRAI helper
├── backend/         (B)      api/, analysis/, report/, tests/
├── web/             (A)      index.html, app.js (Leaflet), styles.css
├── experiments/     (B; C for operator data)
├── slides/          (B, C, A)
└── docs/                     research pack + plans
```

**Parallel-window rule.**
- Each Claude window edits **only its own folders**.
- Changes in `core/` and `contracts/` need a quick agreement and an announcement.
- Commit small and often, and pull at each checkpoint.

---

## 10. Root `CLAUDE.md` (paste in Phase 0)

```markdown
# SignalMap — shared rules for every Claude window
- Contracts live in contracts/ and android/.../core/ — never change them without the team agreeing.
- Edit ONLY the folders your window owns (docs/08 §9). Need a change elsewhere? Say so instead.
- Thresholds come from contracts/profiles_v1.json — never hard-code dBm values.
- Wi-Fi and cellular stay separate everywhere (tables, thresholds, colours). Never compare RSSI with RSRP.
- Missing radio values are null (Int.MAX_VALUE/UNAVAILABLE → null), never 0.
- Never label an area dead without the evidence gate; unvisited = INSUFFICIENT.
- "NR not reported" is a phone limitation, not a coverage gap — label it so.
- Keep it simple: minimum code for the current phase; no speculative features.
- Every change ships with a quick check (unit test or a run on a fixture) before commit.
- Never store passwords, traffic, IMEI/IMSI or phone numbers; hash BSSIDs/cell IDs with HMAC.
```

---

## 11. Demo script (≈ 5 minutes)

1. **Problem (30 s, B).** "Indoor dead zones are invisible. Operator maps are outdoor-only and overstate coverage."
2. **Reality (30 s, B).** What a phone can really measure: Wi-Fi about every 3 s, cell about every 2 s, scans throttled, iOS cannot measure at all. That is why we built on Android.
3. **Live walk (90 s, A).**
   - A walks 15–20 m, tapping at each turn.
   - The phone preview fills in, and the dashboard updates.
4. **India 5G reality (45 s, C).**
   - The same corridor shown for Jio (SA, real NR metrics) and Airtel (NSA, "NR not reported").
   - The TRAI 2026 legend.
5. **Results and proof (75 s, B).**
   - Click a red zone to show its reason and evidence.
   - Grey INSUFFICIENT areas: "we refuse to guess".
   - The validation table with CIs, the device offset, and the zone confirmed across 2 sessions.
6. **Limits and roadmap (30 s, A).** NR is hidden on some phones, there is no Wi-Fi SNR on Android, and the next steps.

**Backup.** If the live walk fails, play the screen recording and use the pre-recorded sessions.

---

## 12. Fallbacks

| Problem | Quick fix | Owner |
|---|---|---|
| Phone cannot reach the laptop | Share-sheet export → drag-drop upload on the dashboard | B / A |
| Scan throttling cannot be disabled | Use connected RSSI only (the core metric) | B |
| NR missing | Use LTE as primary; label NR "not reported" | C |
| Cell callbacks stall (e.g. Xiaomi) | The 2 s polling ticker already covers this; check timestamps | C |
| OEM kills the service | Battery exemption; keep the screen on; app in the foreground | B |
| Floor plan not to scale | Affine fit with 3–4 points; recalibrate if RMSE > 1 m, **before** surveying | A |
| Kriging/GP unstable | Keep IDW and state the decision rule | B |
| Dual-SIM breaks | Use single SIM; show the two operators on two phones | C |
| Out of time | **Ship v2** | All |
| Merge conflict | Someone edited outside their folder: revert and ask the owner | — |

---

## 13. After the hackathon: v5+

| Version | Adds |
|---|---|
| v5 | PostgreSQL + PostGIS, auth, multi-project sync, DPDP consent and erasure flows |
| v6 | Regression kriging with a multi-wall trend; geodesic IDW; DBSCAN zone polygons |
| v7 | PDR-assisted interpolation between taps; Wi-Fi RTT where the APs support FTM |
| v8 | Full validation study: dense ground truth, precision/recall/IoU, leave-floor/building-out CV, threshold-vs-experience calibration |
| v9 | Raspberry Pi reference sensor (Wi-Fi + LTE modem) |
| v10 | Publish an anonymised indoor Wi-Fi + cellular dataset with labelled dead zones |
