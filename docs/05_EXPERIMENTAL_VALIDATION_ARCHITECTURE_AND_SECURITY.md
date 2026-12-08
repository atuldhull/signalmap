# 05 — Experimental Validation, Architecture and Security
## SignalMap (COMSOC-SW-03)

| | |
|---|---|
| **Document** | 5 of 6 |
| **Scope** | Validation methodology, spatial cross-validation, metrics, experiments, workflows, system architecture, database, API design, security and privacy |
| **Citations** | `[ID]` → registry in document 06 |
| **Findings** | No experimental findings are reported here. Every result is pending until it is measured. |

---

## Part A: Validation strategy

### A.1 Measurement validation experiments
All experiments log device model, Android version, throttling-toggle state, time and protocol. Each is repeated on **≥ 3 device models** where possible.

| ID | Question | Design | Metric | Output used for |
|---|---|---|---|---|
| **E1** Static repeatability | How noisy is one spot? | Phone fixed on a tripod at 3 spots (strong, medium, weak), 5 min each, ×3 times of day | Within-spot SD, autocorrelation ρ (lag 1 s), drift | Dwell time; n_eff (Q1, Q5) |
| **E2** Sampling cadence | How often do values actually update? | Log raw callback/poll timestamps for connected RSSI, `requestCellInfoUpdate`, `SignalStrengthsListener` and scans | Median inter-update interval; % stale reads | Sampling design (Q1–Q3) |
| **E3** Device offset | How do the phones differ? | All phones side by side at ≥ 3 spots, 2 min each, rotated positions; optional RPi/laptop reference | Offset and slope per model, with 95% CI (bootstrap) | Calibration table |
| **E4** Orientation and body effect | Does heading matter? | Same spot, 4 headings × 60 s, held vs on a tripod | Δ dB by heading | Protocol S1 rule (rotate/average) |
| **E5** Temporal variation | Is a map stable? | Re-survey the same route at different times and days | Per-spot Δ distribution; RSRQ vs hour | Minimum sessions; re-survey guidance |
| **E6** Threshold vs user outcome | Do the thresholds predict failure? | At each S1 spot: probe success, page-load time, optional voice-call setup | ROC/F1 of each threshold profile for the "unusable" outcome | Threshold calibration (document 04 §D.3) |
| **E7** Location accuracy | How good are the positions? | Survey known surveyed marks: tape-measured indoor points; outdoor points from a map or GNSS reference | Position error (m): checkpoint tap, S2 interpolation, GPS outdoors | `pos_uncertainty_m` model |
| **E8** Battery | Survey cost | 30 min survey sessions, screen on | %/hour by configuration | User guidance |
| **EQ7** NR visibility | Can NR metrics be read in NSA areas? | Log `CellInfoNr` presence vs `TelephonyDisplayInfo` | % of samples with NR metrics | NR feature scope |

### A.2 Heatmap (interpolation) validation
- **Algorithms compared**:
  - Baselines: (0) mean of training data, (1) nearest neighbour.
  - (2) IDW (p, R tuned).
  - (3) Wall-penalised IDW.
  - (4) Ordinary kriging.
  - (5) GP regression.
  - (6) Regression kriging (Stage 8).
  - (7) Random forest (Stage 9).
- **Metrics** (in dB, on held-out visit-spots):
  - MAE = (1/n) Σ |ẑᵢ − zᵢ|
  - RMSE = √[(1/n) Σ (ẑᵢ − zᵢ)²]
  - R² = 1 − SS_res/SS_tot
  - Bias = mean(ẑ − z)
- **Uncertainty calibration** (GP/kriging): the fraction of held-out points inside the 68% and 95% predictive intervals (target ≈ 0.68 and 0.95), and the mean negative log predictive density.
- **Noise floor**: the within-spot SD from E1. No interpolator can beat the measurement noise, so RMSE must be interpreted relative to it.
- **Spatial error map**: plot residuals by location to reveal systematic errors, such as behind walls.

