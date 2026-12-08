# 03 — Platform APIs, Datasets and Measurement Methodology
## SignalMap (COMSOC-SW-03)

- **Document:** 3 of 6. Covers the platform feasibility audit, APIs and permissions, sampling rates, datasets, the measurement protocol and the data schema.
- **Citations:** `[ID]` refers to the source registry in document 06.
- **Labels:**
  - **[V]** verified on the official page (2026-12-08)
  - **[U]** unverified
  - **[M]** API level from memory, not shown on the fetched page
  - **[R]** recommendation

**Research gate (applied throughout).** A feature enters the MVP only if its measurement is realistically obtainable on the chosen platform.

---

## Part A — Platform feasibility audit

### A.1 Capability matrix

| Capability | Android | iOS | Windows | Linux | macOS |
|---|---|---|---|---|---|
| **Current Wi-Fi info** | **Yes**. `WifiInfo` via `NetworkCallback`. SSID and BSSID are redacted without location permission [A5, A7] | **Restricted**. `NEHotspotNetwork.fetchCurrent`: ssid, bssid, signalStrength (0–1), isSecure. Needs the entitlement plus precise location, or a NEHotspotConfiguration/VPN/DNS-settings app [I1, I2, I6] | **Yes**. `WlanQueryInterface` current_connection. Location consent required since the fall-2024 feature release [D4, D5] | **Yes**. `iw dev X link`, nmcli, nl80211 [D7, D10] | **Yes**. CoreWLAN `CWInterface`. SSID/BSSID gated by Location authorisation [I13, I14 (forum)] |
| **Nearby AP scanning** | **Restricted**. `startScan` is throttled. Passive listening to system scans and other apps' scans is allowed (Android 10+) [A1] | **No**. "iOS does not have a general-purpose API for Wi-Fi scanning" [I5] | **Yes**. `WlanScan` + `WlanGetNetworkBssList` (location consent) [D1, D2] | **Yes**. `iw dev X scan` (root in practice [U]); `nmcli dev wifi list --rescan yes` | **Yes**. `scanForNetworks(withName:)` |
| **Wi-Fi strength unit** | Integer **dBm** (`getRssi`, `ScanResult.level`) [A5, A6] | **0.0–1.0**, connected network only [I3] | **dBm** (`lRssi`) + 0–100 quality [D2] | dBm (iw); % (NetworkManager) [D11] | dBm + **noise dBm** (SNR possible) [I13] |
| **Wi-Fi noise / SNR** | **No**. Not reported to apps [A6] | No | No (not in the BSS entry) | Driver-dependent (monitor mode) | **Yes** |
| **Cellular metrics** | **Yes**. LTE RSRP/RSRQ/RSSNR/CQI/RSSI/TA; NR SS/CSI-RSRP/RSRQ/SINR; neighbour cells; service state [A8–A13] | **No**. Radio access technology only (incl. NR / NRNSA). No dBm or bars [I8, I9] | No (phones). USB modems via vendor interfaces [U] | **With modem**: `mmcli --signal-get` (LTE rssi/rsrq/rsrp/snr; NR rsrq/rsrp/snr) [D12, D13] | No |
| **GPS** | Yes. FusedLocationProviderClient [A21, A22] | Yes. Core Location [I11] | Rare hardware | GNSS dongle + gpsd [U] | Wi-Fi-based location only |
| **Indoor location** | Manual placement. Wi-Fi RTT 1–2 m where both phone and AP support 802.11mc/az [A3] | Manual only | Manual | Manual | Manual |
| **Background collection** | **Restricted**. Location foreground service needed. Background scans 1 per 30 min across all apps; background location "a few times each hour" [A1, A18, A19] | Restricted, and there is nothing useful to sample | Yes | Yes | Yes (with authorisation) |

### A.2 Android: detailed API audit

#### A.2.1 Wi-Fi scanning [A1, A4]
- **`WifiManager.startScan()`**
  - "Deprecated in API level 28. The ability for apps to trigger scan requests will be removed in a future release." No replacement exists.
  - It still works on current releases [V].
- **Throttling [V]:**

  | Android version | Foreground | Background |
  |---|---|---|
  | 8.0/8.1 | — | "Each background app can scan one time in a 30-minute period" |
  | 9+ | "Each foreground app can scan four times in a 2-minute period" | "All background apps combined can scan one time in a 30-minute period" |

- **Developer toggle.** Android 10+ has Developer Options → Networking → "Wi-Fi scan throttling", "for local testing". It can be used on **team test phones** (document this in every experiment), but never assumed for end users.
- **Passive results [V].** On Android 10+, `SCAN_RESULTS_AVAILABLE_ACTION` "will be sent for any full Wi-Fi scan performed on the device by the platform or other apps."
  - Apps can listen passively without issuing scans.
  - `getScanResults()` returns cached results, which may be stale. Check `EXTRA_RESULTS_UPDATED` and `ScanResult.timestamp` (microseconds since boot).
- **Permissions:**
  - `startScan`: ACCESS_FINE_LOCATION + CHANGE_WIFI_STATE + location services ON.
  - `getScanResults`: ACCESS_FINE_LOCATION + ACCESS_WIFI_STATE + location services ON.
  - Missing permissions cause a `SecurityException`.

#### A.2.2 Connected network: `WifiInfo` [A5, A7]

