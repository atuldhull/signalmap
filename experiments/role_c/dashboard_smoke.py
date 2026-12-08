"""Exercise the real dashboard read path in an isolated, loopback-only browser."""

from functools import partial
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import json
from mimetypes import guess_type
from pathlib import Path
import re
import subprocess
from tempfile import TemporaryDirectory
from threading import Thread
from urllib.parse import unquote, urlsplit

from evidence import ROOT, check, inside, read_json

PROBE = """
<script>
(() => {
  const targets = EXPECTED_TARGETS;
  const root = document.documentElement;
  const deadline = performance.now() + 8000;
  const watch = setInterval(() => {
    const status = document.getElementById('status').textContent;
    const picker = document.getElementById('target');
    if (status.startsWith('Load failed')) {
      root.dataset.roleCResult = 'load-error';
      clearInterval(watch);
    } else if (/session\\(s\\), \\d+ result\\(s\\)/.test(status)) {
      const rendered = targets.every(target => {
        if (![...picker.options].some(option => option.value === target)) return false;
        picker.value = target;
        picker.dispatchEvent(new Event('change'));
        return document.getElementById('legendTitle').textContent.includes('Mobile signal')
          && typeof layers === 'object' && layers.grid.getLayers().length > 0
          && layers.points.getLayers().length > 0;
      });
      root.dataset.roleCResult = rendered ? 'pass' : 'missing-target-or-layer';
      clearInterval(watch);
    } else if (performance.now() > deadline) {
      root.dataset.roleCResult = 'timeout';
      clearInterval(watch);
    }
  }, 100);
})();
</script>
"""


class DashboardHandler(BaseHTTPRequestHandler):
    def __init__(self, *args, data, allowed, probe, **kwargs):
        self.data, self.allowed, self.probe = data, allowed, probe
        super().__init__(*args, **kwargs)

    def do_GET(self):
        path = unquote(urlsplit(self.path).path)
        try:
            inject = path == "/web/"
            if inject:
                url = ROOT / "web/index.html"
            elif path.startswith("/web/"):
                url = inside(ROOT / "web", path[len("/web/"):])
            elif path == "/contracts/profiles_v1.json":
                url = ROOT / "contracts/profiles_v1.json"
            elif path.startswith("/data/") and path[len("/data/"):] in self.allowed:
                url = inside(self.data, path[len("/data/"):])
            else:
                raise FileNotFoundError(path)
            if not url.is_file():
                raise FileNotFoundError(path)
            body = url.read_bytes()
            if inject:
                body = body.replace(b"</body>", self.probe.encode("utf-8") + b"</body>")
        except (OSError, ValueError):
            self.send_error(404)
            return
        except Exception:
            self.send_error(500)
            return
        self.send_response(200)
        self.send_header("Content-Type", guess_type(str(url))[0] or "application/octet-stream")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def log_message(self, *_args):
        pass


def render_check(browser, folder, targets):
    if not targets:
        return check("pending", "Supply expected cellular targets to render.")
    if not browser.is_file():
        return check("fail", "Browser executable was not found.")
    index = read_json(folder / "index.json")
    names = {"index.json", *index["sessions"], *index["results"]}
    for name in index["sessions"]:
        names.add(read_json(inside(folder, name))["floor"]["image"])
    script = PROBE.replace("EXPECTED_TARGETS", json.dumps(sorted(targets)).replace("<", "\\u003c"))
    handler = partial(DashboardHandler, data=folder, allowed=names, probe=script)
    with TemporaryDirectory(prefix="signalmap-role-c-") as profile:
        with ThreadingHTTPServer(("127.0.0.1", 0), handler) as server:
            thread = Thread(target=server.serve_forever, daemon=True)
            thread.start()
            url = f"http://127.0.0.1:{server.server_port}/web/?data=/data/"
            try:
                process = subprocess.run(
                    [str(browser.resolve()), "--headless", "--disable-gpu", "--no-first-run", "--no-default-browser-check",
                     "--disable-sync", "--disable-background-networking", "--disable-component-update",
                     f"--user-data-dir={Path(profile).resolve()}", "--virtual-time-budget=12000", "--dump-dom", url],
                    capture_output=True, text=True, encoding="utf-8", errors="replace", timeout=30)
            except (OSError, subprocess.TimeoutExpired):
                return check("fail", "The headless dashboard smoke test did not finish.")
            finally:
                server.shutdown()
                thread.join()
    marker = re.search(r'data-role-c-result="([^"]+)"', process.stdout)
    status = marker.group(1) if marker else "no browser marker"
    if process.returncode or status != "pass":
        return check("fail", f"Dashboard smoke test returned {status}.")
    return check("pass", "The browser selected each cellular target and observed its mobile legend and rendered layer.")
