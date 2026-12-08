# 06 — Implementation Roadmap, Risk Register and Source Registry
## SignalMap (COMSOC-SW-03)

| | |
|---|---|
| **Document** | 6 of 6 |
| **Contents** | Phased roadmap, feature priorities, dependencies, critical feasibility review, risk register, unresolved questions, final recommendations, consolidated source registry |
| **Status** | This is a research-phase plan. No implementation or model training has been done |

---

## Part A — Feature priorities

| Priority | Feature | Stage |
|---|---|---|
| **Essential (MVP)** | Android survey mode (foreground service) | 2–3 |
| Essential | Connected Wi-Fi RSSI + serving-cell LTE/NR metrics + service state | 2 |
| Essential | Offline storage, quality gate, CSV/GeoJSON export | 3 |
| Essential | Outdoor GPS point map | 4 |
| Essential | Floor-plan upload, 2-point/affine calibration, accessible-area mask, checkpoint tagging | 5 |
| Essential | Masked per-floor IDW heatmap + raw points | 6 |
| Essential | Rule-based 5-class dead-zone classification with evidence and confidence | 7 |
| Essential | Simple report (HTML/PDF) | 7/10 |
| **Advanced** | Wi-Fi scan layer (multi-AP, channels, co-channel count) | 3/8 |
| Advanced | Device calibration workflow | 3/8 |
| Advanced | Active performance probes (RTT/jitter/loss/throughput) | 8 |
| Advanced | Ordinary kriging / GP with uncertainty map; spatial-CV evaluation | 8 |
| Advanced | Wall-penalised IDW, DBSCAN zone polygons, survey comparison | 8 |
| Advanced | Backend sync, web dashboard | 10 |
| **Optional** | Regression kriging with a multi-wall trend | 8–9 |
| Optional | RF/XGBoost comparison; Isolation Forest for data QA | 9 |
| Optional | Wi-Fi RTT positioning; PDR; QR anchors | 9 |
| Optional | Linux/RPi reference sensor | 2/11 |
| **Excluded from MVP** | iOS collection; background logging; crowdsourced public maps; deep learning; predictive AP planning; monitor mode | — |

---

## Part B — Staged roadmap
Durations assume a 3–5 person student team working part-time. They are indicative only [A].

### Stage 1 — Problem definition and platform feasibility (≈ 1 week)
| | |
|---|---|
| Objectives | Freeze scope, metrics, threshold profile v0 and target buildings |
| Tasks | Review documents 01–05. Choose 2–3 buildings and get permission. Inventory team phones (model, Android version, operator). Check campus APs for 802.11mc (optional) |
| Dependencies | None |
| Tools | This research pack |
| Outcomes | Scope statement; device inventory; site list; ethics/consent template |
| Testing | — |
| Completion criteria | Signed-off scope; ≥ 3 distinct phone models available |
| Risks | Building access refused. Mitigation: pick public campus buildings |

### Stage 2 — Android measurement prototype and API verification (≈ 2 weeks)
| | |
|---|---|
| Objectives | Prove what each team phone actually reports |
| Tasks | Minimal Kotlin app that logs raw `WifiInfo` (via NetworkCallback with FLAG_INCLUDE_LOCATION_INFO), scan results (own + passive), `TelephonyCallback` signal/service-state events, `requestCellInfoUpdate`, `TelephonyDisplayInfo`, and Fused location. All logged with source timestamps. Integrate netmonster-core and compare it with the raw API |
| Dependencies | Stage 1 |
| Tools | Android Studio, Kotlin, netmonster-core [G3] |
| Outcomes | Per-device capability report (which fields are UNAVAILABLE, NR visibility); answers Q1–Q3 and EQ7 (experiment E2) |
| Testing | Unit tests for sentinel mapping and range validation; on-device logs |
| Completion criteria | Raw logs from ≥ 3 models; documented update cadences; no crashes over a 30 min session |
| Risks | NR invisible in NSA; OEM quirks; cell info rate limit. Mitigation: treat NR as optional, LTE as primary |

### Stage 3 — Data collection and storage (≈ 2 weeks)
| | |
|---|---|
| Objectives | Reliable, offline-first capture |
| Tasks | Room schema (document 03 §D); QualityGate; foreground service (`type=location`); scan-budget manager; session metadata; CSV/GeoJSON export; device-calibration session (E3); repeatability experiment (E1) |
| Dependencies | Stage 2 |
| Tools | Room, WorkManager (export/sync only) |
| Outcomes | Clean datasets; device offset table; within-spot SD and autocorrelation ρ |
| Testing | Schema migration tests; dedup/staleness unit tests; a 60 min soak test |
| Completion criteria | Zero data loss across app kill/restart; E1 and E3 completed and documented |
| Risks | Service killed by OEM battery managers. Mitigation: user guidance and a test matrix |

### Stage 4 — Outdoor map and location integration (≈ 1 week)
| | |
|---|---|
| Objectives | GPS survey with an accuracy filter |
| Tasks | MapLibre Native map; position join (Δt ≤ 1 s); accuracy badge; point layer; 20 m grid binning; E7 outdoor part |
| Dependencies | Stage 3 |
| Tools | MapLibre Native, OSM tiles (respect the tile policy) |
| Outcomes | Outdoor point map and grid |
| Testing | Known-route test; compare logged accuracy with real error at surveyed marks |
| Completion criteria | Points are correctly placed within the reported accuracy for ≥ 68% of fixes at test marks |
| Risks | Tile usage limits. Mitigation: low-volume use or a self-hosted/alternative provider |

### Stage 5 — Indoor floor-plan calibration (≈ 2 weeks)
| | |
|---|---|
| Objectives | Accurate metric floor frames |
| Tasks | Image upload; 2-point scale; ≥ 3-point affine with RMSE; accessible-area polygon; optional wall polylines; checkpoint tagging; S1/S2 protocols; linear interpolation between checkpoints with an uncertainty estimate |
| Dependencies | Stage 3 |
| Tools | Compose Canvas; math in Kotlin (least squares) |
| Outcomes | Calibrated floors; indoor surveys |
| Testing | Unit tests of the transforms with synthetic points; E7 indoor part (tap error at tape-measured marks) |
| Completion criteria | Calibration RMSE ≤ 1 m on test plans; tap error is measured and documented |
| Risks | Inaccurate plans. Mitigation: affine fit and RMSE warning |