| Method | Meaning | Notes |
|---|---|---|
| `getRssi()` | "received signal strength indicator … in dBm" | Wi-Fi 7 MLO: highest across links |
| `getFrequency()` | MHz | Gives band and channel |
| `getLinkSpeed()`, `getTxLinkSpeedMbps()`, `getRxLinkSpeedMbps()` | Current PHY rate | Tx/Rx API 29 [M]. `LINK_SPEED_UNKNOWN = −1` |
| `getMaxSupportedTx/RxLinkSpeedMbps()` | Max PHY rate | |
| `getWifiStandard()` | LEGACY/11N/11AC/11AX/11AD/11BE | API 30 [M] |
| `getSSID()`, `getBSSID()` | Identifiers | Redacted to `<unknown ssid>` and `02:00:00:00:00:00` without location permission [V] |

- **Android 12+ route.** `WifiManager.getConnectionInfo()` was deprecated in API 31.
  - Use `ConnectivityManager.registerNetworkCallback(...)`.
  - Read `NetworkCapabilities.getTransportInfo()` as `WifiInfo` in `onCapabilitiesChanged`.
  - Construct the callback with **`FLAG_INCLUDE_LOCATION_INFO`** to get an unredacted SSID/BSSID [V].
- **`NetworkCapabilities.getSignalStrength()`** is the "bearer-specific signal strength". Its units are undocumented [U].

#### A.2.3 `ScanResult` [A6]
- **Fields:**
  - `level` (dBm), `frequency` (primary 20 MHz centre, MHz)
  - `channelWidth` (20/40/80/160/80+80/320), `centerFreq0`/`centerFreq1`
  - `BSSID`, `getWifiSsid()` (API 33; the `SSID` field is deprecated in 33)
  - `timestamp`, `getWifiStandard()`
  - `is80211mcResponder()`, `is80211azNtbResponder()`
  - `capabilities`/`getSecurityTypes()`, `getInformationElements()`
- **Quality, noise and maxbitrate are "not currently report[ed] to external clients"** [V]. Wi-Fi SNR is unavailable on Android.

#### A.2.4 Wi-Fi permissions [A2, A16, A17]

| Permission | Type | Why SignalMap needs it |
|---|---|---|
| ACCESS_FINE_LOCATION | Runtime | Scans, SSID/BSSID, all cell info. **Required even when targeting Android 13+** for scans |
| NEARBY_WIFI_DEVICES (API 33+) | Runtime | Only needed for RTT ranging. **Do not use the `neverForLocation` flag**, because SignalMap derives location |
| ACCESS_WIFI_STATE, CHANGE_WIFI_STATE | Normal | Wi-Fi state, scans |
| READ_PHONE_STATE | Runtime | `getServiceState()` (with COARSE location) |
| FOREGROUND_SERVICE + FOREGROUND_SERVICE_LOCATION | Normal | Survey foreground service (type mandatory from API 34) [A19] |
| ACCESS_BACKGROUND_LOCATION | Runtime, settings page on 11+ | **Not requested in the MVP** [R]. Avoids Google Play background-location review [A27] |
| INTERNET | Normal | Active tests, sync |

#### A.2.5 Cellular [A8–A14]

**`TelephonyManager.getAllCellInfo()`** (FINE location) [V]:
- Returns serving and neighbour cells.
- "Apps targeting Android Q or higher will no longer trigger a refresh of the cached CellInfo … should call `requestCellInfoUpdate()`; however, in all cases, updates will be rate-limited and are not guaranteed."
- Check `CellInfo.getTimestampMillis()` (elapsedRealtime base) to know how fresh the data is.
- The exact rate limit is undocumented [U].

Other calls:

| API | Notes |
|---|---|
| `requestCellInfoUpdate(executor, callback)` | API 29 [M]; FINE location |
| `TelephonyCallback` (API 31) | `SignalStrengthsListener`, `CellInfoListener`, `ServiceStateListener`, `DisplayInfoListener`. `PhoneStateListener` is deprecated in 31 |
| `getSignalStrength()` | "Due to power saving this information may not always be current." May be null |
| `CellInfo.UNAVAILABLE` | = 2147483647 (Integer.MAX_VALUE). **Must be mapped to NULL on ingest** |
| `isRegistered()`, `getCellConnectionStatus()` | Separate the serving cell from neighbours |

**`CellSignalStrengthLte` [A12]:**

| Method | Range |
|---|---|
| `getRsrp()` | −140..−43 dBm |
| `getRsrq()` | Range not stated |
| `getRssnr()` | −20..+30 dB |
| `getCqi()` | 0–15 |
| `getRssi()` | −113..−51 dBm |
| `getTimingAdvance()` | 0–1282; UNAVAILABLE without an RRC connection |
| `getLevel()` | 0–4 |

**`CellSignalStrengthNr` [A13]:**

| Method | Range |
|---|---|
| `getSsRsrp()` | −156..−31 dBm |
| `getSsRsrq()` | −43..20 dB |
| `getSsSinr()` | −23..40 dB |
| `getCsiRsrp()` | −156..−31 dBm |
| `getCsiRsrq()` | −20..−3 dB |
| `getCsiSinr()` | −23..23 dB |
| `getCsiCqiReport()` | List of CQIs |
| `getTimingAdvanceMicros()` | — |

