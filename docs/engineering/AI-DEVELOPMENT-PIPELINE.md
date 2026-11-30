# AI-assisted engineering and governed PR automation

Version 3.0 | 28/11/2026 | Proposed design; evidence status in MASTER.md.

## AI Development Pipeline (engineering automation)

Distinct from product AI and content pipeline. Owner sets product outcomes, architecture and risk; AI planning/coding/QA/review agents propose and implement approved issues.

```mermaid
flowchart TD
    A[Product requirement] --> B[Planner and Architect]
    B --> C[Owner scope approval]
    C --> D[GitHub issues and dependencies]
    D --> E[Trusted dispatcher]
    E --> F[Isolated implementation worker]
    F --> G[Patch and test evidence]
    G --> H[Independent validation]
    H -->|Fail, bounded retry| F
    H -->|Pass| I[Trusted PR publisher]
    I --> J[CI and review]
    J --> K{Risk policy}
    K -->|Medium/high| L[Human approval]
    K -->|Eligible low risk| M[Protected merge]
    L --> M
    M --> N[Staging and smoke test]
    N --> O[Production approval]
    O --> P[Sentry monitoring]
    P --> Q[Redacted triage and dedupe]
    Q --> D
```

GitHub Issues states BACKLOG → READY → CLAIMED → IMPLEMENTING → VALIDATING → PR_OPEN → REVIEW → MERGED → DEPLOYED, exceptions BLOCKED/FAILED. Each issue specifies target repo, owning module, acceptance criteria, dependencies, permitted scope, risk and tests. Only trusted owner/policy labels authorize dispatch. One active coding job per repo and bounded retry (e.g. two repairs), budget and cancellation.

Workflows: ci.yml, ai-triage.yml, ai-implement.yml, ai-publish.yml, ai-review.yml, ai-ci-fix.yml, deploy-staging.yml, deploy-production.yml, daily-report.yml. Coding worker has no merge/production secrets; independent unprivileged validation and trusted publisher verify patch scope/integrity, no execution of patch in privileged job. Protect main, no direct push/bypass. Use least-privilege GitHub App and verified triggers. GitHub token event restrictions and repository plan features must be tested. Medium/high risk (auth, data migrations, grading, content license policy, AI tools, CI/agent rules) always human review. Start all manual merge. Later only deterministic allowlisted low-risk changes eligible for auto-merge. Deployment is separate and requires staging smoke and release policy. Sentry signals redact PII before triage; dedupe, reproduce, regression test, PR. No unrestricted retries. Report cost, blockers, failures and PRs.

## AI-assisted development and PR pipeline

GitHub milestone issues are the execution unit. Planner converts approved milestone into small dependency-ordered issues (contracts first → migration/domain → API/events → tests → integration). Implement one issue per branch and avoid concurrent conflicting edits. Coding agent may inspect the repos, read master docs/AGENTS.md, implement scoped changes, run tests, open PR if authorized. Never give production keys to agent.

PR includes issue/milestone ID, cause/context, changed files and APIs, DB compatibility, exact test output, demo, risk, rollback, remaining work. Independent CI validates checkout without privileged secrets. Separate trusted PR publication, protected main. Start manual merge; only allowlisted low-risk changes may later auto-merge when trusted CI and review pass. Retry repair at most twice by default; escalate blockers. No agent bypass of required checks. Production deploy remains separate approval. Sentry triage (redacted/deduplicated), issue creation, reproduction and regression tests introduced after staging instrumentation. Report progress per milestone, not number of agents or commits.

## Reusable prompt to implement one milestone

Copy into your coding agent; replace M1 with the milestone to execute. Do not ask it to implement M0–M10 together.

```text
You are the backend engineer for BandUp AI.
Read AGENTS.md, docs/MASTER.md and the selected milestone with its required links first.
Target milestone: M1. Implement only its approved scope.

1. Inspect existing repository, check prerequisite milestone evidence,
   actual FE contracts and current tools. State missing dependencies.
2. Create a concrete file-by-file plan, API/data changes and test plan.
   Do not invent missing FE contracts or rewrite unrelated code.
3. Implement incrementally on an isolated branch. Respect service and
   database ownership, Java 21, pinned compatible BOM, Flyway,
   security, error handling and contract conventions.
4. Add unit and integration tests for normal, negative and failure paths.
   Use fake AI in deterministic CI. Never expose keys or personal data.
5. Run applicable Maven verification, Compose smoke, contract and
   security checks. Fix errors; do not bypass failed tests.
6. Update docs, OpenAPI/event schemas, env example and tracker.
7. Report actual changed files, commands and results, migration and
   risks. Open PR only when authorized; do not merge or deploy directly.

If a required input/prerequisite is missing, stop and mark BLOCKED.
A milestone is DONE only when its exit criteria have evidence and
the owner approves. Do not start the next milestone automatically.
```
