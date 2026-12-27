import json
from pathlib import Path
import runpy
import sys
import unittest
from unittest.mock import Mock, patch
from uuid import uuid4

sys.path.insert(0, str(Path(__file__).parent))
from rag_pilot_http import PilotHttp


class RecoverPublication(unittest.TestCase):
    def setUp(self):
        sleep = patch("rag_pilot_http.time.sleep")
        sleep.start()
        self.addCleanup(sleep.stop)
        self.send = Mock()
        self.progress = {"stage": "indexing"}
        self.client = PilotHttp(self.send, "http://localhost", self.progress)
        self.doc, self.version = str(uuid4()), str(uuid4())
        self.path = f"http://localhost/api/v1/admin/content/knowledge/documents/{self.doc}/versions/{self.version}"
        self.headers = {"Idempotency-Key": str(uuid4())}
        self.ready = dict(documentId=self.doc, version_id=self.version, documentVersion=3,
                          chunkCount=1, embeddedCount=1, state="READY")
        self.active = self.ready | dict(documentVersion=4, state="ACTIVE")

    def publish(self, *responses):
        self.send.side_effect = responses
        return self.client("POST", self.path+"/publish", {"expectedVersion": 3},
                           "publisher", extra_headers=self.headers)

    def test_503_before_commit_reuses_only_the_publication_key(self):
        result = self.publish((503, None), (200, {"indexes": [self.ready]}), (200, {"state":"PUBLISHED"}))
        self.assertEqual(200, result[0])
        first, check, second = self.send.call_args_list
        self.assertEqual(first, second)
        self.assertEqual(self.headers, second.kwargs["extra_headers"])
        self.assertEqual(("GET", "http://localhost/api/v1/admin/content/rag"), check.args)
        self.assertEqual("publisher", check.kwargs["token"])
        self.assertEqual(1, self.progress["publishRetries"])

    def test_lost_ack_after_commit_never_writes_twice(self):
        result = self.publish(TimeoutError(), (200, {"indexes": [self.active]}))
        self.assertEqual(self.version, result[1]["versionId"])
        self.assertEqual(2, self.send.call_count)
        self.assertEqual(1, self.progress["confirmedPublishes"])

    def test_unconfirmed_or_changed_state_stops_without_replay(self):
        for indexes in ([], [self.ready, self.ready], [self.ready | {"documentId":str(uuid4())}],
                        [self.active | {"version_id":str(uuid4())}], [self.ready | {"documentVersion":4}],
                        [self.ready | {"embeddedCount":0}], [self.ready | {"state":"REVOKED"}]):
            self.send.reset_mock()
            self.assertEqual(503, self.publish((503,None),(200,{"indexes":indexes}))[0])
            self.assertEqual(2, self.send.call_count)

    def test_bounded_even_if_publication_never_commits(self):
        ready = 200, {"indexes":[self.ready]}
        self.assertEqual(503, self.publish((503,None),ready,(503,None),ready)[0])
        self.assertEqual(["POST","GET","POST","GET"], [c.args[0] for c in self.send.call_args_list])

    def test_no_retry_on_business_errors_or_billable_commands(self):
        for code in (401,403,409,422,429):
            self.send.reset_mock()
            self.assertEqual(code, self.publish((code,None))[0])
            self.send.assert_called_once()
        for path in (self.path+"/index", "http://localhost/api/v1/admin/content/rag/reports"):
            self.send.reset_mock(side_effect=True)
            self.send.return_value = 503,None
            self.assertEqual(503,self.client("POST",path,{}, "publisher",extra_headers=self.headers)[0])
            self.send.assert_called_once()

    def test_reads_only_retry_transient_errors(self):
        self.send.side_effect = [ConnectionResetError(), (504,None), (200,[])]
        self.assertEqual((200,[]), self.client("GET","http://localhost/api/v1/admin/content/rag"))
        self.assertEqual(2, self.progress["readRetries"])
        self.send.side_effect = [(503,None)]*3
        self.assertEqual(503,self.client("GET","http://localhost/api/v1/admin/content/rag")[0])


class StabilityRunner(unittest.TestCase):
    main = staticmethod(runpy.run_path(str(Path(__file__).with_name("rag-stability.py")))["main"])

    def test_rejects_live_arguments(self):
        with patch.object(sys,"argv",["runner","--live-20"]), patch("subprocess.run") as run:
            self.assertRaises(SystemExit,self.main)
            run.assert_not_called()

    def test_stops_after_first_failed_pilot(self):
        with patch.object(sys,"argv",["runner"]), patch("subprocess.run") as run, patch("builtins.print"):
            run.return_value = Mock(returncode=1, stdout="")
            self.assertRaises(SystemExit,self.main)
            run.assert_called_once()
            self.assertEqual("--simulate-20",run.call_args.args[0][-1])

    def test_three_complete_receipts_only(self):
        data = {"passed":20, "hybrid":dict(embeddingProvider="SIMULATED", FaithfulnessSamples=16,
                CitationAccuracySamples=16, abstentionRecall=1, pending=4)}
        with patch.object(sys,"argv",["runner"]), patch("subprocess.run") as run, patch("builtins.print"):
            run.return_value = Mock(returncode=0, stdout="PASS isolated RAG pilot "+json.dumps(data)+"\nCalls 25 estimated USD 0")
            self.main()
            self.assertEqual(3,run.call_count)

    def test_simulation_has_no_paid_overlay_or_key(self):
        pilot = runpy.run_path(str(Path(__file__).with_name("rag-pilot.py")))
        local = pilot["smoke"].isolated_stack(paid=False)
        self.assertTrue(local.PROJECT.startswith("bandup-rag-sim-"))
        self.assertEqual("/dev/null", local.COMPOSE[local.COMPOSE.index("--env-file")+1])
        self.assertFalse(any("compose.paid-check" in arg for arg in local.COMPOSE))
        self.assertNotIn("OPENAI_API_KEY", local.ENV)
        self.assertNotIn("PILOT_LIVE", local.ENV)

    def test_reuses_budget_actor_and_preserves_standard_fixture(self):
        pilot = runpy.run_path(str(Path(__file__).with_name("rag-pilot.py")))
        m5 = pilot["smoke"].load("test_prepare", "m5-smoke.py")
        request = Mock(return_value=(200, {}))
        with patch.object(m5, "budget_actor", return_value="budget") as login, \
             patch.object(m5, "publish_fixture", return_value="version"):
            args = ("author", "reviewer", "publisher", {}, "reviewer-id")
            self.assertEqual("version", m5.prepare_with_budget(request, Mock(), "gateway", "budget", *args))
            login.assert_not_called()
            self.assertEqual("version", m5.prepare(request, Mock(), "identity", "gateway", "admin", *args))
            login.assert_called_once()
            self.assertEqual(["budget"] * 6, [call.args[3] for call in request.call_args_list])

    def test_missing_or_incomplete_evidence_stops_the_runner(self):
        with patch.object(sys,"argv",["runner"]), patch("subprocess.run") as run, patch("builtins.print"):
            for output in ("Calls 25 ", "PASS isolated RAG pilot {}",
                           'PASS isolated RAG pilot {"passed":19,"hybrid":{}}\nCalls 25 simulated'):
                run.reset_mock()
                run.return_value = Mock(returncode=0, stdout=output)
                self.assertRaises(SystemExit, self.main)
                run.assert_called_once()
