#!/usr/bin/env python3
"""Isolated native Keycloak rehearsal. Generated test credentials only; no env access.

Starts one disposable H2-backed container on a random loopback port. Does not touch owner
containers, volumes, users, runtime configuration or provider APIs. Removes only its container.
"""
import base64
import hashlib
import http.client
import http.server
import importlib.util
import json
from pathlib import Path
import re
import secrets
import subprocess
import tempfile
import threading
import time
import urllib.error
import urllib.parse
import urllib.request
import uuid

ROOT = Path(__file__).resolve().parents[1]
spec = importlib.util.spec_from_file_location('identity_setup', Path(__file__).with_name('bootstrap-bandup-admin.py'))
setup = importlib.util.module_from_spec(spec)
spec.loader.exec_module(setup)


def run():
    name = 'bandup-identity-fixture-' + uuid.uuid4().hex[:10]
    admin_password = secrets.token_urlsafe(32)
    bff_secret, user_password = secrets.token_urlsafe(32), secrets.token_urlsafe(32)
    class Callback(http.server.BaseHTTPRequestHandler):
        def do_GET(self):
            self.send_response(200)
            self.end_headers()
            self.wfile.write(b'Synthetic authorization callback')
        def log_message(self, *args):
            pass
    callback = http.server.ThreadingHTTPServer(('127.0.0.1', 0), Callback)
    callback_origin = 'http://127.0.0.1:' + str(callback.server_address[1])
    realm = json.loads((ROOT / 'infra/keycloak/realm.json').read_text())
    # Fill only the tracked template with generated synthetic values; never open an env file.
    serialized = json.dumps(realm)
    serialized = re.sub(r'\$\{([^}:]+)(?::[^}]*)?\}',
                        lambda match: bff_secret if match[1] == 'BFF_CLIENT_SECRET' else
                        callback_origin if match[1] == 'PUBLIC_ORIGIN' else secrets.token_urlsafe(24), serialized)
    realm = json.loads(serialized)
    # The isolated Docker HTTP endpoint is loopback-only; no production realm policy is changed.
    realm['sslRequired'] = 'none'
    realm['smtpServer'] = {'host': '', 'port': '25', 'from': 'fixture@example.invalid'}
    for email in ('owner@example.invalid', 'target@example.invalid'):
        realm['users'].append({'username': email, 'email': email, 'enabled': True,
                               'firstName': 'Synthetic', 'lastName': 'Fixture',
                               'emailVerified': True, 'realmRoles': ['LEARNER'],
                               'credentials': [{'type': 'password', 'value': user_password, 'temporary': False}]})
    with tempfile.TemporaryDirectory(prefix='bandup-identity-fixture-') as directory:
        fixture = Path(directory) / 'realm.json'
        fixture.write_text(json.dumps(realm))
        subprocess.run(['docker', 'run', '-d', '--name', name, '-p', '127.0.0.1::8080',
                        '-e', 'KC_BOOTSTRAP_ADMIN_USERNAME=fixture-admin',
                        '-e', 'KC_BOOTSTRAP_ADMIN_PASSWORD=' + admin_password,
                        '-v', str(fixture) + ':/opt/keycloak/data/import/bandup.json:ro',
                        '-v', str(ROOT / 'infra/keycloak/themes/bandup') + ':/opt/keycloak/themes/bandup:ro',
                        'quay.io/keycloak/keycloak:26.8.2', 'start-dev', '--import-realm'],
                       check=True, stdout=subprocess.DEVNULL)
        try:
            threading.Thread(target=callback.serve_forever, daemon=True).start()
            binding = subprocess.check_output(['docker', 'port', name, '8080/tcp'], text=True).strip()
            origin = 'http://' + binding
            opener = urllib.request.build_opener(setup.NoRedirect())

            def request(method, path, body=None, token=None, form=False, client=None):
                data = None if body is None else (urllib.parse.urlencode(body).encode() if form else json.dumps(body).encode())
                headers = {'Content-Type': 'application/x-www-form-urlencoded' if form else 'application/json'}
                if token:
                    headers['Authorization'] = 'Bearer ' + token
                if client:
                    headers['Authorization'] = 'Basic ' + base64.b64encode(('bandup-bff:' + bff_secret).encode()).decode()
                req = urllib.request.Request(origin + path, data=data, method=method, headers=headers)
                with opener.open(req, timeout=5) as response:
                    raw = response.read()
                    return json.loads(raw) if raw else None

            for _ in range(60):
                try:
                    request('GET', '/realms/bandup/.well-known/openid-configuration')
                    break
                except (urllib.error.URLError, TimeoutError, http.client.RemoteDisconnected, ConnectionResetError):
                    time.sleep(1)
            else:
                logs = subprocess.check_output(['docker', 'logs', name], stderr=subprocess.STDOUT, text=True)
                for line in logs.splitlines():
                    if ('ERROR' in line or 'Caused by:' in line) and not any(word in line.lower() for word in ('password', 'secret', 'credential')):
                        print(line, flush=True)
                raise AssertionError('Isolated Keycloak did not become ready within 60 probes.')
            admin = request('POST', '/realms/master/protocol/openid-connect/token',
                            {'grant_type': 'password', 'client_id': 'admin-cli', 'username': 'fixture-admin',
                             'password': admin_password}, form=True)['access_token']

            def api(method, path, body=None):
                return request(method, path, body, admin)

            setup.configure(api, 'owner@example.invalid')
            setup.configure(api, 'owner@example.invalid')  # Additive and repeatable on the same realm.
            realm_state = api('GET', '/admin/realms/bandup')
            assert realm_state['loginTheme'] == 'bandup' and realm_state['verifyEmail']
            assert realm_state['adminEventsEnabled'] and realm_state['adminEventsDetailsEnabled']
            bff = api('GET', '/admin/realms/bandup/clients?clientId=bandup-bff')[0]['id']
            assert not any(scope['name'] == 'kc-admin-api' for scope in api('GET', '/admin/realms/bandup/clients/' + bff + '/default-client-scopes'))
            assert any(scope['name'] == 'kc-admin-api' for scope in api('GET', '/admin/realms/bandup/clients/' + bff + '/optional-client-scopes'))
            print('PASS native existing-realm additive bootstrap, verified owner and repeat execution', flush=True)

            # Browser cookies/CSRF are exercised by Chromium, with PKCE token exchange in memory.
            verifier = secrets.token_urlsafe(48)
            challenge = base64.urlsafe_b64encode(hashlib.sha256(verifier.encode()).digest()).decode().rstrip('=')
            params = {'client_id': 'bandup-bff', 'response_type': 'code', 'scope': 'openid profile email kc-admin-api',
                      'redirect_uri': callback_origin + '/login/oauth2/code/bandup',
                      'state': 'synthetic-state', 'nonce': 'synthetic-nonce',
                      'code_challenge': challenge, 'code_challenge_method': 'S256'}
            import shutil
            chrome = shutil.which('google-chrome')
            mac_chrome = Path('/Applications/Google Chrome.app/Contents/MacOS/Google Chrome')
            if not chrome and mac_chrome.is_file():
                chrome = str(mac_chrome)
            browser_fixture = {'origin': origin, 'query': urllib.parse.urlencode(params),
                               'redirectUri': params['redirect_uri'],
                               'password': user_password, 'secret': bff_secret, 'verifier': verifier,
                               'chrome': chrome, 'artifacts': str(ROOT / 'artifacts/identity')}
            checked = subprocess.run(['node', str(ROOT / 'scripts/browser/identity-native.mjs')],
                                     input=json.dumps(browser_fixture), capture_output=True, text=True, timeout=90)
            if checked.returncode:
                raise AssertionError('Native browser fixture failed: ' + checked.stderr[-1800:])
            token = json.loads(checked.stdout)['access_token']
            claims = json.loads(base64.urlsafe_b64decode(token.split('.')[1] + '==='))
            assert claims.get('auth_time') and claims['azp'] == 'bandup-bff'
            assert 'kc-admin-api' in claims['scope'].split()
            assert {'ADMIN', 'SECURITY_ADMIN', 'AI_VIEWER', 'AI_OPERATOR', 'AI_BUDGET_MANAGER'} <= set(claims['resource_access']['bandup-admin']['roles'])
            assert {'KNOWLEDGE_AUTHOR', 'KNOWLEDGE_REVIEWER', 'KNOWLEDGE_PUBLISHER'} <= set(claims['resource_access']['bandup-content']['roles'])
            assert {'LEARNER', 'CONTENT_AUTHOR', 'CONTENT_REVIEWER'} <= set(claims['realm_access']['roles'])
            assert not {'EMBED_INGEST', 'EVALUATE'} & set(claims.get('resource_access', {}).get('bandup-ai-tutor', {}).get('roles', []))
            assert 'manage-users' in claims['resource_access']['realm-management']['roles']
            target = api('GET', '/admin/realms/bandup/users?email=target%40example.invalid&exact=true')[0]
            clients = request('GET', '/admin/realms/bandup/clients?clientId=bandup-content', token=token)
            content = clients[0]['id']
            role = request('GET', '/admin/realms/bandup/clients/' + content + '/roles/KNOWLEDGE_PUBLISHER', token=token)
            mapping = '/admin/realms/bandup/users/' + target['id'] + '/role-mappings/clients/' + content
            request('POST', mapping, [role], token)
            assert any(r['name'] == role['name'] for r in request('GET', mapping + '/composite', token=token))
            request('DELETE', mapping, [role], token)
            assert not any(r['name'] == role['name'] for r in request('GET', mapping + '/composite', token=token))
            print('PASS native branded login/registration, PKCE code exchange, delegated grant/revoke and unchanged learner defaults', flush=True)
        finally:
            callback.shutdown()
            callback.server_close()
            subprocess.run(['docker', 'rm', '-f', name], check=True, stdout=subprocess.DEVNULL)


if __name__ == '__main__':
    run()
