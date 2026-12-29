"""One isolated Coach browser exercise, with explicit owner-only live opt-in."""
import contextlib
import getpass
import importlib.util
import io
import json
import re
from pathlib import Path
import subprocess
import sys
from uuid import uuid4

from rag_receipt import snapshot
from rag_pilot_http import PilotHttp

ROOT = Path(__file__).resolve().parents[1]
MODEL = "gpt-4.1-mini"
EMBED = "text-embedding-3-small"


class Exercise:
    quota = dict(maxRequests=3, maxConcurrent=1, maxTokens=60000, spendUsd=0.10,
                 reason="Disposable guided Coach browser exercise")

    def __init__(self, live, quality=False):
        if quality and live:
            raise ValueError("Quality runs are simulation only")
        self.quality = quality
        self.cases = []
        if quality:
            self.quota = dict(self.quota, maxRequests=61, maxTokens=2000000, spendUsd=5)
        self.live = live
        self.fetch = None
        self.stage = "startup"
        self.answer = None
        self.checks = {}
        self.completed = False
        self.usage = {}
        self.read_errors = []

    def configure(self, request, expect, gateway, token):
        base = gateway + "/api/v1/admin/"
        reader = PilotHttp(request, gateway, {})
        def fetch(path):
            result = reader.read(base+path, token)
            if result[0] != 200:
                self.read_errors.append(result[0])
            return expect(200, result, "usage")
        self.fetch = fetch
        self.stage = "rate-cards"
        for model, kind, rates in [(MODEL if self.live else "test-text-v1", "TEXT", (0.4,0.1,1.6)), (EMBED, "EMBEDDING", (0.02,0.02,0))]:
            card = dict(model=model, kind=kind, inputPerMillion=rates[0], cachedPerMillion=rates[1],
                        outputPerMillion=rates[2], reason=self.quota["reason"],
                        sourceRef="https://developers.openai.com/api/docs/models/"+model)
            expect(200, request("POST", base+"ai/rate-cards", card, token,
                                extra_headers={"Idempotency-Key": str(uuid4())}), "rate card")
        self.stage = "index-and-login"

    def observe(self, line):
        line = line.strip()
        if self.quality and line.startswith("PASS Coach case "):
            self.cases.append(int(line.split()[3]))
        elif self.live and line.startswith("Coach checks "):
            checks = json.loads(line.removeprefix("Coach checks "))
            self.checks = {k: checks[k] for k in ("correction", "format", "explanation")
                           if type(checks.get(k)) is bool}
        elif line == "FAIL Coach AI_EVIDENCE_INVALID":
            self.answer = "AI_EVIDENCE_INVALID"
        elif line == "PASS Coach before draft":
            self.stage = "library-and-draft"
        elif line == "PASS reached 12b-draft":
            self.stage = "reply"
        elif line in ("PASS Coach answer MATCH", "PASS Coach answer REVIEW"):
            self.answer = line.split()[-1]
            self.stage = "restore-and-isolation"
        elif line == "READY revoke coach source":
            # No provider work follows the saved reply. Preserve the settled ledger before revocation.
            if self.fetch:
                self.usage = snapshot(self.fetch)
            self.stage = "withdrawal"
        elif line == ("PASS Coach quality complete" if self.quality else "PASS Coach single send, saved evidence, peer isolation and revoked source"):
            self.completed = True

    def verify(self, ledger):
        if not self.completed or (self.live and self.answer not in ("MATCH", "REVIEW")):
            raise RuntimeError("Missing browser receipt")
        if self.quality and self.cases != list(range(1, 31)):
            raise RuntimeError("Incomplete quality cases")
        expected = self.quota["maxRequests"]
        if (not ledger or ledger.get("requests") != expected or ledger.get("successCount") != expected
                or ledger.get("simulatedRequests") != (0 if self.live else expected)
                or any(ledger.get(k) != 0 for k in ("failedCount","unknownUsageRequests","unknownCostRequests"))
                or not 0 <= ledger.get("estimatedCostUsd", -1) <= self.quota["spendUsd"]):
            raise RuntimeError("Usage mismatch")


