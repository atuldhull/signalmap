# 07 — Technical Reality Deep-Dive
## SignalMap (COMSOC-SW-03): what phones *actually* do, what surveys *actually* need, what we can *actually* build

| | |
|---|---|
| **Document** | 7 of 7, a supplement to documents 01–06 |
| **Research date** | 2026-12-08 |
| **Focus** | Implementation reality on Android 14–17, measured update rates, OEM quirks, dual-SIM, active tests, map stacks, interpolation performance, India network status, professional survey practice, TRAI 2026 thresholds, coverage-hole precedents, indoor positioning, hackathon precedents, budget validation hardware |
| **Labels** | **[V]** verified against the cited page · **[S]** secondary (search summary, mirror, forum) · **[U]** unverified or our inference · **[calc]** our arithmetic from verified inputs. Source IDs `X##` are listed at the end of this document |

> **Five findings that change the design**
> 1. **The data rates are fixed by Android, not by us.**
>    - Connected Wi-Fi RSSI refreshes about every **3 s**, or **6 s** if the phone is stationary and the signal is strong.
>    - Cell info refreshes at best every **2 s** with the screen on, and only every **10 s** with it off.
>    - Wi-Fi scans are capped at **4 per 2 min**.
>    - Polling faster than this only produces duplicates. **Keep the screen on during surveys.** [X1, X2, X3]
> 2. **TRAI has an official Indian RSRP banding (Regulation 13 of 2026, in force 1 Jan 2027).** Excellent ≥ −85, Good −85..−100, Fair −100..−110, **Limited/No Coverage < −110 dBm**, for both 4G RSRP and 5G SS-RSRP [X20]. This is now SignalMap's default cellular legend.
> 3. **Every professional tool positions indoor samples the same way.** The user taps "I am here" at each start, stop and turn, and the samples in between are spread along a straight line (G-NetTrack, Anritsu, Hamina, TEMS) [X24–X27]. Our checkpoint design matches industry practice.
> 4. **Vendor coverage-hole detection is a threshold plus a counting rule, never a single reading.**
>    - Cisco CHD defaults: data **−80 dBm**, voice **−75 dBm**, **≥ 3 clients**, **≥ 25 %** failing [X29].
>    - Mist: **−72 dBm**, counted in user-minutes [X30].
>    - This matches our evidence-gated classification.
> 5. **NR (5G) metrics are often invisible in NSA mode.** This affects Airtel and Vi, and especially Qualcomm Samsungs [X8, X9, X17]. **LTE is the primary cellular metric.** A missing NR reading must be shown as a *reporting gap*, not a coverage gap.

---

## 1. Android platform reality (versions 14–17)

| Version | Change | Impact on SignalMap | Tag |
|---|---|---|---|
| 14 (API 34) | FGS must declare a type and permission. A `location` FGS needs `FOREGROUND_SERVICE_LOCATION`, location ON and COARSE/FINE granted. It cannot start from the background without background location | Start the survey from a visible "Start walk" button | [V] X4 |
| 15 (API 35) | `dataSync`/`mediaProcessing` FGS limited to 6 h per 24 h. `BOOT_COMPLETED` cannot start those types | **The `location` type has no timeout.** Never run sampling under a `dataSync` FGS | [V] X5 |
| 16 (API 36) | Jobs started from an FGS or while visible now count against the JobScheduler/WorkManager quota. `setImportantWhileForeground` is ignored | Sample **inside the FGS**, not in WorkManager | [V] X6 |
| 17 (API 37) | Status-bar indicator whenever location is in use. One-time "location button". **`ACCESS_LOCAL_NETWORK` runtime permission needed for any LAN access when targeting 37.** Per-app memory limits | Tell users about the indicator. **An iperf/upload to a laptop on the same Wi-Fi breaks unless the permission is requested, or the app targets ≤ 36.** Keep buffers bounded | [V] X7 |

**Permission pitfalls:**
- If the user selects **"Approximate"** location, cell-info calls throw `SecurityException` [S].
- Registering a `TelephonyCallback` with `CellInfoListener` without FINE location throws at registration time [V].
- Request FINE and COARSE together. Check the grant, and show a "precise location required" screen if it is missing.
- `NEARBY_WIFI_DEVICES` does **not** replace location for scans. **Never** declare `neverForLocation` [V].

**Deprecation reality:**
- `getConnectionInfo()` has been deprecated since API 31, but Google says "apps can continue using this API" [V].
- `startScan()` has been deprecated since API 28 and "will be removed in a future release" [V].
- **Design on passive scan broadcasts. Treat active scans as a bonus.**

## 2. Measured update rates

