import runpy
import sys
import unittest
from pathlib import Path
from unittest.mock import Mock, patch

sys.path.insert(0, str(Path(__file__).parent))
browser = runpy.run_path(str(Path(__file__).with_name("coach-browser.py")))


class CoachBrowserTest(unittest.TestCase):
    def setUp(self):
        self.run = browser["Exercise"](True)
        self.usage = dict(requests=3, successCount=3, failedCount=0, simulatedRequests=0,
                          unknownCostRequests=0, unknownUsageRequests=0, estimatedCostUsd=0.001)
        self.done = "PASS Coach single send, saved evidence, peer isolation and revoked source"

    def test_requires_completed_browser_and_answer_verdict(self):
        self.assertRaises(RuntimeError, self.run.verify, self.usage)
        self.run.observe(self.done)
        self.assertRaises(RuntimeError, self.run.verify, self.usage)
        self.run.observe("PASS Coach answer REVIEW")
        self.run.verify(self.usage)
        self.assertEqual("REVIEW", self.run.answer)

    def test_rejects_unreconciled_or_simulated_usage(self):
        self.run.observe(self.done)
        self.run.observe("PASS Coach answer MATCH")
        self.run.verify(self.usage)
        for field, value in dict(requests=4, successCount=2, failedCount=1, simulatedRequests=3,
                                 unknownCostRequests=1, unknownUsageRequests=1, estimatedCostUsd=0.11).items():
            with self.subTest(field=field):
                self.assertRaises(RuntimeError, self.run.verify, dict(self.usage, **{field:value}))
        self.assertRaises(RuntimeError, self.run.verify, None)

    def test_rejected_evidence_cannot_pass_even_with_three_paid_successes(self):
        self.run.observe("FAIL Coach AI_EVIDENCE_INVALID")
        self.assertEqual("AI_EVIDENCE_INVALID",self.run.answer)
        self.assertRaises(RuntimeError,self.run.verify,self.usage)

    def test_prices_follow_the_provider_selected_by_compose(self):
        for live, model in [(True, "gpt-4.1-mini"), (False, "test-text-v1")]:
            run = browser["Exercise"](live)
            send = Mock()
            run.configure(send, Mock(), "http://localhost", "fixture")
            self.assertEqual([model, "text-embedding-3-small"],
                             [call.args[2]["model"] for call in send.call_args_list])
            self.assertEqual(3, run.quota["maxRequests"])
            self.assertEqual(60000, run.quota["maxTokens"])
            self.assertEqual(0.10, run.quota["spendUsd"])

    def test_non_interactive_and_unconfirmed_runs_never_start(self):
        for interactive in (False, True):
            with patch.object(sys, "argv", ["coach-browser.py","--live"]), \
                 patch.object(sys.stdin, "isatty", return_value=interactive), \
                 patch.object(sys.stderr, "isatty", return_value=interactive), \
                 patch("builtins.input", return_value="no"), patch("getpass.getpass") as key, \
                 patch("subprocess.run") as invoke, patch("builtins.print"):
                self.assertRaises(SystemExit, browser["main"])
                key.assert_not_called()
                invoke.assert_not_called()

    def test_quality_requires_all_turns_and_only_simulated_usage(self):
        exercise = browser["Exercise"]
        self.assertRaises(ValueError, exercise, True, True)
        run = exercise(False, True)
        usage = dict(self.usage, requests=61, successCount=61, simulatedRequests=61)
        for turn in range(1, 31):
            run.observe(f"PASS Coach case {turn}")
        self.assertRaises(RuntimeError, run.verify, usage)
        run.observe("PASS Coach quality complete")
        run.verify(usage)
        self.assertRaises(RuntimeError, run.verify, dict(usage, simulatedRequests=60))
        run.observe("PASS Coach case 30")
        self.assertRaises(RuntimeError, run.verify, usage)
        self.assertEqual(3, exercise(True).quota["maxRequests"])

    def test_labelled_answer_preserves_review_and_only_safe_flags(self):
        self.run.observe("PASS Coach answer REVIEW")
        self.run.observe('Coach checks {"correction":true,"format":false,"explanation":true,"reply":"private"}')
        self.assertEqual(dict(correction=True, format=False, explanation=True), self.run.checks)
        self.assertEqual("REVIEW", self.run.answer)