### Stage 6 — Signal heatmap generation (≈ 1–2 weeks)
| | |
|---|---|
| Objectives | Honest heatmaps |
| Tasks | Visit-spot aggregation; masked per-floor IDW (p = 2, k = 8, R = 6 m indoor); "insufficient data" hatch; separate colour scales for Wi-Fi and cellular; on-device preview |
| Dependencies | Stages 4–5 |
| Tools | Kotlin (device); Python prototype for checking |
| Outcomes | Heatmaps for each target |
| Testing | **Synthetic-truth test**: generate log-distance + wall data on a real plan, then check that IDW reproduces it within the expected error; unit tests of the mask and per-floor separation |
| Completion criteria | No interpolation outside the accessible area or across floors (automated test); synthetic RMSE is reported |
| Risks | Bull's-eyes and over-smoothing. Mitigation: tune p and R later by CV |

### Stage 7 — Rule-based dead-zone detection (≈ 2 weeks)
| | |
|---|---|
| Objectives | The five-class taxonomy with evidence |
| Tasks | Implement the evidence gate, Wilson rule, outage protocol S4, severity and confidence, reason strings; zone list UI; first report template; E6 data collection begins |
| Dependencies | Stage 6 |
| Tools | Kotlin + Python reference implementation (so both give identical outputs) |
| Outcomes | Classified maps with explanations |
| Testing | Table-driven unit tests for each rule branch; cross-check the Kotlin and Python implementations on the same data |
| Completion criteria | Every displayed zone has class, n_spots, n_sessions, period, severity, confidence and reason; unsampled cells are never labelled dead (automated test) |
| Risks | Threshold choice. Mitigation: named profiles; E6 calibration |

**MVP milestone = Stages 1–7.** A working, demonstrable, honest coverage analyser.

### Stage 8 — Statistical analysis and advanced coverage modelling (≈ 3 weeks)
| | |
|---|---|
| Objectives | Uncertainty and better interpolation, *if* they are proven |
| Tasks | Python backend analysis: variograms; ordinary kriging (PyKrige); GP (scikit-learn); wall-penalised and geodesic IDW; DBSCAN zone polygons; spatial CV framework (buffered LOO, leave-room-out, block bootstrap CIs); survey comparison; active performance probes (class 4); scan layer and co-channel counts |
| Dependencies | MVP; ≥ 50 visit-spots per floor on ≥ 2 floors |
| Tools | NumPy, SciPy, Shapely, PyKrige, scikit-learn |
| Outcomes | Model comparison table with CIs; uncertainty maps; P(weak) classification |
| Testing | Reproducible `analysis_run`s; nested CV; sensitivity analysis |
| Completion criteria | A documented comparison of IDW, OK and GP under ≥ 2 spatial CV schemes; adopt a model only if ΔRMSE CI excludes 0 |
| Risks | Too few points for variograms. Mitigation: keep IDW; report the limitation |

### Stage 9 — ML enhancements, only where justified (≈ 2–3 weeks, optional)
| | |
|---|---|
| Objectives | Test whether ML adds value |
| Tasks | Regression kriging with a multi-wall trend; RF/XGBoost RSS regression with geometry features; Isolation Forest for data QA; SHAP; leave-building-out if ≥ 3 buildings |
| Dependencies | Stage 8 results |
| Tools | scikit-learn, XGBoost/LightGBM, SHAP |
| Outcomes | An honest yes/no on ML value |
| Testing | Same spatial CV as Stage 8; paired fold comparison |
| Completion criteria | A report stating whether any ML model beats the best Level-2 model, with CIs. A negative result is an acceptable outcome |
| Risks | Overfitting and leakage. Mitigation: spatial CV, nested tuning |

### Stage 10 — Full application integration (≈ 2–3 weeks)
| | |
|---|---|
| Objectives | End-to-end product |
| Tasks | FastAPI + PostGIS; auth; idempotent sync; React + Leaflet dashboard (floor plans in `CRS.Simple`, GeoJSON grids, zones, comparison); PDF reports; privacy features (consent screens, data inventory, erasure, export coarsening, retention job) |
| Dependencies | Stages 7–8 |
| Tools | FastAPI, PostgreSQL/PostGIS, React, Leaflet, Docker |
| Outcomes | Deployed system |
| Testing | API contract tests; E2E tests (Playwright) for the dashboard; sync failure tests |
| Completion criteria | All three workflows (document 05 §B) run end to end on a test deployment |
| Risks | Scope creep. Mitigation: freeze features after Stage 8 |

### Stage 11 — Testing, validation, deployment and documentation (≈ 2–3 weeks)
| | |
|---|---|
| Objectives | Scientific validation and handover |
| Tasks | Ground-truth dense surveys; dead-zone precision/recall/F1/IoU; device-level and temporal analysis (E4, E5, E8); security review; DPDP checklist; user guide; dataset publication (anonymised) with a licence |
| Dependencies | Stage 10 |
| Tools | Analysis framework; Playwright |
| Outcomes | Validation report; deployed app; public dataset; final documentation |
| Testing | Everything listed in document 05 Part A |
| Completion criteria | Every reported metric is traceable to an `analysis_run`; known limitations are documented |
| Risks | Not enough survey time. Mitigation: prioritise 1 building fully over 3 partially |

### Dependency graph
```
S1 → S2 → S3 ─┬─► S4 ─┐
              └─► S5 ─┴─► S6 → S7 (MVP) → S8 → S9 (optional)
                                      └──────► S10 → S11
```

---

## Part C — Critical feasibility review (Phase 13)

