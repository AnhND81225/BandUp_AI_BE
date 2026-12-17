import unittest
from pathlib import Path
from types import SimpleNamespace
from unittest.mock import Mock, patch

from k6 import benchmark, compare


class PerformanceTest(unittest.TestCase):
    @patch('sys.argv', ['local-check.py', '--k6=smoke', '--frontend'])
    def test_no_mixed_modes_or_external_targets(self):
        for value in ['smoke', 'https://example.org', '']:
            with self.assertRaises(SystemExit):
                benchmark.configure(value, {}, [], 'project', Path('.'))

    @patch('sys.argv', ['local-check.py', '--k6=smoke'])
    def test_loopback_only(self):
        env, command = {}, []
        benchmark.configure('smoke', env, command, 'project', Path('.'))
        for origin in ['IDENTITY_ORIGIN', 'PUBLIC_ORIGIN']:
            self.assertRegex(env[origin], r'^http://localhost:[0-9]+$')
        self.assertNotEqual(env['IDENTITY_ORIGIN'], env['PUBLIC_ORIGIN'])
        self.assertEqual(command, ['-f', 'infra/compose.performance.yaml'])

    def test_delivery_checks_identity_and_multiplicity(self):
        ids = b'1\n2\n3\n4\n5\n6\n7\n8\n'
        for last in [ids, ids[:-2], ids[:-2]+b'7\n', ids[:-2]+b'9\n']:
            compose = Mock(side_effect=[SimpleNamespace(stdout=data) for data in [ids]*3+[last]])
            if last == ids:
                self.assertEqual(benchmark.verify_delivery(compose, 5), 8)
            else:
                with self.assertRaises(RuntimeError):
                    benchmark.verify_delivery(compose, 5)

    def test_reject_invalid_comparisons(self):
        baseline = dict(profile='smoke', verified=True)
        for other in [dict(profile='load', verified=True), dict(profile='smoke', verified=False)]:
            with self.assertRaises(ValueError):
                compare.compare(baseline, other)

    def test_missing_metrics_fail_even_when_grafana_has_panels(self):
        from io import BytesIO
        with patch('urllib.request.urlopen', return_value=BytesIO(b'{"dashboard":{"panels":[{}]}}')):
            compose = Mock(return_value=SimpleNamespace(stdout=b'{"data":{"result":[]}}'))
            with self.assertRaisesRegex(RuntimeError, 'No remote write data'):
                benchmark.verify_monitoring(compose, {'GRAFANA_PORT': '1', 'GRAFANA_ADMIN_PASSWORD': 'fixture'})

    def test_failure_report_excludes_credential_and_raw_logs(self):
        import json
        import tempfile
        with tempfile.TemporaryDirectory() as folder, patch.object(
            benchmark, 'HERE', Path(folder) / 'scripts' / 'k6'
        ), patch('subprocess.run') as run, patch('subprocess.check_output', return_value=b'1'):
            compose = Mock(side_effect=[SimpleNamespace(stdout=b'container')] * 2 +
                           [SimpleNamespace(stdout=b'1\n2\n')] * 4)
            benchmark.HERE.mkdir(parents=True)
            (benchmark.HERE / 'journey.js').write_text('')
            run.return_value = SimpleNamespace(returncode=99, stderr='secret raw log',
                stdout='{"profile":"smoke","failures":["latency"],"metrics":{}}')
            with self.assertRaisesRegex(RuntimeError, 'latency'):
                benchmark.execute({'profile': 'smoke', 'password': 'secret', 'users': 5}, [], {}, compose)
            report = (Path(folder) / 'artifacts/k6/smoke.json').read_text()
            data = json.loads(report)
            self.assertFalse(data['verified'])
            self.assertIn('Keycloak restart', data['failures'])
            self.assertIn('Gateway restart', data['failures'])
            self.assertEqual(data['delivery']['assessment_evidence'], 2)
            self.assertTrue(data['sameDistinctIds'])
            self.assertEqual(data['expectedAttempts'], 8)
            self.assertNotIn('secret', report)
            self.assertNotIn('secret', str(run.call_args.args))