| Stream | Real cadence | Mechanism | Tag |
|---|---|---|---|
| Connected Wi-Fi RSSI | **3 s** (`config_wifiPollRssiIntervalMilliseconds`). With the OEM adaptive option: **6 s** when stationary and RSSI > −68 dBm, back to 3 s when moving or RSSI < −73 dBm | Framework polls the driver | [V] X1 |
| Wi-Fi RSSI with screen off | Polling may be disabled (old AOSP commit) | — | [S/U] |
| `onSignalStrengthsChanged` | **Fires only on threshold or hysteresis crossings**, not on a clock. Developers see it fire "only occasionally" | Modem reporting criteria (Android 11+, configurable via `SignalStrengthUpdateRequest`) | [S] X2 |
| Cell-info refresh floor | **2 s** (screen on, phone on cellular or charging) / **10 s** otherwise | `DeviceStateMonitor` `CELL_INFO_INTERVAL_SHORT_MS`/`LONG_MS` | [S] X3 |
| `requestCellInfoUpdate` latency | About 100 ms typically. **5 s or more on one Samsung** | netmonster-core #76 | [V] X10 |
| Xiaomi Mi10 | Callbacks stall; polling needed | open-rmbt 4.0.380 | [V] X11 |
| Wi-Fi scans | 4 per 2 min in the foreground (about 1 per 30 s). At 1 m/s walking that is **one multi-AP sample per about 30 m** [calc], against about 1 per 4 m for professional adapters | Throttling | [V/S] X12, X23 |

**Engineering consequences (recommended sampling loop):**
1. **Wi-Fi.**
   - Use `NetworkCallback` for connect, disconnect and BSSID-change events.
   - Run a **1 s ticker** inside the FGS that reads `WifiInfo` (via `getNetworkCapabilities(activeNetwork).transportInfo`, with a `getConnectionInfo()` fallback).
   - **Store only changed values, with the read time.** Expect a new value about every 3 s.
2. **Cellular.**
   - Run a **2 s ticker** calling `requestCellInfoUpdate()`. Keep only `CellInfo` whose `getTimestampMillis()` is newer than the last one stored.
   - Also listen to `CellInfoListener`, `SignalStrengthsListener` and `ServiceStateListener`.
   - **Merge all streams by timestamp.**
3. **Screen.** Set `FLAG_KEEP_SCREEN_ON` on the survey screen. This keeps the faster cell interval and RSSI polling.
4. **Data density at walking pace (1 m/s).**
   - About 1 new Wi-Fi RSSI per 3 m.
   - About 1 fresh cell sample per 2 m.
   - 1 multi-AP scan per about 30 m, or about 4 m with throttling disabled in Developer Options on test phones [calc].
   - **So the S1 stop-and-measure protocol (10 s dwell) yields about 3 Wi-Fi values and about 5 cell values per spot.** That is consistent with the professional "2–3 measurements per stop" figure [X23].

## 3. OEM quirks (relevant to phones common in India)

| Vendor / model | Documented quirk | Tag |
|---|---|---|
| Samsung (Qualcomm variants) | **No NR cells in `getAllCellInfo` in NSA**; NR only in SA | [S] X8 |
| Samsung S23 Ultra | No `CellInfoNr` at all, even with EN-DC; the service menu shows NR | [S] X9 |
| Pixel 3 and others | `CellInfoNr` missing; `csiRsrp = UNAVAILABLE` while `ssRsrp` is valid | [S] |
| Pixel (older) | LTE SINR always reported as 30 dB (stuck value) | [V] X13 |
| Pixel 7a/9, Tensor/Exynos | NR PCI sometimes wrong | [V] X13 |
| Samsung S22U/S23 | LTE timing advance and CQI not reported | [V] X13 |
| Samsung A14/A23/A33 5G | 3G −51/−24 dBm bug; CA unreadable | [V] X13 |
| Xiaomi Mi 11 Ultra / Mi 9T Pro (MIUI, Android 11) | CA detection lost; PhysicalChannelConfig inaccessible | [V] X14 |
| OPPO A54 5G | Shows NSA NR only; after the ColorOS 12 update, LTE-A and LTE+NR stopped being shown | [V] X13 |
| OnePlus 5/6T | Neighbour fields return sentinels (2147483647, 65536, −1); random gaps in trails | [V] X13 |
| realme C21Y / vivo Y51 | 3G API broken / LTE CA unreadable | [V] X13 |
| All | NSA status not exposed by AOSP. `TelephonyDisplayInfo` is "for branding only" | [V] |

**Background-kill severity** on dontkillmyapp.com [V] X15:
- 5/5: Huawei, Xiaomi, OnePlus, Samsung
- 4/5: Oppo
- 3/5: Vivo, realme
- 0/5: Pixel

**Mitigations:**
- Ask for an exemption from battery optimisation (and "autostart" on MIUI/HyperOS).
- Detect gaps from timestamps.
- Read `getHistoricalProcessExitReasons` after a restart.

