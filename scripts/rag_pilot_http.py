"""Bounded recovery for the disposable pilot, never replay AI work."""
import http.client
import re
import time
import urllib.error

TRANSIENT = (502, 503, 504)
NETWORK = (TimeoutError, ConnectionError, http.client.IncompleteRead, urllib.error.URLError)
PUBLISH = re.compile(r"/api/v1/admin/content/knowledge/documents/([0-9a-f-]{36})/versions/([0-9a-f-]{36})/publish")


class PilotHttp:
    def __init__(self, request, gateway, progress):
        self.send = request
        self.gateway = gateway
        self.progress = progress

    def count(self, name):
        self.progress[name] = self.progress.get(name, 0) + 1

    def read(self, url, token):
        for attempt in range(3):
            if attempt:
                self.count("readRetries")
                time.sleep(0.5 * attempt)
            try:
                result = self.send("GET", url, token=token)
            except NETWORK:
                if attempt == 2:
                    raise
                continue
            if result[0] not in TRANSIENT or attempt == 2:
                return result

    def __call__(self, method, url, data=None, token=None, **kwargs):
        path = url.removeprefix(self.gateway)
        if method == "GET" and path.startswith("/api/v1/admin/") and not kwargs:
            return self.read(url, token)
        match = PUBLISH.fullmatch(path) if method == "POST" else None
        if not match or not kwargs.get("extra_headers", {}).get("Idempotency-Key"):
            return self.send(method, url, data, token, **kwargs)

        doc, version = match.groups()
        previous = self.progress["stage"]
        self.progress["stage"] = "publish"
        for attempt in range(2):
            try:
                response = self.send(method, url, data, token, **kwargs)
            except NETWORK:
                response = (503, None)
            if response[0] not in TRANSIENT:
                if response[0] == 200:
                    self.progress["stage"] = previous
                return response

            # Publication only switches an existing index. A lost acknowledgment
            # must never trigger a second ingestion or a new idempotency key.
            self.count("publishChecks")
            time.sleep(0.5)
            status, body = self.read(self.gateway + "/api/v1/admin/content/rag", token)
            if status != 200 or not isinstance(body, dict):
                return response
            matches = [r for r in body.get("indexes", []) if r.get("documentId") == doc
                       and r.get("version_id") == version]
            if len(matches) != 1:
                return response
            index = matches[0]
            if index.get("chunkCount") != 1 or index.get("embeddedCount") != 1:
                return response
            expected = data["expectedVersion"]
            if index.get("state") == "ACTIVE" and index.get("documentVersion") == expected + 1:
                self.count("confirmedPublishes")
                self.progress["stage"] = previous
                return 200, dict(versionId=version, state="PUBLISHED", version=expected + 1, retrievable=True)
            if attempt or index.get("state") != "READY" or index.get("documentVersion") != expected:
                return response
            self.count("publishRetries")
