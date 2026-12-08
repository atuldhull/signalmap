# 01 — Master Research Blueprint
## SignalMap: Intelligent Signal Coverage Analyzer (COMSOC-SW-03)

| Item | Value |
|---|---|
| Document | 1 of 6. Scope, fundamentals, feasibility conclusions, overall recommendations |
| Research date | 2026-12-08 (all API, product and regulatory statuses checked on or near this date) |
| Citation format | `[ID]` refers to the consolidated Source Registry in `06_IMPLEMENTATION_ROADMAP_AND_SOURCE_REGISTRY.md` |
| Evidence labels | **[V]** verified against the primary source; **[S]** secondary source; **[U]** unverified or conflicting; **[H]** industry heuristic or folklore; **[A]** our assumption; **[R]** our engineering recommendation |

---

## 0. Executive summary: answers to the eleven questions

| Question | Short answer |
|---|---|
| **What is possible?** | On **Android**, an ordinary app can read:<ul><li>connected Wi-Fi RSSI in dBm</li><li>nearby AP scans (throttled)</li><li>LTE RSRP/RSRQ/RSSNR/CQI</li><li>5G NR SS-RSRP/RSRQ/SINR (device-dependent)</li><li>service state (in/out of service)</li><li>GPS location</li></ul>That is enough to build a walk-survey coverage analyser for both Wi-Fi and cellular [A4–A13]. |
| **What is not possible?** | <ul><li>**iOS** exposes no Wi-Fi scan list, no Wi-Fi dBm (only a 0–1 value for the connected network), and no cellular signal metrics at all [I1–I5, I8].</li><li>Android does **not** expose Wi-Fi noise floor or SNR, so a channel-utilisation measurement is unavailable [A6].</li><li>Continuous Wi-Fi scanning is not allowed: 4 scans per 2 min in the foreground, 1 per 30 min for all background apps combined [A1].</li><li>Indoor GPS does not give room-level or floor-level position.</li></ul> |
| **What do existing solutions do?** | <ul><li>Professional Wi-Fi survey tools (Ekahau, NetSpot, Acrylic, TamoGraph, Hamina) do floor-plan heatmaps, but they are Wi-Fi-only and paid. Several need external hardware on iOS [C1–C14].</li><li>Cellular tools (CellMapper, Opensignal, nPerf, NetMonster, G-NetTrack) are mostly outdoor or GPS-based and aggregated per operator.</li><li>No free tool combines Wi-Fi and cellular on one floor plan with **confidence-aware** dead-zone classification. See document 02.</li></ul> |
| **What technology should we use?** | **[R]**<ul><li>Native **Kotlin Android** collector, offline-first, with Room/SQLite storage.</li><li>**Python (FastAPI + NumPy/SciPy/scikit-learn/PyKrige/Shapely)** analysis backend.</li><li>**PostgreSQL + PostGIS**.</li><li>**React + Leaflet/MapLibre** web dashboard. Leaflet `CRS.Simple` handles floor plans.</li></ul>See document 05. |
| **What measurements can we collect?** | See the capability matrix in §5 and document 03. In short: Wi-Fi RSSI, frequency, channel width, link speed and standard; LTE/NR signal metrics; service state; location with accuracy; optional active tests (latency, jitter, loss, throughput) run by the app itself. |
| **How do we map them accurately?** | <ul><li>**Outdoors:** fused GPS, filtered by reported accuracy.</li><li>**Indoors:** a calibrated floor plan with **manual tap-to-place checkpoints** plus interpolation along the walked path. Optional Wi-Fi RTT only where the APs support 802.11mc/az [A3].</li></ul>GPS indoors is not trusted. |
| **How do we identify dead zones reliably?** | <ul><li>A five-class taxonomy (outage / weak / poor quality / performance-degraded / insufficient data).</li><li>Network-specific thresholds; Wi-Fi and cellular are never mixed.</li><li>Repeated, independent observations.</li><li>A **Wilson-interval confidence rule** and a minimum-evidence rule.</li></ul>Unsampled areas are shown as "insufficient data", never as "dead". See document 04. |
| **Where does ML add value?** | <ul><li>Only after the classical baselines (thresholds, IDW, kriging) are measured with spatial cross-validation.</li><li>The most defensible ML is a **Gaussian Process / regression-kriging** model, which gives an uncertainty map.</li><li>Random Forest / XGBoost are optional comparisons.</li><li>Deep learning is not justified at student-project data volumes.</li></ul> |
| **How do we validate?** | <ul><li>Controlled repeatability experiments.</li><li>Device-to-device comparisons.</li><li>Leave-location/room/floor-out spatial cross-validation for heatmaps.</li><li>Labelled ground-truth surveys for dead-zone precision and recall.</li></ul>See document 05. |
| **What do we build first?** | An Android app that records **one connected Wi-Fi network and the serving cell** while the user walks and taps checkpoints on a calibrated floor plan. It then shows raw points, an IDW heatmap masked to the floor plan, and rule-based dead-zone classes with sample counts. See document 06. |