**NSA vs SA [A14]:**
- `TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_NR_NSA` means LTE with EN-DC capability or a connected secondary NR.
- The documentation warns it is "for market branding or visualization purposes only. It cannot be treated as the actual network type."
- In NSA, `getNetworkType()` = LTE.
- Whether `CellInfoNr` appears depends on the device and modem [U]. **Experiment E-Q7** (document 05) checks this.

**Service state [A10]:** `ServiceState.getState()`:

| Value | Constant |
|---|---|
| 0 | `STATE_IN_SERVICE` |
| 1 | `STATE_OUT_OF_SERVICE` |
| 2 | `STATE_EMERGENCY_ONLY` |
| 3 | `STATE_POWER_OFF` |

This is the **primary evidence for the cellular "outage" class**, together with the absence of a registered cell.

#### A.2.6 Location [A15, A21, A22]
- **Request:** `LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 1000L)`. Set `setMinUpdateIntervalMillis` to cap the rate.
- **`Location.getAccuracy()`:** "estimated horizontal accuracy radius in meters … at the **68th percentile** confidence level" [V]. This is roughly a 1-σ radius, not a guarantee.
- **Indoor GPS:** The physics is well known: attenuated satellite signals, multipath, and fallback to Wi-Fi/cell positioning with tens-of-metres error and no floor information. No official Android document quantifies it [U].
- **[R] Indoor protocol:** GPS is never used for indoor coordinates. Store it only as metadata (building-entry check).

#### A.2.7 Background execution [A18, A19, A20]
- **Foreground service type `location`:**
  - Mandatory from API 34.
  - Requires FOREGROUND_SERVICE_LOCATION, location ON and COARSE/FINE granted.
  - "You cannot create a location foreground service while your app is in the background unless you've been granted ACCESS_BACKGROUND_LOCATION" [V].
  - So the user starts the survey from the visible app.
- **WorkManager:** periodic minimum 15 min, subject to Doze. **Useless for walk surveys**; use it only for sync uploads.
- **Background location:** "only a few times each hour" [V].
- **[R]** The MVP has **no passive background logging**. Collection happens only in an explicit survey session, with a persistent notification.

#### A.2.8 Device variation and Wi-Fi RTT [A3]
- **RSSI variation:** No official statement exists on RSSI accuracy or OEM quantisation [U]. Treat every device as having an unknown offset (calibration protocol in Part D).
- **Wi-Fi RTT:**
  - Android 9+. 802.11az added in Android 15.
  - "Typically accurate within 1–2 meters" with 3 or more APs.
  - Both the phone (`FEATURE_WIFI_RTT`) and the AP (`is80211mcResponder`) must support it.
  - **Optional Stage-9 extension.** Check campus APs first.

### A.3 Realistic Android sampling rates

| Source | Expected rate | Basis | Notes |
|---|---|---|---|
| Connected-AP RSSI (`WifiInfo` via callback or a timer) | About 1 per 1–3 s with the screen on | Framework poll interval undocumented [U] | Deduplicate identical consecutive values; record the read time. **Measure in Q1** |
| Own `startScan` (foreground, throttled) | 4 per 2 min (bursty; about 1 per 30 s average) | [V] | Each scan takes seconds [U] |
| Own `startScan`, throttle disabled (test phones) | About 1 per 2–5 s | [U] | Document the setting |
| Passive scan broadcasts | Variable (system scans while the screen is on) | [V] mechanism | Free; check timestamps |
| `SignalStrengthsListener` | Event-driven, typically seconds | [U] | |
| `requestCellInfoUpdate` | Plan 1 per 5–10 s | "rate-limited and not guaranteed" [V] | Discard if `getTimestampMillis` is older than 10 s [R] |
| Location (HIGH_ACCURACY) | 1 Hz outdoors | [V] builder | |

### A.4 iOS: what a normal third-party app can do
| Capability | What is available | Source |
|---|---|---|
| Current Wi-Fi | **`NEHotspotNetwork.fetchCurrent`** (iOS 14+) gives ssid, bssid, **signalStrength 0.0–1.0**, isSecure, securityType | [I2, I3] |
| Requirements for `fetchCurrent` | **Access WiFi Information** entitlement, plus precise location (or a NEHotspotConfiguration-configured network, an active VPN, or an active DNS-settings configuration) | [I6] |
| `signalStrength` reliability | The class is designed around Hotspot Helper. Expect 0 or unreliable values outside that flow | [U]; test on device |
| NEHotspotHelper | Special entitlement granted by Apple. TN3111: not usable for "Wi-Fi based location". **Deprecated in iOS 26**; replaced by NEHotspotManager | [I4, I5] |
| `CNCopyCurrentNetworkInfo` | Deprecated (page shows iOS 27.0); NULL without the entitlement since iOS 12 | [I7] |
| Nearby networks | **None**: "iOS does not have a general-purpose API for Wi-Fi scanning" | [I5] |
| Core Telephony | `serviceCurrentRadioAccessTechnology` (incl. `CTRadioAccessTechnologyNR`/`NRNSA`, iOS 14.1+). `CTCarrier` deprecated with no replacement (iOS 16). **No RSRP, dBm or bars API** | [I8–I10] |
| Field Test Mode | Manual dialer code only; no API | [U] |
| Core Location | `horizontalAccuracy` radius; background via the `location` background mode + `allowsBackgroundLocationUpdates` | [I11, I12] |

**Verdict.** iOS cannot be a SignalMap collector. Use iOS only as a report viewer through the web dashboard, or at most for a connected-SSID plus speed-test mode (future).

