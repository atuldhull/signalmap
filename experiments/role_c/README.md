# Role C verification and demo automation

Run each command from the repository root with Python 3.10+ and Git. The Android commands also need Android platform-tools. Generated reports and captures under **experiments/role_c/out/** are ignored by Git. Use a separate output folder for each field run.

## Phone preparation and survey capture

    python experiments/role_c/role_c.py phone
    python experiments/role_c/role_c.py phone --serial DEVICE --apk android/app/build/outputs/apk/debug/app-debug.apk --prepare
    python experiments/role_c/role_c.py capture --serial DEVICE --seconds 90 --start-walk --expect-sims 2 --expect-operator Jio --expect-operator Airtel --samples experiments/role_c/out/phone.json --out experiments/role_c/out/phone-report.json

The first command is read-only. On a demo phone, the explicit flags install the APK, grant location and phone permissions, enable location, disable Wi-Fi scan throttling, keep the plugged-in screen awake, and add SignalMap to the power allowlist. The report shows observed settings, battery level and active data subscription. Power-bank readiness and SIM insertion remain physical checks. Use **adb devices** to pick a serial when two phones are connected.

Unlock the phone first. The optional start flag taps the visible **Start walk** button. Walk with the phone and tap the app's anchors as usual. Without this flag, start a new survey while capture is running. The capture reads **SampleSink** messages from that device and time window. It preserves only known cellular fields in the optional JSON file. If the sink has switched from LogSink to Room, audit the exported session instead. ADB can also audit a previously captured log.

Use a separate, stationary demo run with **--airplane-cycle** to observe service loss and recovery. It starts with airplane mode off and attempts to restore the original setting, including on interruption. To check a data-SIM switch, change the active data SIM during capture. The report compares the before and after subscription IDs when the OS exposes both. The automation never interprets an unavailable NR measurement as a service outage.

## Export, dashboard and comparison

    python experiments/role_c/role_c.py audit contracts/fixtures/session_demo.json --fixture
    python experiments/role_c/role_c.py dashboard contracts/fixtures --expect-operator Jio --fixture
    python experiments/role_c/role_c.py dashboard DATA_DIRECTORY --expect-operator Jio --expect-operator Airtel --browser CHROMIUM_EXECUTABLE --out experiments/role_c/out/dashboard.json
    python experiments/role_c/role_c.py compare JIO_SESSION.json AIRTEL_SESSION.json --dashboard-folder DATA_DIRECTORY --demo-dir experiments/role_c/out/demo --out experiments/role_c/out/comparison.json
    python experiments/role_c/role_c.py offsets FIRST_PHONE.json SECOND_PHONE.json --operator Jio --metric rsrp --out experiments/role_c/out/offsets.json

Export sessions through the app when Tharun's storage/export path is available. For a dashboard run, supply the directory with **index.json**, its referenced sessions and result grids, and the floor image. The optional browser smoke check starts a temporary loopback server and uses a fresh Chromium, Edge or Chrome profile. It selects each supplied cellular target in the current dashboard and verifies the mobile legend and rendered layer. This exercises the existing per-operator view. The generated corridor chart supplies a separate side-by-side view for your slide.

Compare matched, same-corridor sessions with overlapping UTC timestamps and the same floor calibration. The route check reports the proportion of points in each trace near the other trace, using a configurable tolerance of 3 m by default. For offset validation, collect three pairs of two-minute stationary visits with the same operator and the same band. For each stationary visit, tap the same spot at the beginning and end of two minutes. Explicit two-minute **dwell_start**/**dwell_end** anchors are also accepted. The offset is the median of the right phone minus the median of the left phone at each spot. The report includes sample counts and the across-spot mean and sample standard deviation. Run separate comparisons for LTE RSRP and NR SS-RSRP if both are available.

