import copy
import json
from pathlib import Path
from tempfile import TemporaryDirectory
from types import SimpleNamespace
import unittest
from unittest.mock import patch
from xml.etree import ElementTree
from zipfile import ZipFile

from device import AdbError, Phone, data_switch
from evidence import ROOT, audit, compare_offsets, compare_reference, compare_walks, dashboard, parse_logcat, read_json
from reporting import package, write_demo
from role_c import checkpoint


FIXTURES = ROOT / "contracts/fixtures"


def sample_session(operator=None):
    data = read_json(FIXTURES / "session_demo.json")
    if operator is not None:
        data["cell"] = [row for row in data["cell"] if row["operator"] == operator]
        data["session"]["targets"] = [
            target for target in data["session"]["targets"] if target.get("operator") == operator
        ]
    return data


def serialize(row):
    def android(key):
        head, *tail = key.split("_")
        return head + "".join(s.title() for s in tail)
    def value(v):
        if v is None:
            return "null"
        if type(v) is bool:
            return str(v).lower()
        if isinstance(v, list):
            return "[" + ", ".join(v) + "]"
        return str(v)
    return ", ".join(f"{android(k)}={value(v)}" for k, v in row.items())


class EvidenceTests(unittest.TestCase):
    def test_role_c_fixture(self):
        report = audit(sample_session(), expected_sims=2, expected_operators=["Jio", "Airtel"])
        for name in ("sample_format", "rsrp_variation", "sim_streams", "operator_labels", "band_channel_pci"):
            self.assertEqual(report["checks"][name]["status"], "pass", name)
        self.assertEqual(report["checks"]["service_recovery"]["status"], "pending")
        self.assertEqual(audit(sample_session("Jio"), expected_sims=2)["checks"]["sim_streams"]["status"], "pending")

    def test_logcat_allowlist_and_crlf(self):
        row = sample_session()["cell"][0]
        row["flags"] = ["SUSPECT_CONSTANT", "OUT_OF_RANGE"]
        logcat = f"D/SampleSink: CellSample({serialize(row)}, imei=99)\r\n"
        logcat += "D/SampleSink: ServiceSample(tMs=5, subId=1, state=POWER_OFF)\r\n"
        data = parse_logcat(logcat)
        self.assertEqual(data["cell"], [row])
        self.assertEqual(data["service"][0]["state"], "POWER_OFF")
        self.assertNotIn("imei", json.dumps(data))

    def test_bad_values_and_duplicate(self):
        data = sample_session()
        data["cell"].append(copy.deepcopy(data["cell"][0]))
        data["cell"][0]["rsrp"] = 2147483647
        data["cell"][0]["nr_reported"] = False
        result = audit(data)["checks"]["sample_format"]
        self.assertEqual(result["status"], "fail")
        self.assertTrue(any("sentinel" in msg for msg in result["detail"]))
        self.assertTrue(any("repeated modem" in msg for msg in result["detail"]))
        self.assertTrue(any("nr_reported=false" in msg for msg in result["detail"]))

    def test_dual_sim_nsa_and_service_recovery(self):
        data = sample_session()
        sub_ids = sorted({row["sub_id"] for row in data["cell"]})
        self.assertEqual(len(sub_ids), 2)
        data["service"] = [
            {"t_ms": t, "sub_id": sub_id, "state": state}
            for sub_id in sub_ids
            for t, state in ((25000, "POWER_OFF"), (35000, "IN_SERVICE"))
        ]
        result = audit(data, 2, ("Jio", "Airtel"))
        for name in ("sample_format", "sim_streams", "nsa_missing_nr", "service_recovery"):
            self.assertEqual(result["checks"][name]["status"], "pass", name)

    def test_dashboard_position_matching(self):
        results = dashboard(FIXTURES)
        self.assertCountEqual([result["target"] for result in results], ["cell:Jio", "cell:Airtel"])
        for result in results:
            with self.subTest(target=result["target"]):
                self.assertGreater(result["joinable_points"], 0)
                self.assertEqual(result["session_ids"], ["fixture-0001"])
                self.assertTrue(result["floor_image"] and result["grid"])

    def test_dashboard_rejects_files_outside_input_directory(self):
        with TemporaryDirectory() as folder:
            path = Path(folder)
            (path / "index.json").write_text('{"sessions":["../other.json"],"results":[]}', encoding="utf-8")
            with self.assertRaises(ValueError):
                dashboard(path)

    def test_compare_routes_times_and_marked_demo(self):
        jio = sample_session("Jio")
        airtel = sample_session("Airtel")
        airtel["session"]["session_id"] = "synthetic-airtel"
        result = compare_walks(jio, airtel, 3)
        self.assertTrue(all(check["status"] == "pass" for check in result["checks"].values()))
        with TemporaryDirectory() as folder:
            out = Path(folder)
            summaries = write_demo(out, jio, airtel, result, [], fixture=True)
            self.assertEqual(summaries[1]["nsa_nr_missing_rows"], len(airtel["cell"]))
            self.assertIn("FIXTURE ILLUSTRATION", (out / "corridor.svg").read_text(encoding="utf-8"))
            ElementTree.parse(out / "corridor.svg")
            self.assertIn("Dashboard results are pending.", (out / "slide.md").read_text(encoding="utf-8"))
        airtel["session"]["started_utc"] = "2026-12-09T04:00:00Z"
        self.assertEqual(compare_walks(jio, airtel, 3)["checks"]["overlap"]["status"], "pending")

    def test_device_offset_requires_three_matches_and_same_band(self):
        base = sample_session()
        first, second = copy.deepcopy(base), copy.deepcopy(base)
        row = base["cell"][0]
        for data, dbm in ((first, -90), (second, -85)):
            data["cell"] = []
            data["anchors"] = []
            for index, x in enumerate((2, 10, 18)):
                t = index * 150_000
                data["anchors"].extend([
                    {"t_ms": t, "kind": "dwell_start", "x_m": x, "y_m": 4},
                    {"t_ms": t+120_000, "kind": "dwell_end", "x_m": x, "y_m": 4},
                ])
                data["cell"].extend([dict(row, t_ms=t+dt, ss_rsrp=dbm) for dt in (0, 50000, 115000)])
        spots, result = compare_offsets(first, second, "Jio", "ss_rsrp", 1)
        self.assertEqual(result["status"], "pass")
        self.assertEqual([s["offsets"][0]["right_minus_left_db"] for s in spots], [5, 5, 5])
        for data in (first, second):
            for anchor in data["anchors"]:
                anchor["kind"] = "tap"
        self.assertEqual(compare_offsets(first, second, "Jio", "ss_rsrp", 1)[1]["status"], "pass")
        for reading in second["cell"]:
            reading["band"] = "n28"
        self.assertEqual(compare_offsets(first, second, "Jio", "ss_rsrp", 1)[1]["status"], "pending")
        second["session"]["floor_id"] = "other"
        self.assertEqual(compare_offsets(first, second, "Jio", "ss_rsrp", 1)[1]["status"], "pending")

    def test_reference_comparison(self):
        with TemporaryDirectory() as folder:
            source = Path(folder) / "reference.csv"
            source.write_text("t_ms,operator,rat,metric,value_dbm\n0,Jio,NR,ss_rsrp,-94\n0,Vi,NR,ss_rsrp,-80\n",
                              encoding="utf-8")
            matched, unmatched = compare_reference(sample_session(), source, 2000)
        self.assertEqual(unmatched, 1)
        self.assertEqual(matched[0]["signalmap_minus_reference_db"], 6)

    def test_package_hashes_and_original_names(self):
        with TemporaryDirectory() as folder:
            path = Path(folder)
            (path / "proof.txt").write_text("proof", encoding="utf-8")
            entries = package(path / "demo.zip", [path / "proof.txt"])
            with ZipFile(path / "demo.zip") as bundle:
                self.assertEqual(json.loads(bundle.read("manifest.json")), entries)
                self.assertEqual(bundle.read("proof.txt"), b"proof")
            self.assertEqual(len(entries[0]["sha256"]), 64)


    def test_fixture_reports_cannot_complete_checkpoint(self):
        with TemporaryDirectory() as folder:
            proof = Path(folder) / "fixture.json"
            proof.write_text(json.dumps({"fixture": True, "checks": {
                name: {"status": "pass"} for name in ("rsrp_variation", "sim_streams", "dashboard_render")
            }}), encoding="utf-8")
            def mock_git(*args):
                return SimpleNamespace(returncode=0, stdout="ritikakulkarni06-art\n" if args[0] == "branch" else "")
            with patch("role_c.git", side_effect=mock_git):
                result = checkpoint(SimpleNamespace(phase="v1", evidence=[proof], build=False))
        self.assertEqual(result["checks"]["phase_evidence"]["status"], "pending")
        self.assertEqual(result["checks"]["team_checkpoint"]["status"], "pending")


class AdbTests(unittest.TestCase):
    def test_capture_restores_airplane_mode_if_enabling_fails(self):
        device = Phone.__new__(Phone)
        calls = []
        def fake_shell(*args, **kwargs):
            calls.append(args)
            if args[0] == "date":
                return "12-08 16:00:00.000"
            if "enable" in args:
                raise AdbError("device rejected command")
            return ""
        device.shell = fake_shell
        device.settings = lambda _: "0"
        device.active_data_sim = lambda: 1
        with patch("device.time.sleep"):
            with self.assertRaises(AdbError):
                device.capture(30, airplane_cycle=True)
        self.assertEqual(calls[-1], ("cmd", "connectivity", "airplane-mode", "disable"))

    def test_active_data_change_requires_both_ids(self):
        self.assertEqual(data_switch({"active_data_before": 1, "active_data_after": 2})["status"], "pass")
        self.assertEqual(data_switch({"active_data_before": 1, "active_data_after": None})["status"], "pending")


if __name__ == "__main__":
    unittest.main()