**Defensive data rules (must be implemented):**
1. Map `Int.MAX_VALUE` in any field to **NULL, never 0**.
2. Store constant stuck values (e.g. SINR = 30 on every sample of a session), but flag them as `SUSPECT_CONSTANT`.
3. NR in NSA may appear in `SignalStrength.getCellSignalStrengths()` as `CellSignalStrengthNr` **without** any `CellInfoNr`. Read both sources.
4. Store `TelephonyDisplayInfo.overrideNetworkType` as a label only.
5. Neighbour cells may be missing or unidentified. They are never required for classification.

## 4. Dual-SIM (common in India: Jio + Airtel)

**What each API returns:**
- `getAllCellInfo()` returns cells from **all radios**. `requestCellInfoUpdate()` returns cells from the current subscription [V].
- Rows from both SIMs can therefore be mixed together.
- **Per-SIM callbacks:** "pass a separate callback object to each `TelephonyManager` created with `createForSubscriptionId(int)`" [V].
- The framework keeps only a **weak reference** to callbacks. **Hold strong references** [V].
- Too many registrations throw `IllegalStateException`.
- **Data SIM:** `SubscriptionManager.getActiveDataSubscriptionId()`. Changes arrive via `ActiveDataSubscriptionIdListener` [V].
- `getActiveSubscriptionInfoList()` needs `READ_PHONE_STATE` [V].

**Mapping pattern [U]:**
1. Create one `TelephonyManager` per subscription ID and tag each callback's output with that ID.
2. Match a registered cell's MCC/MNC to `SubscriptionInfo` MCC/MNC.
3. Neighbours often have no PLMN. Attach them through a shared EARFCN/NR-ARFCN, otherwise mark them `UNKNOWN_SIM`.

**UI.** The survey target is chosen as "operator = Jio (SIM 1)". The heatmap always shows one operator.

## 5. Code patterns (adapted from official docs)

**Wi-Fi callback with location info** [V: WifiManager/ConnectivityManager docs]
```kotlin
val request = NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build()
val cb = object : ConnectivityManager.NetworkCallback(FLAG_INCLUDE_LOCATION_INFO) {
    override fun onCapabilitiesChanged(n: Network, caps: NetworkCapabilities) {
        val info = caps.transportInfo as? WifiInfo   // rssi, bssid, frequency, link speeds
    }
}
connectivityManager.registerNetworkCallback(request, cb, workerHandler)  // not the main thread
```
- Do not call synchronous getters inside `onAvailable`.
- Unregister the callback; concurrent callbacks are limited.

**One TelephonyCallback per SIM** [V: registerTelephonyCallback doc]
```kotlin
class RadioCb(val subId: Int) : TelephonyCallback(), TelephonyCallback.SignalStrengthsListener,
    TelephonyCallback.ServiceStateListener, TelephonyCallback.CellInfoListener {
    override fun onSignalStrengthsChanged(s: SignalStrength) { /* s.cellSignalStrengths */ }
    override fun onServiceStateChanged(ss: ServiceState) { /* outage evidence */ }
    override fun onCellInfoChanged(cells: MutableList<CellInfo>) { /* check timestamps */ }
}
val exec = Executors.newSingleThreadExecutor()
val callbacks = subIds.associateWith { id -> RadioCb(id).also {
    telephonyManager.createForSubscriptionId(id).registerTelephonyCallback(exec, it) } } // keep refs
```

**Location foreground service** [V: fgs/service-types]
```xml
<uses-permission android:name="android.permission.FOREGROUND_SERVICE"/>
<uses-permission android:name="android.permission.FOREGROUND_SERVICE_LOCATION"/>
<service android:name=".SurveyService" android:foregroundServiceType="location" android:exported="false"/>
```
```kotlin
ServiceCompat.startForeground(this, NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
val req = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 1000L).setMinUpdateIntervalMillis(500L).build()
fused.requestLocationUpdates(req, locationCallback, handlerThread.looper)   // HandlerThread in a service
```

## 6. Active network tests: realistic options

| Option | Terms | Privacy | Data per test | Verdict |
|---|---|---|---|---|
| **TCP-connect / small-HTTPS RTT to our own endpoint** | Our own | Private | < 10 KB | **Default.** About 5 probes per spot. Report median RTT, jitter (SD) and loss (failed probes) |
| iperf3 to our own laptop or server | BSD-3; Android "some reports of success" | Private | User chooses | Lab demo only. Target ≤ API 36, or request `ACCESS_LOCAL_NETWORK` on 37 |
| M-Lab NDT7 (Apache-2.0 client) | **Results are published publicly under CC0, including the client's public IP.** Explicit consent required; 40 tests per day cap | Poor | About 10 s per direction. On Jio 5G at 100 Mbps, about 125 MB per direction [calc] | Only behind an explicit "public test" button |
| Cloudflare `/__down` `/__up` | The current docs require a bearer token; public use is undocumented | OK | User chooses | **Do not rely on it** |
| ICMP ping | Unprivileged `SOCK_DGRAM` ICMP works on many devices; not guaranteed | Private | Tiny | Optional, with a TCP fallback |

