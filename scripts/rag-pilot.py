"""Disposable synthetic benchmarks. Only the owner may use --live in a private TTY."""
import contextlib
import getpass
from functools import partial
import importlib.util
import io
import json
import sys
import time
import uuid
import rag_twenty as suite
from rag_pilot_http import PilotHttp
from rag_receipt import safe_code, snapshot
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
spec = importlib.util.spec_from_file_location("owner_smoke", ROOT / "scripts/local-paid-check.py")
smoke = importlib.util.module_from_spec(spec)
spec.loader.exec_module(smoke)
CASE = smoke.CASE
MODEL = "gpt-4.1-mini"
EMBED = "text-embedding-3-small"


def main():
    if len(sys.argv)!=2 or sys.argv[1] not in ("--simulate", "--live", "--simulate-20", "--live-20"):
        raise SystemExit("Choose --simulate, --simulate-20, owner-only --live or --live-20")
    live = sys.argv[1] in ("--live","--live-20")
    twenty = sys.argv[1].endswith("-20")
    calls, tokens, usd = (suite.CALLS, suite.TOKENS, float(suite.USD)) if twenty else (4,60000,1)
    local = smoke.isolated_stack(paid=live)
    local.COMPOSE += ["-f", str(ROOT / "infra/compose.rag-pilot.yaml")]
    local.ENV.update(OPENAI_TEXT_MODEL=MODEL, OPENAI_EMBEDDING_MODEL=EMBED)
    if live:
        if not sys.stdin.isatty() or not sys.stderr.isatty():
            raise SystemExit("Owner terminal required")
        if twenty:
            print("20 synthetic cases. Expected approximately USD 0.01 based on the single pilot.")
        print(f"Maximum {calls} calls, {tokens} tokens and USD {usd} by rate card.")
        print("Check standard USD/million rates first: gpt-4.1-mini 0.40/0.10/1.60, text-embedding-3-small 0.02.")
        phrase = f"RUN {calls} PAID CALLS"
        if input(f"If rates match, type {phrase}: ") != phrase:
            return
        key = getpass.getpass("OpenAI API key (hidden): ").strip()
        if not key or any(c.isspace() for c in key):
            raise SystemExit("No valid credential entered.")
        local.ENV.update(OPENAI_API_KEY=key, PILOT_LIVE="true")
    progress = {"stage": "startup", "completedCases": 0}
    budget = None

    def expect(status, response, label):
        if response[0] != status:
            code = response[0]
            if type(code) is int and 100 <= code <= 599:
                progress["http"] = code
            if isinstance(response[1], dict):
                progress["code"] = safe_code(response[1].get("code"))
            raise RuntimeError(f"HTTP {response[0]} during {label}")
        return response[1]
    def compose(*args):
        if local.compose(*args, capture=True, check=False).returncode:
            raise RuntimeError("Disposable compose operation failed: " + args[0])
    identity, gateway = local.ENV["IDENTITY_ORIGIN"], local.GATEWAY_ORIGIN
    request = PilotHttp(partial(local.request, timeout=45), gateway, progress)
    try:
        compose("up", "-d", "--build", "--wait", "--wait-timeout", "300", "gateway")
        progress["stage"] = "login"
        admin = expect(200, request("POST", identity + "/realms/master/protocol/openid-connect/token",
                       dict(grant_type="password", client_id="admin-cli", username=local.ENV["KEYCLOAK_ADMIN_USER"],
                            password=local.ENV["KEYCLOAK_ADMIN_PASSWORD"]), form=True), "test login")["access_token"]
        def read(path, token):
            return expect(200, request("GET", gateway+"/api/v1/admin/"+path, token=token), "read "+path.split("/")[0])
        def run(post, author, reviewer, publisher, source, reviewer_id, first_version):
            base = "/admin/content/rag"
            progress["stage"] = "indexing"
            versions = [first_version]
            if twenty:
                publish = m5.publish_fixture
                for doc in suite.DOCUMENTS:
                    progress["document"] = len(versions) + 1
                    versions.append(publish(request, expect, gateway, author, reviewer,
                                            publisher, source, reviewer_id, *doc))
            progress.pop("document", None)
            progress["stage"] = "collect-chunks"
            indexes = read("content/rag", publisher)["indexes"]
            chunks = []
            for version in versions:
                index = next(i for i in indexes if i["version_id"] == version)
                chunk, = read("content/rag/indexes/"+index["id"]+"/chunks", publisher)
                chunks.append(chunk["id"])
            if twenty:
                drafts = suite.drafts(chunks, reviewer_id)
            else:
                chunk = chunks[0]
                label = dict(queryText=CASE["question"], track="Academic", skillId="writing.task2", language="en",
                             category="ANSWERABLE", goldChunks=[chunk], reviewerId=reviewer_id)
                draft = dict(label=label, purpose="COACH", mode="GUIDED", origin="AUTHORED",
                             referenceAnswer=CASE["answer"], sourceRef=CASE["id"])
                drafts = [draft]
            progress["stage"] = "prepare-dataset"
            batch = post(base+"/datasets/prepare", dict(name="Synthetic pilot", cases=drafts), author)
            progress["stage"] = "review-fixtures"
            for case_id in batch["caseIds"]:
                post(base+"/cases/"+case_id+"/review", dict(expectedVersion=0, approved=True,
                 evidence="Synthetic smoke only. Not an independent academic sign-off."), reviewer)
            progress["stage"] = "enqueue"
            report = post(base+"/reports", dict(caseIds=batch["caseIds"], reviewerId=reviewer_id), publisher, 202)
            progress["stage"] = "evaluation"
            for _ in range(230 if twenty else 150):
                row = next(r for r in read("content/rag/reports", publisher) if r["id"] == report["id"])
                progress["completedCases"] = len(row.get("outcomes", []))
                if row["state"] == "COMPLETED":
                    progress["stage"] = "results"
                    summary = read("content/rag/reports/"+report["id"], publisher)
                    hybrid = next(s for s in summary if s["variant"] == "hybrid")
                    if twenty:
                        rows = read("content/rag/reports/"+report["id"]+"/results", publisher)
                        progress["stage"] = "check-results"
                        return suite.report(batch["caseIds"], drafts, rows, hybrid, live)
                    if hybrid["FaithfulnessSamples"] != 1 or hybrid["embeddingProvider"] != ("OPENAI" if live else "SIMULATED"):
                        raise RuntimeError("Missing judge or unexpected provider")
                    cases = read("content/rag/reports/"+report["id"]+"/results", publisher)
                    case = next(c for c in cases if c["variant"] == "hybrid")
                    statuses = case.get("citationStatuses")
                    allowed = {"MISSING_SOURCE", "INVALID_SOURCE", "EMPTY_QUOTE", "QUOTE_MISMATCH",
                               "UNGROUNDED", "UNSUPPORTED_QUOTE", "SUPPORTED"}
                    if (case.get("version") != "rag-v2" or not isinstance(statuses, list)
                            or not 1 <= len(statuses) <= 8 or any(code not in allowed for code in statuses)
                            or len(statuses) != case["claims"] or statuses.count("SUPPORTED") != case["correct"]
                            or statuses.count("MISSING_SOURCE") != case["missing"]):
                        raise RuntimeError("Invalid citation diagnostics")
                    diagnostics = {k: case[k] for k in ("claims", "pairs", "exactPairs", "correct", "missing", "citationStatuses")}
                    return diagnostics | {k: hybrid[k] for k in ("embeddingProvider","Recall5","Precision5","MRR","Ndcg10","Faithfulness","CitationAccuracy","searchMs","answerUsd","judgeUsd")}
                if row["state"] == "FAILED":
                    progress["code"] = safe_code(row.get("error_code"))
                    raise RuntimeError("Pilot stopped before completion")
                time.sleep(1)
            progress["stage"] = "evaluation-timeout"
            raise RuntimeError("Pilot timeout")
        with contextlib.redirect_stdout(io.StringIO()):
            progress["stage"] = "budget-login"
            m5 = smoke.load("pilot_budget","m5-smoke.py")
            budget = m5.budget_actor(request,expect,identity,gateway,admin)
            progress["stage"] = "rate-cards"
            for model, kind, prices in [(MODEL,"TEXT",(0.4,0.1,1.6)),(EMBED,"EMBEDDING",(0.02,0.02,0))]:
                card = dict(model=model,kind=kind,inputPerMillion=prices[0],cachedPerMillion=prices[1],
                            outputPerMillion=prices[2],sourceRef="https://developers.openai.com/api/docs/models/"+model,
                            reason="Isolated synthetic pilot")
                expect(200,request("POST",gateway+"/api/v1/admin/ai/rate-cards",card,budget,
                       extra_headers={"Idempotency-Key":str(uuid.uuid4())}),"install test rate card")
            progress["stage"] = "source-review"
            content = smoke.load("pilot_content", "content-smoke.py")
            actors = content.reviewed_source(request, expect, identity, gateway, admin)
            progress.update(stage="fixtures-and-first-index", document=1)
            quota = dict(maxRequests=calls, maxConcurrent=1, maxTokens=tokens,
                         spendUsd=usd, reason="Synthetic pilot only")
            first = m5.prepare_with_budget(request, expect, gateway, budget, *actors[1:], quota, CASE["source"])
            result = run(*actors, first)
            progress["stage"] = "usage"
            totals = read("ai/usage/summary",budget)
        progress["stage"] = "reconcile"
        if twenty:
            suite.verify_usage(totals, live, result["hybrid"]["FaithfulnessSamples"])
            passed = result["passed"] == 20
        else:
            passed = result["claims"] == result["correct"]
        status = "PASS" if passed else "REVIEW"
        if twenty:
            result["recovery"] = {k: progress.get(k, 0) for k in (
                "readRetries", "publishChecks", "confirmedPublishes", "publishRetries")}
        print(status, "isolated RAG pilot (not a release report)",json.dumps(result))
        print("Calls",totals.get("requests"),"estimated USD",totals.get("estimatedCostUsd"))
    except (Exception, KeyboardInterrupt) as exc:
        receipt = dict(progress, mode="live" if live else "simulation", ledger=None)
        if isinstance(exc, KeyboardInterrupt):
            receipt["interrupted"] = True
        if budget:
            def fetch(path):
                status, body = local.request("GET", gateway+"/api/v1/admin/"+path, token=budget)
                if status != 200:
                    raise RuntimeError("Ledger unavailable")
                return body
            receipt.update(snapshot(fetch))
        print("INCOMPLETE", json.dumps(receipt), file=sys.stderr, flush=True)
        raise
    finally:
        failed = sys.exc_info()[0] is not None
        try:
            compose("down","--volumes","--remove-orphans")
            if not local.remove_run_images(local.ENV, local.PROJECT):
                raise RuntimeError("Test image cleanup failed")
        except Exception:
            print("Cleanup incomplete. Check the disposable project. Do not repeat the pilot.", file=sys.stderr)
            if not failed:
                raise SystemExit(1)
        finally:
            local.ENV.pop("OPENAI_API_KEY",None)


if __name__ == "__main__":
    try:
        main()
    except KeyboardInterrupt:
        raise SystemExit("Interrupted. Do not retry paid calls.")
    except Exception as exc:
        if sys.argv[1:] in (["--simulate"], ["--simulate-20"]):
            print(str(exc) if type(exc) is RuntimeError else "Simulation failed: "+type(exc).__name__)
        else:
            print("Pilot incomplete. Do not retry paid calls.")
        sys.exit(1)
