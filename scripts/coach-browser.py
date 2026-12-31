"""One isolated Coach browser exercise, with explicit owner-only live opt-in."""
import contextlib
import getpass
import importlib.util
import io
import json
import re
from pathlib import Path
import subprocess
import socket
import time
import sys
from uuid import UUID, uuid4

from rag_receipt import snapshot, safe_code
from rag_pilot_http import PilotHttp

ROOT = Path(__file__).resolve().parents[1]
MODEL = "gpt-4.1-mini"
EMBED = "text-embedding-3-small"


class Exercise:
    quota = dict(maxRequests=3, maxConcurrent=1, maxTokens=60000, spendUsd=0.10,
                 reason="Disposable guided Coach browser exercise")

    def __init__(self, live, quality=False, extended=False):
        self.extended = extended
        self.topic_number = 0
        self.quality = quality
        self.cases = []
        if quality and live:
            self.quota = dict(self.quota, maxRequests=58, maxTokens=200000)
        elif quality:
            self.quota = dict(self.quota, maxRequests=58, maxTokens=2000000, spendUsd=5)
        if extended:
            if not quality:
                raise ValueError("Extended coverage requires quality mode")
            self.quota = dict(self.quota, maxRequests=166, maxTokens=500000 if live else 5000000,
                              spendUsd=0.20 if live else 10)
        self.live = live
        self.fetch = None
        self.stage = "startup"
        self.answer = None
        self.checks = {}
        self.completed = False
        self.usage = {}
        self.read_errors = []
        self.index_error = None
        self.index_probe = None

    def configure(self, request, expect, gateway, token):
        base = gateway + "/api/v1/admin/"
        reader = PilotHttp(request, gateway, {})
        def page(path):
            result = reader.read(base+path, token)
            if result[0] != 200:
                self.read_errors.append(result[0])
            return expect(200, result, "usage")
        def fetch(path):
            rows = page(path)
            if self.extended and path == "ai/usage/calls" and len(rows) == 100:
                cursor = UUID(rows[-1]["call_id"])
                rows = rows + page(f"{path}?cursor={cursor}")
                if len({r["call_id"] for r in rows}) != len(rows):
                    raise RuntimeError("Repeated usage rows")
            return rows
        self.fetch = fetch
        self.stage = "rate-cards"
        for model, kind, rates in [(MODEL if self.live else "test-text-v1", "TEXT", (0.4,0.1,1.6)), (EMBED, "EMBEDDING", (0.02,0.02,0))]:
            card = dict(model=model, kind=kind, inputPerMillion=rates[0], cachedPerMillion=rates[1],
                        outputPerMillion=rates[2], reason=self.quota["reason"],
                        sourceRef="https://developers.openai.com/api/docs/models/"+model)
            expect(200, request("POST", base+"ai/rate-cards", card, token,
                                extra_headers={"Idempotency-Key": str(uuid4())}), "rate card")
        self.stage = "source-setup"

    def indexing(self, stage, error=None):
        if stage not in ("index-submit", "index-embedding", "index-status", "index-publish"):
            raise ValueError("Unknown indexing stage")
        self.stage = stage
        if stage == "index-submit" and self.live and self.extended:
            self.stage = "index-dns-preflight"
            if self.index_probe is None or not dns_ready(self.index_probe):
                raise RuntimeError("AI Tutor DNS preflight failed before index submission")
            self.stage = stage
        if error is not None:
            self.index_error = safe_code(error)

    def next_topic(self, line):
        if (not self.extended or self.topic_number >= 10
                or line.strip() != f"READY topic {self.topic_number + 1}"
                or self.cases != list(range(1, 31 + 5*self.topic_number))):
            raise RuntimeError("Invalid topic transition")
        self.topic_number += 1
        topic = self.publish_topic(self.topic_number)
        self.stage = f"topic-{self.topic_number}"
        return topic

    def start_browser(self, *args, **kwargs):
        self.stage = "browser-login"
        return subprocess.Popen(*args, **kwargs)

    def observe(self, line):
        line = line.strip()
        if self.quality and line.startswith("PASS Coach case "):
            self.cases.append(int(line.split()[3]))
            self.stage = f"after-turn-{self.cases[-1]}"
        elif self.live and line.startswith("Coach checks "):
            checks = json.loads(line.removeprefix("Coach checks "))
            self.checks = {k: checks[k] for k in ("correction", "format", "explanation")
                           if type(checks.get(k)) is bool}
        elif self.extended and line.startswith("READY topic "):
            self.stage = f"topic-setup-{self.topic_number + 1}"
        elif line.startswith("FAIL Coach "):
            code = line.removeprefix("FAIL Coach ")
            if code in {
                        "PW_RATE_LIMIT", "PW_PROVIDER_UNAVAILABLE", "PW_JOB_FAILED", "PW_JOB_CANCELLED",
                        "PW_JOB_PENDING", "PW_UI_TIMEOUT", "PW_STATUS_READ",
                        "COACH_PROVIDER_TIMEOUT", "COACH_PROVIDER_IO_UNKNOWN",
                        "PW_CITATIONS",
                        "PW_CONTEXT",
                        "PW_HISTORY",
                        "PW_LANGUAGE",
                        "PW_PROOF",
                        "PW_PROVIDER",
                        "PW_RECORD",
                        "PW_REFUSAL",
                        "PW_RELOAD",
                        "PW_RENDER",
                        "PW_RESPONSE_KIND",
                        "PW_SCREENSHOT",
                        "PW_SUBMIT", "PW_SUBMIT_HTTP", "PW_SUBMIT_SERVER",
                        "PW_SUBMIT_401", "PW_SUBMIT_403", "PW_SUBMIT_409", "PW_SUBMIT_422", "PW_SUBMIT_429",
                        "PW_WAIT",
                        "COACH_STRUCTURE_INVALID",
                        "COACH_REPLY_EMPTY",
                        "COACH_REPLY_TOO_LONG",
                        "COACH_LANGUAGE_MISMATCH",
                        "COACH_REFERENCE_MISMATCH", "COACH_AGREEMENT_INCONSISTENT", "COACH_AGREEMENT_UNVERIFIED", "COACH_EDIT_SCOPE_INVALID",
                        "COACH_CITATIONS_MISSING",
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
                        "COACH_CITATIONS_EXCESS",
                        "COACH_REFUSAL_SCOPE_INVALID",
                        "AI_OUTPUT_INVALID", "AI_EVIDENCE_INVALID", "AI_OUTPUT_INCOMPLETE",
                        "RAG_CITATION_INVALID", "AI_REFUSED", "AI_CALL_OUTCOME_UNKNOWN", "REVIEW_NEEDED"}:
                self.answer = code
                self.stage = f"reply-{len(self.cases) + 1}"
        elif line == "PASS Coach before draft":
            self.stage = "library-and-draft"
        elif line == "PASS reached 12b-draft":
            self.stage = "reply"
        elif line in ("PASS Coach answer MATCH", "PASS Coach answer REVIEW"):
            self.answer = line.split()[-1]
            self.stage = "restore-and-isolation"
        elif line == "READY revoke coach source":
            # No provider work follows the saved reply. Preserve the settled ledger before revocation.
            if self.fetch and not self.extended:
                self.usage = snapshot(self.fetch)
            self.stage = "withdrawal"
        elif line == ("PASS Coach quality complete" if self.quality else "PASS Coach single send, saved evidence, peer isolation and revoked source"):
            self.completed = True

    def verify(self, ledger):
        if not self.completed or (self.live and self.answer not in ("MATCH", "REVIEW")):
            raise RuntimeError("Missing browser receipt")
        if self.extended and self.topic_number != 10:
            raise RuntimeError("Missing topic")
        if self.quality and self.cases != list(range(1, 81 if self.extended else 31)):
            raise RuntimeError("Incomplete quality cases")
        expected = self.quota["maxRequests"]
        if (not ledger or ledger.get("requests") != expected or ledger.get("successCount") != expected
                or ledger.get("simulatedRequests") != (0 if self.live else expected)
                or any(ledger.get(k) != 0 for k in ("failedCount","unknownUsageRequests","unknownCostRequests"))
                or not 0 <= ledger.get("estimatedCostUsd", -1) <= self.quota["spendUsd"]):
            raise RuntimeError("Usage mismatch")