def main():
    if sys.argv[1:] not in (["--simulate"], ["--live"], ["--quality"]):
        raise SystemExit("Choose --simulate, --quality or --live")
    run = Exercise(sys.argv[1] == "--live", sys.argv[1] == "--quality")
    spec = importlib.util.spec_from_file_location("local_coach", ROOT/"scripts/local-check.py")
    local = importlib.util.module_from_spec(spec)
    original = sys.argv
    try:
        sys.argv = ["local-check.py", "--coach-e2e"]
        spec.loader.exec_module(local)
    finally:
        sys.argv = original
    local.COMPOSE.extend(["-f", str(ROOT/"infra/compose.coach-browser.yaml")])
    compose_env = dict(local.ENV, OPENAI_TEXT_MODEL=MODEL, OPENAI_EMBEDDING_MODEL=EMBED)
    if run.live:
        if not (sys.stdin.isatty() and sys.stderr.isatty() and __debug__):
            raise SystemExit("Interactive owner terminal required")
        print("One synthetic Coach exercise. Expected USD 0.0005–0.002. Limit 3 calls, 60000 tokens, USD 0.10 by rate card.")
        print("USD per million tokens: gpt-4.1-mini 0.40/0.10/1.60, text-embedding-3-small 0.02.")
        if input("Type RUN 3 PAID CALLS: ").strip() != "RUN 3 PAID CALLS":
            raise SystemExit("Cancelled")
        key = getpass.getpass("OpenAI API key (hidden): ").strip()
        if not key or any(c.isspace() for c in key):
            raise SystemExit("Invalid key")
        compose_env["OPENAI_API_KEY"] = key
        local.COMPOSE.extend(["-f", str(ROOT/"infra/compose.paid-check.yaml")])

    def compose(*args):
        return subprocess.run(local.COMPOSE+list(args), cwd=ROOT, env=compose_env,
                              stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL).returncode

    frontend = None
    started = False
    receipt = dict(provider="OPENAI" if run.live else "SIMULATED", ledger=None)
    status = "INCOMPLETE"
    print("Starting disposable Coach check. Do not repeat on failure.", flush=True)
    try:
        frontend_env = dict(local.ENV, NODE_ENV="production", PORT=str(local.frontend_port),
                            BANDUP_GATEWAY_URL=local.GATEWAY_ORIGIN.replace("localhost","127.0.0.1"))
        subprocess.run(["npm","run","build"],cwd=local.FRONTEND,env=frontend_env,
                       stdout=subprocess.DEVNULL,stderr=subprocess.DEVNULL,check=True)
        frontend = subprocess.Popen(["node","--import","tsx","server.ts"],cwd=local.FRONTEND,
                                    env=frontend_env,stdout=subprocess.DEVNULL,stderr=subprocess.DEVNULL)
        started = True
        if compose("up","-d","--build","--wait","--wait-timeout","300","gateway","ai-tutor-service","kafka","assessment-service"):
            raise RuntimeError("Stack startup failed")
        run.stage = "setup"
        with (contextlib.redirect_stdout(io.StringIO()) if run.live else contextlib.nullcontext()):
            try:
                local.smoke(run)
            finally:
                if run.fetch:
                    latest = snapshot(run.fetch)
                    receipt.update(latest if latest.get("ledger") is not None else run.usage)
                    if run.read_errors:
                        receipt["usageHttpErrors"] = run.read_errors
        run.stage = "usage"
        run.verify(receipt["ledger"])
        status = "REVIEW" if run.answer == "REVIEW" else "PASS"
        run.stage = "complete"
    except (Exception, KeyboardInterrupt) as exc:
        receipt["failure"] = type(exc).__name__
        if not run.live and type(exc) is RuntimeError:
            print(str(exc)[:130])
        code = re.search(r"expected HTTP[0-9 ]+, got (\d{3})", str(exc))
        if code:
            receipt["http"] = int(code[1])
    finally:
        if frontend:
            frontend.terminate()
            try:
                frontend.wait(timeout=10)
            except subprocess.TimeoutExpired:
                frontend.kill()
                frontend.wait()
        if started and compose("down","--volumes","--remove-orphans"):
            status = "INCOMPLETE"
            receipt["cleanupFailed"] = local.PROJECT
        compose_env.clear()
    if run.checks:
        receipt["checks"] = run.checks
    if run.quality:
        receipt["turns"] = len(run.cases)
    print(status, "Coach browser", json.dumps(dict(receipt,stage=run.stage,answer=run.answer)))
    return 0 if status == "PASS" else 1


if __name__ == "__main__":
    sys.exit(main())
