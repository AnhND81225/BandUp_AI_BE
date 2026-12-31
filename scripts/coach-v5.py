"""Offline-only Coach regression. No credentials or provider options."""
import csv
import json
import math
import os
import shutil
import subprocess
import sys
import time
import xml.etree.ElementTree as ET
from collections import Counter
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
FE = ROOT.parent / "BandUp_AI_FE"
ART = ROOT / "artifacts"
TOPICS = ROOT / "services/ai-tutor-service/target/coach-v5"
MODULES = ["ai-tutor-service", "content-service", "practice-service"]
INDEX = "interruptedIndexingKeepsUnknownBillingAndBlocksReplay"
VALIDATE = "coachRejectsIncompleteOutputAfterProviderSuccess"
REPLAY = "coachReplayAndPeerIsolation"
PROBES = ("missingFigure", "inventedFigure", "partialNumber", "matchingNumber", "quotedExercise")
CONTROLS = {
    1: [INDEX], 2: ["indexingClassifiesNestedTransportFailuresWithoutExposingDetails"],
    3: [INDEX], 4: ["embeddingDeadlineIsSeparateFromLogin"],
    5: ["test_index_wait_expires"], 6: ["deniedEmbeddingCanResumeWithoutDoubleCallingAndFakeProviderRejectsProduction"],
    7: ["test_login_after_publication"], 8: ["expired"], 9: [REPLAY], 10: ["pending"],
    11: [VALIDATE], 12: [VALIDATE], 13: ["coachEmptyRetrievalBlocksGeneration"],
    14: ["coachRechecksSourcesForDisplayAndProviderHistory"], 15: [REPLAY],
    16: ["timedExam", "fourSkillsLockBeforeScoring"], 17: [VALIDATE],
    18: ["directReversalIsConflict", "unknownIsNotAConfirmedConflict"],
    19: ["quotaAndPauseDenyBeforeAnyProviderCallAndCostStaysUnknownWithoutRateCard"],
    20: ["uncertainCoachCallRetainsReservationAndDoesNotReplay", "queuedCancelIsIdempotentAndExpiredLeaseDoesNotRepeatProviderCall"],
}


def read(path, default):
    return json.loads(path.read_text()) if path.exists() else default


def controls(since, steps, log):
    checks = {key: [ok] for key, ok in steps.items()}
    for module in MODULES:
        for path in (ROOT / "services" / module / "target/surefire-reports").glob("TEST-*.xml"):
            if path.stat().st_mtime < since:
                continue
            for case in ET.parse(path).iter("testcase"):
                if case.get("classname") == "com.bandup.aitutor.job.CoachQuantityTest":
                    checks.setdefault(case.get("name"), []).append(not any(
                        case.find(tag) is not None for tag in ("error", "failure", "skipped")))
                    continue
                name = case.get("name").split("(")[0].split("[")[0]
                checks.setdefault(name, []).append(not any(
                    case.find(tag) is not None for tag in ("error", "failure", "skipped")))
    for line in log.splitlines():
        if line.startswith("test_"):
            checks[line.split()[0]] = [line.endswith(" ... ok")]
    return checks