### A.5 Desktop and other hardware
| Platform | APIs / tools | What you get | Role in SignalMap |
|---|---|---|---|
| Windows | `WlanScan` (driver must complete within 4 s; service auto-scans about every 60 s) [D1]; `WlanGetNetworkBssList` → `WLAN_BSS_ENTRY.lRssi` (dBm), `uLinkQuality`, `ulChCenterFrequency` (kHz) [D2]; WinRT `NetworkRssiInDecibelMilliwatts` [D6] | Scan-based dBm per BSSID | Optional laptop collector. **Location consent required** since the fall-2024 release [D5] |
| Linux | `iw dev wlan0 scan` / `link` / `station dump` [D7]; `nmcli device wifi list --rescan yes` (signal %) [D10, D11]; ModemManager `mmcli --signal-setup=N` then `--signal-get` [D12, D13] | dBm per BSSID; cellular metrics with a USB modem | **Reference sensor** (Raspberry Pi + USB Wi-Fi + optional LTE modem): unthrottled and repeatable |
| macOS | CoreWLAN `rssiValue()`, **`noiseMeasurement()`**, `transmitRate()`, `scanForNetworks` [I13] | dBm + noise → **SNR** | Optional SNR validation tool. The `airport` CLI is deprecated [I15] |
| Monitor mode | `iw phy phy0 interface add mon0 type monitor` [D8, D9] | Raw 802.11 frames | **Not used** (privacy; out of scope) |
| LTE/5G modules (e.g. Quectel) | `AT+QENG="servingcell"` (module-specific) [D14] | Serving-cell metrics | Optional; use via ModemManager |
| SDR / spectrum analyser | RF power, not 802.11/3GPP metrics | Validation only | Not needed |

### A.6 Recommendation: initial platform [R]
**Native Android in Kotlin**, minSdk 29, foreground "survey mode" only.

| Decision | Justification | Trade-off |
|---|---|---|
| Android first | The only phone platform with Wi-Fi dBm, scans and LTE/NR metrics [A.1] | Excludes iOS collection |
| Kotlin native, not Flutter or React Native | Every measurement API is Android-native. A cross-platform framework would need platform channels for all of them, and iOS cannot collect anyway. Native also gives direct control of foreground services and permissions | No shared code with a future iOS viewer (the web dashboard covers that) |
| minSdk 29 | Passive scan broadcasts, `requestCellInfoUpdate`, NR classes | Drops Android ≤ 9 |
| Connected-AP RSSI as the primary Wi-Fi metric | Unthrottled, 1–3 s cadence | Scans (multi-AP) are sparser |
| netmonster-core for cellular normalisation | Apache-2.0; handles RIL quirks [G3] | Validate against raw API values |
| Linux/RPi reference sensor (optional) | Calibrated, unthrottled ground truth | Extra hardware (about ₹6–10k [A: rough estimate, not researched]) |

---

## Part B — Datasets and data acquisition

### B.1 Dataset inventory
Categories: (1) coverage analysis, (2) indoor positioning, (3) algorithm development, (4) supplementary only, (5) synthetic. Type: **RAW** measurements, **AGG** aggregated, **MAP** modelled coverage, **INFRA** infrastructure only.