**Core rule of the project:** RECORD → LOCATE → VISUALISE → ANALYSE → IDENTIFY DEAD ZONES. Every feature in the roadmap is checked against this chain.

---

## 1. Project scope

### 1.1 Problem definition
Users notice weak or inconsistent Wi-Fi and mobile connectivity but cannot see *where* it degrades, *how badly* or *why*. The goal is an application that turns walk-around measurements into an evidence-backed coverage map with explicitly qualified dead-zone findings.

### 1.2 In scope (MVP)
1. **Collection on Android.**
   - Wi-Fi: the connected network every 1–2 s, plus opportunistic scans.
   - Cellular: serving cell plus neighbours where available, and service state.
2. **Location association.**
   - Outdoors: GPS with accuracy filtering.
   - Indoors: a floor plan with manual checkpoints.
3. **Visualisation.** Point map, then a grid heatmap that is **masked to accessible areas** and done per floor.
4. **Rule-based dead-zone detection** using the five-class taxonomy, with confidence values.
5. **Coverage report** export: PDF/HTML plus CSV/GeoJSON raw data.
6. **Survey comparison**, before and after.

### 1.3 Explicitly out of scope for the MVP
| Excluded item | Reason |
|---|---|
| iOS data collection | APIs are not available |
| Predictive RF planning (AP placement optimisation) | Different product class; needs AP models |
| Autonomous network optimisation | Not our problem; needs network control |
| Deep-learning radio maps | Needs data volumes and labels we will not have |
| Packet capture, monitor mode, channel-utilisation measurement on phones | Privacy concerns; not available on Android |
| Crowdsourced public coverage maps | Privacy and legal obligations (DPDP); validation is hard |

### 1.4 Stakeholders and use cases
| User | Typical question | Network |
|---|---|---|
| Student or hostel resident | "Where in my hostel block is Wi-Fi unusable?" | Wi-Fi |
| Campus IT administrator | "Which rooms need another AP? Did the new AP fix floor 2?" | Wi-Fi |
| Resident or office manager | "Which rooms have no Jio/Airtel signal indoors?" | Cellular |
| Researcher | "How does indoor RSRP vary with walls and floors?" | Both |

---

## 2. Wireless communication fundamentals

### 2.1 Wi-Fi (IEEE 802.11)
- Wi-Fi is a **shared-medium, contention-based** system. Stations use CSMA/CA: a device must sense the channel idle before it transmits. All devices on a channel (including neighbouring networks) share its airtime.
- The data rate is set by **rate adaptation (MCS selection)**, which depends on **SNR/SINR**, not on RSSI alone.
- Minimum receiver sensitivity requirements in the standard (20 MHz, 10% PER) [T11, T12] **[S]**:
  - Non-HT OFDM: **−82 dBm at 6 Mb/s**, down to **−65 dBm at 54 Mb/s**.
  - VHT (802.11ac): MCS0–9 run from −82 to −57 dBm.
  - Add +3 dB of required level per bandwidth doubling.
  - These are compliance minimums. Real chips are typically several dB better.

**Bands.**

| Band | Channels | Propagation | Notes |
|---|---|---|---|
| 2.4 GHz | Channels 5 MHz apart, about 20 MHz wide; only **1/6/11** are non-overlapping (India permits 1–13) | Best range and wall penetration | Most congested |
| 5 GHz | Many 20/40/80/160 MHz channels | About 6.4 dB more free-space loss than 2.4 GHz at the same distance (§2.4); higher material losses (§2.5) | More capacity, less range |
| 6 GHz (Wi-Fi 6E/7) | India: 5925–6425 MHz | LPI ≤ 30 dBm EIRP, VLP ≤ 14 dBm, up to 320 MHz channels | India delicensed the lower 6 GHz band on **20 Jan 2026** (G.S.R. 47(E)) [T19, T20] **[S]**. A 2026 survey in India will see few 6 GHz APs. |

