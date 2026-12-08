# 04 — Spatial Mapping, Dead-Zone Detection and ML Methods
## SignalMap (COMSOC-SW-03)

| Item | Detail |
|---|---|
| Document | 4 of 6 |
| Scope | Outdoor mapping, indoor floor plans and calibration, heatmap algorithms, wall- and floor-aware interpolation, the dead-zone taxonomy, threshold calibration, statistical methods and justified ML |
| Citations | `[ID]` refers to the source registry in document 06 |
| Labels | **[V]** verified · **[H]** heuristic · **[A]** assumption · **[R]** recommendation |

---

## Part A: Geographic (outdoor) mapping

### A.1 Library and storage comparison
| Option | Type | Licence and cost | Strengths | Weaknesses | Verdict |
|---|---|---|---|---|---|
| **Leaflet** | Raster/vector web map library | BSD-2, free | Simple. `CRS.Simple` supports **non-geographic floor-plan images**. Image and GeoJSON overlays | 2D only; no WebGL by default | **Web dashboard default** [R] |
| **MapLibre GL (JS/Native)** | WebGL vector maps | BSD-3, free | Fast vector tiles. Native Android SDK available | More setup work; floor-plan use is less direct | **Android outdoor map** (MapLibre Native) or web if vector tiles are needed |
| Mapbox GL | WebGL | Proprietary, metered | Polished | Usage cost and licence | Not needed |
| Google Maps SDK | Proprietary | API key and billing | Familiar UI | Cost; data-sharing terms | Not needed |
| OpenLayers | Full GIS library | BSD-2 | Strong projections, OGC services | Heavier | Alternative to Leaflet |
| **OpenStreetMap** data | Base map data | ODbL | Free | The public tile server has a usage policy, so heavy use needs another tile provider or self-hosting [U: policy not re-fetched] | Base map |
| **PostGIS** | Spatial DB | GPL-2 (server-side use is fine) | Spatial indexes, `ST_Intersects`, grid generation | Needs a server | Backend storage |
| **GeoJSON** | Interchange format | Open (RFC 7946) | Universal | WGS84 only per the RFC | Export format for outdoor data |

### A.2 Outdoor pipeline
1. Filter samples by `h_accuracy_m` (reject > 15 m; flag 8–15 m) [R].
2. Project WGS84 to a local metric CRS (UTM zone 43N for most of India, EPSG:32643) for distance calculations.
3. Aggregate to a 20 m grid. H3 hexagons at resolution ≈ 10 are an alternative.
4. Interpolate only inside the **sampled region**: a buffered convex hull or alpha shape of the sample tracks, with a buffer of about 1 grid cell.
5. Render as a GeoJSON grid layer with a per-network colour scale.

---

## Part B: Indoor floor plans

### B.1 Input formats
| Format | Usability | Notes |
|---|---|---|
| PNG/JPG (photo or scan) | **MVP** | Needs scale calibration. Walls must be digitised manually (polyline tool) if wall-aware features are wanted |
| SVG | Good | Wall lines may be extractable if the file is semantic. Often it is not |
| PDF | Convert to PNG | — |
| CAD (DWG/DXF) / BIM (IFC) | Future | Gives true geometry and wall layers. SODIndoorLoc ships CAD plans [DS4]. Parsing (ezdxf, IfcOpenShell) is extra work [A] |
| GeoJSON (IMDF-like) | Future | MS-ILC 2.0 provides GeoJSON floor plans [DS5] |

### B.2 Coordinate systems
SignalMap keeps three frames:
- **Pixel frame** (u, v) of the image. v points downward.
- **Local metric frame** (x, y) in metres for each floor. All analysis happens here.
- **Optional WGS84 frame**, used to place a building on the outdoor map.

### B.3 Calibration mathematics

**Scale only (minimum MVP).** The user marks two points with a known real distance D (for example a 10 m corridor measured with a tape or laser).

$$s = \frac{D}{\lVert p_1 - p_2 \rVert_{px}} \ \text{[m/px]},\qquad x = s\,u,\quad y = -s\,v$$

**Similarity transform (2+ points with known local or GPS coordinates).** Solves rotation θ, scale s and translation t:

$$\begin{bmatrix}x\\y\end{bmatrix} = s\begin{bmatrix}\cos\theta & -\sin\theta\\ \sin\theta & \cos\theta\end{bmatrix}\begin{bmatrix}u\\-v\end{bmatrix} + \begin{bmatrix}t_x\\t_y\end{bmatrix}$$

**Affine transform (≥ 3 points, least squares).** Handles a non-uniform scale or skew from a scanned plan:

$$\begin{bmatrix}x\\y\end{bmatrix} = \begin{bmatrix}a & b\\ c & d\end{bmatrix}\begin{bmatrix}u\\v\end{bmatrix} + \begin{bmatrix}e\\f\end{bmatrix}$$

The six parameters are solved by least squares, A·θ = b.

**Quality check.** With 4 or more points, compute the residual RMSE in metres (leave-one-out). Warn the user if RMSE > 1 m [R]. The RMSE is stored in `floor.transform_rmse_m` and is added to the position uncertainty.

**Georeferencing to WGS84 (optional).** Mark 2–3 building corners on both the plan and the map. Compute a similarity transform from local metres to local ENU, then convert ENU to WGS84. GPS corner positions are themselves uncertain by several metres, so georeferencing is for display only. Indoor analysis stays in the local frame.

### B.4 Multiple floors and room identification
- Each floor has its own plan, transform, walls and `accessible_area` polygon.
- **Analysis is strictly per floor.** Samples from another floor never enter the interpolation. Floor losses of about 13–16 dB at 914 MHz [P2] and higher at Wi-Fi frequencies [T7] make cross-floor smoothing physically wrong.
- Rooms are optional polygons drawn by the user. They make "leave-room-out" validation and room-level reports possible.

### B.5 Workflow: upload, calibrate, plot [R]
1. Create a building and a floor, then upload the image.
2. **Scale:** tap 2 points and enter the distance. Optionally add more points and choose the affine fit, which shows the RMSE.
3. **Mask:** draw the accessible-area polygon (the default is the whole image). Optionally draw walls as polylines and set each wall's type (light, heavy or concrete).
4. Optionally mark QR anchors and room polygons.
5. **Survey:** tap checkpoints while walking (protocols S1/S2 in document 03).
6. **Plot:** show raw points first, coloured by value, with the sample count.
7. **Heatmap:** generate the masked grid (Part C) and the class overlay (Part E).

---

## Part C: Heatmap generation and spatial interpolation

### C.1 Pre-processing (applies to every method)
- **Unit of analysis:** one *network target* at a time. Examples: "SSID X, any BSSID, best connected RSSI"; "operator Y, serving LTE RSRP"; "operator Y, NR SS-RSRP". Never mix network targets.
- **Calibration:** apply the per-device offset (document 03 §C.5).
- **Averaging in dB:** average dBm values arithmetically, or use the median. This is the convention for maps. A linear-power mean weights strong readings more heavily. Whichever is used, document the choice [R].
- **Aggregate to "visit-spots":** one S1 dwell, or one 2 m segment of an S2 walk, becomes one value: the median, with n, SD and position uncertainty. This reduces autocorrelation before interpolation (see §E.4).