| ID | Dataset | URL | Publisher | Size (verified) | Metrics | Location / coverage | Format | Licence | Cat. / type | Limitations |
|---|---|---|---|---|---|---|---|---|---|---|
| DS1 | **UJIIndoorLoc** | https://archive.ics.uci.edu/dataset/310/ujiindoorloc (DOI 10.24432/C5MS59) | UJI / UCI | 19,937 train + 1,111 validation; 520 WAPs; 529 attributes | Wi-Fi RSS −104..0 dBm (100 = not detected), lon/lat, floor, building, space, user, phone ID, timestamp | Castellón, Spain; 3 buildings, 4–5 floors, about 110,000 m² | CSV | CC BY 4.0 | 2, 3 / RAW | Sparse reference points; validation collected later; 2013 devices |
| DS2 | **Tampere crowdsourced Wi-Fi** (Lohan et al. 2017, *Data* 2(4):32) | https://zenodo.org/records/889798 | Tampere Univ. of Tech. | Paper: 4,648 fingerprints. Zenodo: 687 train + 3,951 test. 21 devices | MAC + RSS, 3D coordinates | 4-floor university building | zip (Matlab/Python) | MIT | 2, 3 / RAW | Count mismatch; small training set |
| DS3 | **Long-term Wi-Fi** (Mendoza-Silva et al. 2018, *Data* 3(1):3) | https://doi.org/10.5281/zenodo.1066040 | UJI | 63,504 fingerprints; 448 APs; 15 monthly sets | RSS, local coordinates (≈ m), floors 3 and 5, time | UJI library | CSV + Matlab | MIT | 2, 3 / RAW | **Temporal drift study**; single device (Galaxy S3) |
| DS4 | **SODIndoorLoc** (Bi et al. 2022) | https://github.com/renwudao24/SODIndoorLoc | Shandong Jianzhu Univ. authors | 23,925 samples; 105 APs | RSS, coordinates, floor, building, user, phone | 3 buildings, about 8,000 m², China | CSV + **CAD floor plans (.dwg)** | Not stated [U] | 2, 3 / RAW | Licence unclear. The CAD plans are useful for **wall-aware** experiments |
| DS5 | **Microsoft Indoor Location Competition 2.0** | https://github.com/location-competition/indoor-location-competition-20 ; https://www.kaggle.com/c/indoor-location-navigation | Microsoft Research / XYZ10 | "Hundreds of buildings"; about 60 GB [S] | Wi-Fi, iBeacon, IMU, magnetometer, waypoints, floor-plan images/GeoJSON | Chinese malls | Text traces | Code MIT; data under competition terms [U] | 2, 3 / RAW | Licence restrictions; no cellular |
| DS6 | **UCC 4G LTE** (Raca et al., MMSys 2018) | https://www.ucc.ie/en/misl/research/datasets/ivid_4g_lte_dataset/ ; https://zenodo.org/records/1219679 | Univ. College Cork | 135 traces, about 15 min each, 1 Hz; plus ns-3 synthetic | Throughput + channel/context/cell KPIs (G-NetTrack Pro) | Ireland, 2 operators; static, walking, car, tram, train | zip | No licence stated; cite the paper | 1, 3, 5 / RAW | Throughput-focused; serving-cell GPS often missing |
| DS7 | **UCC 5G** (Raca et al., MMSys 2020) | https://github.com/uccmisl/5Gdataset ; https://zenodo.org/record/3751194 | UCC | Trace count [U] | Channel, context, cell, throughput | Ireland, 1 operator | zip | GPL-3.0 (repo) | 1, 3 / RAW | Small |
| DS8 | **Lumos5G** (Narayanan et al., IMC 2020) | https://ieee-dataport.org/node/3598 | Univ. of Minnesota | about 68k samples [S] | lat/lon, speed, LTE RSRP/RSRQ/RSSNR, NR SS-RSRP/RSRQ/SINR, throughput, tower ID | 1,300 m loop, Minneapolis (mmWave) | CSV | CC BY 4.0 (IEEE login) | 1, 3 / RAW | DataPort warns that some 5G signal fields are unreliable |
| DS9 | **OpenCelliD** | https://opencellid.org/ | Unwired Labs | 55 M+ cells | **Estimated** cell locations | Global | CSV/API | CC BY-SA 4.0 | 4 / INFRA | Not coverage data |
| DS10 | Mozilla Location Service | — | Mozilla | — | — | — | — | — | Retired 2024 [S] | Unusable |
| DS11 | **WiGLE** | https://wigle.net | WiGLE | [U] | Wi-Fi/BT/cell sightings | Global | Web/API | Non-commercial EULA | 4 / RAW (restricted) | Wardriving bias; quotas |
| DS12 | **Ookla Open Data** | https://registry.opendata.aws/speedtest-global-performance/ | Ookla on AWS | Quarterly | Average down/up/latency per tile | Global, zoom-16 tiles (about 610 m) | Parquet/Shapefile | CC BY-NC-SA 4.0 | 1 (outdoor context), 4 / AGG | **No signal strength**; coarse |
| DS13 | **FCC National Broadband Map** | https://broadbandmap.fcc.gov | US FCC | — | Provider-modelled mobile coverage (H3) | USA | Shapefile/GPKG/API | US govt | 4 / MAP | "Do not show indoor coverage"; USA only |
| DS14 | **TRAI MySpeed** | https://data.gov.in/catalog/myspeed-crowdsourced-mobile-data-speeds ; AIKosh listing | TRAI | Monthly, all-India | Download/upload speed; signal strength per operator/technology/service area (per AIKosh) | India | [U] (data.gov.in returned 403) | OGL-India | 1 (aggregate), 4 / RAW-or-AGG [U] | Fields and geolocation unconfirmed |
| DS15 | **TRAI Independent Drive Test reports** | e.g. https://www.trai.gov.in/sites/default/files/2025-07/IDT_Mumbai_25072025.pdf | TRAI | Per-city PDFs | Coverage, call drop, throughput KPIs by operator | Indian cities | PDF | Government publication | 4 / AGG | Summary tables only; not machine-readable |
| DS16 | **CRAWDAD** | https://ieee-dataport.org/help/crawdad-faq | Dartmouth → IEEE DataPort | 135 datasets + 22 tools | Varies (e.g. dartmouth/wardriving) | Varies | Varies | CC BY (DataPort FAQ) | 2, 3, 4 / RAW | Many are old; IEEE account required |
| DS17 | **RadioMapSeer** | https://radiomapseer.github.io | Levie et al. | 700 maps × 80 TX | Simulated path loss | 6 cities (OSM geometry) | Images | [U] | 5 / synthetic | Outdoor, simulated |

### B.2 Public coverage maps vs raw measurement datasets
- **Public coverage maps or aggregates (context only, never ground truth):** Ookla tiles (DS12), FCC map (DS13), TRAI IDT PDFs (DS15), operator maps, CellMapper/Opensignal/nPerf maps. Their limits:
  - They are outdoor, coarse and modelled or averaged.
  - They are documented to overstate coverage [P15].
- **Raw outdoor cellular measurements:** UCC 4G/5G (DS6, DS7), Lumos5G (DS8).
- **Raw indoor Wi-Fi fingerprints (positioning datasets, not coverage datasets):** DS1–DS5. These still work as **interpolation benchmarks**:
  - hold out reference points by spatial block;
  - predict RSS per AP;
  - measure the error in dB.
- **Infrastructure only:** OpenCelliD (DS9) and WiGLE (DS11).