### 2.2 Cellular

| Generation | Strength metric | Quality metric | Notes |
|---|---|---|---|
| 3G WCDMA | CPICH RSCP (dBm) | Ec/No (dB) | Largely switched off in India; low priority |
| 4G LTE | **RSRP**: average power per resource element of the cell reference signal (dBm) [T1] | **RSRQ** = N·RSRP / RSSI (dB); **RS-SINR** (dB) [T1] | Main cellular target |
| 5G NR | **SS-RSRP** from the SS/PBCH block [T2] | SS-RSRQ, SS-SINR [T2] | NSA (LTE anchor) or SA. In India, Jio runs SA on n78 + n28; Airtel launched NSA on n78 [T21] **[S, partly dated]** |

**Reporting ranges** (current 3GPP releases) **[V]**:

| Metric | Range | Source |
|---|---|---|
| LTE RSRP | −156 to −44 dBm (legacy −140 to −44) | [T3] |
| LTE RSRQ | −34 to +2.5 dB (legacy −19.5 to −3) | [T3] |
| LTE RS-SINR | −23 to 40 dB | [T3] |
| NR SS-RSRP | −156 to −31 dBm | [T4] |
| NR SS-RSRQ | −43 to 20 dB | [T4] |
| NR SS-SINR | −23 to 40 dB | [T4] |

Android exposes LTE `getRsrp()` documented as −140 to −43 dBm, and `getRssnr()` as −20 to +30 dB. The latter is a modem-reported value and is **not guaranteed to equal** 3GPP RS-SINR [A12].

### 2.3 Metric glossary: strength vs quality vs performance

| Layer | Metric | Network | Definition | What it tells you |
|---|---|---|---|---|
| Strength | Wi-Fi **RSSI** | Wi-Fi | Vendor-defined relative indicator in 802.11. Android reports it as integer dBm [A5, A6]. The calibrated absolute measure in 802.11k is RCPI **[U: standard paywalled]** | How much power arrives from that AP |
| Strength | **RSRP / SS-RSRP** | LTE / NR | Power per reference-signal resource element [T1, T2] | Cell coverage at this spot |
| Strength | LTE **RSSI** | LTE | Total wideband received power: serving cell + interference + noise [T1] | Loading plus interference plus signal; **not** comparable to Wi-Fi RSSI |
| Quality | **SNR** | Wi-Fi | Signal / noise floor | Headroom for higher MCS. **Not available on Android**; available on macOS CoreWLAN [I13] |
| Quality | **SINR / RSSNR** | LTE / NR | Signal / (interference + noise) | Interference conditions; drives throughput |
| Quality | **RSRQ** | LTE / NR | N·RSRP/RSSI | Combined load and interference indicator |
| Performance | **Throughput** | Both | Delivered bits/s, application layer | What the user experiences. Depends on backhaul, load and server |
| Performance | **Latency (RTT)** | Both | Round-trip time | Responsiveness |
| Performance | **Jitter** | Both | Variation in latency | Real-time media quality |
| Performance | **Packet loss** | Both | Fraction of probes lost | Reliability |
| Context | **Channel utilisation / congestion** | Both | Fraction of airtime busy | Cause of slow-despite-strong. **Not measurable by an ordinary phone app**, so it can only be inferred |

**Rule 1 [R]:** Wi-Fi RSSI and LTE RSRP are different quantities.
- RSRP is power per 15 kHz resource element.
- For a 20 MHz LTE carrier (1200 subcarriers), the wideband reference-signal power is about RSRP + 10·log10(1200) ≈ RSRP + 30.8 dB.
- So an RSRP of −100 dBm does **not** mean "the same as Wi-Fi at −100 dBm".
- The two are never shown on one colour scale or compared against one threshold.

### 2.4 Propagation: distance, frequency and path loss

**Free-space path loss** (Friis, isotropic antennas) [P20]:

$$PL_{FS}(dB) = 20\log_{10}(d_{m}) + 20\log_{10}(f_{MHz}) - 27.55$$

| Frequency | FSPL at 1 m | FSPL at 10 m | FSPL at 30 m |
|---|---|---|---|
| 2.4 GHz | 40.0 dB | 60.0 dB | 69.6 dB |
| 5.5 GHz | 47.3 dB | 67.3 dB | 76.8 dB |
| 6.0 GHz | 48.0 dB | 68.0 dB | 77.6 dB |

