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

    def test_index_error_is_bounded_and_distinct_from_coach_reply(self):
        for code in ("AI_EMBEDDING_TIMEOUT", "AI_EMBEDDING_DNS", "AI_EMBEDDING_TLS",
                     "AI_EMBEDDING_CONNECT", "AI_EMBEDDING_IO_UNKNOWN", "RAG_EMBEDDING_SERVICE_TIMEOUT",
                     "AI_CALL_OUTCOME_UNKNOWN", "INDEX_WAIT_EXPIRED"):
            self.run.indexing("index-embedding", code)
            self.assertEqual(code, self.run.index_error)
        self.run.indexing("index-embedding", "private provider output")
        self.assertEqual("OTHER", self.run.index_error)
        self.assertIsNone(self.run.answer)
        self.assertRaises(ValueError, self.run.indexing, "private stage")

    def test_failed_synthetic_index_does_not_publish_or_replay(self):
        m5 = runpy.run_path(str(Path(__file__).with_name("m5-smoke.py")))
        request = Mock()
        expect = Mock(side_effect=[{"id":"doc", "versionId":"version"}, {}, {}, {"id":"job"},
            [{"id":"other","state":"COMPLETED"}, {"id":"job","state":"FAILED","error_code":"AI_EMBEDDING_TIMEOUT"}]])
        with self.assertRaisesRegex(RuntimeError, "Synthetic ingestion stopped"):
            m5["publish_fixture"](request, expect, "gateway", "author", "reviewer", "publisher",
                                  {"id":"source"}, "reviewer-id", "writing", "Agreement", "goal",
                                  "example", index_observer=self.run.indexing)
        self.assertEqual((self.run.stage, self.run.index_error), ("index-embedding", "AI_EMBEDDING_TIMEOUT"))
        self.assertEqual(request.call_count, 5)
        self.assertEqual(sum(c.args[1].endswith("/index") for c in request.call_args_list), 1)
        self.assertFalse(any(c.args[1].endswith("/publish") for c in request.call_args_list))

    def publish(self, request, replies):
        module = runpy.run_path(str(Path(__file__).with_name("m5-smoke.py")))
        expect = Mock(side_effect=[{"id":"doc", "versionId":"version"}, {}, {}, {"id":"job"}, *replies])
        return module["publish_fixture"](request, expect, "gateway", "author", "reviewer", "publisher",
                                         {"id":"source"}, "reviewer-id", "writing", "Agreement", "goal",
                                         "example", index_observer=self.run.indexing)

    def test_index_wait_expires(self):
        request = Mock()
        with patch("time.sleep"), self.assertRaisesRegex(RuntimeError, "timed out"):
            self.publish(request, [[{"id":"job","state":"RUNNING"}]] * 90)
        self.assertEqual(self.run.index_error, "INDEX_WAIT_EXPIRED")
        self.assertEqual(request.call_count, 94)
        self.assertFalse(any(c.args[1].endswith("/publish") for c in request.call_args_list))

    def test_login_after_publication(self):
        request = Mock()
        with patch("builtins.print"):
            self.publish(request, [[{"id":"job","state":"COMPLETED"}], {}])
        with patch("subprocess.Popen", side_effect=OSError()) as launch, self.assertRaises(OSError):
            self.run.start_browser(["synthetic-login"])
        launch.assert_called_once()
        self.assertEqual(self.run.stage, "browser-login")
        for suffix in ("/index", "/publish"):
            self.assertEqual(sum(c.args[1].endswith(suffix) for c in request.call_args_list), 1)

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
        run = exercise(False, True)
        usage = dict(self.usage, requests=58, successCount=58, simulatedRequests=58)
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

    def test_live_30_is_bounded_and_requires_full_receipt(self):
        run = browser["Exercise"](True, True)
        self.assertEqual((58,200000,0.10),tuple(run.quota[k] for k in ("maxRequests","maxTokens","spendUsd")))
        usage = dict(self.usage,requests=58,successCount=58)
        run.observe("PASS Coach answer REVIEW")
        for turn in range(1,31):
            run.observe(f"PASS Coach case {turn}")
        self.assertRaises(RuntimeError,run.verify,usage)
        run.observe("PASS Coach quality complete")
        run.verify(usage)
        for change in [dict(simulatedRequests=1),dict(estimatedCostUsd=0.11),dict(requests=60)]:
            self.assertRaises(RuntimeError,run.verify,dict(usage,**change))

    def test_three_call_confirmation_cannot_start_live_30(self):
        with patch.object(sys, "argv", ["coach-browser.py","--live-30"]), \
             patch.object(sys.stdin, "isatty", return_value=True), \
             patch.object(sys.stderr, "isatty", return_value=True), \
             patch("builtins.input", return_value="RUN 3 PAID CALLS"), patch("getpass.getpass") as key, \
             patch("subprocess.run") as invoke, patch("builtins.print"):
            self.assertRaises(SystemExit, browser["main"])
            key.assert_not_called()
            invoke.assert_not_called()

    def test_review_records_failed_turn_without_counting_it(self):
        run = browser["Exercise"](True, True)
        run.observe("FAIL Coach AI_OUTPUT_INVALID")
        self.assertEqual(("reply-1", "AI_OUTPUT_INVALID", []), (run.stage, run.answer, run.cases))
        run = browser["Exercise"](True, True)
        run.observe("PASS Coach case 1 1300ms")
        run.observe("FAIL Coach RAG_CITATION_INVALID")
        run.observe("FAIL Coach private provider text")
        self.assertEqual(("reply-2", "RAG_CITATION_INVALID", [1]), (run.stage, run.answer, run.cases))

    def test_turn_eleven_reports_exact_failure(self):
        run = browser["Exercise"](False, True)
        for turn in range(1, 11):
            run.observe(f"PASS Coach case {turn} 1ms")
        run.observe("FAIL Coach COACH_CITATION_QUOTE_MISMATCH")
        self.assertEqual(("reply-11", "COACH_CITATION_QUOTE_MISMATCH", 10),
                         (run.stage, run.answer, len(run.cases)))

    def test_turn_seven_keeps_only_bounded_review_code(self):
        for code in ("COACH_STRUCTURE_INVALID", "COACH_REPLY_EMPTY", "COACH_REPLY_TOO_LONG",
                     "COACH_LANGUAGE_MISMATCH", "COACH_REFERENCE_MISMATCH", "COACH_AGREEMENT_INCONSISTENT", "COACH_AGREEMENT_UNVERIFIED", "COACH_EDIT_SCOPE_INVALID", "COACH_CITATIONS_MISSING",
                     "COACH_CITATION_NULL",
                     "COACH_EVIDENCE_ID_MISSING",
                     "COACH_EVIDENCE_ID_UNKNOWN",
                     "COACH_REWRITE_FORMAT_INVALID",
                     "COACH_CITATION_SOURCE_UNKNOWN",
                     "COACH_CITATION_SOURCE_MISSING",
                     "COACH_CITATION_CHUNK_UNKNOWN",
                     "COACH_CITATION_VERSION_MISMATCH",
                     "COACH_CITATION_QUOTE_EMPTY",
                     "COACH_CITATION_QUOTE_MISMATCH",
                     "COACH_CITATION_SOURCE_REJECTED",
                     "COACH_CITATIONS_EXCESS", "COACH_REFUSAL_SCOPE_INVALID"):
            run = browser["Exercise"](True, True)
            for turn in range(1, 7):
                run.observe(f"PASS Coach case {turn} 800ms")
            run.observe("FAIL Coach " + code)
            run.observe("FAIL Coach " + code + " private text")
            self.assertEqual(("reply-7", code, 6), (run.stage, run.answer, len(run.cases)))

    def test_playwright_turn_21_diagnostics_are_bounded(self):
        for code in ("PW_RATE_LIMIT", "PW_PROVIDER_UNAVAILABLE", "PW_JOB_FAILED", "PW_JOB_CANCELLED",
                        "PW_JOB_PENDING", "PW_UI_TIMEOUT", "PW_STATUS_READ",
                        "COACH_PROVIDER_TIMEOUT", "COACH_PROVIDER_IO_UNKNOWN",
                        "PW_CITATIONS","PW_CONTEXT","PW_HISTORY","PW_LANGUAGE","PW_PROOF",
                     "PW_PROVIDER","PW_RECORD","PW_REFUSAL","PW_RELOAD","PW_RENDER",
                     "PW_RESPONSE_KIND","PW_SCREENSHOT","PW_SUBMIT", "PW_SUBMIT_HTTP", "PW_SUBMIT_SERVER",
                        "PW_SUBMIT_401", "PW_SUBMIT_403", "PW_SUBMIT_409", "PW_SUBMIT_422", "PW_SUBMIT_429","PW_WAIT"):
            run = browser["Exercise"](False, True)
            for turn in range(1,21):
                run.observe(f"PASS Coach case {turn} 95ms")
            run.observe("FAIL Coach "+code)
            run.observe("FAIL Coach PW_UNKNOWN private content")
            self.assertEqual(("reply-21",code,20),(run.stage,run.answer,len(run.cases)))

    def test_extended_budget_and_order(self):
        run = browser["Exercise"](True, True, True)
        self.assertEqual((166, 500000, 0.20), tuple(run.quota[k] for k in ("maxRequests", "maxTokens", "spendUsd")))
        run.publish_topic = Mock(return_value={})
        self.assertRaises(RuntimeError, run.next_topic, "READY topic 1")
        run.publish_topic.assert_not_called()
        run.cases = list(range(1, 31))
        for n in range(1, 11):
            run.next_topic(f"READY topic {n}")
            self.assertRaises(RuntimeError, run.next_topic, f"READY topic {n}")
            for _ in range(5):
                run.observe(f"PASS Coach case {len(run.cases)+1} 1ms")
        run.observe("PASS Coach answer MATCH")
        run.observe("PASS Coach quality complete")
        ledger = dict(self.usage, requests=166, successCount=166)
        run.verify(ledger)
        self.assertRaises(RuntimeError, run.verify, dict(ledger, unknownUsageRequests=1))
        self.assertRaises(RuntimeError, run.verify, dict(ledger, estimatedCostUsd=0.21))
        self.assertRaises(RuntimeError, run.verify, dict(ledger, simulatedRequests=1))
        self.assertRaises(RuntimeError, run.next_topic, "READY topic 11")

    def test_extended_receipt_pages(self):
        run = browser["Exercise"](False, True, True)
        rows = [{"call_id":f"00000000-0000-4000-8000-{i:012d}"} for i in reversed(range(166))]
        request = Mock(side_effect=[(200,{}),(200,{}),(200,rows[:100]),(200,rows[100:])])
        run.configure(request, lambda code,result,label: result[1], "http://localhost", "fixture")
        self.assertEqual(rows, run.fetch("ai/usage/calls"))
        self.assertTrue(request.call_args.args[1].endswith("?cursor="+rows[99]["call_id"]))

    def test_old_budget_cannot_start_live_80(self):
        with patch.object(sys, "argv", ["coach-browser.py","--live-80"]), \
             patch.object(sys.stdin, "isatty", return_value=True), \
             patch.object(sys.stderr, "isatty", return_value=True), \
             patch("builtins.input", return_value="RUN 58 PAID CALLS"), patch("getpass.getpass") as key, \
             patch("subprocess.run") as invoke, patch("builtins.print"):
            self.assertRaises(SystemExit, browser["main"])
            key.assert_not_called()
            invoke.assert_not_called()

    def test_extended_dns_failure_stops_before_secret(self):
        import socket
        with patch.object(sys, "argv", ["coach-browser.py","--live-80"]), \
             patch.object(sys.stdin, "isatty", return_value=True), \
             patch.object(sys.stderr, "isatty", return_value=True), \
             patch("builtins.input", return_value="RUN 166 PAID CALLS"), \
             patch("time.sleep"), patch("socket.getaddrinfo", side_effect=socket.gaierror()), \
             patch("getpass.getpass") as key, patch("subprocess.run") as invoke, patch("builtins.print"):
            self.assertRaisesRegex(SystemExit, "DNS preflight failed", browser["main"])
            key.assert_not_called()
            invoke.assert_not_called()

    def test_dns_transient_recovery_before_index(self):
        import socket
        run = browser["Exercise"](True, True, True)
        run.index_probe = Mock(side_effect=[socket.gaierror(), False, True])
        with patch("time.sleep") as sleep:
            run.indexing("index-submit")
            run.indexing("index-status")
        self.assertEqual(3, run.index_probe.call_count)
        self.assertEqual([2, 5], [c.args[0] for c in sleep.call_args_list])

    def test_failed_container_dns_stops_before_post(self):
        run = browser["Exercise"](True, True, True)
        run.index_probe = Mock(return_value=False)
        request = Mock()
        with patch("time.sleep"), self.assertRaisesRegex(RuntimeError, "DNS preflight"):
            self.run = run
            self.publish(request, [])
        self.assertEqual("index-dns-preflight", run.stage)
        self.assertEqual(3, run.index_probe.call_count)
        self.assertFalse(any(c.args[1].endswith("/index") for c in request.call_args_list))

    def test_simulation_does_not_resolve_provider(self):
        run = browser["Exercise"](False, True, True)
        run.index_probe = Mock()
        run.indexing("index-submit")
        run.index_probe.assert_not_called()

    def test_container_dns_requires_nonempty_success(self):
        for code, output, expected in [(0,b"address",True), (0,b"",False), (1,b"error",False)]:
            with patch("subprocess.run", return_value=Mock(returncode=code, stdout=output)) as call:
                self.assertEqual(expected, browser["container_dns"](["docker","compose"], {}))
                self.assertEqual(call.call_args.args[0][-6:],
                                 ["exec","-T","ai-tutor-service","getent","hosts","api.openai.com"])
