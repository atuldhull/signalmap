# SignalMap backend (Role B)

Laptop server + analysis engine. Data stays on this laptop under `backend/data/` (git-ignored).

```
cd backend
.venv/Scripts/python -m uvicorn api.main:app --host 0.0.0.0 --port 8000   # phones + dashboard on the same hotspot
.venv/Scripts/python -m pytest -q                                          # contracts, engine, synthetic truth, API
.venv/Scripts/python -m analysis.mock --out data/mock                      # 4 mock sessions with planted problems
.venv/Scripts/python -m tools.bundle --out ../experiments/bundle-final --walks <walk id> ...  # offline results bundle (v4 fallback)
```
Interactive API docs: `http://<laptop>:8000/docs`.

## Demo day

1. **Laptop:** `pip install -r requirements.txt` once (kriging needs `pykrige`), then start the server with the command
   above. Find the laptop's address with `ipconfig` (IPv4 under Wireless LAN). When Windows asks, allow Python on
   private networks, or the phones cannot reach it.
2. **Phones:** same hotspot as the laptop. In the app's Settings, laptop address = `<laptop-ip>:8000`.
3. **Dashboard:** `http://<laptop-ip>:8000/web/` (served by this server; do not also run `web/dev_server.py` on 8000).
4. **Each walk:** Finish on the phone saves the walk to Downloads/SignalMap, uploads it with the plan picture and asks
   for the analysis. The banner says whether the upload worked. If it failed, use the dashboard's
   **Open walk › Upload a walk** with the saved JSON and the plan.
   Then check it: `.venv/Scripts/python -m tools.walkcheck <walk id>`. One line per part of the phone pipeline
   (Wi-Fi rows reach the positions, scan throttling, speed probe at each stop, stops of 30 s+ for outage evidence,
   each SIM's stream and NR reporting, quality gate), each OK / CHECK / INFO with the numbers behind it.
5. **Fallback bundle:** after the final walks, build it with the `tools.bundle --walks` command above and open it once
   with the server stopped (**Open walk › Choose files**, every file in the folder). Its `validation_table.md` holds
   the validation tables for the results slides (`slides/b-opening-and-results.md`); each `report_*.pdf` is the PDF
   report for one map.

## Endpoints (for A's dashboard and the phone; A's API: `web/SERVER_API.md`)

| Method + path | Body / query | Returns |
|---|---|---|
| `GET /health` | | `{ok: true, status, schema_version, profile_version}` |
| `GET /ping` | | `{ok: true}` (phone RTT probe) |
| `POST /ingest` | multipart form: `session` (`contracts/session_v1.schema.json`) + `plan` (picture named in `floor.image`; none for outdoor walks), or the bare session JSON | `{id: <walk id>, session_id, stored, replaced, quality, counts}`; 422 lists schema errors. Same session again = same walk, old analysis dropped |
| `GET /sessions` | | list of session summaries |
| `POST /analysis/run` | `{walk_id}` (phone + dashboard) or `{session_ids, target, metric, algorithm?="idw_wall", seed?}` | walk: `{walk_id, results: [file names], skipped}`, one results file per target (cellular: 5G SS-RSRP map if the phone reported it on at least as many rows as LTE RSRP, else the LTE map); otherwise one results JSON |
| `GET /runs` · `GET /runs/{id}` | | run list · full run record (params, code version, gate counts, per-cell evidence) |
| `GET /runs/{id}/grid` · `/zones` | | results JSON · its zones |
| `GET /walks` | | `[{id, floor_id, started_ms, duration_s, targets}]`, newest first |
| `GET /walks/{id}/{file}` | | `index.json`, `session.json`, a results file or the plan picture (folder laid out like `contracts/fixtures/`) |
| `POST /live` · `GET /live` | `{device, t_ms, wifi, cells}` | newest reading per device, in memory, forgotten after 60 s · `{devices: [... age_s]}` |
| `GET /web/` | | A's dashboard, served by this server (it reads `/contracts/profiles_v1.json`) |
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
