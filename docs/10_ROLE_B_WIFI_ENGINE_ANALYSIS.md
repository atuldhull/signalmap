# Role B: Wi-Fi Engine + Analysis
## SignalMap role pack: the data pipeline, from the Wi-Fi radio to the dead-zone verdict

| | |
|---|---|
| **One-line job** | Run the survey service, collect Wi-Fi, store and export every sample, and turn sessions into heatmaps and honest dead-zone classes |
| **You own** | `android/.../collect`, `data`, `engine`; `backend/`; `contracts/` (as keeper; changes need A + C to agree) |
| **You do not touch** | `ui`, `floorplan`, `position`, `outdoor`, `preview`, `web/` (A) and `cell/` (C). Ask the owner instead |
| **Claude windows** | **B1** Android collectors + storage · **B2** analysis + server · **B3** smart layer + report |
| **Demo part** | Problem and phone reality (opening), and the results with confidence intervals |
| **Read first** | Doc 08 §2–§9. Doc 07 §1–§3 (Android rates and quirks), §8 (interpolation benchmark), §12 (profile v1). Doc 04 Parts C–D (interpolation, dead-zone taxonomy). Doc 05 Part B (spatial CV) |

---

## 1. Your parts

| Part | Phase |
|---|---|
| Analysis core (visit-spots, IDW, 5-class engine) | v1–v2 |
| Smart layer (kriging/GP, spatial CV, comparison) | v3 |
| Survey service + Wi-Fi collector | v1–v3 |
| Laptop server + PDF report | v1–v4 |
| Storage + export | v1 |

**Overload valve.** If you fall behind, hand **storage + export** to C.

---

## 2. Interfaces: what you give and what you get

| Direction | Item | From / to |
|---|---|---|
| **You implement** | `SampleSink` (`wifi`, `cell`, `service`, `anchor`, `position`) | Called by C's `CellSource` and A's `PositionSource` |
| **You call** | `CellSource.start(sink)/stop()`, `PositionSource.start(sink)/stop()` from `SurveyService` | C and A |
| **You export** | Session JSON (`contracts/session_v1.schema.json`), including A's floor geometry | To your own backend |
| **You produce** | On-device grid (`engine/`, `FloatArray`) | A's phone preview |
| **You serve** | `/health`, `/ingest`, `/ping`, `/analysis/run`, `/runs/{id}/grid`, `/zones`, `/report` | A's web dashboard |
| **You load** | `contracts/profiles_v1.json` (thresholds, evidence gate, grid params) | Shared |

---

## 3. Phase-by-phase tasks

### Phase 0 (all together, ≈ 1 h)
- [ ] Create the repo, the folder layout (doc 08 §9) and the root `CLAUDE.md` (doc 08 §10).
- [ ] Lead the contracts agreement. Write `core/` data classes and interfaces, the session schema, `profiles_v1.json`, **2 hand-written fixture sessions and 1 fixture result**.
- [ ] Make the laptop reachable: same hotspot, FastAPI on `0.0.0.0:8000`, and `GET /health` opens from a phone browser.

### v1: walking skeleton (hours 1–6)

| Window | Task | Done when |
|---|---|---|
| B1 | **`SurveyService`**: <ul><li>foreground service of type `location`, started from A's visible "Start walk" button;</li><li>calls `start(sink)` on C's and A's sources.</li></ul> | The notification stays up during a 10 min walk |
| B1 | **Wi-Fi collector**: <ul><li>connected AP via `NetworkCallback(FLAG_INCLUDE_LOCATION_INFO)`;</li><li>`WifiInfo` read on a **1 s ticker**, storing only **changed** RSSI values (the platform polls about every 3 s anyway).</li></ul> | RSSI values appear in storage while walking |
| B1 | **Room storage + export**: <ul><li>batched inserts;</li><li>session JSON exported via the share sheet **and** POST `/ingest`.</li></ul> | A session file reaches the laptop |
| B2 | **Python backend**: <ul><li>`/health`, `/ingest`;</li><li>**mock-data generator** (log-distance model + walls + noise) so analysis work never waits on the phone;</li><li>pipeline: time-join → 2 m grid → IDW (p=2, k=8, R=6 m) → threshold classes.</li></ul> | Mock sessions produce a grid JSON that A's dashboard renders |

**Checkpoint v1.** A real session reaches the laptop, and the dashboard shows it.

### v2: hardened (hours 6–12)

| Window | Task | Done when |
|---|---|---|
| B1 | **Quality gate**: <ul><li>range checks;</li><li>staleness (`scanAgeMs`, cell timestamps);</li><li>duplicates;</li><li>a `null_reason` for every empty value.</li></ul> Also `FLAG_KEEP_SCREEN_ON` handling | Bad values are flagged, never silently dropped |
| B1 | **On-device `engine/`**: grid median + IDW on `FloatArray`, fast enough for the preview (< 1 s) | A's preview renders it |
| B2 | **Spatial pipeline**: <ul><li>**visit-spot aggregation** (merge samples within about 1 m and 10 s into one spot);</li><li>mask the grid to the walkable polygon, per floor;</li><li>cells beyond R → INSUFFICIENT;</li><li>**wall-penalised IDW** (γ = 0.3 per wall crossed).</li></ul> | No colour leaks through walls or into unvisited rooms |
| B2 | **5-class engine**: OUTAGE, WEAK, POOR_QUALITY, PERF_SUSPECT, INSUFFICIENT. <ul><li>Evidence gate: ≥ 3 visit-spots.</li><li>Wilson lower bound of P(below threshold) > 0.5.</li><li>OUTAGE only with ≥ 2 sessions **and** a ≥ 30 s dwell.</li><li>Each zone gets severity, confidence and a plain-language reason.</li></ul> | Every zone carries all six fields |
| B2 | Endpoints `/analysis/run`, `/runs/{id}/grid`, `/zones`. Unit tests plus a **synthetic-truth test** (mock data with a known dead zone must be found) | All tests pass |

