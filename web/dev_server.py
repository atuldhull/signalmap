"""Stand-in for the laptop server, for building and testing the dashboard only (API: web/SERVER_API.md).

It stores uploaded walks and live readings but does NOT analyse anything: /analysis/run answers 501,
because analysis belongs to the real backend. The dashboard then draws quick stand-in maps (web/quick.js).
The fixtures are served as the walk "demo".

Run from the repo root:  py web/dev_server.py   then open http://127.0.0.1:8000/web/
"""
import json
import re
import shutil
import sys
import time
from email.parser import BytesParser
from email.policy import HTTP
from http.server import SimpleHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from threading import Lock

ROOT = Path(__file__).resolve().parent.parent          # repo root
STORE = ROOT / "web" / ".devdata" / "walks"             # git-ignored
FIXTURES = ROOT / "contracts" / "fixtures"
MAX_UPLOAD = 25 * 1024 * 1024
LIVE_TTL_S = 60
SAFE = re.compile(r"^[A-Za-z0-9][A-Za-z0-9._-]{0,80}$")  # ids and file names: no slashes, no ".."

live, live_lock = {}, Lock()


def seed():
    demo = STORE / "demo"
    if not demo.exists():
        demo.mkdir(parents=True)
        for f in FIXTURES.iterdir():
            if f.suffix in (".json", ".png"):
                shutil.copy(f, demo / f.name)


def walk_summary(d: Path):
    idx = json.loads((d / "index.json").read_text(encoding="utf-8"))
    sess = json.loads((d / idx["sessions"][0]).read_text(encoding="utf-8"))
    t = [p["t_ms"] for p in sess.get("positions", []) if isinstance(p.get("t_ms"), (int, float))]
    targets = []
    for r in idx.get("results", []):
        try:
            targets.append(json.loads((d / r).read_text(encoding="utf-8"))["target"])
        except (OSError, ValueError, KeyError):
            pass
    return {"id": d.name, "floor_id": sess.get("floor", {}).get("floor_id"),
            "started_ms": sess.get("session", {}).get("started_ms"),
            "duration_s": round(max(t) / 1000) if t else 0, "targets": targets}