**Log-distance model with shadowing** [P20]:

$$PL(d) = PL(d_0) + 10\,n\log_{10}\frac{d}{d_0} + X_\sigma,\quad X_\sigma\sim\mathcal{N}(0,\sigma^2)\ \text{dB}$$

- n ≈ 2 in free space; it is typically higher indoors with obstruction.
- In the indoor measurements of Seidel & Rappaport, σ was about 4–6 dB (5.8 dB overall) [P2].
- ITU-R P.1238 gives site-general indoor models, with distance coefficients N ≈ 28–33 for offices and residences at 1.8–5.2 GHz and explicit floor-loss terms [T6, T7].
  - The version in force is **P.1238-13 (09/2025)**.
  - The coefficient values quoted here come from an older edition via a secondary source **[S]**. Re-check them against the current PDF before using them numerically.

**Worked example 1: received power through a wall** **[A: n = 3, AP EIRP 20 dBm]**

Losses for one 23 cm concrete wall, from 3GPP TR 38.901 Table 7.4.3-1, loss = 5 + 4·f(GHz) [T5] **[V]**:
- 2.4 GHz: 14.6 dB
- 5.5 GHz: 27.0 dB

| Step | 2.4 GHz | 5.5 GHz |
|---|---|---|
| PL(1 m) | 40.0 dB | 47.3 dB |
| + 10·3·log10(15) at 15 m | +35.3 dB | +35.3 dB |
| + one concrete wall | +14.6 dB | +27.0 dB |
| Total path loss | 89.9 dB | 109.6 dB |
| Received power (20 dBm − PL) | **≈ −70 dBm** (usable for data) | **≈ −90 dBm** (near-unusable) |

**Interpretation.** One concrete wall can move 5 GHz from "fine" to "dead" while 2.4 GHz stays usable. This explains why the band must be recorded with every sample, and why heatmaps must not interpolate through walls.

### 2.5 Walls, floors, materials and bodies

| Obstacle | Evidence | Label |
|---|---|---|
| Multi-pane glass | 2 + 0.2f dB → 2.5 dB at 2.4 GHz, 3.1 dB at 5.5 GHz [T5] | [V] |
| IRR (coated) glass | 25.4 + 0.11f dB, so metal-coated windows block a lot [T5] | [V] |
| Concrete (23 cm reference) | 5 + 4f dB → 14.6 / 27 dB [T5] | [V] |
| Floors (914 MHz) | Average floor attenuation factor of 12.9 and 16.2 dB for one floor in two buildings; about 2.4 dB per concrete wall and 1.4 dB per cloth partition [P2] | [V, abstract] |
| Floors (ITU) | Floor-loss term Lf, e.g. 15 + 4(n−1) dB for offices at 1.8–2 GHz [T7] | [S] |
| Construction materials 0.5–8 GHz | NIST NISTIR 6055 measured brick, block, concrete, glass, plywood, drywall and rebar [T10] | Tables not extracted [U] |
| Human body | Up to about 5 dB RSSI change with the user's facing direction at 2.4 GHz [P28, P29]. RADAR found that leaving out orientation made positioning 67% worse [P1] | [V/S] |

### 2.6 Multipath, fading and why readings fluctuate
- Indoors, signals arrive over many paths. The phasor sum produces **small-scale fading**: Rayleigh without line of sight, Rician with line of sight [P20].
- Fades decorrelate over about **λ/2**: 6.25 cm at 2.4 GHz and about 2.6 cm at 5.8 GHz.
- **Consequence:** RSSI can change by several dB when the phone moves a few centimetres, or as people walk by.
- **Design rule [R]:**
  - Never use one reading for a location.
  - Average multiple samples spread over a small area and a few seconds, in dB (or take the median).
  - Store n and the standard deviation alongside each average.