### C.2 Method comparison
| # | Method | Mathematics | Cost (n samples, m grid cells) | Uncertainty output | Strengths | Limitations |
|---|---|---|---|---|---|---|
| 1 | **Point-based display** | Show each visit-spot as a coloured dot | O(n) | Show n and SD per point | Honest, with no invented values | Gaps look empty, which can be read as "fine" |
| 2 | **Grid binning** | Cell value = median of the samples in the cell | O(n) | n per cell | Simple and auditable | Empty cells; depends on cell size |
| 3 | **Nearest neighbour / Voronoi** | ẑ(x) = z(nearest) | O(m log n) with a KD-tree | None | Fast | Blocky; extrapolates without limit |
| 4 | **IDW** [P22] | ẑ(x) = Σ wᵢzᵢ / Σ wᵢ, with wᵢ = d(x,xᵢ)⁻ᵖ, p ≈ 2, optional search radius R | O(m·k) with a k-neighbour search | None natively (can use the distance to the nearest sample) | Simple, exact at samples, no fitting, easy to make wall-aware | "Bull's-eye" artefacts; p and R are ad hoc (choose them by CV) |
| 5 | **Ordinary kriging** [P33, G10] | ẑ = Σ λᵢzᵢ with Σλᵢ = 1. Solve [Γ 1; 1ᵀ 0][λ; μ] = [γ₀; 1], where γ(h) is the fitted semivariogram (nugget, sill, range) | O(n³) fit; O(n) per query (or local neighbourhoods) | **Kriging variance** | Best linear unbiased estimator under its model. The nugget absorbs fast fading. Proven robust for crowdsourced cellular data [P10, P11] | Assumes stationarity; ignores walls; variogram fitting needs ≳ 30–50 points [A] |
| 6 | **Gaussian Process Regression** [P21, P4] | μ* = k*ᵀ(K + σₙ²I)⁻¹y; σ*² = k** − k*ᵀ(K + σₙ²I)⁻¹k*. Kernel: Matérn or RBF + WhiteKernel; hyperparameters by marginal likelihood | O(n³) training; fine for n ≲ several thousand | **Predictive variance** | Principled uncertainty. Mean functions such as log-distance can be added [P4]. Mathematically equivalent to simple kriging | Kernel choice; cost at large n |
| 7 | **Radial Basis Functions** [G13] | ẑ = Σ cᵢ φ(‖x − xᵢ‖) + polynomial (thin-plate, multiquadric); `scipy.interpolate.RBFInterpolator` with `smoothing` and `neighbors` | O(n³), or local | None | Smooth surfaces | Overfits noise unless smoothed. No variance. Can overshoot |
| 8 | **Spatial regression / regression kriging** [P23] | z(x) = f(covariates) + ε(x). Covariates: log10(distance to AP), walls crossed, floor; the residual ε is kriged or modelled with a GP | Model fit plus O(n³) | Yes (residual variance plus model error) | Uses physics; extrapolates better; **natively wall-aware** | Needs AP positions (known or estimated) and a wall layer |

### C.3 Wall-aware and floor-aware interpolation

**The rule [R]:** a heatmap must not blindly interpolate through walls, into inaccessible areas, or across floors.

| Technique | How it works | Feasibility | Stage |
|---|---|---|---|
| **Accessible-area mask** | Compute or display only grid cells inside `accessible_area`. Cells outside are transparent | Trivial | **MVP** |
| **Convex-hull / distance mask** | Cells farther than R_max from any visit-spot become "insufficient data" | Trivial | **MVP** |
| **Per-floor processing** | Interpolate each floor independently | Trivial | **MVP** |
| **Wall-penalised IDW** | wᵢ = dᵢ⁻ᵖ · γ^{kᵢ}, where kᵢ is the number of wall segments crossed by the segment from x to xᵢ (computed with Shapely line intersection), γ ∈ (0, 1] | Easy (Shapely) | Stage 6–8 |
| **Geodesic IDW** | Replace the Euclidean distance with the shortest path through accessible space (Dijkstra or fast marching on the raster grid) | Moderate | Stage 8 |
| **Regression kriging with a multi-wall trend** | Trend = P₀ − 10·n·log10(d) − Σ L_type · k_type (COST 231 / WAF style [P1, P3]), fitted by least squares; then krige or GP the residuals | Needs AP positions. Estimate them from the RSSI peak, or mark them on the plan if known | Stage 8–9 |
| **Geodesic kriging** | Kriging with geodesic distance | **Not recommended.** Geodesic distances do not guarantee positive-definite covariances, so solutions can be invalid [S: standards research note]. Use regression kriging instead | — |

**Why wall-penalised IDW is a sound first step.** Physically, a wall adds a roughly constant dB loss (3.1 dB per wall in RADAR [P1]; 14.6–27 dB for concrete at 2.4–5.5 GHz [T5]). Down-weighting samples across walls stops values from "leaking" into rooms behind thick walls. γ is chosen by spatial cross-validation (document 05), not guessed.

### C.4 Initial algorithm recommendation [R]
**MVP: masked, per-floor IDW (p = 2, k = 8 nearest visit-spots, search radius R = 6 m indoors and 60 m outdoors), with an explicit low-confidence mask beyond R. Show raw points as a toggleable layer.**

