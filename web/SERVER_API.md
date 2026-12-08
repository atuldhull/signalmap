# What the dashboard expects from the laptop server

A proposal for the `backend/` owner to accept or change. The dashboard and `web/dev_server.py` (a stand-in used only to build and test the dashboard) follow it today.

The server listens on `0.0.0.0:8000` and sends `Access-Control-Allow-Origin: *`, so a dashboard opened from another address can read it.

## Walks

Each walk is served as a folder shaped like `contracts/fixtures/`. The dashboard opens a walk by pointing at that folder.

| Method and path | Returns |
|---|---|
| `GET /walks` | `[{"id", "floor_id", "started_ms", "duration_s", "targets": ["wifi:Hostel-Net", "cell:Jio"]}]`, newest first |
| `GET /walks/{id}/index.json` | `{"sessions": ["session.json"], "results": ["result_wifi.json", ...]}` |
| `GET /walks/{id}/{file}` | the session JSON, a results JSON, or the plan image named in `floor.image` |

## Upload and analysis

| Method and path | Body | Returns |
|---|---|---|
| `POST /ingest` | multipart form: `session` (session JSON file) and `plan` (the plan image). The phone and the dashboard both use this | `{"id": "<walk id>"}` |
| `POST /analysis/run` | `{"walk_id": "<id>"}` | `{"walk_id", "results": ["result_wifi.json", ...]}` once the results are in the walk's folder |

The session JSON has no way to carry the plan image today, so `/ingest` needs to take the image as a second part.

## Live readings

A phone with "Share live readings" on posts its latest values once a second. The server keeps only the newest post per device, in memory, and forgets a device after 60 s.

`POST /live`
```json
{"device": "Pixel 7a", "t_ms": 1765200000000,
 "wifi": {"ssid": "Hostel-Net", "rssi": -58},
 "cells": [{"operator": "Jio", "mode": "5G SA", "dbm": -95, "note": "5G SS-RSRP"}]}
```
`wifi` is null when not connected. A cell's `dbm` is RSRP for LTE/NSA and SS-RSRP for SA, and is null when the phone reports nothing. Simulated readings are never posted.

`GET /live` returns `{"devices": [<the posts above, each with "age_s">]}`.

Nothing personal is sent: no BSSID, cell ID, IMEI, IMSI or phone number.