### A.3 Dead-zone validation
- **Ground truth**: a separate, dense **S1 survey** (≤ 2 m grid) of selected floors. It is labelled with the same classification rules, but with much more evidence (≥ 3 sessions, ≥ 2 devices). Outage labels are confirmed with protocol S4.
- **Test**: classify from a **sparse** survey (a realistic user walk), then compare the result to the ground truth, cell by cell.
- **Metrics**:
  - Per class: precision, recall, F1, plus the confusion matrix across 6 labels (5 classes + OK).
  - False-positive rate (OK cells called dead) and false-negative rate (dead cells missed). False negatives on outages matter most to users; false positives matter most for credibility. Report both.
  - **Spatial IoU** per dead-zone polygon: |A ∩ B| / |A ∪ B|.
  - **Abstention rate**: the % of cells labelled "insufficient data". Report coverage-vs-accuracy curves, because a system that abstains everywhere is trivially precise.

### A.4 Spatial validation (mandatory)
**Why.** Consecutive walk samples and neighbouring spots are spatially autocorrelated. A random train/test split puts near-duplicates on both sides, so the reported error is too optimistic. Roberts et al. show random CV underestimates error under autocorrelation [P16]. Ploton et al. show apparent skill disappearing under spatial CV [P18].

| Prediction objective | Validation scheme | Notes |
|---|---|---|
| Unmeasured spots **within** a surveyed floor (the heatmap use case) | **Buffered leave-one-spot-out**: hold out a spot plus all training spots within radius r. Or **spatial k-fold** with blocks of size ≈ the residual variogram range | r and block size come from the empirical variogram (Q6) [P17] |
| A **room** never visited | **Leave-room-out** | Measures room-level extrapolation |
| A **different floor** of the same building | **Leave-floor-out** | Only regression kriging or physics models can be expected to transfer |
| A **new building** | **Leave-building-out** (≥ 3 buildings) | Expect poor transfer. Report it honestly |
| The same place at a **later time** | **Temporal hold-out** (train on session t, test on t+1) | Map validity over time |

**Pitfalls and how they are handled:**
- **Blocks that are too large force extrapolation**, so error is overestimated for an interpolation task [P16, P32]. Match the block size to the *intended* use: the heatmap fills gaps of about corridor scale, so block size ≈ typical gap between walked paths. Report results for 2–3 block sizes as a **sensitivity analysis**.
- **Hyperparameter tuning** (IDW p, R, wall γ, GP kernel) must happen inside the training folds only (nested CV).
- **Area of applicability**: report test error separately for test points inside and outside the training area of applicability [P19].
- **Device leakage**: when evaluating device generalisation, use leave-device-out.

### A.5 Statistics and reporting
- **Confidence intervals**: report every metric with a 95% CI from a **block bootstrap** (resample spatial blocks, not points), 1,000 replicates.
- **Model comparison**: paired differences per fold, with a CI. A model is "better" only if the CI of ΔRMSE excludes 0.
- **Device-level and environment-level tables**: break metrics down by device model, band (2.4/5 GHz), LTE vs NR, building type and time of day.
- **Sensitivity analysis**: thresholds ±3 dB; minimum spots 3/4/5; IDW p ∈ {1, 2, 3}; block size.
- **Reproducibility**:
  - Every `analysis_run` stores the algorithm, parameters, code version (git hash), data snapshot ID and random seed.
  - Notebooks and scripts are versioned.
  - The raw data export plus analysis config regenerates every figure.
- **Honesty rule**: no metric appears in a report or presentation unless it comes from a logged `analysis_run`. Do not fabricate results.

---

## Part B: User workflows

### B.1 Workflow 1: Outdoor survey
| Step | UI / system behaviour | Notes |
|---|---|---|
| 1 Permissions | Onboarding explains *why* location is needed (Wi-Fi/cell APIs require it [A2, A8]). The app requests FINE location, phone state and notifications. **No background location.** | DPDP notice and consent (Part E) |
| 2 Select target | Wi-Fi (current SSID) or cellular (SIM/operator), or both | Separate pipelines |
| 3 Start | Starts the location foreground service with a persistent notification | `foregroundServiceType="location"` [A19] |
| 4 Walk | Live map: points coloured by value; current reading; GPS accuracy badge; scan budget indicator | Warns if accuracy is > 15 m |
| 5 Association | Samples are joined to the nearest-in-time position fix (|Δt| ≤ 1 s) | Stale-data rules |
| 6 Map | Grid view + raw points; "insufficient data" hatch | Document 04 |
| 7 Dead zones | Class overlay with tappable reasons | |
| 8 Export | Report (HTML/PDF), CSV, GeoJSON | Coarsening option for sharing |