class Handler(SimpleHTTPRequestHandler):
    def __init__(self, *a, **kw):
        super().__init__(*a, directory=str(ROOT), **kw)

    def end_headers(self):
        self.send_header("Access-Control-Allow-Origin", "*")
        self.send_header("Cache-Control", "no-store")
        super().end_headers()

    def do_OPTIONS(self):
        self.send_response(204)
        self.send_header("Access-Control-Allow-Methods", "GET, POST, OPTIONS")
        self.send_header("Access-Control-Allow-Headers", "Content-Type")
        self.end_headers()

    def send_json(self, obj, code=200):
        body = json.dumps(obj).encode()
        self.send_response(code)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def body(self):
        n = int(self.headers.get("Content-Length") or 0)
        if n <= 0 or n > MAX_UPLOAD:
            raise ValueError(f"body must be 1 byte to {MAX_UPLOAD // 2**20} MB")
        return self.rfile.read(n)

    def do_GET(self):
        path = self.path.split("?")[0]
        if path == "/health":
            return self.send_json({"ok": True, "dev_stand_in": True})
        if path == "/walks":
            walks = []
            for d in sorted(STORE.iterdir(), key=lambda p: p.stat().st_mtime, reverse=True):
                try:
                    walks.append(walk_summary(d))
                except (OSError, ValueError, KeyError, IndexError):
                    pass   # half-written or broken walk folder: leave it out
            return self.send_json(walks)
        if path == "/live":
            now = time.time()
            with live_lock:
                for k in [k for k, v in live.items() if now - v["_at"] > LIVE_TTL_S]:
                    del live[k]
                devices = [{**{k: v for k, v in d.items() if k != "_at"}, "age_s": round(now - d["_at"], 1)} for d in live.values()]
            return self.send_json({"devices": devices})
        m = re.fullmatch(r"/walks/([^/]+)/([^/]+)", path)
        if m:
            wid, name = m.groups()
            f = STORE / wid / name
            if not (SAFE.match(wid) and SAFE.match(name)) or not f.is_file():
                return self.send_json({"error": "not found"}, 404)
            self.send_response(200)
            self.send_header("Content-Type", self.guess_type(str(f)))
            self.send_header("Content-Length", str(f.stat().st_size))
            self.end_headers()
            self.wfile.write(f.read_bytes())
            return
        top = path.strip("/").split("/")[0]
        if top not in ("web", "contracts") or ".devdata" in path:     # static: the dashboard and the contracts only
            return self.send_json({"error": "not found"}, 404)
        return super().do_GET()

    def do_POST(self):
        path = self.path.split("?")[0]
        try:
            if path == "/live":
                d = json.loads(self.body())
                dev = str(d.get("device") or "")[:60]
                if not dev:
                    raise ValueError("device is required")
                wifi = d.get("wifi")
                cells = d.get("cells") or []
                if not isinstance(cells, list) or len(cells) > 4 or (wifi is not None and not isinstance(wifi, dict)):
                    raise ValueError("wifi must be an object or null; cells a list of up to 4")
                clean = {"device": dev, "t_ms": d.get("t_ms"),
                         "wifi": None if wifi is None else {"ssid": str(wifi.get("ssid") or "")[:64], "rssi": num(wifi.get("rssi"))},
                         "cells": [{"operator": str(c.get("operator") or "")[:40], "mode": str(c.get("mode") or "")[:20],
                                    "dbm": num(c.get("dbm")), "note": str(c.get("note") or "")[:60]} for c in cells if isinstance(c, dict)]}
                with live_lock:
                    live[dev] = {**clean, "_at": time.time()}
                return self.send_json({"ok": True})
            if path == "/ingest":
                ctype = self.headers.get("Content-Type", "")
                if not ctype.startswith("multipart/form-data"):
                    raise ValueError("send multipart/form-data with 'session' and 'plan'")
                msg = BytesParser(policy=HTTP).parsebytes(f"Content-Type: {ctype}\r\n\r\n".encode() + self.body())
                parts = {p.get_param("name", header="content-disposition"): p for p in msg.iter_parts()}
                if "session" not in parts or "plan" not in parts:
                    raise ValueError("both 'session' and 'plan' parts are required")
                sess = json.loads(parts["session"].get_payload(decode=True))
                if not isinstance(sess.get("positions"), list) or not isinstance(sess.get("floor"), dict):
                    raise ValueError("session JSON has no positions or floor")
                image = Path(str(sess["floor"].get("image") or "plan.png")).name
                if not SAFE.match(image) or Path(image).suffix.lower() not in (".png", ".jpg", ".jpeg", ".webp"):
                    raise ValueError("floor.image must be a plain .png/.jpg/.webp file name")
                wid = time.strftime("walk-%Y%m%d-%H%M%S")
                d = STORE / wid
                d.mkdir(parents=True)
                (d / "session.json").write_text(json.dumps(sess), encoding="utf-8")
                (d / image).write_bytes(parts["plan"].get_payload(decode=True))
                (d / "index.json").write_text(json.dumps({"sessions": ["session.json"], "results": []}), encoding="utf-8")
                return self.send_json({"id": wid})
            if path == "/analysis/run":
                return self.send_json({"error": "the dev stand-in does not analyse walks; the real backend does"}, 501)
            return self.send_json({"error": "not found"}, 404)
        except (ValueError, KeyError, TypeError, AttributeError) as e:
            return self.send_json({"error": str(e)}, 400)

    def log_message(self, fmt, *args):
        if "/live" not in self.path:   # live posts arrive every second; keep the console readable
            super().log_message(fmt, *args)


def num(v):
    return v if isinstance(v, (int, float)) and not isinstance(v, bool) and -200 < v < 0 else None


if __name__ == "__main__":
    seed()
    port = int(sys.argv[1]) if len(sys.argv) > 1 else 8000
    print(f"Dev stand-in on http://0.0.0.0:{port}/web/  (walks in {STORE})")
    ThreadingHTTPServer(("0.0.0.0", port), Handler).serve_forever()