### B.3 Data-acquisition strategy for a student project [R]
1. **Primary data: collect our own.** No public dataset offers labelled indoor Wi-Fi + cellular coverage with dead-zone ground truth.
   - Target **2–3 buildings, 2+ floors each, ≥ 3 phone models, repeated visits at different times**.
   - Publish the result (with anonymised BSSIDs) as SignalMap's own contribution. That fills research gaps 1, 3 and 4 in document 02.
2. **Algorithm development before our own data exists:**
   - DS1 (UJIIndoorLoc): multi-floor, many devices.
   - DS3 (long-term): temporal drift.
   - DS4 (SODIndoorLoc): CAD plans for wall-aware tests.
3. **Outdoor cellular algorithm checks:** DS8 (Lumos5G) and DS6 (UCC 4G), for interpolation of RSRP along routes.
4. **Context layer only:** DS12 (Ookla tiles) and DS14 (TRAI MySpeed, if machine-readable) to compare "public map says X" with "we measured Y". Respect the **non-commercial** licences.
5. **Synthetic sanity checks:** generate data with the log-distance + multi-wall model (document 04) on our floor plans. Interpolators are tested against a *known* truth before real data arrives. Label the results as synthetic.
6. **No paid subscriptions are required.**

---

## Part C — Measurement collection methodology

### C.1 Location strategy

| Environment | Primary method | Expected accuracy | Notes |
|---|---|---|---|
| Outdoor | Fused GPS, HIGH_ACCURACY, 1 Hz | `getAccuracy()` 68% radius, typically a few metres in open sky [U: depends on environment] | **Reject fixes with accuracy > 15 m** [R, tunable]; flag 8–15 m as low confidence |
| Indoor | **Manual checkpoint tagging on a calibrated floor plan** | Equal to the user's tap accuracy (≈ 1–2 m when tapping known features such as doors and corners) [A] | Positions between checkpoints are interpolated linearly in time |
| Indoor (optional) | QR-code anchors printed at known positions | ≈ 1 m [A] | Removes tap error; good for repeat surveys |
| Indoor (future) | PDR (step detection + heading) between checkpoints; Wi-Fi RTT where available | PDR drifts; RTT 1–2 m [A3] | Stage 9 research extension |
| Indoor (future) | Wi-Fi fingerprinting | 2–5 m median in the literature [P1, P4, P6] | Needs a prior calibration survey: circular for a coverage tool. **Not for the MVP** |
| Bluetooth beacons | BLE RSSI trilateration | Metre-level [U] | **Requires additional hardware** |

**Why GPS fails indoors.** Building materials attenuate satellite signals (concrete loss rises with frequency [T5]). Multipath corrupts pseudo-ranges. The fused provider silently falls back to Wi-Fi/cell positioning, which can be tens of metres off and does not know the floor. A GPS "fix" indoors can look plausible but be wrong, which is worse than no fix.

### C.2 Survey protocols [R]

**Protocol S1: Stop-and-measure (highest quality; used for validation ground truth)**
1. Walk to a grid point (e.g. 2–3 m spacing in corridors, ≥ 1 point per room).
2. Tap the location on the plan.
3. Dwell **10 s**:
   - connected-AP RSSI at ~1 Hz (≈ 10 readings);
   - ≥ 1 cell update;
   - 1 scan if the budget allows.
4. Hold the phone at chest height, screen up. Record the compass heading.
5. Optionally rotate 90° every 2.5 s to average out body shadowing [P1, P28].

**Protocol S2: Continuous walk (fast coverage)**
1. Tap a checkpoint at the start, at each turn and at each doorway.
2. Walk at a steady pace (~1 m/s).
3. The app interpolates positions between checkpoints linearly in time. The position uncertainty grows with distance from the nearest checkpoint; record it in `pos_uncertainty_m`.

**Protocol S3: Outdoor**
- Walk or ride with GPS.
- Collect at 1 Hz location and cell events as they arrive.

**Protocol S4: Outage confirmation (for the outage class)**
- At a suspected outage location, perform an S1 dwell of **≥ 30 s** on **≥ 2 separate visits** (different times or days).
- Record service state, any registered cell and the result of a connectivity probe.

### C.3 Sampling, dwell time and repeatability

| Parameter | Proposed initial value | Justification | To be calibrated by |
|---|---|---|---|
| Connected-AP RSSI read interval | 1 s | Faster than the framework update [U]; deduplicate | Q1 |
| Cell refresh | `requestCellInfoUpdate` every 5 s + listener events | Rate-limited [A8] | Q2 |
| Wi-Fi scan budget | 4 per 2 min (≈ every 30 s) + passive broadcasts | [A1] | — |
| Dwell per S1 point | 10 s (≈ 10 RSSI samples) | Standard error ≈ σ/√n_eff (document 04); fast-fading decorrelation needs movement, so add a slight sway or rotation | E1 |
| Minimum visits for a "confirmed" dead zone | 2 independent sessions | Time variation | E5 |
| Grid cell size for aggregation | Indoor 2 m × 2 m; outdoor 20 m × 20 m [R] | Indoor ≈ tap accuracy; outdoor ≈ GPS error | Variogram (Q6) |
| Stale-data rule | Drop cell info older than 10 s and scan results older than 15 s relative to the location time | Avoid mis-located values | — |

