# 02 — Literature, Competitor and GitHub Review
## SignalMap (COMSOC-SW-03)

- **Document scope:** document 2 of 6. It covers academic papers, existing products, the competitor feature comparison, GitHub repositories, research gaps and opportunities.
- **Citations:** `[ID]` refers to the source registry in document 06.
- **Evidence labels:**
  - **[FT]**: results read from the full text.
  - **[ABS]**: abstract only.
  - **[V]**: verified.
  - **[S]**: secondary or third-party source.
  - **[U]**: unverified.
- **Prices:** checked on or around 2026-12-08. Prices change, so re-check them before quoting.

---

## Part A — Academic literature

### A.0 Selection approach
- **Coverage:** the review spans the 10 research topics in the brief. It prioritises original, frequently cited work and recent papers that are close to our setting (smartphone measurements turned into a coverage map).
- **Verification:** every paper was checked through its DOI, its publisher page or the authors' PDF.
- **Papers replaced:** several suggested starting papers could not be verified (e.g. "SpecSense", "Enami et al.", "Faruk et al."). We replaced them with verified papers covering the same topics rather than citing them unverified.
- **Corrections to commonly repeated citations:**
  - Pesko et al. 2014 appeared in *KSII TIIS*, not IEEE Communications Magazine.
  - RadioUNet appeared in IEEE TWC, not IEEE Access.

### A.1 Paper-by-paper review

#### P1. RADAR: An In-Building RF-based User Location and Tracking System
| Field | Content |
|---|---|
| Authors / year | P. Bahl, V. N. Padmanabhan, 2000 |
| Venue | IEEE INFOCOM 2000, vol. 2, pp. 775–784 |
| DOI | 10.1109/INFCOM.2000.832252 (paywalled; a free copy is hosted by UWO) |
| Problem | Locating users indoors from Wi-Fi RSS |
| Dataset [FT] | 1 floor, 43.5 × 22.5 m (> 50 rooms), 3 base stations, 2.4 GHz WaveLAN. 70 points × 4 orientations |
| Methodology | Offline radio-map survey, then online matching |
| Algorithms | (a) Empirical: nearest neighbour in signal space (NNSS), k-averaging. (b) Model: Wall Attenuation Factor (WAF), adapted from Seidel & Rappaport, 3.1 dB per wall, capped at C = 4 walls |
| Experimental design | Compared against strongest-BS and random baselines. Varied the number of survey points and orientations |
| Results [FT] | <ul><li>Median error 2.94 m empirical (2.75 m with k = 5), 4.3 m WAF, 8.16 m strongest-BS, 16.26 m random.</li><li>About 40 points were nearly as good as 70.</li><li>Leaving out orientation worsened the median by 67%.</li></ul> |
| Limitations | Single floor, single device, year-2000 hardware |
| Relevance | <ul><li>Shows that a simple per-wall attenuation model can stand in for dense surveys. This motivates a **wall-aware trend term**.</li><li>Shows **user orientation matters**, so we record the compass heading.</li><li>Shows there is a diminishing return from more survey points.</li></ul> |

#### P2. 914 MHz path loss prediction models for indoor wireless communications in multifloored buildings
| Field | Content |
|---|---|
| Authors / year | S. Y. Seidel, T. S. Rappaport, 1992 |
| Venue | IEEE Trans. Antennas and Propagation 40(2):207–217 |
| DOI | 10.1109/8.127405 (paywalled; abstract + VT dissertation summary seen) |
| Problem | Site-specific indoor path loss across floors and walls |
| Method | Log-distance + floor attenuation factor (FAF) + partition/wall attenuation; measurements in several buildings |
| Results [ABS] | σ between measured and predicted = 5.8 dB overall, about 4 dB in specific areas. One-floor FAF of 12.9 and 16.2 dB in two buildings. About 1.4 dB per cloth partition and 2.4 dB per concrete wall |
| Limitations | 914 MHz, not Wi-Fi bands; 1990s construction |
| Relevance | <ul><li>Theoretical basis of the **multi-wall/floor trend model**.</li><li>Gives a citable **σ ≈ 4–6 dB** shadowing figure, used for sample-size planning (document 04).</li><li>Justifies **never interpolating across floors**.</li></ul> |

#### P3. COST 231 multi-wall model (Final Report, "Indoor Radio Channel" chapter)
| Field | Content |
|---|---|
| Source | COST 231 Final Report, *Digital Mobile Radio Towards Future Generation Systems*, European Commission, 1999. Indoor chapter by P. F. M. Smulders, pp. 415–468, ISBN 92-828-5416-7 |
| Status | Bibliographic record verified only [U for equations] |
| Model | L = L_FS + L_c + Σ k_wi·L_wi + k_f^[(k_f+2)/(k_f+1) − b]·L_f. Wall losses are summed by wall type, plus a nonlinear floor term |
| Relevance | The standard engineering model for the **trend part of regression kriging** on floor plans (document 04). Wall-type losses must be fitted per site |