def report(out, steps, checks, extended=False):
    baseline = out / "baseline"
    receipt = read(baseline / "receipt.json", {})
    ledger = receipt.get("ledger") or {}
    turns = read(baseline / "turns.json", {})
    accounting = (receipt.get("status") == "PASS" and receipt.get("stage") == "complete"
                  and receipt.get("provider") == turns.get("provider") == "SIMULATED"
                  and ledger.get("requests") == ledger.get("successCount") == ledger.get("simulatedRequests") == 58
                  and ledger.get("unknownUsageRequests") == ledger.get("unknownCostRequests") == 0
                  and receipt.get("turns") == len(turns.get("results", [])) == 30)
    rows = []
    def add(key, group, status, data=None, why=""):
        item = data or {}
        rows.append(dict(id=key, group=group, status=status, reason=why,
                         elapsedMs=item.get("elapsedMs"), mode=item.get("providerMode"),
                         kind=item.get("responseKind"), language=item.get("responseLanguage"),
                         semantics="NOT_EVALUATED" if key[0] != "F" else "N/A"))

    b = {r["turn"]: r for r in turns.get("results", [])}
    for n in range(1, 31):
        item = b.get(n)
        ok = item and item.get("workflow") == "PASS" and item.get("providerMode") == (
            "POLICY" if n in (21, 23, 24) else "SIMULATED")
        add(f"B{n:02}", "B", ("PASS" if ok else "FAIL") if item else "BLOCKED", item)
    ui = read(out / "browser.json", {})
    threads = set()
    for n in range(1, 11):
        group = f"C{n:02}"
        snapshots = read(out / (group + ".json"), [])
        thread = snapshots[0]["thread"]["id"] if snapshots else None
        blocked = False
        for i in range(5):
            key = group + "." + str(i+1)
            if blocked or len(snapshots) <= i:
                add(key, group, "BLOCKED")
                blocked = True
                continue
            row = snapshots[i]
            errors = list(row["errors"])
            if row["id"] != key or thread in threads or row["thread"]["id"] != thread:
                errors.append("THREAD_OR_ORDER")
            item = row["thread"]["messages"][-1]
            if ui.get(key) != "PASS":
                errors.append("UI_" + ui.get(key, "MISSING"))
            blocked = bool(errors)
            add(key, group, "FAIL" if errors else "PASS", dict(item, elapsedMs=row["elapsedMs"]), ",".join(errors))
        threads.add(thread)
    for n, names in CONTROLS.items():
        status = "PASS"
        if any(not checks.get(k) for k in names):
            status = "BLOCKED"
        elif any(not all(checks[k]) for k in names):
            status = "FAIL"
        add(f"F{n:02}", "F", status, why=",".join(names))
    if extended:
        for i in range(1, 21):
            for probe in PROBES:
                evidence = checks.get(f"{probe}(String)[{i}]")
                status = "BLOCKED" if not evidence else "PASS" if evidence == [True] else "FAIL"
                add(f"Q{i:02}.{probe}", "Q", status, why=probe)
    groups = {}
    for group in dict.fromkeys(r["group"] for r in rows):
        members = [r for r in rows if r["group"] == group]
        times = sorted(r["elapsedMs"] for r in members if r["elapsedMs"] is not None)
        groups[group] = dict(Counter(r["status"] for r in members))
        if times:
            for q in (50, 95):
                groups[group][f"p{q}Ms"] = times[math.ceil(len(times)*q/100)-1]
    counts = dict(Counter(r["status"] for r in rows))
    ok = counts == {"PASS": 200 if extended else 100} and accounting and all(steps.values())
    result = dict(status="PASS" if ok else "INCOMPLETE", counts=counts, steps=steps,
                  baselineAccounting=accounting, baselineSimulatedLedger=ledger, paidUsd=0,
                  groups=groups, cases=rows)
    (out / "report.json").write_text(json.dumps(result, indent=2))
    with (out / "cases.csv").open("w", newline="") as stream:
        writer = csv.DictWriter(stream, fieldnames=rows[0])
        writer.writeheader()
        writer.writerows(rows)
    print(result["status"], counts, out, flush=True)
    return ok


def run(out, name, command, cwd=ROOT, **extra):
    print("Checking", name, flush=True)
    with (out / (name + ".log")).open("w") as log:
        return subprocess.run(command, cwd=cwd, env={**os.environ, **extra},
                              stdout=log, stderr=subprocess.STDOUT).returncode == 0


def offline(out, since, java):
    steps = {"java": java}
    for path in TOPICS.glob("C??.json"):
        if path.stat().st_mtime >= since:
            shutil.copy(path, out)
    steps["python"] = run(out, "python", [sys.executable, "-m", "unittest", "discover", "-v",
                                         "-s", "scripts", "-p", "test_coach*.py"])
    steps["diagnostics"] = run(out, "diagnostics", ["node", "--test", "scripts/browser/coach-answer.test.mjs"])
    steps["build"] = run(out, "build", ["npm", "run", "build"], FE)
    if steps["build"]:
        env = {"BANDUP_PLAYWRIGHT_MODULE": str(ROOT / "scripts/browser/node_modules/playwright/index.mjs")}
        chrome = Path("/Applications/Google Chrome.app/Contents/MacOS/Google Chrome")
        if chrome.is_file() or shutil.which("google-chrome"):
            env["BANDUP_TEST_CHROME"] = str(chrome) if chrome.is_file() else shutil.which("google-chrome")
        for name, args in [("expired", ["--coach", "--expired-coach"]), ("pending", ["--coach"]),
                           ("topics", ["--coach-v5", str(out)])]:
            steps[name] = run(out, name, ["node", "tests/settings-ui.mjs", *args], FE, **env)
    checks = controls(since, steps, (out / "python.log").read_text())
    return steps, checks


def main(extended=False):
    if len(sys.argv) != 1:
        raise SystemExit("Offline only. No options accepted.")
    out = ART / ("coach-v6" if extended else "coach-v5") / time.strftime("%Y%m%d-%H%M%S")
    out.mkdir(parents=True)
    since = time.time()
    java = run(out, "java", ["./mvnw", "-o", "-fae", "-pl",
        ",".join("services/" + module for module in MODULES), "test",
        "-Dtest=AiMigrationCompatibilityTest,AiIntegrationTest,Coach*Test,OpenAiWireTest,ServiceHttpTest,PracticeIntegrationTest"])
    steps, checks = offline(out, since, java)
    baseline = ART / "coach-quality"
    if baseline.exists():
        baseline.rename(out / "previous-baseline")
    steps["baseline"] = run(out, "baseline", [sys.executable, "-u", "scripts/coach-browser.py", "--quality"])
    if baseline.is_dir():
        shutil.copytree(baseline, out / "baseline")
    return report(out, steps, checks, extended)


if __name__ == "__main__":
    sys.exit(0 if main() else 1)
