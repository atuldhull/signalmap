# Role C: Cellular / 5G
## SignalMap role pack: every reading from the mobile network, per SIM and per operator

| | |
|---|---|
| **One-line job** | Read cellular signal (4G and 5G) reliably on both SIMs, label it honestly, and own the India 5G story |
| **You own** | `android/.../cell`; the demo phones |
| **You do not touch** | `collect`, `data`, `engine`, `backend/` (B) and `ui`, `floorplan`, `position`, `outdoor`, `preview`, `web/` (A). Ask the owner instead |
| **Claude windows** | **C1** cell module · optional **C2** notes + India 5G slide |
| **Demo part** | The "India 5G reality" segment: Jio SA vs Airtel NSA on the same corridor |
| **Read first** | Doc 08 §2–§9. Doc 07 §1–§4 (cell update rates, OEM quirks, dual-SIM, code patterns), §9 (India network status), §11 (TRAI 2026 table) |

---

## 1. Your parts

| Part | Phase |
|---|---|
| Cell reader + cleaning | v1 |
| Dual-SIM | v2 |
| 5G mode detector | v2 |
| Outage + operator labels | v2 |
| TRAI classifier + quirk flags | v3 |
| India 5G slide | v3–v4 |

**Overload valve.** If B falls behind, you take **storage + export** (Room + session JSON).

---

## 2. Interfaces: what you give and what you get

| Direction | Item | From / to |
|---|---|---|
| **You implement** | `CellSource` (`start(sink)`, `stop()`, `subscriptions()`) | Called by B's `SurveyService` |
| **You emit** | `CellSample`, `ServiceSample` into `SampleSink` | B stores them |
| **You provide** | `subscriptions()` → list of (subId, operator) | A's SIM picker |
| **You provide** | The 5G mode (`NR_SA` / `NR_NSA` / `LTE` / `2G`) and `nrReported` | A's live-view badge |
| **You share** | The TRAI 2026 classifier, matching `contracts/profiles_v1.json` | B's engine |

---

## 3. Phase-by-phase tasks

### Phase 0 (all together, ≈ 1 h)
- [ ] Agree the contracts. You care most about `CellSample`, `ServiceSample` and `CellSource`.
- [ ] **Prepare the phones:**
  - Developer options: **Wi-Fi scan throttling OFF**.
  - **Stay awake ON**.
  - Location set to **Precise**.
  - App exempt from battery optimisation.
  - **At least 2 phones: Jio (5G SA) and Airtel (NSA).** A dual-SIM phone with both is ideal.
  - Prefer a Pixel or Exynos/MediaTek phone. Qualcomm Samsungs often hide NR in NSA.
- [ ] Write a stub `CellSource` so the project compiles.

### v1: walking skeleton (hours 1–6)

| Window | Task | Done when |
|---|---|---|
| C1 | **`CellSource` for one SIM**: <ul><li>`TelephonyCallback` implementing SignalStrengths, ServiceState and CellInfo listeners, on a background executor;</li><li>a **2 s `requestCellInfoUpdate` ticker** that keeps only results with fresh timestamps (the modem refreshes about every 2 s with the screen on, 10 s with it off);</li><li>map `CellInfo.UNAVAILABLE` (`Int.MAX_VALUE`) → `null`;</li><li>emit `CellSample` and `ServiceSample` into the sink.</li></ul> | Logcat shows RSRP changing while walking, and samples land in B's storage |

**Checkpoint v1.** Cellular points show on the dashboard on their own colour scale.

### v2: hardened (hours 6–12)

| Window | Task | Done when |
|---|---|---|
| C1 | **Dual-SIM**: <ul><li>list active subscriptions;</li><li>one callback per `telephonyManager.createForSubscriptionId(subId)`;</li><li>keep **strong references** (callbacks get garbage-collected otherwise);</li><li>tag every sample with `subId`; record which SIM is the active data SIM.</li></ul> | Both SIMs stream at the same time |
| C1 | **5G mode detector**: <ul><li>read NR from both `CellInfoNr` **and** `SignalStrength.getCellSignalStrengths()`;</li><li>derive `NR_SA` / `NR_NSA` / `LTE` / `2G` from the data network type plus the override network type (`TelephonyDisplayInfo`);</li><li>set `nrReported = false` when the phone says NSA but gives no NR values.</li></ul> | Airtel NSA shows "NR not reported" instead of a gap |
| C1 | **Operator labels**: MCC-MNC → Jio / Airtel / Vi / BSNL (India has many MNCs per operator, so keep a lookup table) | Each SIM shows the right name |
| C1 | **Outage detector** per SIM: `ServiceState` OUT_OF_SERVICE / EMERGENCY_ONLY → `ServiceSample` | Airplane-mode toggle produces an outage record |