Reasons:
1. It needs no model fitting, so it works with the 20–100 points per floor a student survey produces.
2. It is transparent and easy to explain in a report.
3. It extends easily to walls (penalty) and geodesic distance.
4. It is used successfully by an existing floor-plan tool [G5].

**Stage 8: add ordinary kriging and GP regression** for an uncertainty layer. Adopt either one *only if* it beats IDW on spatial CV (document 05). The literature suggests ordinary kriging is a strong baseline [P10, P11], but nothing is assumed: it must be measured.

### C.5 Worked example: from raw measurements to a coverage map
**Input.** Wi-Fi survey of SSID "Hostel-Net" on floor 2 (2.4 GHz), protocol S1, device offset −2 dB already applied:

| Spot | (x, y) m | Raw samples (dBm) | Median | n | SD |
|---|---|---|---|---|---|
| A | (4, 5) | −59 −61 −60 −58 −62 −60 | −60 | 6 | 1.4 |
| B | (7, 5) | −71 −73 −72 −74 −70 −72 | −72 | 6 | 1.4 |
| C | (5, 8), behind a concrete wall | −82 −79 −80 −81 −78 −80 | −80 | 6 | 1.4 |

**Step 1, IDW at grid cell (5, 5), p = 2, no wall handling.**
- Distances: d_A = 1, d_B = 2, d_C = 3.
- Weights: 1, 0.25, 0.111, summing to 1.361.
- ẑ = (−60·1 − 72·0.25 − 80·0.111) / 1.361 = **−63.8 dBm**.

**Step 2, wall-penalised IDW with γ = 0.3.** C is across one wall, so its weight becomes 0.033. ẑ = (−60 − 18 − 2.67) / 1.283 = **−62.9 dBm**. In this case the wall correction changes the value only slightly. The difference is large for cells *behind* the wall, where values are no longer pulled up by the strong corridor readings.

**Step 3, classify each cell (Part E).**
- (5, 5) ≈ −63 dBm: **OK** under the default Wi-Fi profile.
- Cells around C ≈ −80 dBm: **WEAK**, but only *provisional* until the evidence rules (n_spots, sessions) are met.
- Cells more than 6 m from any spot: **INSUFFICIENT DATA**.

**Step 4, render.**
- Grid colour: a diverging palette anchored at the profile thresholds.
- Grey hatching for "insufficient data".
- Raw points with n.
- Class outlines with labels such as "WEAK, 2 spots, 1 session, confidence LOW".

---

## Part D: Threshold calibration

### D.1 Principles
- **Separate threshold sets for each network and metric.** Wi-Fi RSSI, LTE RSRP/RSRQ/SINR and NR SS-RSRP/SINR each get their own.
- **Thresholds are named profiles, not universal truths.** The report always states which profile was used.
- **Use-case dependence.** Voice and real-time traffic need more margin than web browsing. Cisco's −67 dBm target is for voice [T13].
- **Hysteresis.** Android applies 2 dB [A23]. SignalMap's cell-level statistics provide smoothing instead of hysteresis.

### D.2 Threshold sources (evidence)
| Metric | Android bar defaults [A23] (V) | Vendor or heuristic | Spec range |
|---|---|---|---|
| Wi-Fi RSSI | Levels: < −88 → 0; −88..−77 → 1; −77..−66 → 2; −66..−55 → 3; ≥ −55 → 4 [A26] | −67 voice (Cisco [T13] V); −72 coverage SLE (Mist [T15] V); −70 to −75 data, −80 to −85 marginal, about −90 unusable [H] | Vendor-defined |
| LTE RSRP | POOR ≥ −128, MODERATE ≥ −118, GOOD ≥ −108, GREAT ≥ −98 | ≥ −80 excellent; −80..−90 good; −90..−100 fair; ≤ −100 cell edge [T18 H, page not fetched] | −156..−44 [T3] |
| LTE RSRQ | −20 / −17 / −14 / −11 | ≥ −10 good; −10..−15 fair; < −15 to −20 poor [H] | −34..+2.5 [T3] |
| LTE SINR (RSSNR) | −3 / 1 / 5 / 13 | ≥ 20 excellent; 13..20 good; 0..13 fair; ≤ 0 edge [H] | −23..40 [T3]; Android −20..30 [A12] |
| NR SS-RSRP | −110 / −90 / −80 / −65 | — | −156..−31 [T4] |
| NR SS-RSRQ | −31 / −19 / −7 / 6 | — | −43..20 [T4] |
| NR SS-SINR | −5 / 5 / 15 / 30 | — | −23..40 [T4] |