| # | Question | Answer | Evidence |
|---|---|---|---|
| 1 | Can ordinary phones give reliable enough measurements? | **Yes for relative mapping and coarse classification. No for absolute calibrated values.** Expect within-spot fluctuation of several dB, device offsets, and σ ≈ 4–6 dB shadowing. Use averaging, calibration and confidence rules | [P2, P6]; E1/E3 will quantify |
| 2 | Which platform is best? | **Android**, the only phone platform with dBm, scans and cellular metrics | [A1–A13, I5, I8] |
| 3 | What happens when the OS limits scans? | Primary Wi-Fi data comes from connected-network RSSI, which is not throttled. Scans run on a 4 per 2 min budget plus passive broadcasts. On test phones the developer toggle can be used, and this is documented | [A1] |
| 4 | Accurate indoor coordinates without special hardware? | **Approximately**, via manual checkpoints on a calibrated plan (≈ 1–2 m assumed; measured in E7). Automatic positioning needs RTT-capable APs or a separate fingerprinting survey | [A3, P1, P4] |
| 5 | How many measurements for a useful heatmap? | The evidence gate is ≥ 3 visit-spots per 2 m cell for display, and ≥ 4 unanimous spots for a MEDIUM-confidence class. A floor-level IDW needs spots about every 2–3 m along walked paths. Kriging/GP variograms need roughly ≥ 50 spots [A]. Q5/Q6 refine this | Document 04 §E.4 |
| 6 | Is wall-aware interpolation practical? | **Yes at a basic level**: masks, per-floor processing, wall-penalised IDW (Shapely intersections). Regression kriging needs AP positions. Geodesic kriging is not recommended | Document 04 §C.3 |
| 7 | How much does hardware variation matter? | Enough to break naive merging (radiomap fusion worsened error from about 2 m to 3.4–4.3 m) [P6]. Device type is a top RF feature [P12]. Calibrate per model | [P6, P12] |
| 8 | Can ML generalise between buildings? | **Unlikely at student scale.** Must be tested with leave-building-out CV. Do not claim it otherwise | [P18], document 04 §F.5 |
| 9 | Can free datasets support credible experiments? | **For algorithm development, yes** (UJIIndoorLoc, Tampere, SODIndoorLoc, Lumos5G). **For indoor coverage and dead-zone validation, no.** Own data is required | Document 03 §B |
| 10 | What differentiates SignalMap? | Free Android tool with Wi-Fi **and** cellular on one floor plan; confidence-qualified 5-class dead zones including "insufficient data"; signal-vs-performance separation; spatially validated accuracy | Document 02 §B.4 |
| 11 | What to exclude from the MVP? | iOS collection, background logging, crowdsourcing, DL, AP planning, monitor mode, automatic indoor positioning | Part A |
| 12 | What can a student project demonstrate? | A working Android collector; calibrated floor-plan heatmaps for 1–3 buildings; rule-based dead zones with measured precision and recall; an IDW vs kriging vs GP comparison under spatial CV; a published anonymised dataset | Stages 1–8, 11 |

---

## Part D — Technical risk register

Probability (P) and impact (I) are rated L (low), M (medium) or H (high).

| # | Risk | P | I | Evidence | Mitigation | Remaining uncertainty |
|---|---|---|---|---|---|---|
| R1 | Wi-Fi scan throttling limits multi-AP data | H | M | 4 per 2 min foreground [A1] | Connected RSSI as primary; passive scans; dev toggle on test phones | Whether a foreground service counts as foreground [U] |
| R2 | `startScan` removed in a future Android release | M | M | "will be removed in a future release" [A4] | Passive results; connected-AP primary | Timeline unknown |
| R3 | Cell info stale or rate-limited | H | M | [A8] | Timestamps; staleness filter; listener events | Per-device cadence (E2) |
| R4 | NR metrics missing in NSA | M | M | Branding-only display info [A14] | LTE primary; NR optional | Device-dependent (EQ7) |
| R5 | Device offsets distort maps | H | H | [P6, P12] | Calibration (E3); per-device reporting | Slope ≠ 1, nonlinearity |
| R6 | Indoor position error | M | H | No indoor GPS | Checkpoints; QR anchors; uncertainty propagation | Tap error (E7) |
| R7 | Too few samples for kriging/GP | M | M | Variogram needs data [A] | IDW fallback; evidence gate | — |
| R8 | Thresholds misclassify | M | H | No standard dead-zone definition | Named profiles; E6 calibration; sensitivity analysis | Site-specific |
| R9 | Optimistic validation (leakage) | H (if ignored) | H | [P16, P18] | Spatial CV mandatory; nested tuning | Block size choice |
| R10 | False "dead zone" claims | M | H | Sparse data | Insufficient-data class; Wilson rule; ≥ 2 sessions for confirmation | — |
| R11 | Performance class misattributed | M | M | No channel utilisation on phones | Label as "suspected"; repeated tests | Root cause unknowable from phone |
| R12 | Battery and thermal limits end sessions | M | L | GPS + polling | Short sessions; E8 | Device-dependent |
| R13 | OEM battery managers kill the service | M | M | [U] | Foreground service + user guidance | OEM-specific |
| R14 | Privacy or regulatory non-compliance | L–M | H | DPDP Act/Rules [L1, L2] | Privacy-first design (document 05 §E) | Rules timeline changes |
| R15 | Play Store rejection over location | M | L | [A27] | Foreground-only; sideload/internal testing | Policy changes |
| R16 | Licence violation from copying GPL/AGPL code | L | H | [G2, G6] | Ideas-only rule; dependency licence audit | — |
| R17 | Building access or ethics approval | M | M | [A] | Early permission requests | Institution-specific |
| R18 | Scope creep into ML or iOS | M | H | — | Stage gates; MVP freeze | — |
| R19 | Temporal drift makes maps stale | M | M | [DS3] | Comparison workflow; dated reports | Refresh interval unknown (E5) |

### Feasibility classification (summary)

| Classification | Items |
|---|---|
| **Fully feasible** | Android connected-Wi-Fi and LTE collection; outdoor GPS survey; floor-plan calibration with manual checkpoints; masked IDW; rule-based classification; reports |
| **Feasible with restrictions** | Wi-Fi scans (throttled); NR metrics (device-dependent); active performance tests (server, data use); kriging/GP (sample size) |
| **Requires additional hardware** | Wi-Fi RTT positioning (FTM APs); calibrated reference sensor (RPi/laptop); BLE beacons; Wi-Fi SNR (macOS/Linux) |
| **Requires paid data** | None required. Operator drive-test data and commercial survey tools are not needed |
| **Future research only** | Automatic indoor positioning (PDR, fingerprinting); deep learning radio maps; cross-building generalisation |
| **Not appropriate for the MVP** | iOS collection; background crowdsourcing; predictive AP planning; monitor mode |

