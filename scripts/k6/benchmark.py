"""Performance tests run only on a fresh, synthetic local-check stack."""
import json
import re
from collections import Counter
import secrets
import socket
import subprocess
import sys
from pathlib import Path

HERE = Path(__file__).resolve().parent
PROFILES = {'smoke': 5, 'load': 50, 'stress': 300, 'soak': 50,
            'spike50': 50, 'spike100': 100, 'diagnostic100': 100, 'spike200': 200, 'spike': 300}


def configure(profile, env, command, project, root):
    if profile not in PROFILES or sys.argv[1:] != ['--k6=' + profile]:
        raise SystemExit('Use --k6=smoke|load|stress|spike50|spike100|diagnostic100|spike200|spike|soak alone')
    with socket.socket() as gateway, socket.socket() as identity:
        gateway.bind(('127.0.0.1', 0))
        identity.bind(('127.0.0.1', 0))
        env['PERF_GATEWAY_PORT'] = str(gateway.getsockname()[1])
        env['PERF_IDENTITY_PORT'] = str(identity.getsockname()[1])
    env['IMAGE_TAG'] = project
    env['PUBLIC_ORIGIN'] = 'http://localhost:' + env['PERF_GATEWAY_PORT']
    env['IDENTITY_ORIGIN'] = 'http://localhost:' + env['PERF_IDENTITY_PORT']
    env['OIDC_ISSUER'] = env['IDENTITY_ORIGIN'] + '/realms/bandup'
    command.extend(['-f', str(root/'infra/compose.performance.yaml')])


def bank(command, author, reviewer, publisher, source, reviewer_id, writing):
    import base64
    import io
    import wave

    audio = io.BytesIO()
    with wave.open(audio, 'wb') as wav:
        wav.setparams((1, 2, 16000, 0, 'NONE', 'PCM'))
        wav.writeframes(bytes(32000))
    preview = command('/admin/content/rag/preview', {
        'synthetic': True, 'queryText': 'plural subjects', 'track': 'Academic',
        'skillId': 'writing.task2', 'language': 'en', 'policy': 'hybrid-rrf-v1',
        'targetIndex': None}, publisher)
    if preview['status'] != 'FOUND' or preview['providerMode'] != 'SIMULATED' or not preview['hits']:
        raise RuntimeError('Missing synthetic retrieval result')
    passage = 'The library opened.'
    sections = {
        'reading': {'passage': passage, 'vocabulary': [
            {'lemma': 'library', 'sense': 'book collection', 'context': passage}],
            'evidence': {'q1': {'kind': 'PARAPHRASE', 'quote': passage}}},
        'listening': {'wave': base64.b64encode(audio.getvalue()).decode(),
                      'transcript': [{'startMs': 0, 'endMs': 1000, 'text': 'Library'}],
                      'evidence': {'q1': 0}}
    }
    versions = {}
    for skill, section in sections.items():
        body = {'sourceId': source['id'], 'reviewerId': reviewer_id, 'type': skill.upper(),
                'skillId': skill, 'title': 'Synthetic ' + skill, 'track': 'Academic',
                'objective': 'Identify the place', 'difficulty': 'A2', 'minutes': 5,
                'coverageReviewRef': 'Disposable performance test only', 'reviewAfterDays': 30,
                'prerequisites': [], skill: section, 'questions': [
                    {'id': 'q1', 'skillId': skill, 'patternKey': 'paraphrase' if skill == 'reading' else 'detail',
                     'prompt': 'What opened?' if skill == 'reading' else 'Where?',
                     'choices': ['Library', 'Park'], 'answer': 0, 'critical': False,
                     'explanation': 'Synthetic location question'}]}
        item = command('/admin/content/bank', body, author)
        versions[skill] = item['versionId']
        path = '/admin/content/items/' + item['id'] + '/versions/' + item['versionId']
        command(path+'/submit', {'expectedVersion': 0, 'reason': 'Synthetic benchmark'}, author)
        command(path+'/review', {'expectedVersion': 1, 'approved': True,
                                 'evidence': 'Disposable test identity only'}, reviewer)
        command(path+'/publish', {'expectedVersion': 2, 'reason': 'Synthetic benchmark'}, publisher)
    exams = '/admin/content/exams/'
    exam = command(exams+'review', dict(versions, title='Synthetic exam', evidence='Synthetic coverage'), reviewer)
    command(exams+exam['id']+'/publish', {}, publisher)
    return {'id': writing['id'], 'versionId': writing['versionId']}


def run(profile, env, command, request, expect, compose):
    import importlib.util
    identity, gateway = env['IDENTITY_ORIGIN'], env['PUBLIC_ORIGIN']
    token_url = identity + '/realms/master/protocol/openid-connect/token'
    admin = expect(200, request('POST', token_url, {
        'grant_type': 'password', 'client_id': 'admin-cli',
        'username': env['KEYCLOAK_ADMIN_USER'], 'password': env['KEYCLOAK_ADMIN_PASSWORD']
    }, form=True), 'fixture control')
    handle = admin['access_token']
    def control(method, url, data=None, token=None, **kwargs):
        if token == handle:
            status, refreshed = request('POST', token_url, {'grant_type': 'refresh_token',
                'client_id': 'admin-cli', 'refresh_token': admin['refresh_token']}, form=True)
            if status != 200:
                raise RuntimeError('Fixture control expired')
            admin.update(refreshed)
            token = admin['access_token']
        return request(method, url, data, token, **kwargs)

    spec = importlib.util.spec_from_file_location('content', HERE.parent/'content-smoke.py')
    content = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(content)
    writing = content.prepare(control, expect, identity, gateway, handle, performance_bank=bank)
    base = identity + '/admin/realms/bandup'
    expect(204, control('PUT', base, {'accessTokenLifespan': 30}, handle), 'short test TTL')
    password = secrets.token_urlsafe(24)
    for index in range(0, PROFILES[profile]+1):
        email = f'vu{index}@example.invalid'
        status, _ = control('POST', base+'/users', {'username': email, 'email': email,
            'enabled': True, 'emailVerified': True, 'firstName': 'Test', 'lastName': 'Learner',
            'credentials': [{'type': 'password', 'temporary': False, 'value': password}]}, handle)
        if status != 201:
            raise RuntimeError(f'Fixture setup failed with HTTP {status}')
    fixture = dict(profile=profile, users=PROFILES[profile], password=password, writing=writing, gateway=gateway, identity=identity)
    print('Prepared', PROFILES[profile], 'isolated learners', flush=True)
    execute(fixture, command, env, compose)