Two cautions:
- Android's NR thresholds are much stricter than its LTE thresholds. A 1-bar NR reading may be stronger than a 3-bar LTE reading [A23].
- Android bars are carrier-overridable display defaults, not engineering criteria.

### D.3 Proposed initial profile "SignalMap-Default v0" [R, all values to be validated]

> **Superseded for strength thresholds by "SignalMap-Default v1" in document 07** (§11 and §12):
> - **Cellular:** the TRAI 2026 classes (Regulation 13 of 2026), where Limited/No Coverage is < −110 dBm.
> - **Wi-Fi:** the Cisco CHD / Mist-anchored bands, where Poor is < −80 dBm.
>
> The quality (RSRQ/SINR) thresholds below remain in force.
| Network / metric | OK | Fair | **Weak / poor** | Outage evidence |
|---|---|---|---|---|
| Wi-Fi RSSI (target SSID, best BSSID) | ≥ −67 | −67..−75 | **< −75 weak; < −85 very weak** | Target SSID not connected and not seen in scans, plus failed connectivity probes |
| LTE RSRP | ≥ −95 | −95..−110 | **< −110 weak; < −120 very weak** | `OUT_OF_SERVICE`/`EMERGENCY_ONLY`, or no registered cell |
| LTE RSRQ (quality) | ≥ −10 | −10..−15 | **< −15 poor** | — |
| LTE SINR (quality) | ≥ 13 | 0..13 | **< 0 poor** | — |
| NR SS-RSRP | ≥ −90 | −90..−105 | **< −105 weak; < −110 very weak** | As for LTE |
| NR SS-SINR | ≥ 13 | 0..13 | **< 0 poor** | — |

**Justification of the "weak" boundaries.** These are engineering choices, stated as hypotheses.
- **Wi-Fi −75 dBm:** sits between the voice target (−67) and marginal (−80 to −85). It roughly matches Android level 1/2 (−77) and wifi-heatmapper's "too weak" (about −76) [G5].
- **LTE −110 dBm:** sits between the heuristic cell edge (−100) and Android's MODERATE/POOR boundary (−118). The heuristic −100 dBm would flag large parts of ordinary indoor space where service actually works. That is a hypothesis to test in experiment E6 (document 05).
- **NR −105/−110:** anchored to Android's POOR boundary (−110).

**Calibration experiment.** For each profile, correlate the class with the observed user-level outcome at the same visit-spots: probe success, page-load time, voice-call setup. Then pick the boundaries that maximise F1 for "unusable". Report the chosen thresholds with their confidence intervals. Never claim the defaults are optimal before this is done.

### D.4 Device and environment differences
- Apply device offsets (document 03 §C.5) **before** thresholding.
- Report results for each device model in the validation results.
- Expect band effects. The same SSID on 2.4 GHz and 5 GHz is analysed as different targets, or with the band as a dimension.
- Time-of-day effects matter for RSRQ and performance (load). Record the session time.

---

## Part E: Dead-zone classification and detection

### E.1 Spatial unit and network target
Classification is done per **(grid cell, network target, period)**:
- Indoor cells are 2 m × 2 m; outdoor cells are 20 m × 20 m.
- The evidence for a cell is the set of **visit-spots** whose position lies within the cell, or within one cell radius, inflated by `pos_uncertainty_m`.

### E.2 The five classes and the decision procedure
Rules are evaluated in this order. The first match wins. Every rule needs the minimum-evidence gate first.