**Throughput tests** are on demand only. Show a data-use warning, and skip them on metered or roaming connections (`NET_CAPABILITY_NOT_METERED`).

## 7. Maps and floor-plan rendering (Dec 2026)

| Option | Status | Verdict |
|---|---|---|
| **MapLibre Native Android** | 13.x; Vulkan is the default renderer since 13.0; minSdk 23 [S] | Outdoor map. Keep an OpenGL artefact as a fallback for Vulkan bugs on budget phones |
| **OpenFreeMap** | Free, no keys, no view limits, commercial use OK, attribution required, no SLA [S] | Zero-cost vector tiles |
| tile.openstreetmap.org | Distinct User-Agent; **no prefetch or bulk download, no offline use**; may block [V] X16 | Light use only |
| osmdroid | **Archived Nov 2024, unmaintained** [V/S] | Avoid |
| **Compose Canvas + `Modifier.transformable`** or **telephoto `Modifier.zoomable()`** | Maintained, Apache-2.0 [S] | **Floor plan view.** Map taps to plan coordinates with the inverse transform |

## 8. Interpolation performance (measured on a laptop)
Hardware and software: 16 logical CPUs, Python 3.13, NumPy 2.2.6, scikit-learn 1.9.0. Grid of 100 × 100 = 10,000 cells. GP kernel: RBF + White.

| n samples | IDW over the full grid (NumPy brute force) | GP fit, fixed hyperparameters | GP predict with SD | GP fit with optimiser |
|---|---|---|---|---|
| 500 | 0.21 s | 0.05 s | 0.28 s | 0.71 s |
| 2000 | 0.64 s | 0.49 s | 1.07 s | 10.1 s |
| 5000 | 1.67 s | 3.06 s | 3.07 s | not run (O(n³)) |

**What these numbers mean:**
- **IDW on the phone is trivial**: tens of milliseconds in a Kotlin loop over a k-nearest bucketed grid [U, extrapolated].
- **GP/kriging belongs on the laptop.**
  - Exact GP needs O(n²) memory: 5,000 points take about 200 MB, 10,000 about 800 MB.
  - Bin the data to visit-spots (≤ 2,000).
  - Use PyKrige's `n_closest_points` moving window for kriging.
- A one-floor survey produces about 50–300 visit-spots, which is far below these limits.

## 9. India network reality (Dec 2026)

| Operator | Status | What the phone will report | Tag |
|---|---|---|---|
| **Jio** | 5G **SA** (n28 700 MHz + n78 3.3 GHz); **VoNR nationwide since about Sept 2025** | `CellInfoNr` with SS-RSRP/RSRQ/SINR on most 5G phones. CSI-* often UNAVAILABLE | [S] X17 |
| **Airtel** | Historically **NSA**. "Fully SA ready" (May 2026); mobile users are migrating to SA in phases; network slicing launched 20 May 2026 | Many users still NSA: LTE serving cell, NR only in `SignalStrength` or the override. **No `CellInfoNr` on Qualcomm Samsungs** | [V/S] X18 |
| **Vi** | **NSA**; expanding (claims about 400 cities and towns by Nov 2026); 5G availability 32.5 % (Opensignal, late 2025) | Mostly LTE | [S] |
| **BSNL** | 4G: about 96k sites on air (PIB, Feb 2026), indigenous stack. No commercial 5G | LTE only; rural fallback to 2G | [S] X19 |
| 3G | Vi has shut 3G circle by circle; BSNL is phasing it out; Jio never had it | `CellInfoWcdma` is rare; 2G remains as a fallback | [S] |

**Consequences for SignalMap:**
1. **LTE RSRP/RSRQ/RSSNR is the primary cellular metric**, because every operator has it.
2. Label each sample's mode: `NR_SA` / `NR_NSA` / `LTE` / `2G`.
3. **"NR not reported" ≠ "no 5G coverage"**, and the UI must say so.
4. **Demo choice.** A Jio SIM on a Pixel or an Exynos/MediaTek phone gives the best chance of showing real NR metrics.

---

## 10. Professional survey practice (what the experts do)

### 10.1 Wi-Fi site-survey rules with numbers