**Checkpoint v2.** The whole-floor survey is analysed. Unvisited rooms show INSUFFICIENT, and at least one weak zone is found per operator. **Tag `v2`.**

### v3: smart & validated (hours 12–18)

| Window | Task | Done when |
|---|---|---|
| B1 | **Wi-Fi scan layer**: <ul><li>passive `SCAN_RESULTS_AVAILABLE` results plus an active-scan budget (4 per 2 min if throttling is on);</li><li>**HMAC-hash BSSIDs** with a per-project key;</li><li>**co-channel count** of APs at ≥ −82 dBm (feeds POOR_QUALITY).</li></ul> | Scan rows are stored, with no raw BSSIDs |
| B1 | **Performance probe**: at each S1 stop, 5 × TCP/HTTPS RTT to the laptop `/ping` (feeds PERF_SUSPECT). Not M-Lab: NDT7 publishes the client IP under CC0 | RTT medians are attached to spots |
| B3 | **Kriging (PyKrige) and GP (scikit-learn)**, each with an SD map and P(weak) per cell | Both produce grids + SD |
| B3 | **Spatial CV**: <ul><li>buffered leave-one-spot-out;</li><li>leave-room-out (if A drew rooms);</li><li>compare IDW, wall-IDW, kriging and GP;</li><li>**block-bootstrap 95 % CIs** on RMSE.</li></ul> | The validation table is generated from logged runs, with no hand-typed numbers |
| B3 | **Survey comparison**: Δ per cell between two sessions (before/after, or Jio vs Airtel) | A's comparison view renders it |
| B3 | **PDF report**: map, zones, validation table, device offset, limitations | `/report` returns a PDF |

**Decision rule.** Adopt kriging or GP as the default **only if** its ΔRMSE CI versus IDW excludes 0. Otherwise keep IDW and say so.

### v4: demo freeze (hours 18–22)
- [ ] Generate the final report and validation figures from the tagged code.
- [ ] Prepare the results slides: map, zones, validation table with CIs, device offset.
- [ ] Keep a **pre-computed results bundle** in case the live laptop fails.
- [ ] Do two timed rehearsals.

---

## 4. Key technical notes (from the research)

1. **Scan throttling.** 4 scans per 2 min in the foreground, 1 per 30 min in the background. Turn the developer toggle off on demo phones, but code for it being on (doc 07 §1).
2. **The connected-AP RSSI is the main signal.** It refreshes about every 3 s (6 s when stationary with strong signal), so do not claim higher rates.
3. **Callbacks need strong references.** Keep collectors as fields of the service, not locals.
4. **Android 17** requires `ACCESS_LOCAL_NETWORK` to reach the laptop on the LAN, so keep `targetSdk ≤ 36` for the hackathon.
5. **Samples are correlated.** A walk produces many near-duplicate readings. Use visit-spots and n_eff = n(1−ρ)/(1+ρ) before computing any confidence.
6. **Thresholds (profile v1).** Wi-Fi −67 / −72 / −80 / −85 dBm. Cellular follows TRAI 2026: ≥ −85 / −100 / −110. Wi-Fi and cellular use **separate scales**; never mix them on one colour bar.
7. **No noise floor on Android.** Wi-Fi "SNR" cannot be measured, so POOR_QUALITY uses co-channel count and RTT instead.
8. **Privacy (DPDP Act 2023 / Rules 2025).** Hash BSSIDs, strip SSIDs from shared exports when requested, and keep data on the laptop.

---

## 5. Starter prompts for your Claude windows

| Window | Prompt (v1; for later phases, swap in the rows of that phase's table) |
|---|---|
| **B1** | "You own `android/.../collect`, `data` and `engine`. Build `SurveyService`: a foreground service of type location, started from the UI, that implements `SampleSink` from `core/` and starts the `CellSource` and `PositionSource`. Add a Wi-Fi collector: `NetworkCallback(FLAG_INCLUDE_LOCATION_INFO)` for the connected AP, 1 s ticker storing only changed RSSI. Room storage with batched inserts; export the session JSON matching `contracts/session_v1.schema.json` via the share sheet and POST /ingest. Keep callbacks as strong references. targetSdk 36. Do not edit other folders." |
| **B2** | "You own `backend/`. FastAPI on 0.0.0.0:8000 with /health, /ingest, /ping. Write a mock-session generator (log-distance path loss + walls + Gaussian noise) matching the session schema. Pipeline: time-join samples to positions, aggregate visit-spots, 2 m grid masked to the walkable polygon, IDW (p=2, k=8, R=6 m; beyond R = INSUFFICIENT), then classes from `contracts/profiles_v1.json`. Output the results JSON in `contracts/`. pytest, including a synthetic-truth test where a planted dead zone must be found." |
| **B3** | "You own `backend/smart` and `backend/report`. Add kriging (PyKrige) and GP (scikit-learn) with SD maps and P(weak). Spatial CV: buffered leave-one-spot-out and leave-room-out, comparing IDW, wall-IDW, kriging and GP, with block-bootstrap 95 % CIs. Generate the validation table from logged runs only. Add a per-cell survey comparison and a PDF report endpoint." |

---

## 6. Your demo lines
- **Opening (60 s).** "Dead zones cost people calls and classes. Phones can measure signal, but not perfectly: Wi-Fi scans are throttled and some 5G is hidden. We designed around those limits."
- **Results (60 s).** "Here are the zones, each with evidence and a reason. Our validation compares four interpolation methods with spatial cross-validation and 95 % confidence intervals, and we only use a fancier method if it actually wins."
