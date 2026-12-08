# Contracts

Full spec: docs/08_BUILD_PLAN_3_ROLES.md §8. This file pins down the details §8 leaves open.
**Proposed by A in Phase 0. A, B and C must all agree before anyone relies on it.**

## Floor coordinates (indoor)
- Metres, origin at the **top-left corner of the floor image**, x to the right, **y downwards** (same direction as image pixels).
- `calibration.affine` = `[a, b, c, d, e, f]` with `x_m = a·px + b·py + c` and `y_m = d·px + e·py + f`.
  A plain 2-tap scale `s` (metres per pixel) is `[s, 0, 0, 0, s, 0]`.
- `accessible_area`, `walls`, `rooms`, `Anchor.xM/yM`, `PositionFix.xM/yM` all use these metres.

## Results JSON grid cells
- `cells[].x`, `cells[].y` = the cell's **top-left corner** in floor metres; the cell is `cell_m × cell_m`.
- `class` is one of `OK`, `OUTAGE`, `WEAK`, `POOR_QUALITY`, `PERF_SUSPECT`, `INSUFFICIENT`.
  `OK` = enough evidence and no problem. `INSUFFICIENT` cells have `value: null`.
- `target` is `wifi:<ssid>` or `cell:<operator>`.

## Fixtures
`fixtures/make_fixtures.py` regenerates everything in `fixtures/` (deterministic):
- `floor_demo.png` — 48 × 30 m plan at 0.02 m/px (2400 × 1500 px)
- `session_demo.json` — one corridor walk with Wi-Fi + Jio samples
- `result_wifi.json`, `result_cell_jio.json` — simple IDW results (stand-ins until B's engine runs)
- `index.json` — what the dashboard loads
