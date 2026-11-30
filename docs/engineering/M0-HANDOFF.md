# M0 handoff — stop after this milestone

Date: 28/11/2026. Source: AnhND81225/BandUp_AI_FE commit 494f16c3376daa949ee7f148e36067460782295a. All implementation work below is restricted to M0; the separate experimental M1/M2 PRs are parked and must not be merged as part of M0.

## Deliverables

- Independently inspected actual route definitions, shared state/localStorage, model types, handlers, mock data and page actions. [Traceability](M0-TRACEABILITY.md) accounts for all 18 routes plus shared coach/vocabulary behavior.
- Corrected historical audit drift: Task 1 and Admin are present; local draft labels are accurate; Reading/Listening answers start empty; Full Mock is already unavailable. Diagnostic and session defaults still include prefilled demonstration state.
- Captured the four legacy request/response field shapes from source with provenance, without keys or paid provider requests.
- Drafted first Profile/BFF and Writing Task 1/2 contracts, including content/version, owned session/attempt, draft revision, immutable idempotent submission, asynchronous status, nullable estimates and UTF-16 evidence. No backend endpoint is implemented by this branch.
- Recorded [architecture/identity/data decisions](../architecture/ADR-001-backend-baseline.md), durable vs ephemeral state/import policy, ADL/ponytail boundaries and [dependency-ordered handoff backlog](M0-BACKLOG.md).
- Paired minimal FE safety patch: four anonymous paid-provider routes blocked with HTTP 410; unused direct esbuild removed to resolve the baseline dependency conflict; npm lockfile and one HTTP safety regression test added. Views, authentication and application state otherwise unchanged.

## Executed checks

| Check | Result |
|---|---|
| Bun 1.3.14 frozen install on original source | Fails: cannot parse Bun lockfile v2; recorded, not hidden |
| npm install on original package manifest | Fails: direct esbuild 0.25 conflicts with Vite optional peer; unused direct dependency removed in M0 patch |
| M0 FE npm install --ignore-scripts | PASS; npm package-lock.json is authoritative for this branch |
| npm run lint | PASS |
| npm run build | PASS; pre-existing Vite __dirname/native-loader warning remains |
| npm run test:admin | PASS, 7 tests |
| npm run test:legacy | PASS, 1 HTTP test covering all four disabled paid routes; no provider key/call |
| npm audit --audit-level=critical | PASS; 0 vulnerabilities |
| Redocly CLI 2.84.0 lint, both OpenAPI drafts | PASS, 0 errors; warnings retained for absent license metadata, public auth endpoints without 4xx and redirect-only logout without 2xx. No fake response or ignore rule added to silence them. |

The safety test uses an ephemeral port, a restricted process environment and DOTENV_CONFIG_PATH=/dev/null; no existing secret-bearing env file is opened or changed. No Java runtime, Keycloak, database, Kafka, AI credentials or staging configuration is required by this M0 branch.

## Review limits and stop state

Contract files are proposed and await owner review; this is not proof of backend implementation or grading quality. Provider fixtures are static source shapes, not live model responses. No running public deployment was supplied, so the safety patch is not claimed deployed. Private BE branch protection is unavailable under the current GitHub plan (GitHub returned 403 requiring Pro or public visibility); the repo remains private and no policy is bypassed.

M0 work is handed off for review. STOP here: do not implement M1–M10, merge, deploy, change security/env rules or consume paid AI unless the user gives a new instruction. No later milestone is marked DONE.

Historical handoff note: the user resumed work on 30/11/2026. See current STATUS.md for implementation evidence; the original M0 stop statement above records the earlier checkpoint.
