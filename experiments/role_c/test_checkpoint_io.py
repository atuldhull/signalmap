from copy import deepcopy
import json
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest

from checkpoint_io import audit_live, write_bundle
from evidence import ROOT, dashboard, read_json


class HandoffTests(unittest.TestCase):
    def test_live_same_device_and_missing_nr_lte(self):
        jio = {"operator": "Jio", "mode": "5G SA", "dbm": -90, "note": "5G SS-RSRP"}
        airtel = {"operator": "Airtel", "mode": "5G NSA", "dbm": -97, "note": "NR not reported · showing LTE"}
        status, report = audit_live({"devices": [{"cells": [jio, airtel]}]})
        self.assertEqual(status["status"], "pass")
        self.assertEqual(report["airtel_nsa_lte_fallback_rows"], 1)
        status, _ = audit_live({"devices": [{"cells": [jio]}, {"cells": [airtel]}]})
        self.assertEqual(status["status"], "pending")
        status, _ = audit_live({"devices": [{"cells": [jio, dict(airtel, dbm=2147483647)]}]})
        self.assertEqual(status["status"], "fail")

    def setUp(self):
        self.temporary = TemporaryDirectory()
        self.addCleanup(self.temporary.cleanup)
        self.folder = Path(self.temporary.name)
        fixtures = ROOT / "contracts/fixtures"
        left = read_json(fixtures / "session_demo.json")
        right = deepcopy(left)
        right["session"]["session_id"] = "synthetic-Airtel"
        for row in right["cell"]:
            row["operator"] = "Airtel"
        base = read_json(fixtures / "result_cell_jio.json")
        jio = dict(base, metric="nr_ss_rsrp", session_ids=[left["session"]["session_id"]])
        airtel = dict(base, target="cell:Airtel", run_id="synthetic-2", metric="nr_ss_rsrp",
                      session_ids=[right["session"]["session_id"]])
        self.session_paths = [self.write("jio.json", left), self.write("airtel.json", right)]
        self.results = [self.write("jio-map.json", jio), self.write("airtel-map.json", airtel)]
        self.plan = fixtures / left["floor"]["image"]

    def write(self, name, data):
        path = self.folder / name
        path.write_text(json.dumps(data), encoding="utf-8")
        return path

    def test_builds_index_for_both_operators_and_refuses_overwrite(self):
        target = self.folder / "output"
        write_bundle(target, self.session_paths, self.plan, self.results)
        self.assertEqual({x["target"] for x in dashboard(target)}, {"cell:Jio", "cell:Airtel"})
        self.assertTrue((target / self.plan.name).is_file())
        with self.assertRaisesRegex(ValueError, "new data directory"):
            write_bundle(target, self.session_paths, self.plan, self.results)

    def test_rejects_cross_metric_and_unrelated_results(self):
        output = self.folder / "output"
        data = read_json(self.results[1])
        self.write("airtel-map.json", dict(data, metric="lte_rsrp"))
        with self.assertRaisesRegex(ValueError, "same LTE RSRP or NR SS-RSRP"):
            write_bundle(output, self.session_paths, self.plan, self.results)
        self.write("airtel-map.json", dict(data, session_ids=["unrelated"]))
        with self.assertRaisesRegex(ValueError, "matching session"):
            write_bundle(output, self.session_paths, self.plan, self.results)
        self.assertFalse(output.exists())
