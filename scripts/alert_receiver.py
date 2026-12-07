#!/usr/bin/env python3
"""Private Alertmanager adapter. Forward only allowlisted metadata, never annotations or payloads."""
import datetime
import hmac
import json
import os
import threading
import time
import urllib.parse
import urllib.request
import uuid
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

SERVICES = {'gateway', 'learning-profile-service', 'content-service', 'practice-service',
            'assessment-service', 'ai-tutor-service'}
CODES = {'SERVICE_UNAVAILABLE', 'QUEUE_STALLED', 'BACKUP_FAILED', 'HIGH_ERROR_RATE',
         'AI_USAGE_UNKNOWN', 'PRIVACY_STEP_FAILED'}


def signals(body, release_version=None):
    if not isinstance(body,dict):
        raise ValueError('Alert object required')
    alerts = body.get('alerts')
    if not isinstance(alerts, list) or not 1 <= len(alerts) <= 20:
        raise ValueError('Bounded alerts required')
    result = []
    for alert in alerts:
        if not isinstance(alert,dict):
            raise ValueError('Alert object required')
        if alert.get('status') == 'resolved':
            continue  # Only an operator may resolve an incident after investigation.
        labels = alert.get('labels', {})
        if not isinstance(labels,dict) or not isinstance(alert.get('startsAt'),str):
            raise ValueError('Labels and zoned start time required')
        service = labels.get('service') or labels.get('application')
        code, severity, version = labels.get('error_code'), labels.get('severity'), labels.get('version')
        if service not in SERVICES or code not in CODES or severity not in ('WARNING', 'CRITICAL'):
            raise ValueError('Unknown operational label')
        if version not in ('local', 'unversioned') and (
                not isinstance(version, str) or len(version) != 40 or any(c not in '0123456789abcdef' for c in version)):
            raise ValueError('Unknown release version')
        if version=='unversioned' and release_version is not None:
            if release_version!='local' and (len(release_version)!=40 or any(c not in '0123456789abcdef' for c in release_version)):
                raise ValueError('Invalid configured release version')
            version=release_version
        start = datetime.datetime.fromisoformat(alert['startsAt'].replace('Z', '+00:00'))
        if start.tzinfo is None:
            raise ValueError('Zoned alert time required')
        identity = ':'.join((service, version, code, severity, start.isoformat()))
        result.append({'eventId': str(uuid.uuid5(uuid.NAMESPACE_URL, 'bandup:' + identity)),
                       'service': service, 'version': version, 'code': code, 'severity': severity})
    return result


class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, *_):
        return None


class Forwarder:
    def __init__(self):
        self.secret = os.environ['OPS_MONITOR_CLIENT_SECRET']
        self.token_url = os.environ['OIDC_TOKEN_URL']
        self.target = os.environ['AI_TUTOR_URL'].rstrip('/') + '/internal/ai/incidents'
        self.token = None
        self.expires = 0
        self.lock = threading.Lock()
        self.http = urllib.request.build_opener(NoRedirect())

    def send(self, signal):
        with self.lock:
            if time.monotonic() + 15 >= self.expires:
                form = urllib.parse.urlencode({'grant_type': 'client_credentials',
                                               'client_id': 'ops-monitor', 'client_secret': self.secret}).encode()
                with self.http.open(urllib.request.Request(self.token_url, data=form), timeout=5) as response:
                    issued = json.load(response)
                self.token = issued['access_token']
                self.expires = time.monotonic() + int(issued['expires_in'])
            request = urllib.request.Request(self.target, data=json.dumps(signal).encode(),
                                             headers={'Authorization': 'Bearer ' + self.token,
                                                      'Content-Type': 'application/json'})
            # No automatic mutation replay; Alertmanager retries with the same deterministic event ID.
            with self.http.open(request, timeout=5) as response:
                response.read(65536)


def receiver(forwarder, token, address=('0.0.0.0', 8080)):
    if len(token) < 24:
        raise ValueError('A strong operator-managed webhook token is required')
    slots = threading.BoundedSemaphore(2)

    class Handler(BaseHTTPRequestHandler):
        def setup(self):
            super().setup()
            self.connection.settimeout(5)

        def log_message(self, *_):
            pass

        def do_GET(self):
            self.send_response(200 if self.path == '/health' else 404)
            self.end_headers()

        def do_POST(self):
            status = 503
            acquired = False
            try:
                if self.path != '/alerts':
                    status = 404
                elif not hmac.compare_digest(self.headers.get('Authorization', ''), 'Bearer ' + token):
                    status = 403
                elif not 0 < int(self.headers.get('Content-Length', '0')) <= 65536:
                    status = 413
                elif not slots.acquire(blocking=False):
                    status = 503  # Alertmanager retries 5xx; its default webhook policy discards 429.
                else:
                    acquired = True
                    items = signals(json.loads(self.rfile.read(int(self.headers['Content-Length']))),os.environ.get('BANDUP_RELEASE_VERSION'))
                    for signal in items:
                        forwarder.send(signal)
                    status = 200
            except (ValueError, KeyError, TypeError):
                status = 422
            except (OSError, urllib.error.URLError):
                status = 503
            finally:
                if acquired:
                    slots.release()
            self.send_response(status)
            if status in (429, 503):
                self.send_header('Retry-After', '15')
            self.end_headers()

    return ThreadingHTTPServer(address, Handler)


def serve():
    forwarder = Forwarder()
    token = Path('/run/secrets/ops-webhook-token').read_text().strip()
    receiver(forwarder, token).serve_forever()


if __name__ == '__main__':
    serve()