---

## Part E — Unresolved research questions (need real-device experiments)

| # | Question | Experiment |
|---|---|---|
| Q1 | Connected RSSI update cadence per device | E2 |
| Q2 | Cell info / signal-strength update cadence per device | E2 |
| Q3 | Does a location foreground service get the foreground scan quota? | E2 |
| Q4 | Device offsets and slopes for Wi-Fi and LTE | E3 |
| Q5 | Within-spot SD and lag-1 autocorrelation | E1 |
| Q6 | Residual variogram range indoors and outdoors | Stage 8 |
| Q7 / EQ7 | NR metric visibility in NSA | E2 |
| Q8 | Which threshold profile best predicts user-perceived failure | E6 |
| Q9 | Checkpoint tap error and S2 interpolation error | E7 |
| Q10 | Map stability over hours, days and weeks | E5 |
| Q11 | Does `NEHotspotNetwork.signalStrength` return useful values on iOS outside the Hotspot Helper flow? (only relevant for a future iOS viewer mode) | Optional |
| Q12 | Current ITU-R P.1238-13 coefficients (only needed for the physics trend) | Obtain the PDF |

---

## Part F — Final recommendations

1. **Build first:** an Android Kotlin collector for connected Wi-Fi RSSI and serving-cell LTE/NR metrics plus service state. Collect in foreground survey mode, with source timestamps and a quality gate. Verify it on ≥ 3 phone models.
2. **Then build:**
   - calibrated floor plans with manual checkpoints;
   - masked, per-floor IDW;
   - the five-class rule engine with Wilson-based confidence and an explicit "insufficient data" class.
3. **Validate before you add anything:** repeatability, device offsets, threshold-vs-outcome and dead-zone precision/recall against dense ground truth.
4. **Upgrade only with evidence:** adopt kriging or GP only if it beats IDW under spatial CV with a CI. Treat ML as an experiment whose negative result is acceptable.
5. **Keep Wi-Fi and cellular separate:** in schema, thresholds, colours and reports.
6. **Privacy by design:** HMAC identifiers, local-first storage, consent, coarsened sharing, retention limits.
7. **Publish an anonymised dataset** of indoor Wi-Fi + cellular measurements with ground-truth dead-zone labels. This is the project's most durable research contribution, because none exists publicly (document 02 §A.3).

---

## Part G — Consolidated source registry

**Access notes:**
- **OA** = open access.
- **PW** = paywalled; any free copy found is noted.
- **Status** shows how each source was checked:
  - **V**: verified on the primary page.
  - **S**: secondary source only.
  - **U**: not fetched or unverified.
  - **M**: some detail recalled from memory.
- All URLs were accessed in December 2026.

### G.1 Android / Google (official documentation)
| ID | Source | URL | Status |
|---|---|---|---|
| A1 | Wi-Fi scanning overview (throttling, passive results) | https://developer.android.com/develop/connectivity/wifi/wifi-scan | V |
| A2 | Wi-Fi permissions | https://developer.android.com/develop/connectivity/wifi/wifi-permissions | V |
| A3 | Wi-Fi RTT | https://developer.android.com/develop/connectivity/wifi/wifi-rtt | V |
| A4 | WifiManager | https://developer.android.com/reference/android/net/wifi/WifiManager | V |
| A5 | WifiInfo | https://developer.android.com/reference/android/net/wifi/WifiInfo | V |
| A6 | ScanResult | https://developer.android.com/reference/android/net/wifi/ScanResult | V |
| A7 | NetworkCapabilities | https://developer.android.com/reference/android/net/NetworkCapabilities | V |
| A8 | TelephonyManager | https://developer.android.com/reference/android/telephony/TelephonyManager | V |
| A9 | TelephonyCallback | https://developer.android.com/reference/android/telephony/TelephonyCallback | V |
| A10 | ServiceState | https://developer.android.com/reference/android/telephony/ServiceState | V |
| A11 | CellInfo | https://developer.android.com/reference/android/telephony/CellInfo | V |
| A12 | CellSignalStrengthLte | https://developer.android.com/reference/android/telephony/CellSignalStrengthLte | V |
| A13 | CellSignalStrengthNr | https://developer.android.com/reference/android/telephony/CellSignalStrengthNr | V |
| A14 | TelephonyDisplayInfo | https://developer.android.com/reference/android/telephony/TelephonyDisplayInfo | V |
| A15 | Location (getAccuracy) | https://developer.android.com/reference/android/location/Location | V |
| A16 | Location permissions | https://developer.android.com/develop/sensors-and-location/location/permissions | V |
| A17 | Background location permission | https://developer.android.com/develop/sensors-and-location/location/permissions/background | V |
| A18 | Background location limits | https://developer.android.com/develop/sensors-and-location/location/background | V |
| A19 | Foreground service types | https://developer.android.com/develop/background-work/services/fgs/service-types | V |
| A20 | PeriodicWorkRequest (15 min minimum) | https://developer.android.com/reference/androidx/work/PeriodicWorkRequest | V |
| A21 | Priority (Fused Location) | https://developers.google.com/android/reference/com/google/android/gms/location/Priority | V |
| A22 | LocationRequest.Builder | https://developers.google.com/android/reference/com/google/android/gms/location/LocationRequest.Builder | V |
| A23 | AOSP CarrierConfigManager.java (signal thresholds) | https://android.googlesource.com/platform/frameworks/base/+/refs/heads/main/telephony/java/android/telephony/CarrierConfigManager.java | V |
| A24 | AOSP CellSignalStrengthLte.java (level computation) | https://android.googlesource.com/platform/frameworks/base/+/refs/heads/main/telephony/java/android/telephony/CellSignalStrengthLte.java | V |
| A25 | AOSP Wi-Fi WifiManager.java | https://android.googlesource.com/platform/packages/modules/Wifi/+/refs/heads/main/framework/java/android/net/wifi/WifiManager.java | V |
| A26 | AOSP Wi-Fi config.xml (RSSI level thresholds) | https://android.googlesource.com/platform/packages/modules/Wifi/+/refs/heads/main/service/ServiceWifiResources/res/values/config.xml | V |
| A27 | Google Play location permission policy | https://support.google.com/googleplay/android-developer/answer/9799150 | V |
| A28 | Android vitals: background Wi-Fi scans | https://developer.android.com/topic/performance/vitals/bg-wifi | S |