### C.4 Data quality pipeline (on ingest)
1. **Sentinel mapping:** `CellInfo.UNAVAILABLE` (2147483647), `LINK_SPEED_UNKNOWN` (−1), RSSI of −127 (a common "invalid" value [U]) and redacted BSSIDs (`02:00:00:00:00:00`) all become NULL with a reason code.
2. **Range validation:**
   - Wi-Fi RSSI −100..−10 dBm [A: plausible physical range].
   - RSRP −156..−31.
   - RSRQ −34..+20.
   - SINR −23..+40 (per [T3, T4]; ideas from TowerCollector validators [G4]).
   - Out-of-range values are flagged, not silently dropped.
3. **Duplicate removal:** the same source timestamp plus the same value means the same reading. Do not count it twice. This matters because `getRssi()` polled at 1 s may return a cached value.
4. **Staleness:** apply the C.3 rules.
5. **Location quality:** reject or flag samples per C.1.
6. **Outlier detection:** within each grid cell and network target, flag values more than 3 × MAD from the cell median. Keep them, but exclude them from statistics [R]. Isolation Forest is a later option (document 04).
7. **Session integrity:** record app version, Android version, device model and throttling-toggle state for each session.

### C.5 Device calibration [R]
- **Co-located calibration:** before each campaign, place all phones side by side at ≥ 3 reference spots (strong, medium and weak signal) for 2 min each.
- **Offset estimate:** fit `offset_device = median(RSSI_device − RSSI_reference_device)`, where the reference is the RPi sensor or a designated phone.
- **What is stored:** the offset per device model, network type and band. Raw values are stored alongside calibrated values. **Never overwrite raw data.**
- **Wi-Fi vs cellular:** calibrate them separately; a phone's Wi-Fi and LTE offsets are unrelated.
- **Limitation:** an offset-only correction assumes a linear relation with slope 1 [P6]. Also estimate the slope, and report it if it differs from 1.

### C.6 Battery, offline operation and sync
- **Battery:** GPS at 1 Hz plus Wi-Fi/cell polling with the screen on is expensive. Survey sessions are short (≤ 30–60 min).
- **Battery measurement:** read the battery level at session start and end (`BatteryManager`) and report %/hour. Experiment E8 quantifies this; no figure is assumed here.
- **Offline-first:** everything is written to the local Room/SQLite database first. The upload queue uses WorkManager (constraint: network connected), so the 15 min minimum is fine here.
- **Sync:** idempotent uploads keyed by `session_id` + `sample_seq`. The server deduplicates.
- **Clock:** use `elapsedRealtimeNanos` for intra-session ordering (it matches `ScanResult.timestamp` and `CellInfo.getTimestampMillis` bases) plus UTC wall-clock for display.

### C.7 What SignalMap never collects
- Wi-Fi passwords or keys.
- Packet payloads, DNS queries, browsing data.
- IMSI, IMEI, phone number, contacts.
- Any data from networks the user has not chosen to survey beyond broadcast beacon metadata.
- No monitor mode and no probe-request capture.

---

## Part D — Data schema

### D.1 Design principles
- **Wi-Fi and cellular observations live in separate tables.** No shared "rssi" column; units and semantics differ.
- **One position record per sample instant**, linked to observations. This supports both GPS and floor-plan coordinates.
- **Raw values are immutable.** Calibrated or derived values are computed in separate columns or views.
- **NULL means not reported or unsupported**, and a `null_reason` code records why.

### D.2 Entities (logical model)

```
device(device_id PK, anon_device_key, manufacturer, model, android_version, app_version, created_at)
project(project_id PK, name, owner_user_id, created_at, retention_days)
building(building_id PK, project_id FK, name, footprint geometry(Polygon,4326) NULL)
floor(floor_id PK, building_id FK, level_index, name, plan_image_uri, plan_width_px, plan_height_px,
      px_per_metre, transform_affine double[6], transform_rmse_m, walls geometry(MultiLineString, local) NULL,
      accessible_area geometry(MultiPolygon, local) NULL)
calibration_point(cp_id PK, floor_id FK, px_x, px_y, lat NULL, lon NULL, local_x_m NULL, local_y_m NULL)
survey(survey_id PK, project_id FK, kind {outdoor,indoor}, building_id NULL, protocol {S1,S2,S3,S4}, notes)
session(session_id PK, survey_id FK, device_id FK, floor_id NULL, started_at, ended_at,
        scan_throttle_disabled bool, battery_start_pct, battery_end_pct, target_ssid NULL, target_operator NULL)
position(position_id PK, session_id FK, t_elapsed_ns, t_utc, source {gps,checkpoint,interp,qr,rtt},
         lat NULL, lon NULL, h_accuracy_m NULL, floor_x_m NULL, floor_y_m NULL, pos_uncertainty_m, heading_deg NULL)
wifi_obs(obs_id PK, session_id FK, position_id FK, t_elapsed_ns, source {connected,scan},
         bssid_hash, ssid_hash NULL, ssid_plain NULL /* only for the user's own target network, opt-in */,
         rssi_dbm, frequency_mhz, channel, channel_width_mhz NULL, wifi_standard NULL,
         tx_link_mbps NULL, rx_link_mbps NULL, scan_age_ms NULL, is_connected bool, null_reason NULL)
cell_obs(obs_id PK, session_id FK, position_id FK, t_elapsed_ns, modem_ts_ms, rat {GSM,WCDMA,LTE,NR},
         nr_mode {NSA,SA,NULL}, is_serving bool, operator_mcc_mnc NULL, cell_id_hash NULL, pci NULL, earfcn_arfcn NULL, band NULL,
         rsrp_dbm NULL, rsrq_db NULL, sinr_db NULL /* LTE RSSNR or NR SS-SINR */, rssi_dbm NULL, cqi NULL, ta NULL,
         csi_rsrp_dbm NULL, csi_rsrq_db NULL, csi_sinr_db NULL, rscp_dbm NULL, ecno_db NULL, level_0_4 NULL, null_reason NULL)
service_state(ss_id PK, session_id FK, position_id FK, t_elapsed_ns, state {IN_SERVICE,OUT_OF_SERVICE,EMERGENCY_ONLY,POWER_OFF},
              data_network_type NULL, display_override NULL)
perf_test(test_id PK, session_id FK, position_id FK, network_type {wifi,cell}, started_at, duration_ms,
          latency_ms_median NULL, jitter_ms NULL, loss_pct NULL, down_mbps NULL, up_mbps NULL, server_id, probes_sent, probes_ok)
device_calibration(device_id FK, network_type, band, offset_db, slope, n, method, valid_from)
analysis_run(run_id PK, survey_id FK, algorithm, params jsonb, cv_scheme, rmse_db NULL, created_at)
zone_classification(zone_id PK, run_id FK, floor_id NULL, cell_geom geometry, network_target, class {OUTAGE,WEAK,POOR_QUALITY,PERF_SUSPECT,INSUFFICIENT,OK},
          severity, confidence, n_samples, n_eff, n_sessions, period_start, period_end, reason text)
```

