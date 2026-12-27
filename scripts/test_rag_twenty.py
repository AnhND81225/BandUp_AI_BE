import unittest
from pathlib import Path
import sys
from unittest.mock import patch
import runpy

sys.path.insert(0, str(Path(__file__).resolve().parent))
import rag_twenty as suite


class TwentyCases(unittest.TestCase):
    def setUp(self):
        self.drafts = suite.drafts(list("abcde"), "reviewer")
        self.ids = list(range(20))
        self.rows = []
        for i in self.ids:
            for variant in ("baseline", "hybrid"):
                row = dict(caseId=i, variant=variant, embeddingProvider="SIMULATED",
                           answerable=i < 16, noContext=i >= 16, Recall5=1 if i < 16 else None, MRR=1)
                if i < 16 and variant == "hybrid":
                    row.update(provider="SIMULATED", version="rag-v2", claims=1, correct=1,
                               pairs=1, missing=0, citationStatuses=["SUPPORTED"])
                self.rows.append(row)
        self.summary = dict(cases=20, embeddingProvider="SIMULATED", Recall5=1,
                            Precision5=.2, MRR=1, Ndcg10=1, Faithfulness=1, CitationAccuracy=1,
                            abstentionRecall=1, FaithfulnessSamples=16, CitationAccuracySamples=16,
                            searchMsP95=10, pending=4)

    def result(self):
        return suite.report(self.ids, self.drafts, self.rows, self.summary, False)

    def test_fixed_distribution_and_budget(self):
        self.assertEqual(20, len({x["label"]["queryText"] for x in self.drafts}))
        self.assertEqual(5, len({x["purpose"] for x in self.drafts}))
        self.assertEqual(4, sum(not x["label"]["goldChunks"] for x in self.drafts))
        self.assertEqual(suite.CALLS, 5 + len(self.drafts) + 2 * len(suite.QUESTIONS))
        self.assertEqual(20, self.result()["passed"])

    def test_missing_row_and_mixed_provider(self):
        self.rows[1]["provider"] = "OPENAI"
        self.assertRaises(RuntimeError, self.result)
        self.rows[1]["provider"] = "SIMULATED"
        self.rows.pop()
        self.assertRaises(RuntimeError, self.result)

    def test_wrong_quote_and_failed_abstention(self):
        self.rows[1].update(correct=0, citationStatuses=["QUOTE_MISMATCH"])
        self.rows[-2]["noContext"] = False
        self.assertEqual(18, self.result()["passed"])
        self.rows[1]["citationStatuses"] = ["private raw quote"]
        self.assertRaises(RuntimeError, self.result)

    def test_ledger_limits(self):
        usage = dict(requests=57, failedCount=0, unknownUsageRequests=0, simulatedRequests=0, estimatedCostUsd=.009, unknownCostRequests=0)
        suite.verify_usage(usage, True, 16)
        suite.verify_usage(usage | dict(requests=55), True, 15)
        for change in (dict(requests=58), dict(estimatedCostUsd=.101), dict(estimatedCostUsd=None),
                       dict(unknownCostRequests=1), dict(simulatedRequests=1)):
            self.assertRaises(RuntimeError, suite.verify_usage, usage | change, True, 16)

    def test_no_paid_execution_without_private_terminal(self):
        with patch.object(sys, "argv", ["rag-pilot.py", "--live-20"]), \
                patch.object(sys.stdin, "isatty", return_value=False), \
                patch("getpass.getpass") as password, self.assertRaises(SystemExit):
            runpy.run_path(str(Path(__file__).with_name("rag-pilot.py")), run_name="__main__")
        password.assert_not_called()

    def test_single_case_confirmation_cannot_unlock_twenty(self):
        with patch.object(sys, "argv", ["rag-pilot.py", "--live-20"]), \
                patch.object(sys.stdin, "isatty", return_value=True), \
                patch.object(sys.stderr, "isatty", return_value=True), \
                patch("builtins.print") as output, \
                patch("builtins.input", return_value="RUN 4 PAID CALLS") as confirm, \
                patch("getpass.getpass") as password:
            runpy.run_path(str(Path(__file__).with_name("rag-pilot.py")), run_name="__main__")
        password.assert_not_called()
        self.assertIn("RUN 57 PAID CALLS", confirm.call_args.args[0])
        self.assertIn("USD 0.1", str(output.call_args_list))

    def test_live_report_rejects_simulation_and_missing_results(self):
        self.assertRaises(RuntimeError, suite.report, self.ids, self.drafts, self.rows, self.summary, True)
        self.summary["embeddingProvider"] = "OPENAI"
        for r in self.rows:
            r["embeddingProvider"] = "OPENAI"
            if "provider" in r:
                r["provider"] = "OPENAI"
        result = suite.report(self.ids, self.drafts, self.rows, self.summary, True)
        self.assertEqual(20, result["passed"])
        self.rows[1].pop("citationStatuses")
        self.assertRaises(RuntimeError, suite.report, self.ids, self.drafts, self.rows, self.summary, True)

    def test_no_context_is_a_miss_for_a_positive_case(self):
        self.rows[1] = dict(caseId=0, variant="hybrid", embeddingProvider="SIMULATED",
                            answerable=True, noContext=True, Recall5=0, MRR=0)
        self.summary["FaithfulnessSamples"] = 15
        self.assertEqual(19, self.result()["passed"])