def verify_delivery(compose, users, report=None):
    # Each group submits Reading, Writing and two exam sections.
    expected = users // 5 * 4 + 4  # Include the separate warm-up learner.
    if report is not None and report.get("profile") == "diagnostic100":
        expected = users + 1
    observations = {}
    ids = None
    consistent = True
    for db, query in [
        ('practice_db', "SELECT id FROM attempt WHERE state='SUBMITTED'"),
        ('practice_db', "SELECT aggregate_id FROM outbox_event WHERE state='DELIVERED'"),
        ('assessment_db', "SELECT attempt_id FROM evaluation WHERE status='COMPLETED'"),
        ('profile_db', "SELECT attempt_id FROM assessment_evidence WHERE active"),
    ]:
        result = compose('exec', '-T', 'postgres', 'psql', '-U', 'postgres', '-d', db,
                         '-Atc', query, capture=True)
        rows = result.stdout.splitlines()
        observations[query.split(' FROM ')[1].split()[0]] = len(rows)
        consistent &= len(rows) == len(set(rows)) and (ids is None or set(rows) == ids)
        ids = set(rows)
    if report is not None:
        report.update(delivery=observations, expectedAttempts=expected, sameDistinctIds=consistent)
    if not consistent or len(ids) != expected:
        raise RuntimeError(f'Delivery mismatch, expected {expected} distinct attempts, found {observations}')
    return expected


def verify_monitoring(compose, env):
    import base64
    import urllib.request
    auth = base64.b64encode(('admin:' + env['GRAFANA_ADMIN_PASSWORD']).encode()).decode()
    url = 'http://127.0.0.1:' + env['GRAFANA_PORT'] + '/api/dashboards/uid/bandup-k6'
    req = urllib.request.Request(url, headers={'Authorization': 'Basic ' + auth})
    with urllib.request.urlopen(req, timeout=5) as response:
        dashboard = json.load(response)['dashboard']
    if not dashboard['panels']:
        raise RuntimeError('Dashboard missing panels')
    for metric in ['k6_http_reqs_total', 'k6_api_latency_p95', 'k6_assessment_latency_p95']:
        result = compose('exec', '-T', 'grafana', 'wget', '-qO-',
                         f'http://prometheus:9090/api/v1/query?query=max_over_time({metric}%5B45m%5D)', capture=True)
        if not any(float(row['value'][1]) > 0 for row in json.loads(result.stdout)['data']['result']):
            raise RuntimeError('No remote write data for ' + metric)


def execute(fixture, command, env, compose):
    # Send synthetic credentials only via stdin, never Docker arguments, files or metrics.
    script = 'const fixture = ' + json.dumps(fixture) + ';\n' + (HERE/'journey.js').read_text()
    result = subprocess.run(command + ['run', '--rm', '-T', '--no-deps', 'k6', 'run',
                            '--quiet', '-o', 'experimental-prometheus-rw', '-'],
                            env=env, input=script, text=True, capture_output=True)
    try:
        report = json.loads(result.stdout)
    except ValueError:
        raise RuntimeError(f'No k6 summary (exit {result.returncode}). Raw logs withheld.') from None
    profile = fixture['profile']
    if profile == 'diagnostic100':
        report['unexpectedHttp'] = dict(Counter(re.findall(
            r'M19_HTTP ([a-zA-Z]+ [0-9]{1,3})\b', result.stderr or '')))
    report['profile'] = profile
    report['exitCode'] = result.returncode
    report['verified'] = False
    folder = HERE.parents[1] / 'artifacts' / 'k6'
    folder.mkdir(parents=True, exist_ok=True)
    path = folder / (profile + '.json')
    try:
        print('API latency (ms)', report['metrics'].get('api_latency'), flush=True)
        for service, label in [('keycloak', 'Keycloak'), ('gateway', 'Gateway')]:
            container = compose('ps', '-a', '-q', service, capture=True).stdout.decode().strip()
            restarts = int(subprocess.check_output(
                ['docker', 'inspect', '--format', '{{.RestartCount}}', container], env=env))
            report[service + 'Restarts'] = restarts
            if restarts:
                report['failures'].append(label + ' restart')
        try:
            report['deliveredAttempts'] = verify_delivery(compose, PROFILES[profile], report)
        except RuntimeError as error:
            report['failures'].append(str(error))
        if result.returncode or report['failures']:
            raise RuntimeError('Failed k6 thresholds ' + str(report['failures']))
        verify_monitoring(compose, env)
        report['verified'] = True
    finally:
        path.write_text(json.dumps(report, indent=2) + '\n')
        print('Performance report', path, flush=True)