#### P4. Gaussian Processes for Signal Strength-Based Location Estimation
| Field | Content |
|---|---|
| Authors / year | B. Ferris, D. Hähnel, D. Fox, 2006 |
| Venue | Robotics: Science and Systems II |
| DOI | 10.15607/RSS.2006.II.039 (open access) |
| Problem | A continuous RSS model with uncertainty from sparse calibration walks |
| Dataset [FT] | 1 hour of walking calibration, 75 APs, 54 rooms. Test: 10 traces, about 3 km. Plus an outdoor GSM experiment |
| Algorithms | One GP per AP (squared-exponential kernel, log-distance mean), maximum-likelihood hyperparameters, explicit non-detection modelling, particle filter |
| Results [FT] | <ul><li>Mean localisation error 2.12 m (1.69 m most-likely trajectory).</li><li>Removing training data from 25 of 54 rooms gave "virtually indistinguishable" accuracy in 9 of 10 traces.</li></ul> |
| Limitations | O(n³) cost (they subsampled 300–700 points per AP); assumes independent APs; one building |
| Relevance | **Closest analogue to SignalMap's interpolation step.** A GP gives both the heatmap mean and the variance. That variance feeds the "insufficient data" class and "survey here next" guidance |

#### P5. UJIIndoorLoc: A New Multi-building and Multi-floor Database for WLAN Fingerprint-based Indoor Localization Problems
| Field | Content |
|---|---|
| Authors / year | J. Torres-Sospedra et al., 2014 |
| Venue | IPIN 2014, pp. 261–270 |
| DOI | 10.1109/IPIN.2014.7275492 (paywalled) |
| Contribution | First large public multi-building, multi-floor Wi-Fi fingerprint DB: 3 buildings, ≥ 4 floors, about 110,000 m², > 20 users, 25 Android devices |
| Method | kNN baselines for building/floor/coordinates [ABS, numbers not quoted] |
| Limitations | <ul><li>Validation was collected months later, which mixes temporal and other effects.</li><li>Missing APs are coded as +100.</li><li>Reference points, not continuous paths.</li></ul> |
| Relevance | Algorithm-development dataset (DS1) for interpolation and device-variance experiments. It is **not a coverage dataset** |

#### P6. Crowdsourced Indoor Localization for Diverse Devices through Radiomap Fusion
| Field | Content |
|---|---|
| Authors / year | C. Laoudias, D. Zeinalipour-Yazti, C. G. Panayiotou, 2013 |
| Venue | IPIN 2013 |
| DOI | 10.1109/IPIN.2013.6817906 (author PDF available) |
| Problem | Device heterogeneity corrupts fused crowdsourced radiomaps |
| Dataset [FT] | 5 devices. 2,100 fingerprints per device at 105 reference points; 960 test fingerprints at 96 points |
| Algorithms | Linear device-relation assumption. Raw-RSS fusion compared with differential fingerprints (DIFF, SSD) |
| Results [FT] | <ul><li>Two devices fused: median 3.4 m (raw) vs about 2 m (DIFF/SSD). 75th percentile 5.2 → 2.7/3.2 m.</li><li>All five devices fused: raw median rises to 4.3 m.</li></ul> |
| Limitations | One building, few APs, linear offset assumption |
| Relevance | Direct evidence that **per-device calibration/normalisation is required** before merging surveys from different phones |

#### P7. SSD: A Robust RF Location Fingerprint Addressing Mobile Devices' Heterogeneity
| Field | Content |
|---|---|
| Authors / year | A. K. M. M. Hossain, Y. Jin, W.-S. Soh, H. N. Van; online 2011, issue Jan 2013 |
| Venue / DOI | IEEE TMC 12(1):65–77, 10.1109/TMC.2011.243 (accepted version at gala.gre.ac.uk) [ABS] |
| Contribution | Signal Strength Difference fingerprint: subtract an anchor AP, which cancels device offset |
| Relevance | A calibration alternative when per-device offsets cannot be measured. For coverage mapping, absolute levels matter, so direct offset calibration is preferred (document 05) |

#### P8. Distance-Based Interpolation and Extrapolation Methods for RSS-Based Localization With Indoor Wireless Signals
| Field | Content |
|---|---|
| Authors / year | J. Talvitie, M. Renfors, E. S. Lohan, 2015 |
| Venue / DOI | IEEE Trans. Vehicular Technology 64(4):1340–1353, 10.1109/TVT.2015.2397598 (submitted version at trepo.tuni.fi) |
| Method [ABS] | Distance-based interpolation/extrapolation of fingerprint maps. Evaluated by randomly removing fingerprints |
| Results [ABS] | Suitable methods improve positioning and floor detection. The lowest mean interpolation error does not always give the best positioning: avoiding certain error types matters more |
| Relevance | Directly relevant to **extrapolation beyond the sampled hull**. It supports SignalMap's rule that extrapolated regions are labelled low-confidence, not "dead" |

#### P9. Radio Environment Maps: The Survey of Construction Methods
| Field | Content |
|---|---|
| Authors / year | M. Pesko, T. Javornik, A. Košir, M. Štular, M. Mohorčič, 2014 |
| Venue / DOI | KSII Trans. Internet and Information Systems 8(11):3789–3809, 10.3837/tiis.2014.11.008 (open access) |
| Content [ABS] | Taxonomy of radio environment map (REM) construction: spatial interpolation (IDW, kriging), transmitter-location-based model methods and hybrids. Compared by measurement distribution and computational complexity |
| Limitations | Survey only; predates deep learning |
| Relevance | A justified taxonomy for choosing among IDW, kriging and model-based methods (document 04) |