### G.2 Apple
| ID | Source | URL | Status |
|---|---|---|---|
| I1 | NEHotspotNetwork | https://developer.apple.com/documentation/networkextension/nehotspotnetwork | V |
| I2 | fetchCurrent(completionHandler:) | https://developer.apple.com/documentation/networkextension/nehotspotnetwork/fetchcurrent(completionhandler:) | V |
| I3 | signalStrength | https://developer.apple.com/documentation/networkextension/nehotspotnetwork/signalstrength | V |
| I4 | NEHotspotHelper (deprecated iOS 26) | https://developer.apple.com/documentation/networkextension/nehotspothelper | V |
| I5 | TN3111: iOS Wi-Fi API overview | https://developer.apple.com/documentation/technotes/tn3111-ios-wifi-api-overview | V |
| I6 | Access WiFi Information entitlement | https://developer.apple.com/documentation/bundleresources/entitlements/com.apple.developer.networking.wifi-info | V |
| I7 | CNCopyCurrentNetworkInfo | https://developer.apple.com/documentation/systemconfiguration/cncopycurrentnetworkinfo | V |
| I8 | Core Telephony | https://developer.apple.com/documentation/coretelephony | V |
| I9 | serviceCurrentRadioAccessTechnology | https://developer.apple.com/documentation/coretelephony/cttelephonynetworkinfo/servicecurrentradioaccesstechnology | V |
| I10 | CTCarrier (deprecated) | https://developer.apple.com/documentation/coretelephony/ctcarrier | V |
| I11 | CLLocation.horizontalAccuracy | https://developer.apple.com/documentation/corelocation/cllocation/horizontalaccuracy | V |
| I12 | allowsBackgroundLocationUpdates | https://developer.apple.com/documentation/corelocation/cllocationmanager/allowsbackgroundlocationupdates | V |
| I13 | CoreWLAN CWInterface | https://developer.apple.com/documentation/corewlan/cwinterface | V |
| I14 | Apple Developer Forums: CoreWLAN and location | https://developer.apple.com/forums/thread/732431 | S (forum) |
| I15 | Apple Developer Forums: airport CLI deprecation | https://developer.apple.com/forums/thread/748397 | S (forum) |
| I16 | Apple Developer Forums: no public Wi-Fi RSSI API on iOS | https://developer.apple.com/forums/thread/711739 | S (forum, Apple DTS) |

### G.3 Desktop, Linux and hardware
| ID | Source | URL | Status |
|---|---|---|---|
| D1 | WlanScan | https://learn.microsoft.com/en-us/windows/win32/api/wlanapi/nf-wlanapi-wlanscan | V |
| D2 | WLAN_BSS_ENTRY | https://learn.microsoft.com/en-us/windows/win32/api/wlanapi/ns-wlanapi-wlan_bss_entry | V |
| D3 | WLAN_AVAILABLE_NETWORK | https://learn.microsoft.com/en-us/windows/win32/api/wlanapi/ns-wlanapi-wlan_available_network | V |
| D4 | WlanQueryInterface | https://learn.microsoft.com/en-us/windows/win32/api/wlanapi/nf-wlanapi-wlanqueryinterface | V |
| D5 | Wi-Fi access location changes | https://learn.microsoft.com/en-us/windows/win32/nativewifi/wi-fi-access-location-changes | V |
| D6 | WinRT NetworkRssiInDecibelMilliwatts | https://learn.microsoft.com/en-us/uwp/api/windows.devices.wifi.wifiavailablenetwork.networkrssiindecibelmilliwatts | V |
| D7 | iw documentation | https://wireless.docs.kernel.org/en/latest/en/users/documentation/iw.html | V |
| D8 | iw virtual interfaces (monitor) | https://wireless.docs.kernel.org/en/latest/en/users/documentation/iw/vif.html | V |
| D9 | Wireless modes | https://wireless.docs.kernel.org/en/latest/en/users/documentation/modes.html | V |
| D10 | nmcli | https://networkmanager.dev/docs/api/latest/nmcli.html | V |
| D11 | NetworkManager AccessPoint D-Bus | https://networkmanager.dev/docs/api/latest/gdbus-org.freedesktop.NetworkManager.AccessPoint.html | V |
| D12 | mmcli | https://www.freedesktop.org/software/ModemManager/man/latest/mmcli.1.html | V |
| D13 | ModemManager Modem.Signal | https://www.freedesktop.org/software/ModemManager/doc/latest/ModemManager/gdbus-org.freedesktop.ModemManager1.Modem.Signal.html | V |
| D14 | Quectel forum: AT+QENG | https://forums.quectel.com/t/how-do-i-get-signal-strength-for-rm500q/22727 | S (vendor forum) |