### D.3 Field-by-field status of the originally proposed schema

| Proposed field | Where it lives | Status | Android | iOS | Notes |
|---|---|---|---|---|---|
| measurement_id | `obs_id` | Mandatory | ✔ | — | UUID |
| timestamp | `t_elapsed_ns` + `t_utc` | Mandatory | ✔ | — | Plus the source timestamp (`modem_ts_ms`, `scan_age_ms`) |
| anonymised_device_id | `device.anon_device_key` | Mandatory | ✔ | — | Random install-scoped UUID, **not** Android ID/IMEI |
| network_type | Table choice (`wifi_obs` / `cell_obs`) | Mandatory | ✔ | — | |
| network_identifier | `bssid_hash` / `cell_id_hash` | Mandatory (hashed) | ✔ (needs FINE) | Partial | **Privacy-sensitive**; keyed HMAC |
| radio_generation | `cell_obs.rat`, `nr_mode` | Mandatory (cell) | ✔ | RAT only | NSA detection is device-dependent |
| operator | `operator_mcc_mnc` | Optional | ✔ | ✘ (CTCarrier deprecated) | |
| wifi_rssi | `wifi_obs.rssi_dbm` | Mandatory (Wi-Fi) | ✔ | 0–1 only | Never mixed with cellular |
| frequency / channel | `frequency_mhz`, `channel` | Mandatory (Wi-Fi) | ✔ | ✘ | Channel derived from frequency |
| rsrp / rsrq / sinr | `cell_obs.*` | Mandatory where reported | ✔ (LTE/NR) | ✘ | NULL + reason when UNAVAILABLE |
| rssi (cellular) | `cell_obs.rssi_dbm` | Optional | ✔ (LTE) | ✘ | Not equivalent to Wi-Fi RSSI |
| throughput / latency / jitter / packet_loss | `perf_test` | Optional (active test) | ✔ via own test | ✔ via own test | Uses data; needs a test server |
| latitude / longitude / horizontal_accuracy | `position` | Mandatory outdoors | ✔ | ✔ | **Privacy-sensitive** |
| building_id / floor_id | `floor` / `session` | Mandatory indoors | ✔ | — | |
| floor_x / floor_y | `position.floor_x_m/_y_m` | Mandatory indoors | ✔ (manual) | — | Stored in metres after calibration |
| device_model | `device.model` | Mandatory | ✔ | — | Needed for calibration |
| measurement_duration | `perf_test.duration_ms`; session dwell | Optional | ✔ | — | |
| **Added:** source, scan_age, modem_ts | — | Mandatory | ✔ | — | Staleness control |
| **Added:** pos_uncertainty_m, heading_deg | — | Mandatory indoors / optional | ✔ | — | Body/orientation effect |
| **Added:** service_state | `service_state` | Mandatory (cell) | ✔ | ✘ | Outage evidence |
| **Unsupported on Android:** Wi-Fi SNR, noise, channel utilisation | — | Unsupported | ✘ | ✘ | macOS/Linux reference sensor only |

**Missing-value handling.** Each nullable metric carries a `null_reason`:
- `NOT_REPORTED` (UNAVAILABLE sentinel)
- `NOT_SUPPORTED_RAT`
- `PERMISSION_REDACTED`
- `STALE`
- `OUT_OF_RANGE`
- `NO_SERVICE`

Analytics treat `NO_SERVICE` as evidence, and everything else as missing.

### D.4 Privacy-sensitive fields (see document 05 for controls)
| Field | Handling |
|---|---|
| lat/lon | Stored precise on device. Shared reports are coarsened or aggregated to grid cells |
| BSSID, cell ID | Keyed HMAC-SHA256 with a per-project secret |
| SSID | Hashed by default; plain text only for the user's own target network |
| Device | Random UUID only |
| Floor plans | Access-controlled per project |