### 2.7 Interference, congestion and why a strong signal is not a fast connection
1. **Co-channel interference (Wi-Fi).** APs on the same channel heard above about −82 to −86 dBm share airtime [T13, T14]. A phone at −50 dBm RSSI can still get poor throughput if the channel is 80% busy.
2. **Channel utilisation.** Cisco's voice design guide targets **<50% utilisation**, **<1% packet loss**, **<100 ms jitter** and **<20% retransmissions** [T13] **[V, vendor]**.
3. **SINR, not RSSI, drives MCS.** For example, Wi-Fi RSSI of −60 dBm with a noise floor of −92 dBm gives SNR = 32 dB. If a neighbouring AP adds interference at −70 dBm, the SINR falls to about 10 dB and the rate drops sharply, even though RSSI did not change.
4. **Cellular load.** RSRQ falls as cell load rises, because more power is counted in RSSI. A cell can show RSRP −85 dBm but RSRQ −16 dB at busy hours.
5. **Backhaul and server.** A perfect radio link to an overloaded AP, a saturated uplink or a slow test server still produces poor throughput.

**Worked example 2: computing RSRQ** **[A]**
- LTE at 20 MHz has N = 100 RBs. Assume RSRP = −100 dBm and measured carrier RSSI = −65 dBm.
- RSRQ = 10·log10(100) + RSRP − RSSI = 20 − 100 + 65 = **−15 dB**.
- This is "fair to poor" quality by common heuristics [T18 **H**], even though −100 dBm RSRP is a usable level for Android's bars (MODERATE/GOOD boundary ≈ −108/−98 [A23]).
- The same RSRP with RSSI = −75 dBm (lighter load) gives RSRQ = −5 dB.

### 2.8 Why devices report different values
- Antenna design, the phone's orientation and grip, the RF front end, and vendor-specific RSSI estimation all differ.
- In 802.11, RSSI is defined as a relative, implementation-specific indicator (§2.3).
- Laoudias et al. showed that fusing raw RSS from five devices without normalisation worsened positioning error from about 2 m to 3.4–4.3 m (median) [P6].
- **Design rule [R]:** record `device_model` and Android version for every sample. Compare devices only after per-model offset calibration (protocol in document 05). Treat cross-device absolute comparisons as relative, not exact.

### 2.9 Indoor vs outdoor coverage
- Outdoor cellular maps are built from outdoor or in-vehicle measurements. The FCC National Broadband Map explicitly does not show indoor coverage [DS13].
- Building penetration losses (concrete 15–27 dB at 2.4–5.5 GHz, coated glass about 25 dB [T5]) mean indoor RSRP can be 10–30 dB below the outdoor value.
- Comparisons have found that even outdoor public maps overstate coverage relative to field measurements [P15].
- So SignalMap's indoor cellular map is a genuine information gap, not a duplicate of operator maps.

### 2.10 Practical metric tiers (for orientation only; calibrated in document 04)

| Network | Metric | Good | Fair | Weak / poor | Source and label |
|---|---|---|---|---|---|
| Wi-Fi | RSSI | ≥ −67 dBm (voice/real-time) | −67 to about −75 | ≤ −80 to −85 marginal; about −90 unusable | Cisco [T13] V (−67); Mist [T15] V (−72 default); tiers [H] |
| Wi-Fi | Android levels | `calculateSignalLevel`: 0 at < −88, 1 at −88..−77, 2 at −77..−66, 3 at −66..−55, 4 at ≥ −55 | | | AOSP [A26] V |
| LTE | RSRP | ≥ −80 excellent; −80 to −90 good | −90 to −100 | ≤ −100 cell edge | Teltonika-style [T18] **H, page not fetched** |
| LTE | RSRP (Android bars) | GREAT ≥ −98; GOOD ≥ −108 | MODERATE ≥ −118 | POOR ≥ −128; NONE < −128 | AOSP [A23] V |
| LTE | RSRQ | ≥ −10 | −10 to −15 | < −15 to −20 | [T18] H; AOSP POOR −20 [A23] |
| LTE | SINR | ≥ 20 | 13 to 20 / 0 to 13 | ≤ 0 cell edge | [T18] H; AOSP −3/1/5/13 [A23] |
| NR | SS-RSRP (Android bars) | GREAT ≥ −65; GOOD ≥ −80 | MODERATE ≥ −90 | POOR ≥ −110 | AOSP [A23] V. Much stricter than the LTE buckets |

**Note.** Android's bar thresholds are carrier-overridable defaults, not physical truth. Showing "bars" would make LTE and NR look inconsistent. SignalMap therefore stores raw dB values and applies its own documented threshold profile.

---

## 3. Product objectives mapped to the core chain