### G.4 Standards, regulation and vendor engineering guidance
| ID | Source | URL | Status |
|---|---|---|---|
| T1 | 3GPP TS 36.214 V17.0.0 (LTE measurements) | https://www.etsi.org/deliver/etsi_ts/136200_136299/136214/17.00.00_60/ts_136214v170000p.pdf | V |
| T2 | 3GPP TS 38.215 V17.3.0 (NR measurements) | https://www.etsi.org/deliver/etsi_ts/138200_138299/138215/17.03.00_60/ts_138215v170300p.pdf | V |
| T3 | 3GPP TS 36.133 V19.6.0 (LTE reporting ranges) | https://www.etsi.org/deliver/etsi_ts/136100_136199/136133/19.06.00_60/ts_136133v190600p.pdf | V |
| T4 | 3GPP TS 38.133 V19.6.0 (NR reporting ranges) | https://www.etsi.org/deliver/etsi_ts/138100_138199/138133/19.06.00_60/ts_138133v190600p.pdf | V |
| T5 | 3GPP TR 38.901 V19.5.0 (material penetration, Table 7.4.3-1) | https://www.etsi.org/deliver/etsi_tr/138900_138999/138901/19.05.00_60/tr_138901v190500p.pdf | V |
| T6 | ITU-R P.1238 (current: -13, 09/2025) | https://www.itu.int/rec/R-REC-P.1238/en | V (page); PDF blocked |
| T7 | ITU indoor attenuation model (older coefficients) | https://en.wikipedia.org/wiki/ITU_model_for_indoor_attenuation | S |
| T8 | ITU-R P.2040-3 (material properties) | https://www.itu.int/dms_pubrec/itu-r/rec/p/R-REC-P.2040-3-202308-I!!PDF-E.pdf | S (via T9) |
| T9 | MathWorks buildingMaterialPermittivity | https://www.mathworks.com/help/comm/ref/buildingmaterialpermittivity.html | S |
| T10 | NIST NISTIR 6055 (Stone 1997), doi:10.6028/NIST.IR.6055 | https://nvlpubs.nist.gov/nistpubs/Legacy/IR/nistir6055.pdf | U (tables not extracted) |
| T11 | WARP 802.11 receiver sensitivity (cites 802.11-2016 §17.3.10.2) | https://warpproject.org/trac/wiki/802.11/Benchmarks/Rx_Char?version=10 | S |
| T12 | MathWorks 802.11ac minimum sensitivity | https://www.mathworks.com/help/wlan/ug/802-11ac-receiver-minimum-input-sensitivity-test.html | S |
| T13 | Cisco VoWLAN site survey / RF design validation | https://www.cisco.com/en/US/docs/wireless/technology/vowlan/troubleshooting/8_Site_Survey_RF_Design_Valid.html | V |
| T14 | Cisco EMob 3.0 voice design | https://www.cisco.com/en/US/docs/solutions/Enterprise/Mobility/emob30dg/Voice.html | S (snippet) |
| T15 | Juniper/HPE Mist coverage SLE | https://networkingdocs.hpe.com/documentation/us/en/software/mist/mist-aiops/topics/concept/sle-wireless-coverage.html | V |
| T16 | Juniper Mist signal strength | https://www.juniper.net/documentation/us/en/software/mist/mist-wireless/topics/concept/signal-strength.html | S |
| T17 | HPE Aruba ESP campus RF design | https://arubanetworking.hpe.com/techdocs/VSG/docs/010-campus-design/esp-campus-design-047-rf-design/ | U (403) |
| T18 | Teltonika mobile signal strength recommendations | https://wiki.teltonika-networks.com/view/Mobile_Signal_Strength_Recommendations | U (403; values widely reproduced) |
| T19 | wireless-regdb patch citing the India lower-6 GHz Gazette | https://lists.infradead.org/pipermail/wireless-regdb/2026-January/001822.html | S |
| T20 | MediaNama: India delicenses 6 GHz (G.S.R. 47(E), 20 Jan 2026) | https://www.medianama.com/2026/01/223-india-delicenses-6ghz-wifi-spectrum/ | S |
| T21 | Jio 5G bands FAQ | https://www.jio.com/help/faq/mobile/jio-true-5g/about-5g/what-are-the-bands-on-which-jio-5g-is-available.html | S |