#### P10. Spatial Interpolation based Cellular Coverage Prediction with Crowdsourced Measurements
| Field | Content |
|---|---|
| Authors / year | M. Molinari, M.-R. Fida, M. K. Marina, A. Pescapè, 2015 |
| Venue / DOI | ACM SIGCOMM C2B(1)D Workshop, 10.1145/2787394.2787395 (free copy via Edinburgh/CORE) |
| Method [ABS] | Controlled smartphone measurements. Many interpolators (kriging variants etc.) tested under crowdsourcing artefacts: location error, sparse and uneven sampling |
| Results [ABS] | Ordinary kriging was "fairly robust" across scenarios. Error depends on the characteristics of the crowdsourced data |
| Limitations | Workshop paper, outdoor only; numbers not verified |
| Relevance | **Closest prior work to the phone → interpolation → cellular coverage pipeline.** Ordinary kriging is a required baseline |

#### P11. ZipWeave: Towards Efficient and Reliable Measurement based Mobile Coverage Maps
| Field | Content |
|---|---|
| Authors / year | M.-R. Fida, A. Lutu, M. K. Marina, Ö. Alay, 2017 |
| Venue / DOI | IEEE INFOCOM 2017, 10.1109/INFOCOM.2017.8057098 (DOI taken from a BibTeX export; confirm on IEEE Xplore; author PDF available) |
| Dataset [FT] | LTE logging on Oslo trains (NorNet Edge) and > 85 Edinburgh buses, plus OpenSignal crowdsourced data (Aug 2015) |
| Method [FT] | Dense ground truth from kriging onto 20,000 grid cells of 35 m. Hierarchical clustering into 165 sub-regions, then stratified non-uniform sampling. Ordinary kriging with 25% held out; error measured as MAPE |
| Results [FT] | Non-uniform sampling matches systematic-random accuracy with about **half the samples**. Fusing controlled and crowdsourced data improves reliability |
| Limitations | The ground truth is itself kriged, which is somewhat circular. Outdoor only |
| Relevance | **Sampling design.** Guides where the surveyor should walk next. Supports adaptive sampling in Stage 8 |