The comparison generates **slide.md** and **corridor.svg** from the supplied exports and the shared project profile. It leaves unavailable measurements absent. Use **--fixture** for any synthetic input. Known fixture session IDs and the bundled dashboard fixture are labeled automatically.

## Atul’s live and comparison views

    python experiments/role_c/role_c.py live-check http://LAPTOP:8000 --out experiments/role_c/out/live.json
    python experiments/role_c/role_c.py walk-bundle experiments/role_c/out/walk --session JIO.json --session AIRTEL.json --result JIO_RESULT.json --result AIRTEL_RESULT.json --plan FLOOR.png
    python experiments/role_c/role_c.py dashboard experiments/role_c/out/walk --dashboard-root ATUL_CHECKOUT --expect-operator Jio --expect-operator Airtel --browser CHROME_EXECUTABLE --require-compare

With both phones and the laptop on the same Wi-Fi, use Atul's dashboard address for **Settings → Share live readings**. The live check only reads **GET /live** and reports counts. It checks for both operator readings in the same phone post and for the Airtel NSA LTE fallback label when observed. It does not post simulated data.

The offline handoff uses the two exported sessions, original calibrated floor image, and Tharun's two analyzed result JSON files. Choose one common metric for the maps. The command checks the floor and calibration, result session IDs, operator targets and metric. If neither LTE RSRP nor NR SS-RSRP is available for both carriers, use the separately labeled measurements in the demo chart. An LTE value and an NR value do not support a same-metric dB difference.

Open the generated session JSON files, result JSON files and floor image together using Atul's **Open** dialog, then enable **Compare** in 2D. The index is also available for the browser smoke checker. Data assembly uses explicit files and does not upload or overwrite walks. Use **--fixture** for any synthetic input. The integrated backend's **/ingest** accepts a multipart session and plan; the site's **Walks** tab (/web/site/#/walks) uploads and analyses in one step. Confirm the live and completed-walk addresses with the owners before enabling automatic upload.

### Cellular wiring handoff

Atul owns the combined UI wiring. Point B's **SurveyWiring.cellSource** at the same **AndroidCellSource** instance used by the UI, and send that service's events through **LiveTee(RecordingSink)**. The reader's **sessionStartElapsedMs** provider must return Tharun's survey-start elapsed-realtime stamp before the service calls **start**. Use that same origin for the position collector, recorder and other survey samples. **modemTsMs** is an absolute elapsed-realtime timestamp, while **tMs** is relative to the survey origin.

## Optional reference app comparison

    python experiments/role_c/role_c.py reference SIGNALMAP_SESSION.json REFERENCE.csv --out experiments/role_c/out/reference.json

After a manual reference capture, provide a CSV with **t_ms,operator,rat,metric,value_dbm** aligned to the same SignalMap session clock. The command reports timestamp differences, signed dB differences, unmatched rows and a mean absolute difference. It uses only matched operator, RAT and metric readings.

## Demo handoff and Git checkpoints

    python experiments/role_c/role_c.py pack experiments/role_c/out/demo.zip PATH_TO_APK experiments/role_c/out/demo/slide.md experiments/role_c/out/demo/corridor.svg
    git fetch origin main
    python experiments/role_c/role_c.py checkpoint v2 --build --evidence experiments/role_c/out/phone-report.json --evidence experiments/role_c/out/dashboard.json
    python -m unittest discover -s experiments/role_c -p "test_*.py"

Add the measured report and backup screen recording explicitly to the bundle if ready. The archive includes file hashes. The checkpoint command checks Ritika's branch, worktree, local merge preview against the fetched **origin/main**, the Android build and tests when requested, and which required checks appear in the supplied reports. Fixture reports cannot satisfy field evidence. **pass**, **pending**, and **fail** distinguish observed checks, missing observations, and invalid input or execution failures. The CLI exits nonzero for a failure.

Review the reports at Atul's shared checkpoint before merging or tagging. Recording the physical walks, confirming the team pipeline, and delivering the rehearsals remain part of the demo.
