# SignalMap backend (Role B)

Laptop server + analysis engine. Data stays on this laptop under `backend/data/` (git-ignored).

```
cd backend
.venv/Scripts/python -m uvicorn api.main:app --host 0.0.0.0 --port 8000   # phones + dashboard on the same hotspot
.venv/Scripts/python -m pytest -q                                          # contracts, engine, synthetic truth, API
.venv/Scripts/python -m analysis.mock --out data/mock                      # 4 mock sessions with planted problems
.venv/Scripts/python -m tools.bundle --out ../experiments/bundle-mock --mock  # offline results bundle (v4 fallback)
```
Interactive API docs: `http://<laptop>:8000/docs`.

## Endpoints (for A's dashboard and the phone)

| Method + path | Body / query | Returns |
|---|---|---|
| `GET /health` | | `{status, schema_version, profile_version}` |
| `GET /ping` | | `{ok: true}` (phone RTT probe) |
| `POST /ingest` | session JSON (`contracts/session_v1.schema.json`) | `{session_id, stored, replaced, quality, counts}`; 422 lists schema errors |
| `GET /sessions` | | list of session summaries |
| `POST /analysis/run` | `{session_ids, target, metric, algorithm?="idw_wall", seed?}` | results JSON (`contracts/results_v1.schema.json`) |
| `GET /runs` · `GET /runs/{id}` | | run list · full run record (params, code version, gate counts, per-cell evidence) |
| `GET /runs/{id}/grid` · `/zones` | | results JSON · its zones |
| `GET /dashboard/index.json` (+ `sessions/{id}.json`, `runs/{id}.json`) | | live feed for A's dashboard, laid out like `contracts/fixtures/`: newest run per target + the sessions it used. Open `web/index.html?data=http://<laptop>:8000/dashboard/` |
| `GET /dashboard/{image}` | | the plan picture named in the session's `floor.image` (`<floor_id>.<ext>`). The phone does not upload it: copy the plan once to `backend/data/floors/<that name>` |
| `POST /analysis/validate` | `{session_ids, target, metric, buffer_m?, block_m?, n_boot?, seed?}` | logged spatial-CV run: table per scheme + decision |
| `POST /compare` | `{run_a, run_b}` | `{summary, cells: [{x, y, a, b, delta, se_diff, status}]}`, status = improved / deteriorated / unchanged / not_comparable |
| `POST /analysis/device_offset` | `{ref_session, other_session, target, metric}` | `{offset_db, slope, n_pairs, pairs}` (logged) |
| `GET /report/{run_id}` | `?validation_id=` | PDF: maps, zones, validation table, device offsets, limitations |

`target` is `wifi:<ssid>` or `cell:<operator>`; `metric` is `wifi_rssi`, `lte_rsrp` or `nr_ss_rsrp`. Mixing Wi-Fi
and cellular is refused (422). `/compare` refuses two different metrics.

## How a run works

1. **Gate** (`analysis/gate.py`): range checks, staleness, duplicates and stuck SINR are excluded, never silently: counts go into the run record.
2. **Visit-spots** (`analysis/spots.py`): samples join the nearest position fix within 1 s. One S1 dwell or about 2 m / 10 s of walk becomes one spot (median, n, out-of-service share, probes, co-channel count).
3. **Grid** (`analysis/pipeline.py`): 2 m cells (20 m outdoors) inside the walkable polygon. A value is shown only with a measured spot within R in line of sight, and never in an unvisited room.
4. **Classes** (`analysis/classify.py`): evidence gate of at least 3 spots, then OUTAGE → WEAK → POOR_QUALITY → PERF_SUSPECT → OK. Wilson LB > 0.5 on spot counts. Severity, confidence and a reason for every class.
5. **Zones** (`analysis/zones.py`): connected cells of one class, evidence recomputed over their spots.
6. **Smart layer** (`smart/`): kriging / GP with SD and P(weak); spatial CV (buffered leave-one-spot-out, leave-room-out) with block-bootstrap CIs; per-cell comparison; device offset.

All thresholds come from `contracts/profiles_v1.json`.