### B.2 Workflow 2: Indoor survey
| Step | Behaviour |
|---|---|
| 1 Create building | Name, optional location on the map |
| 2 Upload plan | Image picker; stored locally |
| 3 Select floor | Level index |
| 4 Calibrate | Two-point scale, or affine with ≥ 3 points; shows RMSE; draw the accessible area; optional walls |
| 5 Collect | Choose protocol S1 (stop and measure) or S2 (walk with checkpoints). S1 shows a 10 s progress ring |
| 6 Record | Tap location. The app shows the n collected and any stale-data warnings |
| 7 View heatmap | Masked per-floor IDW; toggle raw points |
| 8 Identify | Class overlay; list of zones with severity and confidence |
| 9 Save | Local save; optional sync |

### B.3 Workflow 3: Survey comparison
1. Open previous surveys, filtered by building, floor and network target.
2. Select two periods, or two networks (e.g. SSID A vs B; Jio vs Airtel).
3. The system computes the per-cell difference of medians and its SE. Δ is "significant" if |Δ| > 2·SE_diff **and** both cells pass the evidence gate.
4. The difference map shows improved, deteriorated, unchanged and not comparable (insufficient data).
5. Export the comparison report.

---

## Part C: System architecture

### C.1 Technology choices
| Layer | Choice | Why (requirement-driven) | Alternatives rejected |
|---|---|---|---|
| Mobile collector | **Kotlin, native Android SDK, Jetpack Compose** | All measurement APIs are Android-native. Needs foreground services and permission control. iOS cannot collect anyway (document 03) | Flutter/React Native: every API would need a platform channel, for no cross-platform gain |
| Cellular helper | **netmonster-core** (Apache-2.0) [G3] + raw API fallback | Normalises RIL quirks and NSA detection | Hand-rolled parsing only |
| On-device storage | **Room (SQLite)** | Offline-first; transactional; same schema as the server | — |
| On-device map | **MapLibre Native Android** (outdoor); Compose Canvas with image + overlay (indoor) | Free; OSM-compatible | Google Maps (key and cost) |
| Backend API | **Python FastAPI** | Same language as the analysis stack; async; OpenAPI docs generated automatically | Node.js: the analysis would still need Python |
| Analysis | **NumPy, SciPy (RBFInterpolator, cKDTree), Pandas, Shapely, GeoPandas, scikit-learn (GaussianProcessRegressor, DBSCAN, IsolationForest), PyKrige** [G10, G12, G13] | Mature and permissively licensed | — |
| ML (Stage 9) | scikit-learn RF; XGBoost/LightGBM; SHAP | Only if justified | PyTorch (Level 4 only) |
| Database | **PostgreSQL + PostGIS** | Spatial indexes, grid queries, geometry types for floors, walls and zones | MongoDB (weak spatial joins) |
| Web dashboard | **React + Leaflet** (`CRS.Simple` for floor plans, GeoJSON grid layers) | Simple. Do **not** use Leaflet.heat for values (density semantics [G7]) | Flutter web |
| Reports | Server-side HTML → PDF (e.g. WeasyPrint [U]) | Reproducible | — |
| Deployment | Docker Compose (API + Postgres/PostGIS + reverse proxy with TLS) on a campus VM or a low-cost cloud VM | Student-manageable | Kubernetes (overkill) |