| Parameter | Figure | Source |
|---|---|---|
| Walking pace | "2–3 ft/s or about 1 m/s", steady between taps | Hamina [V] X21 |
| When to tap | **At every start, stop and turn**. At a door, tap where you stop, and tap the same spot again when you resume | Hamina [V] X21 |
| Path spacing | Paths "within about 2 m" of each other; overlap 10–20 %; survey both sides of walls | Hamina [V] X21 |
| Samples per room | At least 3–4; corridors in two lines; both sides of a closed door | NetSpot [V] X22 |
| Data-point diameter | Closed office or apartment 3 m; open office 5 m; large open hall 12 m; outdoor 15–60 m | NetSpot [V] X22 |
| Device height | About 1–1.5 m (chest height) | Hamina [V] X21 |
| Most common continuous-survey error | Stopping without tapping, then moving on | Kiviniemi/Ekahau [S] X23 |
| Stop-and-go | A 10 s wait gives 2–3 measurements per location | Kiviniemi [S] X23 |
| Adapter | Use a client like the production devices. A better antenna gives misleading results | Cisco 116057 [V] X28 |
| Map calibration | **Errors cannot be fixed later; the survey must be redone** | Cisco 116057 [V] X28 |
| Effort | No vendor figure. Estimate about **10–20 min per 1,000 m²** for a continuous passive walk [calc] | — |

### 10.2 Design requirement profiles (Wi-Fi)

| Profile | Primary RSSI | Secondary | SNR | Other | Source |
|---|---|---|---|---|---|
| Cisco VoWLAN | ≥ −67 dBm | 2 APs at ≥ −67 | ≥ 25 dB (noise ≤ −92) | Channel utilisation < 50 %, retries < 20 %, loss < 1 %, jitter < 100 ms | [V] X28 |
| Mist | — | — | ≥ 25 dB | 2.4 GHz: ≤ 2 co-channel APs > −85 | [V] |
| Mist RSSI guide | < −80 poor; −70..−80 client-dependent | — | — | — | [V] X30 |
| Zebra on Cisco/Extreme voice | −65 dBm | — | 25 dB | 19 dB co-channel separation | [S] |

### 10.3 Cellular walk tests: how the tools position samples indoors

| Tool | Method | Tag |
|---|---|---|
| G-NetTrack Pro | Indoor mode → **[Set Point]**. At the next point, "several new markers (**one for each second**) connecting previous and current location". Tap at every direction change. Floor plans are images plus corner coordinates | [V] X24 |
| Anritsu analyzers | "interpolates position measurements in a **straight line between each pair of screen-tap locations**" | [V] X25 |
| TEMS Pocket | Pinpoint on a georeferenced plan; newer sensor-assisted auto-pinpoint (vendor claims 50 % faster) | [S] X26 |
| TRAI walk tests | Railway stations and airports; ≥ 10 calls per walk test; ≥ 5 data iterations | [V] X27 |

**SignalMap copies this.** Store both the **tap anchors** and the **interpolated positions** (1 per second), so the method can be explained to judges.

---

## 11. TRAI 2026: official Indian thresholds

**Source.** TRAI QoS (Amendment) Regulations 2026 (13 of 2026), notified 30 Nov 2026, in force 1 Jan 2027 [V] X20. They amend the 2024 QoS Regulations (06 of 2024).

**Schedule, cl. 1.6, Table-i.** Thresholds are "measured in outdoor during the cell busy hour".

| Tech | Parameter | Excellent | Good | Fair | Limited / No coverage |
|---|---|---|---|---|---|
| 2G | RSSI (dBm) | ≥ −75 | −75..−85 | −85..−95 | < −95 |
| 3G | RSCP (dBm) | ≥ −80 | −80..−90 | −90..−99 | < −99 |
| **4G** | **RSRP (dBm)** | **≥ −85** | **−85..−100** | **−100..−110** | **< −110** |
| **5G** | **SS-RSRP (dBm)** | **≥ −85** | **−85..−100** | **−100..−110** | **< −110** |

**What the classes mean.** TRAI's descriptions (cl. 1.5) map each class to indoor usability [V]:
- **Excellent:** service "outdoors and in most cases, indoors".
- **Good:** "outdoors in most cases, and indoors in some cases".
- **Fair:** "outdoors in most cases, but probably not indoors".
- **Limited/No:** "unlikely … whether indoors or outdoors".

**Other rules in the regulation [V]:**
- Grid: 50 m × 50 m, WGS-84, 7 decimal places.
- Operator coverage-map accuracy must be ≥ 95 %, monthly, from 1 Apr 2027.
- When validating operator maps, TRAI adds a **3 dB margin** to drive-test samples. A map is "inaccurate" where it shows a better class than the measured class.
- New Regulation 7A requires periodic operator drive tests.
- **Origin of −110 dBm:** it matches DoT's roll-out benchmark (4G/5G RSRP ≥ −110) and TRAI's 22.11.2024 direction (CP, 5 Aug 2026) [V].
- **Industry objection:** Jio argued RSRP is not a service-quality metric [S].

**Other banding schemes:**
- TRAI Independent Drive Test reports use a slightly different banding [V] X27: LTE/NR Excellent ≥ −80, Good −80..−95, Fair −95..−110, Poor < −110.
- Ofcom's 4G/5G bands, quoted in the TRAI CP [V]: good in-home ≥ −74; variable in-home −82..−74; outdoor only −95..−82; variable outdoor −105..−95; poor < −105.
- TRAI publishes **no SINR bins** [U].

