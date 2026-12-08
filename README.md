# SignalMap

Maps Wi-Fi and cellular signal on a floor plan (or GPS outdoors), builds heatmaps and finds dead zones.
Plan and roles: `docs/08_BUILD_PLAN_3_ROLES.md` (A: frontend + positioning, B: Wi-Fi engine + analysis, C: cellular / 5G).

## Run
- **Android app**: open `android/` in Android Studio, or `cd android && ./gradlew assembleDebug` (JDK 17+, Android SDK 36). Android 12+ phone.
- **Unit tests**: `cd android && ./gradlew testDebugUnitTest`
- **Web dashboard**: from this folder run `python -m http.server 8765`, open http://127.0.0.1:8765/web/
- **Fixtures**: `python contracts/fixtures/make_fixtures.py` (needs Pillow)

## Rules
Read `CLAUDE.md` (shared rules) and `contracts/README.md` (coordinates, results format).
Each person works on their own branch and only in their own folders (docs/08 §9); merge into `main` at each checkpoint.