### C.2 Architecture diagram
```
┌──────────────────────── Android app (Kotlin) ────────────────────────┐
│  UI (Compose): Survey · Floor-plan calibrate · Map · Zones · Reports │
│        │                                                             │
│  SurveyService (Foreground, type=location)                           │
│   ├─ WifiCollector  (NetworkCallback/WifiInfo 1 s; scans ≤4/2min;   │
│   │                  passive SCAN_RESULTS broadcasts)                │
│   ├─ CellCollector  (TelephonyCallback, requestCellInfoUpdate 5 s,   │
│   │                  ServiceState; netmonster-core normaliser)       │
│   ├─ LocationCollector (Fused 1 Hz outdoors / checkpoint taps)       │
│   ├─ PerfProbe (optional: RTT/jitter/loss/throughput to test server) │
│   └─ QualityGate (sentinels, ranges, staleness, dedup)               │
│        │                                                             │
│  Room DB (offline-first)  ──►  On-device quick analytics             │
│        │                        (grid median + IDW preview)          │
│  SyncWorker (WorkManager, network-constrained, idempotent)           │
└────────┼─────────────────────────────────────────────────────────────┘
         │ HTTPS (TLS), token auth
┌────────▼────────────── Backend (Docker) ─────────────────────────────┐
│  FastAPI  ─ /auth /projects /floors /sessions /ingest /analysis      │
│     │            /zones /reports /export                             │
│  Analysis workers (Python): calibration · interpolation · CV ·       │
│     classification · DBSCAN zones · comparison · report rendering    │
│     │                                                                │
│  PostgreSQL + PostGIS   ·  Object storage (floor-plan images)         │
└────────┬─────────────────────────────────────────────────────────────┘
         │
┌────────▼────── Web dashboard (React + Leaflet) ──────────────────────┐
│  Project/building browser · heatmap & class layers · comparison ·    │
│  validation results · report download (iOS users view here)          │
└──────────────────────────────────────────────────────────────────────┘
```

### C.3 Data-flow diagram
```
Sensors/APIs ─► raw readings ─► QualityGate ─► Room (raw, immutable)
   ─► position join (Δt ≤ 1 s, staleness rules) ─► visit-spot aggregation (median, n, SD)
   ─► [sync] ─► PostGIS raw tables ─► device calibration view
   ─► per-floor, per-target grid ─► interpolation (IDW | OK | GP | RK) + uncertainty
   ─► classification rules (evidence gate → outage → weak → quality → performance)
   ─► zone polygons (DBSCAN / cell merge) ─► report + exports
   ─► validation runs (spatial CV) ─► analysis_run metrics
```

### C.4 Component responsibilities
| Component | Responsibility | Key invariants |
|---|---|---|
| WifiCollector | Connected-network sampling; scan budget; passive scans | Never exceeds 4 scans per 2 min; records scan age |
| CellCollector | Serving and neighbour cells; service state; NR/NSA flags | UNAVAILABLE → NULL; modem timestamp kept |
| LocationCollector | GPS fixes; checkpoint taps; interpolation between taps | Indoor never uses GPS coordinates |
| QualityGate | Sentinels, ranges, dedup, staleness | Raw data is never modified, only flagged |
| PerfProbe | Active tests to a known server | Only when the user enables it; data-usage warning |
| SyncWorker | Upload queue | Idempotent; resumes after failure |
| Analysis service | Interpolation, classification, CV, reports | Every run stores parameters and the code version |
| Dashboard | Visualisation, comparison, report download | Shows confidence and "insufficient data" everywhere |

### C.5 Database schema
The logical model is in document 03 §D.2. Physical notes:
- Outdoor geometry uses `geometry(Point, 4326)`, plus a generated column in EPSG:32643 for metric operations.
- Indoor geometry uses a **local per-floor Cartesian frame** (`geometry(Point, 0)` in metres), with `floor_id` as the partition key.
- Indexes:
  - GiST on positions and zone geometries.
  - B-tree on (`session_id`, `t_elapsed_ns`).
  - B-tree on (`floor_id`, `network_target`).
- `wifi_obs` and `cell_obs` are separate tables. A view `v_target_samples` produces per-target series.
- Row-level security, or an application-level project scope, applies to every table that has `project_id`.

