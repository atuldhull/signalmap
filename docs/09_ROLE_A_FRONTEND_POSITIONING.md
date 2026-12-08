# Role A: Frontend + Positioning
## SignalMap role pack: everything the user sees and touches, plus *where* each reading was taken

| | |
|---|---|
| **One-line job** | Build every screen (phone and web) and the positioning feature that places each reading on the map |
| **You own** | `android/.../ui`, `floorplan`, `position`, `outdoor`, `preview`; `web/` |
| **You do not touch** | `collect/`, `data/`, `engine/`, `backend/` (B) and `cell/` (C). Ask the owner instead |
| **Claude windows** | **A1** phone UI + floor plan · **A2** positioning + outdoor + preview · **A3** web dashboard |
| **Demo part** | The live walk on stage, dashboard navigation, and the "limits and roadmap" close |
| **Read first** | Doc 08 (master plan), §2–§9. Doc 04 Part B (floor-plan calibration maths). Doc 07 §7 (map libraries) and §10.3 (tap-based positioning practice) |

---

## 1. Your parts

| Part | Phase |
|---|---|
| Floor-plan screen (tap, calibrate, walls, survey modes) | v1–v2 |
| Web dashboard | v1–v3 |
| **Positioning** (GPS, tap anchors, interpolation, uncertainty) | v1–v3 |
| App screens (permissions, survey, sessions, settings) | v1–v2 |
| On-phone preview + live view | v2 |
| Outdoor map screen | v3 |

---

## 2. Interfaces: what you give and what you get