def dns_ready(probe):
    # Only repeat name resolution. Never retry a provider request or an index command.
    for delay in (0, 2, 5):
        if delay:
            time.sleep(delay)
        try:
            if probe():
                return True
        except (socket.gaierror, subprocess.TimeoutExpired):
            continue
    return False


def check_live_dns():
    if not dns_ready(lambda: socket.getaddrinfo("api.openai.com", 443, type=socket.SOCK_STREAM)):
        raise SystemExit("DNS preflight failed for api.openai.com. No paid run started.")


def container_dns(compose, env):
    result = subprocess.run(
        [*compose, "exec", "-T", "ai-tutor-service", "getent", "hosts", "api.openai.com"],
        cwd=ROOT, env=env, stdin=subprocess.DEVNULL, stdout=subprocess.PIPE,
        stderr=subprocess.DEVNULL, timeout=8)
    return result.returncode == 0 and bool(result.stdout.strip())


def main():
    if sys.argv[1:] not in (["--simulate"], ["--live"], ["--quality"], ["--live-30"], ["--quality-80"], ["--live-80"]):
        raise SystemExit("Choose --simulate, --quality, --live, --live-30, --quality-80 or --live-80")
    mode = sys.argv[1]
    run = Exercise(mode.startswith("--live"), mode not in ("--simulate", "--live"), mode.endswith("-80"))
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
        if run.extended:
            print("80 synthetic turns. Expected USD 0.05-0.08. Limit 166 calls, 500000 tokens, USD 0.20 by rate card.")
        elif run.quality:
            print("30 synthetic turns. Expected USD 0.04-0.10. Limit 58 calls, 200000 tokens, USD 0.10 by rate card.")
        else:
            print("One synthetic Coach exercise. Expected USD 0.0005–0.002. Limit 3 calls, 60000 tokens, USD 0.10 by rate card.")
        print("USD per million tokens: gpt-4.1-mini 0.40/0.10/1.60, text-embedding-3-small 0.02.")
        confirm = f"RUN {run.quota['maxRequests']} PAID CALLS"
        if input(f"Type {confirm}: ").strip() != confirm:
            raise SystemExit("Cancelled")
        if run.extended:
            check_live_dns()
        key = getpass.getpass("OpenAI API key (hidden): ").strip()
        if not key or any(c.isspace() for c in key):
            raise SystemExit("Invalid key")
        if run.quality:
            evidence = ROOT/("artifacts/coach-live-80" if run.extended else "artifacts/coach-live-30")
            evidence.mkdir(mode=0o700, parents=True, exist_ok=False)
        compose_env["OPENAI_API_KEY"] = key
        local.COMPOSE.extend(["-f", str(ROOT/"infra/compose.paid-check.yaml")])

    def compose(*args):
        return subprocess.run(local.COMPOSE+list(args), cwd=ROOT, env=compose_env,
                              stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL).returncode

    if run.quality and not run.live:
        evidence = ROOT/("artifacts/coach-quality-80" if run.extended else "artifacts/coach-quality")
        evidence.mkdir(parents=True, exist_ok=True)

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
        if run.live and run.extended:
            run.index_probe = lambda: container_dns(local.COMPOSE, compose_env)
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
        if run.extended and receipt.get("callStates") != {"COMPLETED":166}:
            raise RuntimeError("Missing settled calls")
        status = "REVIEW" if run.answer == "REVIEW" or (run.live and run.quality) else "PASS"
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
        if started and (compose("down","--volumes","--remove-orphans")
                        or not local.remove_run_images(local.ENV, local.PROJECT)):
            status = "INCOMPLETE"
            receipt["cleanupFailed"] = local.PROJECT
        compose_env.clear()
    if run.index_error:
        receipt["indexError"] = run.index_error
    if run.checks:
        receipt["checks"] = run.checks
    if run.quality:
        receipt["turns"] = len(run.cases)
    receipt.update(stage=run.stage,answer=run.answer)
    print(status, "Coach browser", json.dumps(receipt))
    if run.quality:
        (evidence/"receipt.json").write_text(json.dumps(dict(receipt,status=status),indent=2))
    return 0 if status == "PASS" else 1


if __name__ == "__main__":
    sys.exit(main())