### C.6 API design (REST, JSON; OpenAPI generated by FastAPI)
| Method & path | Purpose |
|---|---|
| `POST /auth/token` | Login → short-lived JWT access token + refresh token |
| `GET/POST /projects` | List and create projects |
| `POST /projects/{id}/buildings`, `POST /buildings/{id}/floors` | Create the building and floor hierarchy |
| `PUT /floors/{id}/plan` (multipart) | Upload a floor-plan image |
| `PUT /floors/{id}/calibration` | Calibration points → server recomputes the transform and returns the RMSE |
| `PUT /floors/{id}/geometry` | Accessible area, walls, rooms (GeoJSON in the local frame) |
| `POST /sessions` | Register a session (device, protocol, target) |
| `POST /sessions/{id}/ingest` | Batched observations `{positions[], wifi_obs[], cell_obs[], service_state[], perf_tests[]}`, idempotent on (`session_id`, `seq`) |
| `POST /analysis/runs` | `{survey_ids, floor_id, target, algorithm, params, profile, cv_scheme}` → `run_id` |
| `GET /analysis/runs/{id}` | Status, metrics, artefact links |
| `GET /analysis/runs/{id}/grid` | GeoJSON grid: value, sd, n, class |
| `GET /analysis/runs/{id}/zones` | Zone polygons with class, severity, confidence, evidence and reason |
| `POST /compare` | Two runs → difference grid |
| `GET /reports/{run_id}.pdf` | Report |
| `GET /export/{survey_id}?format=csv|geojson&coarsen=…` | Data export with privacy options |
| `DELETE /projects/{id}` / `DELETE /me/data` | Erasure (DPDP) |

### C.7 Directory structure (proposed)
```
signalmap/
├── android/                     # Kotlin app
│   └── app/src/main/java/org/signalmap/
│       ├── collect/            # WifiCollector, CellCollector, LocationCollector, PerfProbe
│       ├── quality/            # QualityGate, sentinel maps, validators
│       ├── data/               # Room entities, DAOs, sync
│       ├── floorplan/          # calibration math, plan view, wall editor
│       ├── analysis/           # on-device grid median + IDW preview
│       └── ui/                 # Compose screens
├── backend/
│   ├── api/                    # FastAPI routers, schemas, auth
│   ├── analysis/               # interpolation, classification, cv, zones, reports
│   ├── db/                     # migrations (Alembic), PostGIS SQL
│   └── tests/
├── web/                        # React + Leaflet dashboard
├── experiments/                # E1–E8 protocols, notebooks, configs (no fabricated results)
├── data/                       # gitignored; raw exports, public datasets (with licence notes)
├── docs/                       # these six research documents
└── deploy/                     # docker-compose, reverse-proxy config
```

### C.8 Offline-first strategy
- All capture and preview analytics work with **no network**.
- Floor plans are stored locally, and the server copy is optional.
- Sync is append-only, batched and idempotent. Conflicts are minimal because raw observations are immutable. Floor geometry edits use last-writer-wins plus a version number.
- Server-side analysis (kriging/GP, reports) runs when connectivity is available. The on-device IDW preview covers fieldwork.

### C.9 Deployment and scalability
- **Student deployment**: a single VM with Docker Compose (FastAPI, PostGIS, Caddy/Nginx with TLS), plus nightly `pg_dump` backups.
- **Scale considerations**:
  - Observations grow at about 1 row/s per collector, about 3,600 rows per hour-long session per table. Expect millions of rows only with many users.
  - Partition by `project_id`/time if needed.
  - Kriging/GP is O(n³), so use local neighbourhoods (`n_closest_points` in PyKrige) or subsample per floor.
  - Analysis jobs run in a worker queue, such as RQ or Celery [A].
- **Not needed for the MVP**: multi-region, microservices, streaming.

---

## Part D: Security

| Area | Control |
|---|---|
| Transport | HTTPS/TLS only; HSTS; certificate pinning optional on Android |
| Authentication | Email + password (Argon2id hashing) or institutional SSO; short-lived JWT access tokens + rotating refresh tokens |
| Authorisation | Project-scoped roles (owner, editor, viewer). Floor plans are visible only to project members |
| Data at rest | Server: disk encryption, DB credentials in environment secrets. Android: app-private storage (Android file-based encryption); exports via the Storage Access Framework only |
| Input validation | Pydantic schemas; range validation; upload size and type limits for images; strip EXIF metadata from uploaded images |
| API abuse | Rate limiting per token; idempotency keys |
| Dependencies | Pin versions; `pip-audit`/`npm audit`/Gradle dependency checks in CI |
| Logging | Security logs with no precise locations or identifiers; keep ≥ 1 year if DPDP Rule 6 applies (see E.2) |
| Secrets | HMAC keys for identifier hashing are stored per project in a server secret store, never on public clients |