**Checkpoint v2.** Two operators appear as separate targets on the dashboard.

### v3: smart & validated (hours 12–18)

| Window | Task | Done when |
|---|---|---|
| C1 | **Band / ARFCN / PCI labels**: EARFCN/NR-ARFCN → band name (e.g. n78, n28, B3, B40) | Bands show in the export |
| C1 | **Quirk flags**: stuck values (e.g. SINR constant at 30, RSRP unchanged for > 60 s while moving), out-of-range values → entries in `flags` | Flags appear on bad samples |
| C1 | Optional: **netmonster-core** cross-check on one phone | Notes on any mismatches |
| C1 | **TRAI 2026 classifier** helper: Excellent ≥ −85, Good −85..−100, Fair −100..−110, Limited/No < −110, applied to LTE RSRP and NR SS-RSRP | Matches `profiles_v1.json` exactly |
| C2 | Collect the **Jio-vs-Airtel same-corridor dataset**: both phones, same walk, same time | Ingested and shown in A's side-by-side view |
| C2 | Write the **India 5G reality** slide | Draft ready for v4 |

### v4: demo freeze (hours 18–22)
- [ ] Bring charged cellular phones for the final dataset recording, with power banks.
- [ ] Install the final APK on all demo phones (with A).
- [ ] Finalise the India 5G slide.
- [ ] Do two timed rehearsals.

---

## 4. Key technical notes (from the research)

1. **Precise location is required.** With "Approximate" location, cell info calls throw `SecurityException`. With location off, results are empty (doc 07 §1).
2. **`Int.MAX_VALUE` means unavailable.** Never store it as a number; it would wreck every average.
3. **NSA hides NR.** In NSA mode many phones (especially Qualcomm Samsungs) report only the LTE anchor. Label this honestly as "NR not reported", not as "no 5G".
4. **India status.** Jio runs 5G **SA**; Airtel and Vi run **NSA**. That difference is the demo story.
5. **Timestamps.** Use `CellInfo.getTimestampMillis()` (modem time) to drop stale repeats; the callback can return the same old value.
6. **Update rates.** About 2 s with the screen on, 10 s with it off, which is why B keeps the screen on during surveys.
7. **OEM callbacks stall** (e.g. some Xiaomi phones). The 2 s polling ticker covers this.
8. **Thresholds** come from TRAI Regulation 13 of 2026. Keep one source of truth: `profiles_v1.json`.

---

## 5. Starter prompts for your Claude windows

| Window | Prompt (v1; for later phases, swap in the rows of that phase's table) |
|---|---|
| **C1** | "You own `android/.../cell`. Implement `CellSource` from `core/`. Register a `TelephonyCallback` (SignalStrengthsListener, ServiceStateListener, CellInfoListener) on a background executor, plus a 2 s `requestCellInfoUpdate` ticker that keeps only results with fresh modem timestamps. Map `CellInfo.UNAVAILABLE` to null. Emit `CellSample` (rsrp, rsrq, sinr, ssRsrp, ssRsrq, ssSinr, pci, arfcn, mode, nrReported, flags) and `ServiceSample` into the sink. Keep strong references to callbacks. Do not edit other folders. Later: dual-SIM via `createForSubscriptionId`, a 5G mode detector, MCC-MNC labels for Jio/Airtel/Vi/BSNL." |
| **C2** | "Help me draft a one-slide summary 'India 5G reality': Jio SA vs Airtel/Vi NSA, what Android exposes in each mode, why NR is often not reported in NSA, and what our same-corridor dataset shows. Keep it to 5 bullets plus one chart idea." |

---

## 6. Your demo lines
- **India 5G reality (60 s).** "Same corridor, same time, two operators. Jio runs standalone 5G, so the phone reports real 5G signal. Airtel runs non-standalone, so many phones hide the 5G part. We show that as 'NR not reported', not as a dead zone. That honesty is what makes the map trustworthy."
