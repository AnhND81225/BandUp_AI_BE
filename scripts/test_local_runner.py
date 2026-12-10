"""Exercise the owner launcher with fake commands and temporary synthetic config only."""
import json
import os
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile
import unittest
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[1]
BACKEND = {
    'gateway', 'learning-profile-service', 'content-service', 'practice-service',
    'assessment-service', 'ai-tutor-service', 'postgres', 'redis', 'keycloak',
    'kafka', 'objectstore', 'mailpit',
}


class LocalRunnerTest(unittest.TestCase):
    def setUp(self):
        self.work = tempfile.TemporaryDirectory(prefix='bandup-run-check-')
        self.addCleanup(self.work.cleanup)
        self.root = Path(self.work.name) / 'project with spaces'
        (self.root / 'scripts').mkdir(parents=True)
        self.bin = Path(self.work.name) / 'bin'
        self.bin.mkdir()
        for name in ('run-local.sh', 'init-local.py'):
            shutil.copyfile(ROOT / 'scripts' / name, self.root / 'scripts' / name)
        (self.root / '.env.example').write_text('OPENAI_API_KEY=\nDEEPGRAM_API_KEY=\n')
        self.config = self.root / '.env'
        self.config.write_bytes(b'synthetic config must stay untouched\n')
        self.log = Path(self.work.name) / 'commands.jsonl'
        self.env = {
            'PATH': str(self.bin) + os.pathsep + os.path.dirname(sys.executable) + ':/usr/bin:/bin',
            'BANDUP_TEST_LOG': str(self.log),
            'BANDUP_TEST_STATE': str(Path(self.work.name) / 'docker-opened'),
            'BANDUP_TEST_OS': 'Linux',
            'BANDUP_TEST_MODE': 'ready',
        }
        # This fake always shadows Docker, even in failure cases. No real daemon or env is used.
        command = f'#!{sys.executable}\n' + '''import json, os, pathlib, sys
name = pathlib.Path(sys.argv[0]).name
args = sys.argv[1:]
with open(os.environ['BANDUP_TEST_LOG'], 'a') as log:
    log.write(json.dumps([name, args]) + '\\n')
mode = os.environ['BANDUP_TEST_MODE']
state = pathlib.Path(os.environ['BANDUP_TEST_STATE'])
if name == 'uname':
    print(os.environ['BANDUP_TEST_OS'])
elif name == 'open':
    if mode == 'open-fails': sys.exit(9)
    if mode != 'never-ready': state.touch()
elif name == 'docker':
    if args == ['info'] and mode != 'ready' and not state.exists(): sys.exit(1)
    if 'up' in args and mode == 'up-fails': sys.exit(7)
'''
        for name in ('docker', 'open', 'uname', 'sleep'):
            path = self.bin / name
            path.write_text("#!/bin/sh\nexit 0\n" if name == "sleep" else command)
            path.chmod(0o700)

    def run_launcher(self, *args):
        return subprocess.run(
            ['/bin/sh', str(self.root / 'scripts/run-local.sh'), *args],
            cwd=self.work.name, env=self.env, capture_output=True, text=True, timeout=10,
        )

    def commands(self):
        return [json.loads(line) for line in self.log.read_text().splitlines()] if self.log.exists() else []

    def test_backend_starts_all_required_services_without_frontend_or_config_rewrite(self):
        result = self.run_launcher('--backend-only')
        self.assertEqual(0, result.returncode, result.stderr)
        command = next(args for name, args in self.commands() if name == 'docker' and 'up' in args)
        self.assertEqual(BACKEND, set(command[command.index('300') + 1:]))
        self.assertIn('--wait', command)
        self.assertIn('--build', command)
        self.assertEqual('.env', command[command.index('--env-file') + 1])
        self.assertNotIn('frontend', command)
        self.assertIn('Backend ready:', result.stdout)
        self.assertEqual(b'synthetic config must stay untouched\n', self.config.read_bytes())

    def test_existing_full_app_command_keeps_its_all_services_behavior(self):
        result = self.run_launcher()
        self.assertEqual(0, result.returncode, result.stderr)
        command = next(args for name, args in self.commands() if name == 'docker' and 'up' in args)
        self.assertEqual('300', command[-1])
        self.assertIn('Local app: http://localhost:3000', result.stdout)

    def test_stop_only_targets_backend_and_never_removes_data(self):
        result = self.run_launcher('--stop-backend')
        self.assertEqual(0, result.returncode, result.stderr)
        command = next(args for name, args in self.commands() if name == 'docker' and 'stop' in args)
        self.assertEqual(BACKEND, set(command[command.index('stop') + 1:]))
        self.assertFalse(any('down' in args or '--volumes' in args for _, args in self.commands()))
        self.assertEqual(b'synthetic config must stay untouched\n', self.config.read_bytes())

    def test_stop_without_config_and_invalid_options_have_no_side_effects(self):
        self.config.unlink()
        for args in [('--stop-backend',), ('--unknown',), ('--backend-only', '--unknown')]:
            self.assertNotEqual(0, self.run_launcher(*args).returncode)
        self.assertEqual([], self.commands())
        self.assertFalse(self.config.exists())

    def test_mac_opens_docker_and_continues_only_after_it_is_ready(self):
        self.env.update(BANDUP_TEST_OS='Darwin', BANDUP_TEST_MODE='needs-open')
        result = self.run_launcher('--backend-only')
        self.assertEqual(0, result.returncode, result.stderr)
        self.assertIn(['open', ['-g', '-a', 'Docker']], self.commands())
        self.assertTrue(any('up' in args for name, args in self.commands() if name == 'docker'))

    def test_engine_or_mac_app_failure_does_not_create_config_or_claim_success(self):
        self.config.unlink()
        for operating_system, mode in [('Linux', 'offline'), ('Darwin', 'open-fails')]:
            self.env.update(BANDUP_TEST_OS=operating_system, BANDUP_TEST_MODE=mode)
            result = self.run_launcher('--backend-only')
            self.assertNotEqual(0, result.returncode)
            self.assertNotIn('Backend ready:', result.stdout)
            self.assertFalse(self.config.exists())

    def test_failed_start_is_not_reported_ready_or_automatically_torn_down(self):
        # Engine is available, but the selected build/start operation fails.
        Path(self.env['BANDUP_TEST_STATE']).touch()
        self.env['BANDUP_TEST_MODE'] = 'up-fails'
        result = self.run_launcher('--backend-only')
        self.assertEqual(7, result.returncode)
        self.assertNotIn('Backend ready:', result.stdout)
        self.assertFalse(any('down' in args for _, args in self.commands()))

    def test_mac_readiness_poll_is_bounded_and_does_not_initialize_config_on_timeout(self):
        self.config.unlink()
        self.env.update(BANDUP_TEST_OS='Darwin', BANDUP_TEST_MODE='never-ready')
        result = self.run_launcher('--backend-only')
        self.assertNotEqual(0, result.returncode)
        self.assertFalse(self.config.exists())
        self.assertEqual(61, sum(name == 'docker' and args == ['info'] for name, args in self.commands()))
        self.assertNotIn('Backend ready:', result.stdout)

    def test_shared_ide_configs_use_project_macros_without_embedded_environment(self):
        modes = {'BandUp Backend': '--backend-only', 'BandUp Backend - Stop': '--stop-backend', 'BandUp Full App': ''}
        configs = [ET.parse(path).getroot().find('configuration') for path in (ROOT / '.run').glob('*.run.xml')]
        self.assertEqual(set(modes), {config.get('name') for config in configs})
        for config in configs:
            options = {item.get('name'): item.get('value') for item in config.findall('option')}
            self.assertEqual('ShConfigurationType', config.get('type'))
            self.assertEqual('$PROJECT_DIR$/scripts/run-local.sh', options['SCRIPT_PATH'])
            self.assertEqual('$PROJECT_DIR$', options['SCRIPT_WORKING_DIRECTORY'])
            self.assertEqual('/bin/sh', options['INTERPRETER_PATH'])
            self.assertEqual(modes[config.get('name')], options['SCRIPT_OPTIONS'])
            self.assertEqual('false', options['EXECUTE_IN_TERMINAL'])
            self.assertFalse(config.findall('.//env'))


if __name__ == '__main__':
    unittest.main()
