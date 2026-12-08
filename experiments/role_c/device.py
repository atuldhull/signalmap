"""ADB helpers for an explicitly selected SignalMap demo device."""

import os
from pathlib import Path
import re
import shutil
import subprocess
import time
from xml.etree import ElementTree

from evidence import check, observed, parse_logcat

PACKAGE = "org.signalmap"
PERMISSIONS = ("ACCESS_COARSE_LOCATION", "ACCESS_FINE_LOCATION", "READ_PHONE_STATE")


class AdbError(RuntimeError):
    pass


class Phone:
    def __init__(self, adb=None, serial=None):
        sdk = os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT")
        candidates = [adb] if adb else [shutil.which("adb")]
        if not adb:
            candidates += [Path(root) / "platform-tools" / name
                           for root in [sdk, Path(os.environ.get("LOCALAPPDATA", "")) / "Android/Sdk"]
                           if root for name in ["adb", "adb.exe"]]
        self.adb = next((str(p) for p in candidates if p and (Path(p).is_file() or shutil.which(str(p)))), None)
        if not self.adb:
            raise AdbError("ADB is unavailable. Specify --adb or add Android platform-tools to PATH.")
        self.serial = None
        devices = [line.split()[0] for line in self.run("devices").splitlines()
                   if len(line.split()) >= 2 and line.split()[1] == "device"]
        if serial is None and len(devices) == 1:
            serial = devices[0]
        if serial is None and not devices:
            raise AdbError("No authorized ADB device is connected.")
        if serial not in devices:
            raise AdbError("Choose an authorized device with --serial. Use adb devices to list devices.")
        self.serial = serial

    def run(self, *args, optional=False, timeout=20):
        target = ["-s", self.serial] if self.serial else []
        try:
            process = subprocess.run([self.adb, *target, *args], capture_output=True, text=True,
                                     encoding="utf-8", errors="replace", timeout=timeout)
        except (OSError, subprocess.TimeoutExpired):
            if optional:
                return None
            raise AdbError(f"ADB {args[0]} unavailable or timed out.") from None
        if process.returncode and optional:
            return None
        if process.returncode:
            raise AdbError(f"ADB {args[0]} failed. Check the connection and the requested device action.")
        return process.stdout.strip()

    def shell(self, *args, **options):
        return self.run("shell", *args, **options)

    def settings(self, key):
        return self.shell("settings", "get", "global", key, optional=True)

    def prepare(self):
        if not self.shell("pm", "path", PACKAGE, optional=True):
            raise AdbError("Install the SignalMap APK before preparing the device.")
        actions = {
            "location": ("cmd", "location", "set-location-enabled", "true"),
            "stay_awake": ("svc", "power", "stayon", "true"),
            "scan_throttling": ("cmd", "wifi", "set-scan-throttle-enabled", "disabled"),
            "power_exemption": ("cmd", "deviceidle", "whitelist", "+" + PACKAGE),
        }
        for permission in PERMISSIONS:
            actions[permission] = ("pm", "grant", PACKAGE, "android.permission." + permission)
        return {name: ("requested" if self.shell(*args, optional=True) is not None else "unavailable")
                for name, args in actions.items()}

    def active_data_sim(self):
        registry = self.shell("dumpsys", "telephony.registry", optional=True) or ""
        match = re.search(r"(?m)^\s*mActiveDataSubId\s*=\s*(\d+)\s*$", registry)
        return int(match.group(1)) if match else None

    def preflight(self):
        package = self.shell("dumpsys", "package", PACKAGE, optional=True) or ""
        granted = {k: bool(re.search(rf"android\.permission\.{k}:\s*granted=true", package))
                   for k in PERMISSIONS}
        installed = bool(self.shell("pm", "path", PACKAGE, optional=True))
        api = self.shell("getprop", "ro.build.version.sdk", optional=True) or ""
        location = self.shell("cmd", "location", "is-location-enabled", optional=True)
        battery = self.shell("dumpsys", "battery", optional=True) or ""
        level = re.search(r"(?m)^\s*level:\s*(\d+)\s*$", battery)
        exemptions = self.shell("cmd", "deviceidle", "whitelist", optional=True) or ""
        exemption = bool(re.search(rf"(?:^|,){re.escape(PACKAGE)}(?:,|$)", exemptions, re.MULTILINE))
        wake = self.settings("stay_on_while_plugged_in")
        return {
            "android_api": int(api) if api.isdecimal() else None,
            "model": self.shell("getprop", "ro.product.model", optional=True),
            "battery_level_percent": int(level.group(1)) if level else None,
            "active_data_subscription": self.active_data_sim(),
            "checks": {
                "android_12_plus": observed(api.isdecimal() and int(api) >= 31, f"API {api}.",
                                            "Android API 31 or newer is required."),
                "app_installed": observed(installed, "SignalMap installed.", "Install the debug or demo APK."),
                "precise_location": observed(granted["ACCESS_FINE_LOCATION"] and location == "true",
                                             "Fine permission granted and location enabled.",
                                             "Enable location and grant precise location."),
                "phone_permission": observed(granted["READ_PHONE_STATE"], "Phone state permission granted.",
                                              "Grant the phone permission on the device."),
                "stay_awake": observed(bool(wake and wake.isdecimal() and int(wake)),
                                       "Stay awake is enabled while plugged in.", "Enable Stay awake."),
                "scan_throttling": observed(self.settings("wifi_scan_throttle_enabled") == "0",
                                            "Developer Wi-Fi scan throttling is disabled.",
                                            "Setting is enabled or unavailable from ADB."),
                "battery_exemption": observed(exemption, "SignalMap appears in the power allowlist.",
                                              "Set or confirm the power exemption on this model."),
            },
        }

    def start_walk(self):
        self.shell("am", "start", "-W", "-n", f"{PACKAGE}/.ui.MainActivity", timeout=25)
        temporary = f"/data/local/tmp/signalmap-role-c-{os.getpid()}.xml"
        try:
            self.shell("uiautomator", "dump", "--compressed", temporary, timeout=15)
            root = ElementTree.fromstring(self.shell("cat", temporary))
        finally:
            self.shell("rm", "-f", temporary, optional=True)
        for node in root.iter("node"):
            if node.attrib.get("package") == PACKAGE and node.attrib.get("text") == "Start walk":
                coords = re.fullmatch(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", node.attrib.get("bounds", ""))
                if coords:
                    x1, y1, x2, y2 = map(int, coords.groups())
                    self.shell("input", "tap", str((x1 + x2)//2), str((y1 + y2)//2))
                    return
        raise AdbError("Start walk was not visible. Unlock the device and open the Survey tab.")

    def capture(self, seconds, start_walk=False, airplane_cycle=False):
        mark = self.shell("date", "'+%m-%d %H:%M:%S.000'")
        if not re.fullmatch(r"\d\d-\d\d \d\d:\d\d:\d\d\.000", mark):
            raise AdbError("Could not establish a logcat start time from the device clock.")
        # Keep the capture limited to this tag and window without clearing device logs.
        pre = self.active_data_sim()
        initial = self.settings("airplane_mode_on") if airplane_cycle else None
        if airplane_cycle and initial != "0":
            raise AdbError("Start an airplane cycle with airplane mode off.")
        if start_walk:
            self.start_walk()
        on_after = seconds / 3
        off_after = 2 * seconds / 3
        if airplane_cycle:
            try:
                time.sleep(on_after)
                self.shell("cmd", "connectivity", "airplane-mode", "enable")
                time.sleep(off_after - on_after)
            finally:
                self.shell("cmd", "connectivity", "airplane-mode", "disable")
            time.sleep(seconds - off_after)
        else:
            time.sleep(seconds)
        post = self.active_data_sim()
        captured = self.run("logcat", "-d", "-v", "brief", "-T", mark, "SampleSink:D", "*:S", timeout=30)
        data = parse_logcat(captured)
        data["active_data_before"] = pre
        data["active_data_after"] = post
        data["source"] = "ADB SampleSink capture"
        return data


def data_switch(data):
    before, after = data.get("active_data_before"), data.get("active_data_after")
    if before is None or after is None:
        return check("pending", "Android did not expose both active data SIM observations.")
    return observed(before != after, f"Active data subscription changed from {before} to {after}.",
                    f"Active data subscription was {before} at both capture boundaries.")