**Decision [R]: SignalMap-Default v1 cellular profile = TRAI 2026 classes.** This **supersedes document 04 §D.3** for LTE and NR strength. Our earlier −110 dBm "weak" boundary coincides exactly with TRAI's Limited/No Coverage boundary, which is now an official, citable anchor. RSRQ and SINR quality thresholds stay as in document 04 (heuristic).

### Building entry loss: why indoor ≠ outdoor (3GPP TR 38.901 Rel-19 §7.4.3) [V] X31

| f (GHz) | Low-loss building (dB) | High-loss building (dB) |
|---|---|---|
| 0.9 | 10.6 | 18.6 |
| 1.8 | 11.6 | 22.0 |
| 2.4 | 12.1 | 24.1 |
| 3.5 | 12.7 | 27.5 |

- Add about 4 dB mean indoor loss (0.5 dB/m × an expected 8.3 m depth) [calc].
- Standard deviation 4.4 dB (low-loss) and 6.5 dB (high-loss).
- A measured building had a mean entry loss of 14.5 dB (SD 7.7) (NTIA, 2024) [S].
- **Consequence.** A TRAI "Good outdoor" reading of −95 dBm becomes about −107 to −127 dBm inside a modern glass/concrete building on n78. **Indoor dead zones next to good outdoor coverage are physically expected.** This is SignalMap's core use case.

---

## 12. Coverage-hole precedents → SignalMap rule

| System | Definition | Tag |
|---|---|---|
| **Cisco CHDM (AireOS)** | Data RSSI threshold **−80 dBm** (range −90..−60); voice **−75 dBm**; min failed clients **3**; coverage exception level **25 %**; packet count 10; fail rate 20 %. **Both** the count and the % must hold. Mitigation raises AP power one step | [V] X29 |
| Cisco (older SNR-based) | Client SNR cutoff = AP Tx − 17 dBm − profile (12 dB at 2.4 GHz / 16 dB at 5 GHz); clients must be below the cutoff ≥ 60 s; checked every 180 s | [V] |
| **Mist Coverage SLE** | Default **−72 dBm**; AP-side RSSI on every packet; counted in **user-minutes**; classifiers Weak Signal / Asymmetry Up/Down | [V] X30 |
| Aruba (legacy ARM) | Hole good/poor thresholds (SNR-like units); deprecated | [S] |

**Revised Wi-Fi strength profile v1 [R]** (anchored to the verified vendor values above). This **supersedes document 04 §D.3** for Wi-Fi:

| Class | Wi-Fi RSSI | Anchor |
|---|---|---|
| Excellent (voice/video) | ≥ −67 dBm | Cisco VoWLAN |
| Good (data) | −67..−72 | Mist SLE default |
| Fair / weak | −72..−80 | Mist "client-dependent" |
| **Poor (coverage hole)** | **< −80** | **Cisco CHD data default; Mist "poor"** |
| Unusable / outage candidate | < −85, or target SSID not seen | Android level 0 is < −88 |