| Order | Class | Rule (default parameters) | Output reason example |
|---|---|---|---|
| 0 | **5. INSUFFICIENT DATA / LOW CONFIDENCE** | Any of:<br>(a) n_spots < 3<br>(b) n_sessions < 1 (< 2 for "confirmed")<br>(c) the cell is beyond R of the nearest spot (interpolated only)<br>(d) position uncertainty > 2 × cell size<br>(e) GP/kriging predictive SD > 6 dB (Stage 8) | "Only 2 measurement spots (1 session); predictions here are interpolated" |
| 1 | **1. NO COVERAGE / CONFIRMED OUTAGE** | Proportion of spots with outage evidence: Wilson 95% lower bound > 0.5, **and** n_sessions ≥ 2, **and** each outage spot passed the S4 protocol (≥ 30 s dwell) | "Out of service at 5/5 spots across 2 sessions (Wilson LB 0.57)" |
| 2 | **2. WEAK COVERAGE** | Proportion of spots with median strength below the weak threshold: Wilson LB > 0.5 | "LTE RSRP median −116 dBm; 6/7 spots below −110 dBm" |
| 3 | **3. POOR SIGNAL QUALITY** | Strength not weak **and** quality below threshold: Wilson LB > 0.5. Cellular uses RSRQ or SINR. Wi-Fi is *inferred*: TX link rate ≤ 25% of max supported while RSSI ≥ −67, **or** ≥ 3 co-channel BSSIDs ≥ −82 dBm in scans → reported as "poor quality suspected (interference/low MCS)" | "RSRP −92 dBm (adequate) but SINR median −2 dB" |
| 4 | **4. PERFORMANCE DEGRADATION DESPITE ADEQUATE SIGNAL (suspected)** | Strength and quality OK **and** active tests at ≥ 2 spots and in ≥ 2 runs fail the profile (default [A]: median RTT > 150 ms, or loss > 2%, or down < 2 Mbps) | "Radio OK (−58 dBm) but 3/3 tests median RTT 410 ms; **cause not measured**: possible congestion or backhaul" |
| — | OK / FAIR | Otherwise | — |

**Category 4 wording.** The app never says "congested". Phones cannot measure channel utilisation (document 03). The label reads "suspected performance bottleneck (cause not determined)".

### E.3 Severity and confidence
- **Severity** (classes 2 and 3) is based on Δ = threshold − median, in dB:
  - minor: Δ < 5
  - moderate: 5 ≤ Δ < 10
  - severe: Δ ≥ 10
- **Severity for class 1:** always severe.
- **Confidence:**
  - **HIGH:** Wilson LB ≥ 0.7, n_sessions ≥ 2, and ≥ 2 device models (or 1 calibrated model).
  - **MEDIUM:** LB > 0.5 and n_sessions ≥ 2.
  - **LOW:** LB > 0.5 with a single session. Displayed as "provisional".
- **Every detection reports** the class, severity, confidence, n_spots, n_samples, n_sessions, device models, measurement period (first and last timestamps), threshold profile and version, and a reason sentence.

### E.4 Why these numbers (statistics)

**Wilson score interval** for a proportion p̂ = k/n at z = 1.96 [P26, P27]:

$$\text{centre} = \frac{\hat p + z^2/2n}{1+z^2/n},\qquad \text{half-width} = \frac{z\sqrt{\hat p(1-\hat p)/n + z^2/4n^2}}{1+z^2/n}$$

- 8 weak out of 10 gives a CI of **[0.49, 0.94]**. The lower bound is just below 0.5, so this is **not yet** classified as weak.
- If all n spots are weak, LB = n/(n + z²) = n/(n + 3.84). The LB exceeds 0.5 when **n ≥ 4**, and reaches 0.7 at **n ≥ 9**. These set the *minimum evidence* sizes above: 3 spots is the display gate; 4 unanimous spots give a MEDIUM "weak".
- Wilson is preferred over the normal approximation because the normal interval behaves badly at small n and at p near 0 or 1 [P27].

**Effective sample size.** Consecutive 1 Hz readings are autocorrelated. With lag-1 autocorrelation ρ, under an AR(1) approximation:

$$n_{eff} \approx n\,\frac{1-\rho}{1+\rho}$$

For example, 10 readings with ρ = 0.6 give n_eff ≈ 2.5.
- **This is why the unit of evidence is the visit-spot, not the raw reading.**
- Spots are at least about 2 m apart. That is many wavelengths (λ/2 ≈ 6 cm at 2.4 GHz), so fast fading decorrelates, although shadowing may stay correlated over metres.
- Experiment Q5/Q6 measures ρ and the variogram range.