| Chain step | Objective | MVP feature | Evidence it is feasible |
|---|---|---|---|
| RECORD | Collect Wi-Fi and cellular measurements | Android foreground "survey mode" | Android APIs [A4–A13] |
| LOCATE | Associate with GPS or floor-plan coordinates | Fused location outdoors; calibrated floor plan with tap checkpoints indoors | [A21, A22]; manual placement is universally available |
| VISUALISE | Interactive map and floor plan, heatmap | Point layer, IDW grid masked by walls and floor | Leaflet `CRS.Simple`; IDW [P22]; wifi-heatmapper shows IDW floor-plan heatmaps work [G5] |
| ANALYSE | Statistics per cell or zone | Median, standard deviation, n_eff, Wilson interval | Standard statistics [P26, P27] |
| IDENTIFY | Five-class dead-zone taxonomy with confidence | Rule engine | Document 04 |
| REPORT | Evidence-based report | HTML/PDF plus CSV/GeoJSON | — |

---

## 4. Key research findings (cross-document synthesis)

1. **Android is the only viable phone collector** [A1–A13, I5, I8]. iOS cannot be the primary collector.
2. **Continuous Wi-Fi scanning is impossible on stock Android 9+.** Foreground scanning is capped at 4 scans per 2 min [A1].
   - The connected-network RSSI, however, can be sampled every 1–2 s.
   - The MVP heatmap is therefore built on **connected-network RSSI**. Scans are an enrichment for multi-AP and channel views.
   - Other apps' and system scans can be **received passively** on Android 10+ [A1].
3. **Cellular info is cached and rate-limited** [A8]. Every sample must carry the modem timestamp (`CellInfo.getTimestampMillis()`) and stale samples must be discarded.
4. **NR visibility in NSA mode depends on the device.** `TelephonyDisplayInfo` is "for branding only" [A14].
5. **No noise floor is available on Android Wi-Fi** [A6]. A Wi-Fi "poor quality" class must be inferred from link speed, retries in active tests, or co-channel AP counts from scans. It cannot be measured directly.
6. **Indoor positioning without special hardware means manual checkpoints.** Wi-Fi RTT is 1–2 m accurate but needs FTM-capable APs, which are rare on campuses [A3].
7. **Interpolation evidence.** Ordinary kriging has proved robust for crowdsourced cellular maps [P10, P11]. A GP gives both a mean and an uncertainty [P4]. A random forest beat kriging and path-loss baselines on a large outdoor LTE dataset [P12]. None of these studies used spatial-block validation [P16, P18], which is SignalMap's methodological opportunity.
8. **Public datasets do not contain indoor coverage ground truth.**
   - Indoor datasets are positioning fingerprints (UJIIndoorLoc, Tampere, SODIndoorLoc).
   - Cellular datasets are outdoor traces (UCC 4G/5G, Lumos5G).
   - Public maps are aggregated (Ookla, FCC, TRAI).
   - **SignalMap must collect its own data**; public sets are for algorithm development (document 03).
9. **No standard defines a "dead zone".** This justifies a transparent, configurable, confidence-qualified classification (document 04).
10. **Privacy.** Location traces linked to devices are personal data under India's DPDP Act 2023. Most DPDP Rules obligations apply from about 13 May 2027 [L1, L2]. Design for compliance now (document 05).

---

## 5. Feasibility conclusions

### 5.1 Platform capability summary
Full matrix, APIs and permissions are in document 03.

| Capability | Android | iOS | Windows | Linux | macOS |
|---|---|---|---|---|---|
| Connected Wi-Fi info | **Yes** (dBm) | Restricted (0–1 strength, entitlement + precise location) | Yes (location consent) | Yes | Yes (location authorisation) |
| Nearby Wi-Fi scan | **Restricted** (4 per 2 min foreground; passive results allowed) | **No** | Yes | Yes | Yes |
| Cellular metrics | **Yes** (LTE/NR) | **No** (RAT type only) | No (phone) | With modem (mmcli) | No |
| GPS | Yes | Yes | Rare hardware | With GNSS dongle | Wi-Fi-based only |
| Indoor location | Manual; RTT where supported | Manual | Manual | Manual | Manual |
| Background collection | Restricted (location foreground service) | Restricted, and nothing useful to sample | Yes | Yes | Yes |

### 5.2 Feature feasibility classification