**Dead-zone rule v1 [R].** A cell is classified when:
- it has **≥ 3 visit-spots** (Cisco's 3-client analogue), **and**
- **≥ 25 %** of the spots fall below the threshold (Cisco's exception level) to be shown as "at risk";
- a **WEAK/POOR** label additionally needs a Wilson lower bound > 0.5 (document 04 §E.4).

Report the exposure in **sample-seconds** below the threshold, analogous to Mist's user-minutes.

---

## 13. Indoor positioning: realistic options

| Approach | Accuracy evidence | Effort | Verdict |
|---|---|---|---|
| **Manual tap + straight-line interpolation** | About tap error (1–2 m [U]) if taps are made at every turn; the industry-standard method | Low | **MVP** |
| PDR-assisted between taps | Step-length distance error 2.5–5 % of distance [S], so 0.5–1 m over a 20 m segment [calc]. The step detector has < 2 s latency [V]. Magnetometer heading is unreliable indoors; a robust method reached 17.4° RMS [S]. Use the gyro for turns | Medium | v3+ optional |
| Fully automatic PDR | IPIN smartphone competitions: best 3rd-quartile errors of several metres; 11.7 m on-site (2018) [S] | High | No |
| Wi-Fi RTT (802.11mc/az) | 1–2 m with ≥ 3 APs [V]. Supported APs include Google/Nest Wifi, Cisco 9130/9136/9164/9166, CW917x, and Aruba 5xx/6xx/7xx with FTM enabled [V] X32. Consumer routers are poor and rare (about 3 % in 2019) [V] | Medium, if the campus APs qualify | Optional; check `is80211mcResponder()` |
| Google indoor Fused Location | No current accuracy figure; older Wi-Fi claims about 10 m [S] | — | Do not use indoors |

---

## 14. Hackathon precedents (what similar teams achieved)

| Project | Achieved | Lesson |
|---|---|---|
| BarNone (Devpost) | GPS map with colour-coded circles, crowdsourced | Rushed planning; dependency and version chaos; overlapping circles in dense areas [V] |
| Anegrid (Devpost) | Home Wi-Fi heatmap on a blueprint in 12 h | Switched language mid-way, which lost time [V] |
| SeeSignal (Devpost) | Mixed-reality Wi-Fi painting | Signals change fast and **need smoothing**; colour-blind palette added late [V] |
| Dead-zone Finder (Devpost) | Lat/long dead-zone ranges via the ELK stack | **Tooling setup ate the time** [V] |
| **WiProber (F-Droid, v3.0.0, Nov 2026, MIT)** | Own floor plans, multi-floor calibration, stop-and-go and continuous modes, Ekahau ESX import/export, Android 11+ | **The open-source benchmark judges may know.** It tells users to disable scan throttling [V] X33 |

**How SignalMap differs from WiProber:**
- cellular + Wi-Fi;
- the 5-class dead-zone taxonomy with an *insufficient-data* class and confidence values;
- the TRAI legend;
- spatial-CV-validated accuracy.

## 15. Budget validation hardware (India, approximate)

| Item | Use | Approx. INR | Tag |
|---|---|---|---|
| Raspberry Pi 5 (8 GB) | Reference Wi-Fi sensor (`iw dev wlan0 scan`) | ₹7,000–8,500 | [S] |
| USB Wi-Fi mt7612u (e.g. Alfa AWUS036ACM) | Better reference adapter; in-kernel driver | About ₹2,500 used to ₹6,300 import | [S] |
| Quectel EG25-G USB dongle / EC25-E + carrier | Reference LTE metrics via `mmcli --signal-setup/--signal-get` or `AT+QENG` | ₹3,200–5,000 | [S] |
| Huawei E3372h | **Avoid.** HiLink firmware hides signal data | — | [S] |

**Validation idea.** Carry the Pi and the phone together and tap the same anchors. Report the per-phone offset (mean ± SD) and the **class-agreement rate**. This mirrors TRAI's map-accuracy method.

---

## 16. Updated reality matrix: what we CAN and CANNOT do

| Item | Reality | Status |
|---|---|---|
| Connected Wi-Fi RSSI every about 3 s | Yes | ✅ Core |
| Multi-AP Wi-Fi scan every about 30 s (every about 4 s with throttling off on test phones) | Yes, throttled | ⚠️ Enrichment |
| Wi-Fi SNR / noise / channel utilisation on Android | No | ❌ Laptop or Pi only |
| LTE RSRP/RSRQ/RSSNR every about 2 s (screen on) | Yes; some OEM gaps | ✅ Core |
| NR metrics on Jio SA | Mostly yes | ✅ Overlay |
| NR metrics on Airtel/Vi NSA, Samsung Qualcomm | Often missing | ⚠️ Label as a reporting gap |
| Out-of-service detection | Yes (`ServiceState`) | ✅ Outage evidence |
| Dual-SIM per-operator maps | Yes (per-subscription callbacks) | ✅ |
| Indoor position by taps + interpolation | Yes (industry standard) | ✅ Core |
| Automatic indoor positioning | Not reliable | ❌ (PDR assist in v3+) |
| On-device IDW heatmap | Fast | ✅ |
| Kriging/GP with uncertainty | Laptop, n ≤ 2,000 | ✅ v3 |
| Private latency/jitter/loss probes | Yes (own HTTPS endpoint) | ✅ v2/v3 |
| Throughput tests | Yes, with data cost | ⚠️ On demand |
| Background passive logging | Restricted; OEM kills | ❌ Not planned |
| iOS collection | No | ❌ |

---

## Sources for this document

| ID | Source | URL |
|---|---|---|
| X1 | AOSP Wi-Fi network selection (RSSI poll interval) | https://source.android.com/docs/core/connect/wifi-network-selection |
| X2 | AOSP signal-strength reporting | https://source.android.com/docs/core/connect/signal-strength |
| X3 | DeviceStateMonitor commit (cell-info intervals; /e/OS mirror) | https://gitlab.e.foundation/e/os/android_frameworks_opt_telephony/-/commit/15bfd2f5476b1225e11e87e6ea5f642b6ac8ffcf |
| X4 | FGS service types | https://developer.android.com/develop/background-work/services/fgs/service-types |
| X5 | Android 15 behaviour changes | https://developer.android.com/about/versions/15/behavior-changes-15 |
| X6 | Android 16 behaviour changes | https://developer.android.com/about/versions/16/behavior-changes-all |
| X7 | Android 17 behaviour changes | https://developer.android.com/about/versions/17/behavior-changes-17 |
| X8 | Issue Tracker 190423022 (Samsung NSA NR) | https://issuetracker.google.com/issues/190423022 |
| X9 | Samsung dev forum, S23 Ultra | https://forum.developer.samsung.com/t/samsung-s23-ultra-telephonymanager-related-question/25046 |
| X10 | netmonster-core issue #76 | https://github.com/mroczis/netmonster-core/issues/76 |
| X11 | open-rmbt release 4.0.380 | https://github.com/rtr-nettest/open-rmbt-android/releases/tag/4.0.380 |
| X12 | WiFiAnalyzer wiki: scan throttling | https://github.com/VREMSoftwareDevelopment/WiFiAnalyzer/wiki/Android-Wi%E2%80%90Fi-scanning-throttling |
| X13 | CellMapper tested phones | https://www.cellmapper.net/Tested_Phones |
| X14 | netmonster-core issue #16 | https://github.com/mroczis/netmonster-core/issues/16 |
| X15 | Don't kill my app | https://dontkillmyapp.com/ |
| X16 | OSMF tile usage policy | https://operations.osmfoundation.org/policies/tiles/ |
| X17 | Jio VoNR / SA (RCR Wireless) | https://www.rcrwireless.com/20250909/5g/jio-vonr-india |
| X18 | Airtel "fully SA ready" (TelecomTalk) | https://telecomtalk.info/airtel-says-5g-network-is-fully-sa-ready-fwa-already-runs-on-standalone-5g/1007589/ |
| X19 | PIB: BSNL 4G sites | https://pib.gov.in/PressReleasePage.aspx?PRID=2238369 |
| X20 | **TRAI QoS (Amendment) Regulations 2026 (13 of 2026)** | https://www.trai.gov.in/sites/default/files/2026-12/Regulation_01122026.pdf |
| X20b | TRAI Consultation Paper, 5 Aug 2026 | https://www.trai.gov.in/sites/default/files/2026-08/CP_05082026.pdf |
| X21 | Hamina site-survey docs | https://docs.hamina.com/hamina/onsite/site-surveys |
| X22 | NetSpot help: zone environment type | https://www.netspotapp.com/help/zone-environment-type/ |
| X23 | Kiviniemi (Ekahau), CWNP talk | https://www.cwnp.com/uploads/jussi-kiviniemi-life-hacks-for-wi-fi-engineers.pdf |
| X24 | G-NetTrack manual | https://gyokovsolutions.com/manual-g-nettrack/ |
| X25 | Anritsu coverage mapping help | https://dl.cdn-anritsu.com/en-us/test-measurement/ohs/10450-00022J/Measurements/7_Coverage.28.9.html |
| X26 | Infovista TEMS Pocket indoor | https://www.infovista.com/blog/indoor-testing-simplified-with-tems-pockets-new-indoor-positioning-feature |
| X27 | TRAI IDT report, Jaipur | https://www.trai.gov.in/sites/default/files/2025-01/IDT_Report_Jaipur_10012025_0.pdf |
| X28 | Cisco site survey guidelines 116057 | https://www.cisco.com/c/en/us/support/docs/wireless/5500-series-wireless-controllers/116057-site-survey-guidelines-wlan-00.html |
| X29 | Cisco RRM / CHDM parameters | https://www.cisco.com/c/en/us/support/docs/wireless/mobility-express/212523-configure-rrm-parameters-on-cisco-mobili.html |
| X30 | Mist Coverage SLE | https://networkingdocs.hpe.com/documentation/us/en/software/mist/mist-aiops/topics/concept/sle-wireless-coverage.html |
| X31 | 3GPP TR 38.901 Rel-19 v19.5.0 | https://www.3gpp.org/ftp/specs/PDF/2026-09/Rel-19/38_series/38901-j50.pdf |
| X32 | Android Wi-Fi RTT (AP list) / MIT FTM AP list | https://developer.android.com/develop/connectivity/wifi/wifi-rtt · https://people.csail.mit.edu/bkph/FTMRTT_aps |
| X33 | WiProber on F-Droid | https://f-droid.org/packages/com.example.wiprober/ |
| X34 | M-Lab developer terms | https://www.measurementlab.net/develop/ |
| X35 | MapLibre newsletter, Feb 2026 | https://maplibre.org/news/2026-03-03-maplibre-newsletter-february-2026/ |
| X36 | OpenFreeMap terms | https://openfreemap.org/tos/ |
| X37 | telephoto zoomable | https://saket.github.io/telephoto/zoomable |
| X38 | Devpost projects (BarNone, Anegrid, SeeSignal, DeadZoneFinder) | https://devpost.com/software/barnone · /anegrid · /seesignal-mixed-reality-wi-fi-painting · /deadzonefinder |