| Direction | Item | From / to |
|---|---|---|
| **You implement** | `PositionSource` (`start(sink)`, `stop()`, `tap(xM, yM)`) | Called by B's `SurveyService` |
| **You emit** | `Anchor`, `PositionFix` into `SampleSink` | B stores them |
| **You produce** | Floor data: image, calibration (affine + RMSE), `accessible_area`, `walls`, `rooms` | Goes into the session JSON (B's exporter reads it from your floor repository) |
| **You call** | `CellSource.subscriptions()` for the SIM/operator picker; the live samples for the live view | From C and B |
| **You render** | The on-device grid from B's `engine/`; results JSON from B's server (`/runs/{id}/grid`, `/zones`) | From B |
| **You load** | `contracts/profiles_v1.json` for colours and legends | Shared |

---

## 3. Phase-by-phase tasks

### Phase 0 (all together, ≈ 1 h)
- [ ] Agree the contracts (doc 08 §8). You care most about `Anchor`, `PositionFix`, the floor fields and the results JSON.
- [ ] Pick the survey floor. Get a straight-on photo or a drawing of the plan. **Tape-measure 2–3 reference distances**, e.g. a 10 m corridor.
- [ ] Create stub `PositionSource` and `MainActivity` so the project compiles.

### v1: walking skeleton (hours 1–6)

| Window | Task | Done when |
|---|---|---|
| A1 | **App shell**, with four screens: <ul><li>Permissions: request FINE + COARSE **together**, then READ_PHONE_STATE and notifications, and explain why location is needed (Wi-Fi/cell APIs require it).</li><li>Start/Stop survey: calls B's service.</li><li>Settings: laptop IP.</li><li>Session list.</li></ul> | You can start and stop a survey from the UI |
| A1 | **Floor-plan screen**: <ul><li>Load an image.</li><li>Pan and zoom with Compose `Modifier.transformable` or telephoto `Modifier.zoomable()`.</li><li>Tap → convert screen to image pixels using the inverse of the pan/zoom transform → metres via the scale.</li><li>2-tap "metres per pixel" from a known distance.</li></ul> | Taps appear as dots in the right places |
| A2 | **`PositionSource` (indoor)**: <ul><li>Each tap → `Anchor(tMs, xM, yM, "tap")`.</li><li>Between consecutive anchors, emit `PositionFix(src="interp")` at **1 Hz on a straight line**. This is the same method as G-NetTrack and Anritsu.</li></ul> | Interpolated positions fill in between taps |
| A3 | **Web dashboard v1**: a single page with Leaflet `CRS.Simple` showing: <ul><li>the plan image overlay;</li><li>points coloured by value;</li><li>a grid layer from the **fixture** results JSON;</li><li>a Wi-Fi / cellular toggle on **separate colour scales**;</li><li>a legend from `profiles_v1.json`.</li></ul> Do **not** use Leaflet.heat: it sums density, not values | The fixture result renders correctly over the plan |

**Checkpoint v1.** You walk one corridor with 4–6 taps, and the session shows on the dashboard.

### v2: hardened (hours 6–12)

| Window | Task | Done when |
|---|---|---|
| A1 | **Calibration**: <ul><li>2-point scale (the default).</li><li>Optional ≥ 3-point **affine least-squares** fit, showing the **RMSE in metres**.</li><li>Warn if RMSE > 1 m. Calibration errors cannot be fixed after surveying, so recalibrate first.</li></ul> | RMSE is shown and stored |
| A1 | **Geometry drawing**: <ul><li>walkable-area polygon (tap vertices, close);</li><li>walls as polylines (optional);</li><li>rooms (optional, which enables leave-room-out validation).</li></ul> | Geometry is saved with the floor |
| A1 | **Survey modes**: <ul><li>**S2 continuous**: tap at every start, stop and turn. At doors, tap where you stop and again where you resume.</li><li>**S1 stop-and-measure**: a 10 s progress ring emits `dwell_start`/`dwell_end` anchors.</li></ul> | Both modes produce correct anchors |
| A2 | **Live view**: <ul><li>current Wi-Fi RSSI;</li><li>RSRP/SS-RSRP per SIM;</li><li>C's **5G mode badge** (`NR_SA` / `NR_NSA` / `LTE`);</li><li>"NR not reported" label;</li><li>scan-budget indicator;</li><li>SIM/operator picker from `CellSource.subscriptions()`.</li></ul> | Values update while walking |
| A2 | **On-phone preview**: render B's `engine/` grid as coloured tiles with the class overlay. Grey hatch means INSUFFICIENT | The preview appears within about 1 s of a stop |
| A3 | **Dashboard v2**: <ul><li>class layer;</li><li>clickable zone list (class, evidence, period, severity, confidence, reason);</li><li>Wi-Fi / per-operator toggles;</li><li>**TRAI legend** for cellular;</li><li>**colour-blind-safe** palette.</li></ul> | A non-expert can tell why a zone is red |

**Checkpoint v2.** You survey the whole floor in S2 mode, plus S1 dwells at 3–5 suspect spots, with the dual-SIM phone.

### v3: smart & validated (hours 12–18)

| Window | Task | Done when |
|---|---|---|
| A2 | **Outdoor positioning**: <ul><li>FusedLocationProvider at `PRIORITY_HIGH_ACCURACY`, 1000 ms (min 500 ms), on a `HandlerThread` looper.</li><li>**Reject fixes with accuracy > 15 m**; flag 8–15 m.</li></ul> | GPS fixes stream with accuracy recorded |
| A2 | **Position uncertainty**: `uncM` = tap error (about 1 m) + growth with distance from the nearest anchor, + calibration RMSE | `uncM` is exported |
| A2 | **Outdoor map screen**: MapLibre Native with OpenFreeMap tiles (attribution required); points coloured live. Keep an OpenGL fallback in case Vulkan breaks on budget phones | A 5 min outdoor loop renders |
| A3 | **Dashboard v3**: <ul><li>uncertainty layer toggle (B's SD map);</li><li>**before/after comparison view**;</li><li>**Jio-vs-Airtel side-by-side view**;</li><li>outdoor Leaflet map (light OSM tile use only, no prefetching);</li><li>report-download button.</li></ul> | All views work on real data |

### v4: demo freeze (hours 18–22)
- [ ] Walk the final demo sessions: 2 floor sessions + 1 outdoor loop. C brings the cellular phones.
- [ ] Make a **screen recording of a full walk** as a backup.
- [ ] Install the final APK on all demo phones.
- [ ] Write the README: setup, phone checklist, how to run, limitations.
- [ ] Take screenshots for the slides.
- [ ] Do two timed rehearsals.

---

## 4. Key technical notes (from the research)

1. **Tap conversion.** `imagePx = inverse(panZoomMatrix) * screenPx`, then `metres = affine(imagePx)`. Store the anchor in metres, **and** keep the pixel value for debugging.
2. **Affine fit.** Solve for six parameters by least squares from ≥ 3 point pairs. RMSE is computed from the residuals (doc 04 §B.3).
3. **Never use GPS indoors** for coordinates. It looks plausible but can be tens of metres wrong and does not know the floor (doc 03 §C.1).
4. **Location permission.** If the user picks "Approximate", cell info throws `SecurityException`. Show a "precise location required" screen (doc 07 §1).
5. **Android 14+.** The survey service must be started from a **visible** screen ("Start walk" button), because location is a while-in-use permission.
6. **Android 17** shows a location indicator in the status bar. Mention it in onboarding.
7. **OSM tiles.** Use a distinct User-Agent, with no bulk download and no offline caching (OSMF policy). OpenFreeMap is the safer free option.
8. **Never draw signal values with density heatmap libraries.** Always render B's interpolated grid.

---

## 5. Starter prompts for your Claude windows

| Window | Prompt (v1; for later phases, swap in the rows of that phase's table) |
|---|---|
| **A1** | "You own `android/.../ui` and `floorplan`. Build: a permission screen (request FINE+COARSE together, READ_PHONE_STATE, notifications; explain why location is needed), Start/Stop survey buttons calling `SurveyService` (B), settings (laptop IP), and a floor-plan screen with pan/zoom (Modifier.transformable or telephoto). Tap converts screen → image px (inverse transform) → metres via a 2-tap scale, and calls `PositionSource.tap()`. Use the data classes in `core/`. Do not edit other folders." |
| **A2** | "You own `android/.../position`, `outdoor` and `preview`. Implement `PositionSource` from `core/`: every tap emits an `Anchor`; between consecutive anchors emit `PositionFix(src=interp)` at 1 Hz along a straight line; uncertainty grows with distance from the nearest anchor. Add unit tests for the interpolation. Later: Fused location at 1 Hz, rejecting accuracy > 15 m." |
| **A3** | "You own `web/`. Single-page Leaflet app with CRS.Simple: floor-plan image overlay, points coloured by value, grid layer from the results JSON (start with `contracts/fixtures`), Wi-Fi/cellular toggle on separate scales, legend from `contracts/profiles_v1.json`, colour-blind-safe palette, grey hatch for INSUFFICIENT, clickable zones showing the reason. Never use Leaflet.heat for signal values." |

---

## 6. Your demo lines
- **Live walk (90 s).** "I tap where I am at each turn, the same method professional survey tools use. Watch the map fill in on the phone, and now on the dashboard."
- **Close (30 s).** "Limits: phones hide 5G details on some networks, and Android gives no Wi-Fi noise floor. We show these honestly. Next steps: step-assisted positioning, PostGIS, and a public dataset."