### G.5 Academic papers and books
| ID | Reference | DOI / URL | Access |
|---|---|---|---|
| P1 | Bahl & Padmanabhan, "RADAR…", IEEE INFOCOM 2000 | 10.1109/INFCOM.2000.832252 · free: https://www.csd.uwo.ca/~hlutfiyy/Perv/Papers/Bahl2000_RADAR.pdf | PW / free copy |
| P2 | Seidel & Rappaport, "914 MHz path loss prediction models…", IEEE TAP 40(2), 1992 | 10.1109/8.127405 | PW (abstract) |
| P3 | COST 231 Final Report, Smulders "Indoor Radio Channel", EC 1999, ISBN 92-828-5416-7 | https://research.tue.nl/en/publications/indoor-radio-channel/ | Record only |
| P4 | Ferris, Hähnel & Fox, "Gaussian Processes for Signal Strength-Based Location Estimation", RSS 2006 | 10.15607/RSS.2006.II.039 · https://www.roboticsproceedings.org/rss02/p39.pdf | OA |
| P5 | Torres-Sospedra et al., "UJIIndoorLoc…", IPIN 2014 | 10.1109/IPIN.2014.7275492 | PW |
| P6 | Laoudias, Zeinalipour-Yazti & Panayiotou, "Crowdsourced Indoor Localization for Diverse Devices…", IPIN 2013 | 10.1109/IPIN.2013.6817906 · https://www.cs.ucy.ac.cy/~dzeina/papers/ipin13-crowdsourcing.pdf | PW / author PDF |
| P7 | Hossain, Jin, Soh & Van, "SSD…", IEEE TMC 12(1), 2013 | 10.1109/TMC.2011.243 · https://gala.gre.ac.uk/id/eprint/16357 | PW / accepted version |
| P8 | Talvitie, Renfors & Lohan, "Distance-Based Interpolation and Extrapolation…", IEEE TVT 64(4), 2015 | 10.1109/TVT.2015.2397598 · https://trepo.tuni.fi/handle/10024/212940 | PW / submitted version |
| P9 | Pesko et al., "Radio Environment Maps: The Survey of Construction Methods", KSII TIIS 8(11), 2014 | 10.3837/tiis.2014.11.008 | OA |
| P10 | Molinari, Fida, Marina & Pescapè, "Spatial Interpolation based Cellular Coverage Prediction…", ACM C2B(1)D 2015 | 10.1145/2787394.2787395 · https://core.ac.uk/download/43715511.pdf | Free copy |
| P11 | Fida, Lutu, Marina & Alay, "ZipWeave…", IEEE INFOCOM 2017 | 10.1109/INFOCOM.2017.8057098 (confirm) · https://homepages.inf.ed.ac.uk/mmarina/papers/infocom17.pdf | Author PDF |
| P12 | Alimpertis, Markopoulou, Butts & Psounis, "City-Wide Signal Strength Maps: Prediction with Random Forests", WWW 2019 | 10.1145/3308558.3313726 | OA |
| P13 | Thrane, Zibar & Christiansen, "Model-Aided Deep Learning Method for Path Loss Prediction…", IEEE Access 8, 2020 | 10.1109/ACCESS.2020.2964103 | OA |
| P14 | Levie, Yapar, Kutyniok & Caire, "RadioUNet…", IEEE TWC 20(6), 2021 | 10.1109/TWC.2021.3054977 · https://arxiv.org/abs/1911.09002 | PW / arXiv |
| P15 | Mangla et al., "A Tale of Three Datasets…", CACM 65(3), 2022 | 10.1145/3462672 · https://arxiv.org/abs/2102.07288 | arXiv |
| P16 | Roberts et al., "Cross-validation strategies for data with temporal, spatial, hierarchical, or phylogenetic structure", Ecography 40(8), 2017 | 10.1111/ecog.02881 | Free author PDF |
| P17 | Valavi et al., "blockCV…", Methods Ecol. Evol. 10(2), 2019 | 10.1111/2041-210X.13107 | U (not fetched) |
| P18 | Ploton et al., "Spatial validation reveals poor predictive performance…", Nat. Commun. 11:4540, 2020 | 10.1038/s41467-020-18321-y | OA |
| P19 | Meyer & Pebesma, "Predicting into unknown space?…", Methods Ecol. Evol. 12(9), 2021 | 10.1111/2041-210X.13650 · https://arxiv.org/abs/2005.07939 | arXiv |
| P20 | T. S. Rappaport, *Wireless Communications: Principles and Practice*, 2nd ed., Prentice Hall, 2002 | ISBN 0-13-042232-0 [M] | Book |
| P21 | Rasmussen & Williams, *Gaussian Processes for Machine Learning*, MIT Press, 2006 | https://gaussianprocess.org/gpml/ | OA (book site) |
| P22 | D. Shepard, "A two-dimensional interpolation function for irregularly-spaced data", ACM Natl. Conf. 1968 | 10.1145/800186.810616 | U |
| P23 | Hengl, Heuvelink & Rossiter, "About regression-kriging…", Computers & Geosciences 33, 2007 | doi not verified [U] | U |
| P24 | Ester, Kriegel, Sander & Xu, "A density-based algorithm for discovering clusters…" (DBSCAN), KDD-96 | — | U |
| P25 | Liu, Ting & Zhou, "Isolation Forest", ICDM 2008 | 10.1109/ICDM.2008.17 | U |
| P26 | E. B. Wilson, "Probable inference, the law of succession, and statistical inference", JASA 22, 1927 | — | U |
| P27 | Brown, Cai & DasGupta, "Interval estimation for a binomial proportion", Statistical Science 16, 2001 | — | U |
| P28 | Della Rosa et al., human-body effect on RSS, Int. J. Navigation & Observation, 2012 | https://vbn.aau.dk/ws/files/209896697/959140.pdf | Free copy |
| P29 | Orientation/body effect on RSSI, Sensors 21(16):5405, 2021 | https://www.mdpi.com/1424-8220/21/16/5405 | OA |
| P30 | UC Berkeley EECS-2013-74 (Android Wi-Fi heatmap, master's report) | https://www2.eecs.berkeley.edu/Pubs/TechRpts/2013/EECS-2013-74.html | OA, grey literature |
| P31 | Le Rest et al., buffered leave-one-out, Global Ecol. Biogeogr., 2014 | — | U (not re-verified) |
| P32 | Wadoux et al., "Spatial cross-validation is not the right way…", Ecological Modelling 457:109692, 2021 | — | U (from memory) |
| P33 | N. Cressie, *Statistics for Spatial Data*, Wiley, 1993 | — | U (textbook) |
| P34 | Lohan et al., "Wi-Fi crowdsourced fingerprinting dataset…", Data 2(4):32, 2017 | 10.3390/data2040032 | OA |
| P35 | Mendoza-Silva et al., "Long-term WiFi fingerprinting dataset…", Data 3(1):3, 2018 | https://www.mdpi.com/2306-5729/3/1/3 | OA |
| P36 | Bi et al., SODIndoorLoc, Satellite Navigation 3:25, 2022 | 10.1186/s43020-022-00086-y | OA |
| P37 | Raca et al., "Beyond throughput: a 4G LTE dataset…", MMSys 2018 | 10.1145/3204949.3208123 | — |
| P38 | Raca et al., 5G dataset, MMSys 2020 | 10.1145/3339825.3394938 | — |
| P39 | Narayanan et al., "Lumos5G…", IMC 2020 | 10.1145/3419394.3423629 | — |

### G.6 Datasets and data sources
| ID | Dataset | URL | Licence / access |
|---|---|---|---|
| DS1 | UJIIndoorLoc | https://archive.ics.uci.edu/dataset/310/ujiindoorloc | CC BY 4.0 |
| DS2 | Tampere crowdsourced Wi-Fi | https://zenodo.org/records/889798 | MIT |
| DS3 | Long-term Wi-Fi fingerprinting (UJI) | https://doi.org/10.5281/zenodo.1066040 | MIT |
| DS4 | SODIndoorLoc | https://github.com/renwudao24/SODIndoorLoc | Not stated [U] |
| DS5 | Microsoft Indoor Location Competition 2.0 | https://github.com/location-competition/indoor-location-competition-20 | Code MIT; data competition terms [U] |
| DS6 | UCC 4G LTE dataset | https://www.ucc.ie/en/misl/research/datasets/ivid_4g_lte_dataset/ | No licence stated; cite |
| DS7 | UCC 5G dataset | https://github.com/uccmisl/5Gdataset | GPL-3.0 (repo) |
| DS8 | Lumos5G 1.0 | https://ieee-dataport.org/node/3598 | CC BY 4.0 (IEEE login) |
| DS9 | OpenCelliD | https://opencellid.org/ · https://wiki.opencellid.org/wiki/Licensing | CC BY-SA 4.0 |
| DS10 | Mozilla Location Service (retired 2024) | https://github.com/mozilla/ichnaea/issues/2065 | Discontinued |
| DS11 | WiGLE | https://wigle.net | Non-commercial EULA |
| DS12 | Ookla Open Data (AWS) | https://registry.opendata.aws/speedtest-global-performance/ | CC BY-NC-SA 4.0 |
| DS13 | FCC National Broadband Map / BDC | https://broadbandmap.fcc.gov · https://help.bdc.fcc.gov/hc/en-us/articles/43909220634651 | US Govt (terms not checked) |
| DS14 | TRAI MySpeed crowdsourced data | https://data.gov.in/catalog/myspeed-crowdsourced-mobile-data-speeds · https://aikosh.indiaai.gov.in/home/datasets/details/month_wise_all_india_crowdsourced_mobile_speed_measurement.html | OGL-India; fields unverified |
| DS15 | TRAI Independent Drive Test reports | https://www.trai.gov.in/sites/default/files/2025-07/IDT_Mumbai_25072025.pdf | Govt publication (PDF) |
| DS16 | CRAWDAD on IEEE DataPort | https://ieee-dataport.org/help/crawdad-faq | CC BY; IEEE account |
| DS17 | RadioMapSeer | https://radiomapseer.github.io | [U] |

### G.7 GitHub repositories and libraries
Stars and commit dates were read from the GitHub API on 2026-12-08.

| ID | Repository / library | URL | Licence | Reuse classification |
|---|---|---|---|---|
| G1 | wigle-wifi-wardriving | https://github.com/wiglenet/wigle-wifi-wardriving | BSD-3 | Adapt with attribution |
| G2 | WiFiAnalyzer (VREM) | https://github.com/VREMSoftwareDevelopment/WiFiAnalyzer | GPL-3.0 | Ideas only |
| G3 | netmonster-core | https://github.com/mroczis/netmonster-core | Apache-2.0 | Dependency |
| G4 | TowerCollector | https://github.com/zamojski/TowerCollector | MPL-2.0 | Ideas only (file-level copyleft) |
| G5 | wifi-heatmapper | https://github.com/hnykda/wifi-heatmapper | MIT | Adapt with attribution |
| G6 | python-wifi-survey-heatmap | https://github.com/jantman/python-wifi-survey-heatmap | AGPL-3.0 | Ideas only |
| G7 | Leaflet.heat | https://github.com/Leaflet/Leaflet.heat | BSD-2 | Density views only |
| G8 | simpleheat | https://github.com/mourner/simpleheat | BSD-2 | Density views only |
| G9 | heatmap.js | https://github.com/pa7/heatmap.js | MIT | Not recommended (unmaintained) |
| G10 | PyKrige | https://github.com/GeoStat-Framework/PyKrige | BSD-3 | Dependency |
| G11 | Anyplace | https://github.com/dmsl/anyplace | MIT | Data-model reference |
| G12 | scikit-learn Gaussian processes | https://scikit-learn.org/stable/modules/gaussian_process.html | BSD-3 | Dependency |
| G13 | SciPy RBFInterpolator | https://docs.scipy.org/doc/scipy/reference/generated/scipy.interpolate.RBFInterpolator.html | BSD-3 | Dependency |

### G.8 Commercial and consumer products (checked around 2026-12-08)
| ID | Product | URL | Status |
|---|---|---|---|
| C1 | NetSpot | https://www.netspotapp.com/netspot-ios.html · https://netspotapp.com/android | V (pricing page 404) |
| C2 | Ekahau Survey / AI Pro / Sidekick 2 | https://apps.apple.com/us/app/ekahau-survey/id1238070997 · https://www.cdw.com/product/ekahau-sidekick-2-wi-fi-tester/8056848 | S |
| C3 | Ubiquiti WiFiman | https://apps.apple.com/app/id1385561119 · https://help.ui.com/hc/en-us/articles/205204150 | V/S |
| C4 | WiFi Analyzer (Matt Hafner) | https://www.filehorse.com/download-wifi-analyzer | S |
| C5 | CellMapper | https://www.cellmapper.net · https://apps.apple.com/us/app/cellmapper/id6761035253 | V/S |
| C6 | Opensignal | https://apps.apple.com/us/app/opensignal-speed-test-3g-4g-wifi-coverage-maps/id598298030 | V |
| C7 | nPerf | https://www.nperf.com/en/nperf-applications | S |
| C8 | Ookla Speedtest | https://apps.apple.com/app/id300704847 | V |
| C9 | WiFi Explorer (Intuitibits) | https://www.intuitibits.com/products/wifiexplorer/ | V |
| C10 | inSSIDer (Oscium/MetaGeek) | https://www.oscium.com/products/inssider/ | V |
| C11 | Acrylic Wi-Fi Heatmaps | https://acrylicwifi.com/en/acrylic-wi-fi-licenses-and-support | V |
| C12 | TamoGraph Site Survey | https://www.tamos.com/order/license_type_tg | S |
| C13 | Hamina | https://hamina.com/pricing | V |
| C14 | AirMagnet Survey PRO | https://www.netally.com/wp-content/uploads/AirMagnet-Release-Notes.pdf | S |
| C15 | G-NetTrack Pro | https://manualmachine.com/gvokovsolution/gnettrackpro/24262696-user-manual | S (manual mirror) |
| C16 | Network Cell Info Lite | Google Play listing (not fetched) | U |
| C17 | NetMonster | https://alternativeto.net/software/netmonster/about | S |

### G.9 Legal and privacy
| ID | Source | URL | Status |
|---|---|---|---|
| L1 | Digital Personal Data Protection Act, 2023 | https://www.meity.gov.in/static/uploads/2024/06/2bf1f0e9f04e6fb4f8fef35e82c42aa5.pdf | V |
| L2 | DPDP Rules, 2025 (G.S.R. 846(E), 13 Nov 2025) | https://www.meity.gov.in/static/uploads/2025/11/53450e6e5dc0bfa85ebd78686cadad39.pdf | V |
| L3 | PIB press release on the DPDP Rules | https://pib.gov.in/PressReleasePage.aspx?PRID=2190655 | V |
| L4 | DPDP Removal of Difficulties Order 2026 (commentary) | https://www.india-briefing.com/news/dpdp-removal-of-difficulties-order-2026-consent-data-audit-47274.html/ | S |

### G.10 Registry maintenance rules
1. Every new claim in a document gets an ID here, with its URL and status.
2. Before a final report or publication, re-verify every **U** and **S** item. Specifically:
   - P17 and P22–P27 (DOIs);
   - T6 (P.1238-13 coefficients);
   - T18 (Teltonika thresholds);
   - DS4/DS5/DS14 licences;
   - all prices.
3. Experimental results are added to the registry as `analysis_run` IDs, never as free text.