**Precision of a mean.** SE = σ/√n_eff.
- With σ ≈ 4–6 dB [P2] and n_eff = 10: SE ≈ 1.3–1.9 dB.
- Reaching SE ≈ 1 dB needs n_eff ≈ 16–36. A per-spot median from a 10 s dwell has a few dB of uncertainty.
- So **cells within about 3 dB of a threshold are reported as borderline**.

**Probabilistic classification (Stage 8).** With a GP or kriging prediction (μ, σ_pred):

$$P(\text{weak}) = \Phi\!\left(\frac{T-\mu}{\sigma_{pred}}\right)$$

Classify as weak if P > 0.8 [R]. Below that, the cell is labelled insufficient or borderline.

### E.5 Detection techniques compared
| Family | Technique | How it works | Data needs | Advantages | Limitations | Compute | Suitability |
|---|---|---|---|---|---|---|---|
| Rule-based | Thresholds | Compare the median with the profile | Any | Transparent | Threshold choice matters | Trivial | **MVP core** |
| Rule-based | Consecutive weak samples | k-of-m weak along the walk path | Time-ordered | Rejects single dips | Ignores spatial overlap | Trivial | MVP (walk segments) |
| Rule-based | Repeated no-service | Outage needs ≥ 2 sessions plus a 30 s dwell | Repeat visits | Avoids false outages from a modem glitch | Needs revisits | Trivial | **MVP (class 1)** |
| Rule-based | Minimum counts and dwell | Evidence gate | — | Prevents unsupported claims | Leaves more grey area | Trivial | **MVP** |
| Statistical | Moving average / median | Smooths the walk series | Time series | Reduces fading noise | Lag; blurs edges | O(n) | MVP pre-processing |
| Statistical | Rolling variance | Flags unstable zones (high SD) | Time series | Detects "inconsistent" coverage | Needs a dwell | O(n) | Stage 8 ("unstable" flag) |
| Statistical | Density estimation (KDE of weak spots) | Weak-sample intensity surface | Many points | Smooth hotspot maps | Density ≠ severity | O(n·m) | Optional visual |
| Statistical | Wilson / binomial tests | Confidence on proportions | Counts | Principled confidence | Assumes independent spots | Trivial | **MVP** |
| Clustering | **DBSCAN** [P24] | Clusters the coordinates of weak spots (ε ≈ 3 m indoors, minPts ≈ 3) into dead-zone polygons; isolated weak spots become noise | Classified spots | Arbitrary shapes; labels isolated dips as noise | ε and minPts need tuning; ignores walls (use geodesic distance) | O(n log n) | **Stage 7–8** (zone polygons) |
| Clustering | K-Means | Partitions points into k clusters | Features | Simple | Needs k; spherical clusters; **not suited** to finding holes | O(nk) | Not recommended |
| Anomaly | **Isolation Forest** [P25] | Random isolation-tree path lengths | Features (RSSI, residual vs path loss, device, position) | Finds anomalous *readings or devices* (e.g. a mis-calibrated phone) | Does not find coverage holes as such; contamination parameter | O(n log n) | Stage 8 **data-quality** use |
| Supervised | Random Forest / XGBoost classifier | Learns class from features | **Labelled** ground truth | Nonlinear; feature importance | Needs labels; risk of leakage; must use spatial CV | Moderate | Stage 9 (only if it beats the rules) |
| Probabilistic | **GP classification via the regression posterior** | P(weak) from the GP mean and variance | Regression data | Calibrated uncertainty | O(n³); kernel choice | Moderate | **Stage 8** |

---

## Part F: Machine learning and intelligent features

### F.1 Implementation hierarchy (gates between levels)
| Level | Content | Entry gate |
|---|---|---|
| **1 Essential** | Thresholds, robust statistics, Wilson confidence, masked IDW | — (MVP) |
| **2 Advanced** | Ordinary kriging, GP regression, regression kriging with a wall/distance trend, uncertainty maps, DBSCAN zone polygons, wall-penalised/geodesic IDW | Level 1 is validated; ≥ 50 visit-spots per floor [A] |
| **3 ML** | Random Forest, XGBoost/LightGBM, KNN regression for RSS prediction; Isolation Forest for QA | Beats the **best Level 2** model on **spatial CV**, with a confidence interval on the improvement |
| **4 Research** | CNN/UNet on rasterised floor plans, GNN on room graphs, LSTM for temporal drift, multimodal models | Large, labelled, multi-building dataset **and** a demonstrated gain over Level 3 on leave-building-out CV. **Not expected within the project** |

