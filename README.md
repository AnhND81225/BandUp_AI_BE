# BandUp AI Backend

Java 21 + Spring Boot 4.1.3 / Spring Cloud 2025.1.5. Backend repository for the approved BandUp M0–M10 plan.

## Current implementation

Engineering foundation plus authenticated learner preferences: Gateway/BFF, Keycloak, Redis session/token storage, independent Profile PostgreSQL database/role, Flyway, versioned preferences, onboarding, CSRF, JWT issuer/audience/signature/expiry validation, request correlation and RFC 9457 errors. Frontend integration lives in the paired AnhND81225/BandUp_AI_FE repository.

M1–M10a and the Java package refactor are merged: durable Content/Practice, grounded Assessment/AI Tutor, adaptive Profile, reviewed knowledge/RAG operations and private recorded Speaking/Deepgram. Wider skill workflows remain M10b–e. Provider defaults disabled; deterministic verification needs no real key/env file. Qualified corpus/quality review and numeric grading calibration remain gates; no production readiness is inferred.

## Verify

Requires JDK 21, Docker Engine/Compose, Node 24+ and Python 3. Run from repository root:

```sh
./mvnw -B verify
python3 scripts/check-secret-boundaries.py
npm ci --ignore-scripts --prefix scripts/browser
npm run contracts --prefix scripts/browser
npx --prefix scripts/browser playwright install chromium
python3 scripts/local-check.py
```

On macOS, the browser smoke uses an installed Google Chrome automatically; on CI it uses installed Playwright Chromium. The acceptance stack uses random, memory-only local test passwords and a randomly named Compose project. It never loads `.env`, never contacts paid providers, and removes only its own disposable containers/volume when finished. Ports 8080 and 8081 must be free.

For full local FE acceptance, place the paired FE checkout alongside this repo, install its npm dependencies, then run:

```sh
python3 scripts/local-check.py --frontend --operations --speaking
```

That builds the FE, runs its server on a temporary loopback port, and checks hosted login → onboarding → Settings save → reload → logout, plus backend isolation/recovery checks. Ordinary scripts never delete persistent deployment volumes.

## Development and staging

**IntelliJ:** open this BE folder, select **BandUp Backend** in the Run configuration selector, then click Run. Shared configurations in `.run/` start the backend/dependencies in Docker, with health checks and automatic Docker Desktop startup on macOS. No per-service env/main-class setup is required. Select **BandUp Backend - Stop** to stop the backend while preserving volumes, or **BandUp Full App** for FE+BE. Backend-only leaves frontend port 3000 alone. The launcher finishes after startup; containers keep running. See [LOCAL-SETUP](docs/engineering/LOCAL-SETUP.md#bấm-run-trong-intellij) for details. Existing secret env files stay unchanged.

For ready personal-local configuration, keep the FE repository alongside BE and run:

```sh
./scripts/run-local.sh
```

Creates a missing ignored private `.env` once with blank `OPENAI_API_KEY`/`DEEPGRAM_API_KEY` and generated internal credentials; preserves existing files without opening them. Owner enters keys in that backend file and reruns the launcher. App3000, identity8081, local Mailpit inbox8025. See [LOCAL-SETUP](docs/engineering/LOCAL-SETUP.md) for exact setup, limits, safe key entry and corpus/provider/staging gates. Agent/CI never run this launcher with owner secrets or make paid calls.

Local HTTP requires an explicit `SESSION_COOKIE_SECURE=false`; staging/prod requires HTTPS and secure cookies. BFF and Keycloak origins must match registered redirects exactly. Domain services, Redis and PostgreSQL have no host-published ports. Keycloak registration/email verification/reset requires operator-configured SMTP; SMTP delivery is not claimed verified by the local preverified test account.

Staging inputs: VPS/SSH access, app/identity DNS names, TLS, SMTP, private registry pull access and backup destination. None is provisioned by this change. The manually dispatched image workflow builds/tests/scans before GHCR publication. `scripts/deploy-staging.sh` consumes pre-injected runtime variables and prebuilt commit-tagged images; it does not source an env file. Apply `infra/compose.staging.yaml` with the core file, using `infra/nginx.conf.example` as the reverse-proxy template. No production deployment, automatic merge or real provider call is performed.

## Contracts, migrations and handoff

- Executable contracts: `contracts/openapi/*-v1.json`; files marked `.draft` are historical design references.
- Current 18-route/API and rollout matrix: [M8-ROUTES.md](docs/engineering/M8-ROUTES.md).
- Navigation: [docs/MASTER.md](docs/MASTER.md).
- Evidence and remaining work: [docs/engineering/STATUS.md](docs/engineering/STATUS.md).
- Development/security boundaries: [AGENTS.md](AGENTS.md) and [ADL + ponytail](docs/engineering/AGENT-WORKFLOW.md).

Existing databases: PostgreSQL init SQL only provisions new empty volumes. V1/V2 are additive service-owned migrations. Do not edit applied migrations or run deployment `down --volumes`. Back out app images only when the previous version remains compatible; test backup/restore before any real pilot.

## Resumed M1 verification — 30/11/2026

The user resumed work after M0. M0 handoff is integrated without merging either PR into main. See [M1 handoff](docs/engineering/M1-HANDOFF.md) for current evidence. Required draft revision validation, framework 404/405 errors, bounded database-outage 503/recovery, W3C trace propagation, and automated OpenAPI lint are covered. Existing security/env rules are unchanged.

## M3 Content service
Current review branch adds internal content-service8082/content_db. For existing volumes, follow docs/engineering/M3-HANDOFF.md additive provisioning and realm update; do not reset volumes. Supply CONTENT_DB_PASSWORD through runtime configuration. scripts/import-content-seeds.py accepts config via stdin and imports20 pending-review draft fixtures; it does not publish. Learning Hub and Writing Studio now use the published catalog, with an honest empty state until an independent reviewer and publisher complete the workflow. See M3-TASK.md for BR/tests and the remaining human corpus gate.

## M4 Practice and lazy routes
Practice service8083/practice_db stores versioned drafts and immutable submissions. Local optional Kafka profile: `--profile messaging`; acceptance script includes it automatically. Broker outage retains durable outbox, so202 is saved/pending rather than graded. For existing volumes and authenticated staging Kafka, follow docs/engineering/M4-HANDOFF.md; no secret env file reads or volume resets. FE routes now lazy-load and Studio autosaves to the server with explicit conflict/outcome recovery. M4 is merged; M5 integration remains subject to its own review/release gates.

## M5 grounded assessment and AI Tutor
See [M5 handoff](docs/engineering/M5-HANDOFF.md) for service ownership, policies, API contracts, additive rollout/backout and actual evidence. The ordinary acceptance script uses a clearly simulated provider. Owner-run optional local OpenAI check: `python3 scripts/local-paid-check.py`; hidden terminal key entry, bounded3-call synthetic test, no automatic paid retry. Never pass a key as a CLI argument or send it to chat. Paid execution and expert grading are separate from engineering CI. Stop before M5 merge/deploy/M6.

## M9 local operations checkpoint

Read [M9-OPERATIONS](docs/engineering/M9-OPERATIONS.md) for the opt-in private metrics/alerts stack, confirmed data requests, controlled erasure, encrypted all6-DB backup/quarantine restore and digest-pinned staging preflight. `python3 scripts/local-check.py --frontend --operations` uses only generated synthetic credentials/data and simulated providers. No actual staging, paid provider, production SLO, human pilot or legal retention completion is implied. No automatic age-based deletion. Stop for owner review before merge/deploy/M10.