| Feature | Classification |
|---|---|
| Connected Wi-Fi RSSI heatmap (Android) | **Fully feasible** |
| Serving-cell RSRP/RSRQ/SINR heatmap (Android, LTE) | **Fully feasible**, with device variance |
| NR metrics | **Feasible with restrictions** (device- and NSA/SA-dependent) |
| Multi-AP scan heatmaps | **Feasible with restrictions** (throttling; denser data with the developer toggle on test phones) |
| Outdoor GPS survey | **Fully feasible** |
| Indoor survey with manual checkpoints | **Fully feasible** |
| Automatic indoor positioning (fingerprinting/PDR) | **Suitable only for future research** (accuracy 2–5 m [P1, P4, P6] after a separate calibration survey) |
| Wi-Fi RTT positioning | **Requires additional hardware** (FTM-capable APs) |
| Wi-Fi SNR / channel utilisation | **Not available on Android phones.** Requires a laptop (macOS noise) or a Linux/RPi monitor setup |
| Active performance tests (latency, jitter, loss, throughput) | **Feasible with restrictions** (needs a test server; uses data) |
| iOS collection | **Not appropriate for the MVP** |
| City-scale crowdsourced coverage | **Not appropriate for the MVP** (privacy and validation) |
| Commercial-grade calibrated measurements | **Requires additional hardware** (e.g. Sidekick/Clip class, or an RPi reference sensor) |
| Paid drive-test or operator data | **Requires paid data.** Not needed |
| Deep learning radio maps | **Suitable only for future research** |

### 5.3 Recommended initial platform [R]
**Native Android (Kotlin), minSdk 29 (Android 10), targetSdk current.**

Why minSdk 29:
- Passive scan broadcasts (API 29+).
- `requestCellInfoUpdate` (API 29).
- `CellSignalStrengthNr` (API 29 **[U: from memory]**).

Trade-offs:
- It excludes very old phones.
- iOS users can only view reports through the web dashboard.

Optional second collector for validation: a **Raspberry Pi or Linux laptop** (`iw`, `nmcli`, `mmcli` with an LTE modem). This gives an unthrottled, repeatable reference sensor [D7–D13].

---

## 6. Overall recommendations

1. **Build the measurement core first and verify it on 2–3 real devices** before any visual work (Stage 2 in document 06). Log raw API outputs, timestamps and `UNAVAILABLE` sentinels.
2. **Separate the Wi-Fi and cellular pipelines everywhere:** schema, thresholds, colour scales, reports.
3. **Indoors, trust manual checkpoints, not GPS.** Interpolate positions linearly in time between checkpoints and record each position's uncertainty.
4. **Use connected-AP RSSI as the primary Wi-Fi metric.** Scans are a secondary layer.
5. **Use IDW as the first heatmap**, masked to the floor polygon, with per-floor processing and wall-aware distance as a Stage-8 upgrade.
6. **Compare IDW vs ordinary kriging vs GP** with spatial cross-validation before claiming any model is better.
7. **Never declare a dead zone without evidence.**
   - Minimum independent observations.
   - At least two separate visits.
   - A Wilson lower bound above the decision level.
   - Unsampled areas are labelled "insufficient data".
8. **Treat performance problems as "suspected"** unless signal strength and quality are verified healthy, *and* the active test shows poor results across repeated runs.
9. **Privacy by design:**
   - Keyed-hash BSSIDs.
   - No passwords or traffic.
   - Consent before collection.
   - Local-first storage.
   - Coarsen locations in any shared output.
10. **Deliver a validated, simple product.** A demonstrably accurate threshold-plus-IDW system with honest confidence labels beats an unvalidated ML pipeline.

---

## 7. Open questions that need real-device experiments
(Detailed in documents 05 and 06.)

| # | Question |
|---|---|
| Q1 | Actual connected-RSSI update cadence on test phones (the framework poll interval is undocumented) [A5]. |
| Q2 | Actual `requestCellInfoUpdate` / `SignalStrengthsListener` cadence per device [A8, A9]. |
| Q3 | Whether a `location` foreground service counts as "foreground" for the 4 scans per 2 min throttle [A1, A19]. **[U]** |
| Q4 | Per-model RSSI/RSRP offsets between the team's phones. |
| Q5 | Within-spot standard deviation of RSSI and RSRP at our sites; this sets the minimum sample count. |
| Q6 | Variogram range of residuals indoors; this sets the CV block size and the IDW radius. |
| Q7 | Whether NR metrics appear in `getAllCellInfo` on our phones in NSA areas. |
| Q8 | Which threshold profile best matches user-perceived failures (call drops, page loads) at our sites. |