#### P12. City-Wide Signal Strength Maps: Prediction with Random Forests
| Field | Content |
|---|---|
| Authors / year | E. Alimpertis, A. Markopoulou, C. Butts, K. Psounis, 2019 |
| Venue / DOI | The Web Conference (WWW '19), pp. 2536–2542, 10.1145/3308558.3313726 (open access) |
| Dataset [FT] | <ul><li>Campus: about 180k LTE RSRP points, 7 users, 2 carriers, about 3 km².</li><li>City: 10.9 M points in NYC and LA (proprietary).</li></ul> |
| Algorithms | Random forest on location, time, cell ID, device and distance-to-tower. Baselines: log-distance path loss (LDPL), heterogeneous LDPL + kNN, ordinary kriging variants |
| Results [FT] | Same accuracy with **80% fewer measurements**, or **17% lower RMSE** with the same data. Most important features: cell ID, location, time, device type |
| Limitations | Proprietary data; outdoor LTE; the split is **not explicitly spatial-block** |
| Relevance | The justified "Level 3" ML baseline. Shows that **device type and time matter** as features. Its validation approach is the weakness SignalMap can improve on |

#### P13. Model-Aided Deep Learning Method for Path Loss Prediction in Mobile Communication Systems at 2.6 GHz
| Field | Content |
|---|---|
| Authors / year | J. Thrane, D. Zibar, H. L. Christiansen, 2020 |
| Venue / DOI | IEEE Access 8:7925–7936, 10.1109/ACCESS.2020.2964103 (open access) |
| Method [ABS] | CNN on satellite images, aided by a simple path-loss model. Drive-test data |
| Results [ABS] | Images add about 0.8 dB; model-aiding adds about 1 dB; about 4.7 dB better at unseen locations at 2630 MHz |
| Relevance | Demonstrates the **physics prior + learned residual** pattern. Indoors, the floor plan would play the role of the satellite image (Level 4 research extension only) |

#### P14. RadioUNet: Fast Radio Map Estimation with Convolutional Neural Networks
| Field | Content |
|---|---|
| Authors / year | R. Levie, Ç. Yapar, G. Kutyniok, G. Caire, 2021 |
| Venue / DOI | IEEE Trans. Wireless Communications 20(6):4001–4015, 10.1109/TWC.2021.3054977 (arXiv 1911.09002 free) |
| Dataset | RadioMapSeer, simulated: 700 OpenStreetMap city maps × 80 transmitters, 256 × 256 m at 1 m (WinProp) |
| Results [FT arXiv] | Whole maps in 10⁻³–10⁻² s, with RMSE around 1 dB **on simulated data** |
| Limitations | Synthetic, outdoor |
| Relevance | Benchmark for Level 4 only. Does not transfer to real indoor phone data without large labelled datasets |

#### P15. A Tale of Three Datasets: Characterizing Mobile Broadband Access in the U.S.
| Field | Content |
|---|---|
| Authors / year | T. Mangla, E. Showalter, V. Adarsh, K. Jones, M. Vigil-Hayes, E. Belding, E. Zegura, 2022 |
| Venue / DOI | Communications of the ACM 65(3):67–74, 10.1145/3462672 (arXiv 2102.07288) |
| Results [ABS] | FCC data shows more coverage than crowdsourced data in rural and tribal blocks, and both show more than on-the-ground measurements |
| Relevance | Evidence that **public coverage maps overstate coverage**. This is the core argument for SignalMap's local, measured, confidence-qualified maps |

#### P16–P19. Spatial validation methodology (mandatory for SignalMap)
| ID | Paper | Venue / DOI | Key contribution |
|---|---|---|---|
| P16 | Roberts et al., "Cross-validation strategies for data with temporal, spatial, hierarchical, or phylogenetic structure", 2017 | Ecography 40(8):913–929, 10.1111/ecog.02881 | Random CV underestimates error under autocorrelation; block CV is "nearly universally more appropriate". Warns that blocking can force extrapolation |
| P17 | Valavi, Elith, Lahoz-Monfort, Guillera-Arroita, "blockCV", 2019 | Methods Ecol. Evol. 10(2):225–232, 10.1111/2041-210X.13107 | Block and buffer schemes; block size taken from the empirical variogram range |
| P18 | Ploton et al., "Spatial validation reveals poor predictive performance of large-scale ecological mapping models", 2020 | Nature Communications 11:4540, 10.1038/s41467-020-18321-y | Random CV implied > 50% explained variance; spatial CV showed "quasi-null" predictive power |
| P19 | Meyer & Pebesma, "Predicting into unknown space? Estimating the area of applicability…", 2021 | Methods Ecol. Evol. 12(9):1620–1633, 10.1111/2041-210X.13650 | Area of Applicability (AOA): mask predictions too far from the training data |

**Relevance:** Walk surveys produce strongly autocorrelated consecutive samples. A random split leaks neighbouring samples into training and inflates accuracy. SignalMap therefore evaluates with leave-location/room/floor-out validation (document 05), and greys out areas outside the AOA instead of classifying them.

#### Supporting references (methods)
| ID | Reference | Use |
|---|---|---|
| P20 | T. S. Rappaport, *Wireless Communications: Principles and Practice*, 2nd ed., Prentice Hall, 2002 | Friis, log-distance, fading |
| P21 | C. E. Rasmussen, C. K. I. Williams, *Gaussian Processes for Machine Learning*, MIT Press, 2006 | GP regression |
| P22 | D. Shepard, "A two-dimensional interpolation function for irregularly-spaced data", ACM National Conf. 1968, 10.1145/800186.810616 | IDW |
| P23 | T. Hengl, G. Heuvelink, D. Rossiter, "About regression-kriging…", Computers & Geosciences 33:1301, 2007 | Regression kriging |
| P24 | M. Ester et al., "A density-based algorithm for discovering clusters…", KDD-96, pp. 226–231 | DBSCAN |
| P25 | F. T. Liu, K. M. Ting, Z.-H. Zhou, "Isolation Forest", ICDM 2008, 10.1109/ICDM.2008.17 | Anomaly detection |
| P26/P27 | Wilson 1927 (JASA 22:209); Brown, Cai, DasGupta 2001 (Stat. Sci. 16:101) | Confidence intervals for proportions |
| P28/P29 | Della Rosa et al. 2012 (Int. J. Navigation & Observation); Sensors 21(16):5405, 2021 | Human-body effect on RSSI |
| P30 | Berkeley EECS-2013-74 (technical report: Android Wi-Fi heatmap) | Grey literature only |

### A.2 Comparative literature table
| # | Environment | Signal | Data (verified) | Core method | Headline result | Spatial CV? | Open data |
|---|---|---|---|---|---|---|---|
| P1 | Indoor, 1 floor | Wi-Fi | 70 points × 4 orientations | NNSS-kNN; WAF | 2.94 m median | No | No |
| P2 | Indoor, multi-floor | 914 MHz | Several buildings | FAF/partition model | σ 5.8 dB | n/a | No |
| P4 | Indoor + GSM | Wi-Fi | 75 APs, 54 rooms | GP per AP | 2.12 m mean | Partial (rooms removed) | No |
| P5 | Indoor, 3 buildings | Wi-Fi | 21,048 fingerprints | kNN benchmark | — | Temporal hold-out | Yes |
| P6 | Indoor | Wi-Fi | 5 devices | DIFF/SSD fusion | 3.4 → about 2 m | No | KIOS |
| P8 | Indoor | WLAN | Tampere | Interpolation/extrapolation | Qualitative | Random removal | Partly |
| P10 | Outdoor | Cellular | Phones | Many interpolators | Ordinary kriging robust | ? | No |
| P11 | Outdoor | LTE | Trains/buses + OpenSignal | Ordinary kriging + stratified sampling | About 50% fewer samples | 25% hold-out | No |
| P12 | Outdoor | LTE RSRP | 180k + 10.9 M | Random forest | −17% RMSE | No | No |
| P13 | Outdoor | 2.6 GHz | Drive test | CNN + model | −4.7 dB at unseen locations | Unseen locations | ? |
| P14 | Outdoor, simulated | Path loss | 56k maps | UNet | about 1 dB RMSE (simulated) | Map-level | Yes (simulated) |
| P15 | Outdoor, rural | LTE | FCC / crowd / field | Comparison | Maps overstate | n/a | Partly |

### A.3 Genuine research gaps (SignalMap's opportunities)
1. **Indoor coverage mapping (as opposed to positioning) is under-studied.**
   - Most indoor RSS literature optimises localisation error (P1, P4–P8).
   - We found no strong peer-reviewed validation of smartphone-built indoor Wi-Fi heatmaps or dead-zone detection against ground truth. The closest is a master's technical report (P30).
2. **There is no standard definition of a "dead zone".**
   - Thresholds vary by vendor and operator (document 04).
   - No paper converts GP/kriging uncertainty into a calibrated *probability of dead zone* with measured precision and recall.
3. **Indoor cellular coverage is a blind spot.**
   - Public maps are outdoor or aggregated (FCC explicitly excludes indoor [DS13]).
   - Even outdoor public maps overstate coverage (P15).
4. **Device heterogeneity for LTE/NR RSRP on modern phones is poorly characterised.**
   - P6 covers Wi-Fi on 2013 devices.
   - P12 finds device type matters but publishes no offsets.
5. **Signal-map ML papers rarely use spatial-block validation** (P11, P12). Ecology shows this can turn apparent skill into none (P18). Leave-room-out CV for indoor heatmaps appears unreported.
6. **The physics-prior vs data-driven trade-off with floor plans has not been benchmarked on smartphone data.** Multi-wall models (P2, P3) and CNN priors (P13, P14) exist, but not "wall-model trend + kriging residual" evaluated on phone surveys.
7. **Temporal validity.** Maps are snapshots. Long-term datasets show month-to-month drift [DS3], but how often a coverage map must be refreshed is unstudied.
8. **Indoor sampling guidance for non-experts.** ZipWeave (P11) addresses outdoor sampling only.

---

## Part B — Existing products

### B.1 Platform constraints that shape the market
- **iOS:**
  - No public API for real-time Wi-Fi RSSI or cellular signal [I5, I16].
  - iOS survey tools therefore measure throughput only (NetSpot iOS heatmaps are download/upload speed only [C1]) or rely on external hardware (Ekahau Sidekick 2, Hamina Clip).
- **Android 9+:** Wi-Fi scans are throttled (4 per 2 min foreground) [A1]. Professional tools document how to disable throttling in developer options [C1, G2].

### B.2 Product notes (verified status in brackets)
| Product | What it actually does | Platforms | Wi-Fi / Cell | Mapping | Dead-zone handling | Price (approx.) |
|---|---|---|---|---|---|---|
| **NetSpot** [C1] | Wi-Fi discovery + floor-plan survey heatmaps (signal, SNR, SIR, speed) | Win, macOS, Android 8+, iOS (speed only) [V] | Wi-Fi | Floor plan | Colour scale only | PRO/Enterprise licences [U: official page 404]; mobile "Plus" in-app purchase |
| **Ekahau AI Pro + Sidekick 2** [C2] | Enterprise Wi-Fi design, survey and validation; spectrum via the Sidekick hardware | Win, macOS, iOS survey app | Wi-Fi (private 5G is a separate product) | Floor plan, predictive + measured | Requirement-based pass/fail visualisation | Sidekick 2 about $4,995 [S]; licence [U] |
| **Ubiquiti WiFiman** [C3] | Speed tests, discovery; camera/LiDAR-based signal mapper; deep metrics with a UniFi gateway | iOS, Android | Wi-Fi (speed over cellular) | LiDAR floor mapping [S] | No | Free |
| **WiFi Analyzer** (farproc, Android) | Channel graphs, RSSI over time | Android | Wi-Fi | None | No | Listed as discontinued [S/U] |
| **WiFi Analyzer** (Matt Hafner) [C4] | Channel/signal analysis, signal "beeper" | Windows 10/11 | Wi-Fi | None | No | Free + Pro in-app purchase [S] |
| **WiGLE** [G1] | Wardriving logger of Wi-Fi/BT/cell with GPS; uploads to wigle.net | Android (no iOS) | Both | GPS point maps | No (finds networks, not coverage quality) | Free, BSD-3 |
| **CellMapper** [C5] | Crowdsourced tower/sector and band maps | Android; iOS app (2026) | Cellular | GPS outdoor | No | Free |
| **Opensignal** [C6] | Speed/video/latency tests, operator coverage maps | iOS, Android | Cell (+ Wi-Fi speed) | Aggregated outdoor | No | Free |
| **nPerf** [C7] | Speed/latency/browse/stream tests; 2G–5G coverage maps from Android data | iOS, Android | Both (speed) | Aggregated outdoor | No | Free; premium about $2/yr [S] |
| **Ookla Speedtest** [C8] | Speed/latency/video tests; Speedtest Maps | iOS, Android | Both (speed) | Aggregated | No | Free |
| **WiFi Explorer** (Intuitibits) [C9] | macOS scanner: SNR, channels, configuration | macOS (Pro for Windows) | Wi-Fi | None | No | $19.99 [V] |
| **inSSIDer** (Oscium/MetaGeek) [C10] | Scanner, configuration warnings, snapshots (Plus) | Win, macOS | Wi-Fi | None | Configuration warnings | Free; MetaGeek Plus $200/yr [V] |
| **Acrylic Wi-Fi Heatmaps** (Tarlogic) [C11] | Passive/active (iPerf)/predictive surveys, 14–15 heatmap types, GPS outdoor + floor plan, **Web/VoIP pass/fail quality profiles** | Windows | Wi-Fi | Both | **Closest to automatic classification** | $879/yr, $129/mo [V] |
| **TamoGraph** [C12] | Passive/active/predictive surveys; GPS in Pro | Win, macOS | Wi-Fi (+ private 4G/5G planner) | Floor plan / GPS | Requirement-based [U] | $1,499 / $1,999 [S] |
| **Hamina** [C13] | Planner + Onsite survey (iPhone + Clip hardware) | Web, iPhone | Wi-Fi (+ 4G/5G AP planning) | Floor plan | [U] | Onsite $780/yr; Clip from $400 [V] |
| **AirMagnet Survey PRO** (NetAlly) [C14] | Enterprise Wi-Fi survey | Windows | Wi-Fi | Floor plan | [U] | Quote |
| **G-NetTrack Pro** [C15] | Drive-test logger: serving/neighbour cells, floor-plan loading, indoor mode | Android | Cell (+ partial Wi-Fi) | GPS + floor plan | Thematic maps only | [U] |
| **Network Cell Info Lite** [C16] | Gauges, map of logged measurements, export | Android | Both | GPS | No | Free with ads |
| **NetMonster** [C17] | Serving/neighbour cell monitor and logger (built on netmonster-core) | Android | Cell | GPS | No | Freemium |

**Ownership note.** Ookla acquired Ekahau in 2018. Accenture agreed in March 2026 to acquire Ookla's connectivity division from Ziff Davis [S]. Whether the deal has closed is [U].

### B.3 Feature comparison
Legend: Y = yes, P = partial, N = no, ? = unverified.

| Feature | NetSpot | Ekahau | Acrylic | TamoGraph | Hamina | WiGLE | CellMapper | Opensignal/nPerf/Ookla | G-NetTrack | NCI Lite | **SignalMap (target)** |
|---|---|---|---|---|---|---|---|---|---|---|---|
| Wi-Fi analysis | Y | Y | Y | Y | Y | P | N | Speed | P | Y | **Y** |
| Cellular analysis | N | Separate | N | Planner | Planner | P | Y | Y | Y | Y | **Y** |
| Signal strength (dBm) | Y* | Y | Y | Y | Y | Y | Y | P | Y | Y | **Y** |
| Signal quality | SNR | Y | Y | Y | Y | N | P | N | Y | P | **Cell: RSRQ/SINR; Wi-Fi: inferred** |
| Geographic mapping | N | N | Y | Pro | N | Y | Y | Aggregated | Y | Y | **Y** |
| Floor plans | Y | Y | Y | Y | Y | N | N | N | Y | N | **Y** |
| Heatmaps | Y | Y | Y | Y | Y | N | Coverage | Coverage | Thematic | P | **Y (masked)** |
| Dead-zone detection | Colour | P | P | ? | ? | N | N | N | N | N | **Y, 5-class with confidence** |
| Uncertainty / insufficient data shown | N | N | N | N | ? | N | N | N | N | N | **Y** |
| History / comparison | Y | Y | Y | Y | Y | Y | P | P | Y | Y | **Y** |
| Multi-network comparison | Y | Y | Y | Y | Y | N | Operators | Operators | ? | Dual SIM | **Y (SSID/operator)** |
| Open source / free | N | N | N | N | N | Y | Free | Free | N | Free | **Y** |

*NetSpot has no signal strength on iOS.

### B.4 What SignalMap could meaningfully improve
These are honest differentiators, not marketing claims.

1. **Wi-Fi and cellular on the same indoor floor plan, free and open.**
   - Floor-plan tools are Wi-Fi-only and paid.
   - Cellular tools are outdoor or aggregated.
   - The only Android floor-plan cellular logger (G-NetTrack) is closed source and has no classification.
2. **Confidence-aware dead-zone classification with an explicit "insufficient data" class.**
   - Every reviewed heatmap tool paints interpolated colour far from samples.
   - SignalMap shows evidence counts, a confidence level and the reason for each classification.
3. **Separating signal problems from performance problems.** The five-class taxonomy treats "strong signal but slow" as a *suspected* performance bottleneck, not a dead zone.
4. **Honest metric handling.**
   - Raw dB values, not bars.
   - Per-technology threshold profiles.
   - Device model recorded with every sample.
5. **Throttle-aware design** that does not promise continuous scanning.
6. **Spatially validated accuracy** reported in the app, e.g. "heatmap leave-room-out RMSE = x dB".

**What SignalMap will not be:**
- a predictive RF planner;
- a replacement for calibrated professional survey hardware;
- an iOS signal collector.

---

## Part C — GitHub repository review
Repository metadata comes from the GitHub REST API on 2026-12-08 [V].

### C.1 Summary table
| ID | Repo | Stars / forks | Language | Licence | Last commit | Latest release |
|---|---|---|---|---|---|---|
| G1 | wiglenet/wigle-wifi-wardriving | 999 / 285 | Java | BSD-3-Clause | 2026-12-06 | foss-2.108 (2026-04-11) |
| G2 | VREMSoftwareDevelopment/WiFiAnalyzer | 5,160 / 775 | Kotlin | **GPL-3.0** | 2026-11-08 | V3.3.1 (2026-07-01) |
| G3 | mroczis/netmonster-core | 490 / 110 | Kotlin | Apache-2.0 | 2026-11-05 | 1.4.0 (2026-11-16) |
| G4 | zamojski/TowerCollector | 357 / 47 | Java | **MPL-2.0** | 2026-10-15 | 3.0.2 |
| G5 | hnykda/wifi-heatmapper | 309 / 49 | TypeScript | MIT | 2026-11-28 | v1.0.0 |
| G6 | jantman/python-wifi-survey-heatmap | 500 / 98 | Python | **AGPL-3.0** | 2025-08-28 | 2.0.0 (2024-12-08) |
| G7 | Leaflet/Leaflet.heat | 1,666 / 521 | JS | BSD-2-Clause | 2026-11-13 | v1.0.1 |
| G8 | mourner/simpleheat | 959 / 185 | JS | BSD-2-Clause | 2026-10-26 | v1.0.0 |
| G9 | pa7/heatmap.js | 6,383 / 1,311 | JS | MIT | **2017-02-02** | v2.0.5 (2016) |
| G10 | GeoStat-Framework/PyKrige | 872 / 205 | Python | BSD-3-Clause | 2025-10-16 | v1.7.3 |
| G11 | dmsl/anyplace | 752 / 317 | JS/Scala/Kotlin | MIT | 2022-08-06 | v4.2.6 (2021) |

### C.2 Repository analyses

**G1 — WiGLE WiFi Wardriving** (Android, BSD-3)
- **Measurement:**
  - `listener/WifiReceiver.java` is a `BroadcastReceiver` that reads `getScanResults()`. It has careful `startScan` throttle handling: rejection backoff, a cached throttle-enabled flag, and `startScan` called off the main thread to avoid ANRs.
  - `listener/PhoneState.java` uses the legacy `PhoneStateListener` for signal strength.
  - `GNSSListener` handles location.
- **Storage and mapping:**
  - SQLite tables `network`, `location` and `route`.
  - Exports to KML/CSV/GPX.
  - Map fragments render the points.
- **Algorithms:** None for coverage. It estimates network locations.
- **Data:** Uploaded to wigle.net under WiGLE's terms (non-commercial) [DS11].
- **Quality:** Mature and actively maintained, with tests and a changelog.
- **Reusable:** BSD allows reuse with attribution. The scan-throttle backoff pattern and the CSV schema ideas are worth taking.
- **Limits:**
  - No interpolation or floor plans.
  - Uses legacy telephony APIs, so it cannot serve as a template for `TelephonyCallback`.

**G2 — WiFiAnalyzer (VREM)** (Android, GPL-3.0)
- **Measurement:**
  - Clean Kotlin with coroutines and StateFlow.
  - `wifi/scanner/Scanner.kt` calls `startScan` and uses a receiver.
  - `PeriodicScan.kt` takes its delay from user settings.
  - `Strength.kt` maps RSSI to colour bands: ≥ −67 good, −70..−68 warning, < −70 weak.
- **Features:** Channel and time graphs, vendor lookup, export. Its wiki documents throttling.
- **Quality:** High.
- **Licence:**
  - **Copyleft.** Copying code would force SignalMap to be GPL-3.0.
  - Reuse **concepts only**: band thresholds, scan scheduling, the channel-graph idea.
- **Limits:** No maps, no cellular.

**G3 — netmonster-core** (Android library, Apache-2.0)
- **Measurement:**
  - Wraps `getAllCellInfo()` and legacy APIs into a normalised `ICell` model.
  - Validates and corrects RIL data.
  - Detects bands (GSM/WCDMA/LTE), LTE carrier aggregation (LTE-CA) and NR NSA state.
  - Backports GSM timing advance.
  - Adds PLMN to neighbour cells.
- **Signals:** LTE RSSI/RSRP/RSRQ/CQI/SNR/TA, WCDMA RSCP/EcIo, NR (NSA-centric).
- **Caveat:** Some derived values are estimates ("not 100% guaranteed").
- **Recommendation:** **The best candidate to use as a dependency** for SignalMap's cellular layer. Apache-2.0 is permissive; keep the NOTICE file. Verify on our devices against raw API values in Stage 2.

**G4 — TowerCollector** (Android, MPL-2.0)
- **Measurement:** Collects GPS-tagged cell measurements for OpenCellID/BeaconDB.
- **Integration example:**
  - `NetMonsterMeasurementParser` and `NetMonsterSignalConverter` show how to persist netmonster output (dBm, ASU, TA, ARFCN).
  - The per-technology validators (`validators/specific/*CellValidator.java`) are a good reference for **range validation**.
- **Licence:** MPL-2.0 is file-level copyleft. Modified files stay MPL. Prefer re-implementing ideas.
- **Limits:** Outdoor tower contributor only; no heatmaps.

**G5 — wifi-heatmapper** (desktop, MIT; Next.js/TypeScript + Tauri)
- **Measurement:**
  - macOS: a CoreWLAN helper, falling back to `wdutil`.
  - Windows: `wlanapi.dll`, falling back to `netsh`.
  - Linux: `iw`/`nmcli`.
  - Throughput via **iperf3**. Signal is sampled before, during and after the speed tests and averaged.
- **Mapping:** Floor-plan image, click to place a survey point, JSON survey storage.
- **Algorithm:**
  - **IDW** with a radius derived from point density, rendered in a WebGL shader.
  - Percent = linear from −100 dBm (0%) to −40 dBm (100%).
  - Bands: ≥ −67 dBm good, below about −76 dBm "too weak".
  - Rule of thumb: SNR ≥ 25 dB.
- **Quality:** Good. Unit tests for grid and renderer, Playwright end-to-end tests, parser fixtures for each OS.
- **Reusable:**
  - MIT licence.
  - The **floor-plan → IDW → colour band pipeline** and the **signal-plus-speed pairing** are directly relevant.
  - Its rendering code can be adapted with attribution.
- **Limits:**
  - Laptop only, Wi-Fi only.
  - Anonymous telemetry is on by default (avoid this in SignalMap).

**G6 — python-wifi-survey-heatmap** (Linux, AGPL-3.0)
- **Measurement:** libnl3 netlink for signal, bitrate and TX power, plus iperf3 (TCP both ways, UDP).
- **Algorithm:**
  - Click points on a PNG plan, then `scipy.interpolate.Rbf(function='linear')` on a meshgrid, plotted with matplotlib.
  - SciPy now treats `Rbf` as legacy and recommends `RBFInterpolator` [G13].
- **Status:** Repository marked inactive; tested on Python 3.7.
- **Licence:** Strong copyleft. Reuse ideas only: the metric set, the iperf protocol, the active/passive survey pattern.

**G7/G8 — Leaflet.heat / simpleheat** (BSD-2)
- **Critical finding:** These are **density** heatmaps. Leaflet.heat bins nearby points into grid cells and *sums* their intensities.
- Feeding RSSI values into them is **scientifically wrong**: many weak samples sum to "hot".
- For SignalMap:
  - interpolate values onto a grid ourselves (IDW/kriging);
  - render the grid as an image overlay or a GeoJSON grid layer;
  - use Leaflet.heat only for "sample density" views.

**G9 — heatmap.js** (MIT)
- Same density caveat as G7/G8, and unmaintained since 2017. **Not recommended.**

**G10 — PyKrige** (BSD-3)
- Ordinary and universal kriging in 2D and 3D, plus regression kriging and standard variogram models.
- Returns both the estimate **and the kriging variance**. That variance is the basis of the confidence layer.
- Maintained: Python 3.14 support added in October 2025.
- **Recommended for the Python backend.**

**G11 — Anyplace** (MIT)
- Indoor navigation platform: Scala server, MongoDB, Kotlin Android clients, web "Architect" and "Viewer" tools.
- Useful as a reference for the **building → floor → floor-plan data model**.
- The maintainers state limited support, and the last commit was in 2022. Too heavy to adopt.

**Excluded after inspection:**
- **AIMSICD:** IMSI-catcher detection, off-topic.
- **itemir/wifi_scanner:** last commit 2017.
- **ribaldorafael/wifi-heatmap:** 10 stars; too small to rely on.

### C.3 Reusable code vs reusable ideas
| Category | Items |
|---|---|
| **Use as dependency** | netmonster-core (Apache-2.0), PyKrige (BSD-3), scikit-learn, SciPy, Leaflet (BSD-2) |
| **Adapt code with attribution** | WiGLE throttle-handling pattern (BSD-3), wifi-heatmapper IDW/colour pipeline (MIT) |
| **Ideas only: independent implementation required** | WiFiAnalyzer (GPL-3.0), python-wifi-survey-heatmap (AGPL-3.0), TowerCollector (MPL-2.0 file-level) |
| **Do not use for signal values** | Leaflet.heat / simpleheat / heatmap.js (density semantics) |

---

## Part D — Technical opportunities (ranked)

| Rank | Opportunity | Supported by | Effort |
|---|---|---|---|
| 1 | Confidence-qualified 5-class dead-zone map (incl. "insufficient data") | Gaps 2 and 5; P4, P19 | Medium |
| 2 | Combined Wi-Fi + cellular indoor floor-plan survey on Android | Product gap B.4 #1 | Medium |
| 3 | Spatially cross-validated comparison of IDW / ordinary kriging / GP / regression kriging on phone data | Gaps 5 and 6; P10, P12, P16 | Medium |
| 4 | Per-device offset calibration protocol for RSSI/RSRP | Gap 4; P6 | Low–medium |
| 5 | Signal-vs-performance separation with active probes | Product gap B.4 #3 | Medium |
| 6 | Uncertainty-guided "survey here next" suggestions | P4, P11; gap 8 | Medium (Stage 8+) |
| 7 | Wall-aware trend (multi-wall) + kriged residual | P1, P2, P3, P23; gap 6 | High (Stage 8–9) |
| 8 | Temporal re-survey and change detection | Gap 7 | Low (comparison feature) |
