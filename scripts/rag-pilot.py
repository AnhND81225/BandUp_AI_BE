"""One disposable synthetic benchmark. Only the owner may use --live in a private TTY."""
import contextlib
import getpass
import importlib.util
import io
import json
import sys
import time
import uuid
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
spec = importlib.util.spec_from_file_location("owner_smoke", ROOT / "scripts/local-paid-check.py")
smoke = importlib.util.module_from_spec(spec)
spec.loader.exec_module(smoke)
CASE = smoke.CASE
MODEL = "gpt-4.1-mini"
EMBED = "text-embedding-3-small"


def main():
    if sys.argv[1:] not in (["--simulate"], ["--live"]):
        raise SystemExit("Choose --simulate or owner-only --live")
    live = sys.argv[1] == "--live"
    local = smoke.isolated_stack()
    if not live:
        del local.COMPOSE[-2:]
    local.COMPOSE += ["-f", str(ROOT / "infra/compose.rag-pilot.yaml")]
    local.ENV.update(OPENAI_TEXT_MODEL=MODEL, OPENAI_EMBEDDING_MODEL=EMBED)
    if live:
        if not sys.stdin.isatty() or not sys.stderr.isatty():
            raise SystemExit("Owner terminal required")
        print("One synthetic case. Maximum 4 calls, 60000 tokens and USD 1 by rate card.")
        print("Check standard USD/million rates first: gpt-4.1-mini 0.40/0.10/1.60, text-embedding-3-small 0.02.")
        if input("If rates match, type RUN 4 PAID CALLS: ") != "RUN 4 PAID CALLS":
            return
        key = getpass.getpass("OpenAI API key (hidden): ").strip()
        if not key or any(c.isspace() for c in key):
            raise SystemExit("No valid credential entered.")
        local.ENV.update(OPENAI_API_KEY=key, PILOT_LIVE="true")
    def expect(status, response, label):
        if response[0] != status:
            raise RuntimeError(f"HTTP {response[0]} during {label}")
        return response[1]
    def compose(*args):
        if local.compose(*args, capture=True, check=False).returncode:
            raise RuntimeError("Disposable compose operation failed: " + args[0])
    identity, gateway = local.ENV["IDENTITY_ORIGIN"], local.GATEWAY_ORIGIN
    try:
        compose("up", "-d", "--build", "--wait", "--wait-timeout", "300")
        admin = expect(200, local.request("POST", identity + "/realms/master/protocol/openid-connect/token",
                       dict(grant_type="password", client_id="admin-cli", username=local.ENV["KEYCLOAK_ADMIN_USER"],
                            password=local.ENV["KEYCLOAK_ADMIN_PASSWORD"]), form=True), "test login")["access_token"]
        def read(path, token):
            return expect(200, local.request("GET", gateway+"/api/v1/admin/"+path, token=token), "read "+path.split("/")[0])
        def run(post, author, reviewer, publisher, source, reviewer_id, item):
            base = "/admin/content/rag"
            index = next(i for i in read("content/rag", publisher)["indexes"] if i["version_id"] == item["coachVersionId"])
            chunk = read("content/rag/indexes/"+index["id"]+"/chunks", publisher)[0]["id"]
            label = dict(queryText=CASE["question"], track="Academic", skillId="writing.task2", language="en",
                         category="ANSWERABLE", goldChunks=[chunk], reviewerId=reviewer_id)
            draft = dict(label=label, purpose="COACH", mode="GUIDED", origin="AUTHORED",
                         referenceAnswer=CASE["answer"], sourceRef=CASE["id"])
            batch = post(base+"/datasets/prepare", dict(name="Synthetic pilot", cases=[draft]), author)
            post(base+"/cases/"+batch["caseIds"][0]+"/review", dict(expectedVersion=0, approved=True,
                 evidence="Synthetic smoke only. Not an independent academic sign-off."), reviewer)
            report = post(base+"/reports", dict(caseIds=batch["caseIds"], reviewerId=reviewer_id), publisher, 202)
            for _ in range(150):
                row = next(r for r in read("content/rag/reports", publisher) if r["id"] == report["id"])
                if row["state"] == "COMPLETED":
                    summary = read("content/rag/reports/"+report["id"], publisher)
                    hybrid = next(s for s in summary if s["variant"] == "hybrid")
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
                    raise RuntimeError("Pilot stopped before completion")
                time.sleep(1)
            raise RuntimeError("Pilot timeout")
        with contextlib.redirect_stdout(io.StringIO()):
            budget = smoke.load("pilot_budget","m5-smoke.py").budget_actor(local.request,expect,identity,gateway,admin)
            for model, kind, prices in [(MODEL,"TEXT",(0.4,0.1,1.6)),(EMBED,"EMBEDDING",(0.02,0.02,0))]:
                card = dict(model=model,kind=kind,inputPerMillion=prices[0],cachedPerMillion=prices[1],
                            outputPerMillion=prices[2],sourceRef="https://developers.openai.com/api/docs/models/"+model,
                            reason="One-case isolated synthetic pilot")
                expect(200,local.request("POST",gateway+"/api/v1/admin/ai/rate-cards",card,budget,
                       extra_headers={"Idempotency-Key":str(uuid.uuid4())}),"install test rate card")
            result = smoke.load("pilot_content","content-smoke.py").prepare(
                local.request,expect,identity,gateway,admin,performance_bank=run,coach_source=CASE["source"],
                m5_quota=dict(maxRequests=4,maxConcurrent=1,maxTokens=60000,spendUsd=1,reason="One-case test only"))
            totals = read("ai/usage/summary",budget)
        status = "PASS" if result["claims"] == result["correct"] else "REVIEW"
        print(status, "isolated RAG pilot (not a release report)",json.dumps(result))
        print("Calls",totals.get("requests"),"estimated USD",totals.get("estimatedCostUsd"))
    finally:
        compose("down","--volumes","--remove-orphans")
        local.ENV.pop("OPENAI_API_KEY",None)


if __name__ == "__main__":
    try:
        main()
    except Exception as exc:
        print(str(exc) if type(exc) is RuntimeError and not sys.argv[1:] == ["--live"] else "Pilot incomplete. Do not retry paid calls.")
        sys.exit(1)
