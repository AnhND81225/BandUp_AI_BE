"""Report contract checks without Docker, external traffic or a running application."""
import json
import runpy
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

suite = runpy.run_path(str(Path(__file__).with_name("coach-v5.py")))


class CampaignTest(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.out = Path(folder.name)
        (self.out / 'baseline').mkdir()
        self.checks = {method: [True] for names in suite["CONTROLS"].values() for method in names}
        self.receipt = dict(status="PASS", stage="complete", provider="SIMULATED", turns=30,
                            ledger=dict(requests=58, successCount=58, simulatedRequests=58,
                                        unknownUsageRequests=0, unknownCostRequests=0))
        self.turns = [dict(turn=n, workflow="PASS", elapsedMs=n, providerMode=(
            "POLICY" if n in (21, 23, 24) else "SIMULATED")) for n in range(1, 31)]
        self.ui = {}
        for n in range(1, 11):
            group = f"C{n:02}"
            rows = []
            for i in range(1, 6):
                key = f"{group}.{i}"
                rows.append(dict(id=key, elapsedMs=i, errors=[], thread=dict(
                    id=group, messages=[dict(providerMode="SIMULATED")])))
                self.ui[key] = "PASS"
            (self.out / (group + ".json")).write_text(json.dumps(rows))

    def evaluate(self, expected, extended=False):
        (self.out / 'baseline/receipt.json').write_text(json.dumps(self.receipt))
        (self.out / 'baseline/turns.json').write_text(json.dumps(dict(provider="SIMULATED", results=self.turns)))
        (self.out / 'browser.json').write_text(json.dumps(self.ui))
        with patch("builtins.print"):
            self.assertEqual(expected, suite["report"](self.out, {"java": True}, self.checks, extended))
        data = json.loads((self.out / "report.json").read_text())
        self.assertEqual(len({r["id"] for r in data["cases"]}), 200 if extended else 100)
        self.assertEqual(len((self.out / "cases.csv").read_text().splitlines()), 201 if extended else 101)
        return data

    def test_quantity_evidence_is_independent_and_required(self):
        self.assertEqual(self.evaluate(False, True)["groups"]["Q"], {"BLOCKED": 100})
        for i in range(1, 21):
            for probe in suite["PROBES"]:
                self.checks[f"{probe}(String)[{i}]"] = [True]
        self.assertEqual(self.evaluate(True, True)["counts"], {"PASS": 200})
        self.checks["missingFigure(String)[1]"] = [True, True]
        self.assertEqual(self.evaluate(False, True)["counts"], {"PASS": 199, "FAIL": 1})

    def test_full_matrix(self):
        data = self.evaluate(True)
        self.assertEqual(data["counts"], {"PASS": 100})
        self.assertEqual(data["groups"]["B"]["p95Ms"], 29)

    def test_failure_blocks_only_dependent_turns(self):
        del self.ui["C02.3"]
        self.checks.pop("timedExam")
        data = self.evaluate(False)
        self.assertEqual(data["counts"], {"FAIL": 1, "BLOCKED": 3, "PASS": 96})
        self.assertEqual(data["groups"]["C03"]["PASS"], 5)

    def test_incomplete_accounting_is_not_pass(self):
        self.receipt["ledger"]["unknownUsageRequests"] = 1
        self.assertFalse(self.evaluate(False)["baselineAccounting"])

    def test_duplicate_turn_cannot_cover_missing_one(self):
        self.turns[-1] = self.turns[0]
        self.assertEqual(self.evaluate(False)["counts"]["BLOCKED"], 1)

    def test_paid_option_is_rejected_before_setup(self):
        with patch("sys.argv", ["coach-v5.py", "--live"]), self.assertRaises(SystemExit):
            suite["main"]()
