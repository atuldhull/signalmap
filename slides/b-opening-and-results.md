# Opening and Results (Role B)

Two parts of the demo: the opening (problem and phone reality, 60 s) and the results with confidence intervals (60 s).
Every number on the results slides comes from the final bundle (`backend/tools/bundle.py`), not typed by hand.

## Slide 1 · The problem and what a phone can really measure

- **Dead zones cost people calls and classes.** Nobody has a map of where Wi-Fi and mobile signal actually fail indoors.
- **A phone can measure, but not perfectly.**
  - Wi-Fi scans are throttled: 4 per 2 minutes in the foreground. We read the connected network every second instead and use scans only as extra evidence.
  - Some 5G is hidden: in non-standalone mode the phone may show 5G but report only the LTE anchor. We label that "NR not reported", not "no 5G".
  - Missing values stay missing (null), never 0. Wi-Fi and mobile are never compared on one scale.
- **We designed around those limits:** every reading carries its time, position and quality flags.

### Presenter cue · 60 seconds

"Dead zones cost people calls and classes. Phones can measure signal, but not perfectly: Wi-Fi scans are throttled and some 5G is hidden. We designed around those limits. We read the connected Wi-Fi every second, keep every missing value as missing instead of zero, and when a phone hides its 5G measurement we say so rather than calling it a coverage gap."

## Slide 2 · The map and the zones

Show the dashboard on the final walk. If the laptop server is down: **Open walk › Choose files**, select every file in `experiments/bundle-final` (the dashboard picks out the session, the maps and the plan).

- One map per network: Wi-Fi, then Jio and Airtel. Each map uses that network's own thresholds from `contracts/profiles_v1.json`.
- **Zones** come with a class, a reason and the evidence behind them (number of visit spots, severity, confidence).
- **Hatched = not enough data.** We never call an area dead unless at least 3 separate visits agree (evidence gate); unvisited areas stay "insufficient".

## Slide 3 · How sure are we? Validation with confidence intervals

Paste the tables from `experiments/bundle-final/validation_table.md`: one per map, buffered leave-one-spot-out and, if rooms were drawn, leave-room-out.

- Four methods: IDW, wall-aware IDW, kriging, Gaussian process.
- RMSE in dB on held-out spots, with 95 % confidence intervals from a spatial block bootstrap.
- **Decision rule:** a fancier method replaces IDW only if its ΔRMSE confidence interval is entirely below 0. Quote the **Decision** line under each table as it is.
- Quote the noise floor line too: differences smaller than the repeat-measurement noise are not real.

## Slide 4 · Device offset (only if two phones walked the same spots)

Two phones read the same signal differently. With both phones' walks uploaded:

```
POST /analysis/device_offset  {"ref_session": "<id>", "other_session": "<id>", "target": "wifi:<ssid>", "metric": "wifi_rssi"}
```

Show `offset_db` and `n_pairs` from the answer. Leave this slide out if the pairs are too few to say anything; say "not measured" rather than guessing.

### Presenter cue · 60 seconds

"Here are the zones, each with evidence and a reason. Hatched areas are places we did not visit enough to judge, so we don't guess. Our validation compares four interpolation methods with spatial cross-validation and 95 % confidence intervals, and we only use a fancier method if it actually wins. [Read the decision line for the main map.]"

## Before the demo

1. After the final walks, build the bundle from them (walk ids are in the dashboard's **Open walk › From the laptop** list):
   `cd backend && .venv/Scripts/python -m tools.bundle --out ../experiments/bundle-final --walks <walk id> ...`
2. With the server stopped, open the bundle once (**Open walk › Choose files**, all files in `experiments/bundle-final`) to prove the fallback works.
3. Copy the tables from `validation_table.md` into slide 3. Each `report_*.pdf` is the leave-behind report for one map.
4. Two timed rehearsals: opening 60 s, results 60 s.

Sources: doc 10 §6 (demo lines), doc 07 §1–§3 (Android rates and quirks), doc 05 Part B (spatial CV).
