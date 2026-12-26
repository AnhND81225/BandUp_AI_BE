import contextlib
import io
import json
from pathlib import Path
import runpy
import sys
import unittest
from unittest.mock import Mock, patch

sys.path.insert(0, str(Path(__file__).resolve().parent))
from rag_receipt import snapshot


class PilotFailure(unittest.TestCase):
    def test_unavailable_ledger_is_unknown(self):
        fetch = Mock(side_effect=TimeoutError("sensitive"))
        self.assertEqual({"ledger": None}, snapshot(fetch))
        self.assertEqual(2, fetch.call_count)

    def test_no_raw_fields_or_untrusted_codes(self):
        fetch = Mock(side_effect=[
            {"requests": 4, "estimatedCostUsd": None, "private": "private", "failedCount": "private"},
            [{"status": "AI_PROVIDER_REJECTED"}, {"status": "private", "owner": "private"}],
        ])
        self.assertEqual({"ledger": {"requests": 4},
                          "callStates": {"AI_PROVIDER_REJECTED": 1, "OTHER": 1}}, snapshot(fetch))

    def test_failure_prints_progress_before_cleanup_without_retry(self):
        pilot = runpy.run_path(str(Path(__file__).with_name("rag-pilot.py")))
        smoke = pilot["smoke"]
        local = Mock(COMPOSE=["-f", "test"], GATEWAY_ORIGIN="http://localhost",
                     ENV={"IDENTITY_ORIGIN": "http://localhost", "KEYCLOAK_ADMIN_USER": "test",
                          "KEYCLOAK_ADMIN_PASSWORD": "private"})
        smoke.isolated_stack = Mock(return_value=local)
        smoke.load = Mock()
        smoke.load.return_value.budget_actor.return_value = "private"
        output = io.StringIO()

        def compose(operation, *args, **kwargs):
            if operation == "down":
                self.assertIn("INCOMPLETE", output.getvalue())
                raise RuntimeError("private cleanup failure")
            return Mock(returncode=0)

        def prepare(request, expect, *args, **kwargs):
            expect(200, (503, {"code": "private", "detail": "private"}), "private")

        local.compose.side_effect = compose
        smoke.load.return_value.reviewed_source.side_effect = prepare
        local.request.side_effect = [
            (200, {"access_token": "private"}), (200, {}), (200, {}),
            (200, {"requests": 1, "estimatedCostUsd": 0.00001}),
            (200, [{"status": "COMPLETED", "provider_response_id": "private"}])
        ]
        with patch.object(sys, "argv", ["rag-pilot.py", "--simulate-20"]), \
                contextlib.redirect_stderr(output), self.assertRaisesRegex(RuntimeError, "HTTP 503"):
            pilot["main"]()
        self.assertNotIn("private", output.getvalue())
        receipt = json.loads(output.getvalue().splitlines()[0].removeprefix("INCOMPLETE "))
        self.assertEqual("source-review", receipt["stage"])
        self.assertEqual(503, receipt["http"])
        self.assertEqual("OTHER", receipt["code"])
        self.assertEqual(1, receipt["ledger"]["requests"])
        self.assertEqual(["GET", "GET"], [c.args[0] for c in local.request.call_args_list[3:]])
        smoke.load.return_value.reviewed_source.assert_called_once()