---

## Part E: Privacy and responsible data collection

### E.1 What is personal data here?
- Under India's **DPDP Act 2023**, §2(t): "personal data" means any data about an individual who is identifiable by or in relation to such data [L1].
- Precise location traces tied to a device or account are personal data. BSSIDs and cell IDs combined with time and location are likely personal data too when linked to a user.
- Consent under §6(1) must be "free, specific, informed, unconditional and unambiguous with a clear affirmative action", limited to the data necessary for the purpose [L1].

### E.2 DPDP Rules 2025 timeline [L2, L3, L4]
The Rules were notified on **13 Nov 2025** (G.S.R. 846(E)).

| Rules | In force |
|---|---|
| Rules 1, 2, 17–21 | Immediately |
| Rule 4 (Consent Managers) | About 13 Nov 2026 |
| Rules 3, 5–16, 22, 23 | About **13 May 2027** |

Key obligations:
- **Rule 3**: notice in clear, plain language, itemising the data and the purpose.
- **Rule 6**: security safeguards (encryption or masking, access control, logs).
- **Breach reporting**: to the Board within **72 hours** (full report).
- **Penalties** in the Act's Schedule: up to ₹250 crore for security failures and ₹200 crore for breach-notification and children's-data violations [L1].

**Status note**: MeitY consulted in 2026 on compressing these timelines, and no final notification was found. A Removal of Difficulties Order (Oct 2026) made textual amendments only [L4]. **Re-check before deployment.**

**[R] Design to full compliance now.** A university project may have its own ethics or IRB requirements for collecting data from volunteers; check with the institution [A].

### E.3 Google Play policy [A27]
- Background location is permitted only as core functionality, with a Permissions Declaration Form, a prominent in-app disclosure **before** the runtime prompt, and a video.
- **SignalMap avoids this entirely by using foreground-only survey sessions.**
- FINE location is still required for Wi-Fi and cell APIs. Explain this in the disclosure.
- For a student project, distribute through internal testing or sideloading first.

### E.4 Privacy-first architecture
| Principle | Implementation |
|---|---|
| **Data minimisation** | Collect only the survey target data. No IMSI/IMEI/phone number. No traffic. No passwords. No contacts. No continuous background logging |
| **Local-first** | Data stays on the device unless the user enables sync to a specific project |
| **Pseudonymisation of identifiers** | `bssid_hash = HMAC-SHA256(project_key, BSSID)`. A plain unsalted hash is **not enough**: MAC space per vendor OUI is about 2²⁴, so plain hashes are brute-forceable. The same applies to cell IDs and SSIDs (SSID stored in plain text only for the user's own target network, opt-in) |
| **Device identity** | Random per-install UUID; reset on reinstall |
| **Location protection in outputs** | Shared reports and exports aggregate to grid cells (indoor 2 m in the local frame, which reveals nothing outside the building; outdoor 20–100 m). Raw GPS tracks are exportable only by the owner |
| **Trajectory protection** | Trim the start and end of outdoor tracks (e.g. the first and last 200 m) on export, to avoid revealing homes [A: common practice, value tunable] |
| **Consent** | Granular toggles: Wi-Fi, cellular, active tests, sync. Withdrawable at any time |
| **Retention** | Per-project `retention_days` (default 365 [R]); automatic deletion job; user-triggered erasure endpoint |
| **Floor plans** | Treated as confidential building information; access-controlled; never public by default |
| **Transparency** | Data inventory screen showing exactly what was collected, with export and delete buttons |
| **Children** | The app is not targeted at minors; collect no age data. DPDP §9 obligations apply if minors are users [L1] |

### E.5 Prohibited techniques
SignalMap will never use:
- packet interception;
- monitor mode or probe-request capture;
- deauthentication or active attacks;
- connecting to networks without authorisation;
- scanning beyond standard OS APIs;
- collecting other people's device identifiers.

Only broadcast beacon metadata that the OS exposes through standard APIs is used.