### F.2 Candidate applications
| # | Application | Recommended approach | Level |
|---|---|---|---|
| 1 | Predict strength at unmeasured locations | IDW, then ordinary kriging / GP; regression kriging if walls and AP positions are known | 1–2 |
| 2 | Estimate coverage between points | Same as 1, plus geodesic distance | 2 |
| 3 | Unusual deterioration (temporal) | Compare against the previous survey: per-cell difference with a CI; flag Δ > 2·SE_diff | 2 |
| 4 | Uncertainty in maps | GP or kriging variance; area-of-applicability mask [P19] | 2 |
| 5 | Spatial anomalies | Residuals from the regression-kriging trend; Isolation Forest on readings | 2–3 |
| 6 | Predict coverage quality (class) | GP regression posterior → P(weak); RF classifier only as a comparison | 2–3 |
| 7 | Environment-specific propagation | Fit the path-loss exponent n and wall losses per building (regression); report them as physical parameters | 2 |

### F.3 Model comparison
| Model | Type | Data needs | Uncertainty | Interpretability | Spatial extrapolation | Verdict for SignalMap |
|---|---|---|---|---|---|---|
| Linear regression (log-distance + walls) | Parametric | Low (≥ 20 points per AP) | Prediction intervals | High (n, L_wall) | Reasonable (physics) | **Trend model for regression kriging** |
| KNN regression | Instance-based | Low | No | High | Poor | Baseline only (≈ IDW) |
| **Gaussian Process** | Bayesian, non-parametric | Low–medium | **Yes** | Medium (length scale) | Reverts to the mean, with honest variance | **Primary Level-2 model** |
| Support Vector Regression | Kernel | Medium | No | Low | Poor | Not recommended |
| Random Forest | Ensemble of trees | Medium–high | Quantile RF possible | Medium (importance) | **Poor**: piecewise constant, cannot extrapolate | Level-3 comparison [P12] |
| XGBoost / LightGBM | Boosted trees | Medium–high | No (without extra methods) | Medium (SHAP) | Poor | Level-3 comparison |
| MLP | Neural network | High | No | Low | Poor | Not justified |
| CNN / UNet | Image-to-image | Very high (thousands of maps) [P14] | No | Low | Within its training distribution only | Level 4 only |
| LSTM | Sequence model | High, long time series | No | Low | — | Level 4 (temporal drift) |
| GNN | Graph model | High, many buildings | No | Low | Possibly across buildings | Level 4 research |

### F.4 Features that encode geometry and physics
- `log10(distance to AP)` (Euclidean and geodesic), where AP positions are known or estimated.
- Number of walls crossed on the AP→point line, by type (light, heavy, concrete); floor difference.
- Frequency band (2.4/5/6 GHz; LTE/NR band); channel width.
- Device model (one-hot) or calibrated offset; heading relative to the AP (body shadowing).
- Time of day (load effects on RSRQ and performance).
- Room ID, used **only** as a grouping variable for CV, never as a predictive feature when generalising to new rooms.

### F.5 Can ML generalise across buildings?
- Probably not from student-scale data. Propagation depends on construction, AP placement and furniture.
- The literature's large-scale successes use millions of points [P12] or simulated maps [P14]. Even then, ecology shows that spatial CV can reveal "quasi-null" transfer [P18].
- **Physical parameters** (path-loss exponent, wall losses) are more transferable than black-box models, but their transfer is still a hypothesis.
- Test with leave-building-out CV (document 05), and only if there are ≥ 3 buildings.

### F.6 Explainability
- For tree models, use SHAP on held-out spatial folds.
- For GP and regression kriging, report the kernel length scale (spatial correlation distance), the path-loss exponent and the wall losses. These are physically meaningful and verifiable.
