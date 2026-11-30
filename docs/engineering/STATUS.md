# BandUp implementation status

Updated 30/11/2026. User resumed work after the M0 stop; see M1-HANDOFF.md. This file supersedes the initial ZIP tracker; document snapshots are not execution evidence.

| Milestone | Status | Evidence / remaining work |
|---|---|---|
| M0 | IN_REVIEW | Actual FE commit inspected; 18-route differences recorded; baseline build/tests, legacy shapes, implemented Profile contract and planned Writing contract. M0 handoff integrated into the continuation branch; original PR remains open. |
| M1 | IN_REVIEW | Java 21, Boot 4.1.3/Cloud 2025.1.5, Maven wrapper, two runnable deployables, Compose, isolated DB roles, Keycloak/BFF/Redis, JWT/CSRF, restart smoke, CI and source scan. W3C trace and bounded outage/recovery now verified; OpenAPI lint added to CI. Remote outcome is recorded in the PR. |
| M2 | IN_REVIEW — core implemented | Browser login/PKCE/token relay/logout; persisted onboarding/preferences, optimistic locking and owner isolation; FE save/reload verified. SMTP email delivery and staging security sign-off remain. |
| M3 | TODO | Content service, source rights/review/publish, Writing Task 1/2 catalog. |
| M4 | TODO | Practice, draft revisions, immutable submit, Kafka/outbox/idempotency. |
| M5 | TODO | Assessment and AI Tutor, OpenAI adapter, calibration, real Admin operations. |
| M6 | TODO | Diagnostic, skill/mistake projection and planner. |
| M7 | TODO | Approved-source ingestion, pgvector and grounded retrieval. |
| M8 | TODO | Complete learning-screen integration and cutover. Auth/Profile integration is already included above. |
| M9 | TODO | Actual staging, SMTP/provider configuration, registry/image scans, monitoring, restore and release rehearsal. |
| M10a–e | TODO | Deepgram recorded-file STT/audio, Reading, Listening, Exam, SRS/roleplay/reminders. |

## Executed verification

- `JAVA_HOME=/Library/Java/JavaVirtualMachines/jdk-21.jdk/Contents/Home ./mvnw -B verify`: PASS, 10 tests, no skipped tests. Includes PostgreSQL 17.12/Testcontainers, fresh migration and V1→V2 upgrade preserving data, JWT signature/issuer/audience/expiry, role/ownership and revision/validation checks.
- `python3 scripts/local-check.py --frontend`: PASS. Docker built/started the core stack and Chrome exercised FE login → onboarding → Settings save → reload persistence, BFF CSRF and IdP logout. Real signed tokens tested role denial and two learners; DB role isolation, private host ports, W3C trace logging, bounded outage 503 and database/service restart recovery passed. Script cleaned only its own disposable stack.
- FE `npm run lint`, `npm run build`, `npm run test:admin` (7 tests), `npm run test:api` (6 tests), `npm run test:legacy` (1 test), `npm audit --audit-level=critical`: PASS (audit found 0 vulnerabilities). Existing Vite native-config warning about __dirname remains non-blocking.
- `python3 scripts/check-secret-boundaries.py`: PASS, secret-bearing env filenames ignored/untracked; no secret env file opened.
- Trivy 0.76.2 source/dependency scan at Critical severity: 0 vulnerabilities, 0 secret findings after replacing the initial vulnerable Boot 3 baseline. This is not a claim that container images or the entire system have no vulnerabilities.
- Detailed machine-readable evidence: [verification.json](verification.json). No OpenAI/Deepgram/Gemini request was made; no real provider key was read or written.

## Deployment and next work

No merge, staging/production deployment or real-user grading has occurred. No VPS/DNS/SSH/SMTP/backup or provider secrets were supplied. The user chose existing OpenAI credentials at staging configuration time. The next service is M3 Content; M3–M10 remain unimplemented. Screens outside Auth/Profile retain a clear preview label; legacy paid Express endpoints return 410. Existing local drafts/preferences are not silently imported or deleted.

Migrations: per-service V1/V2 are additive; PostgreSQL init SQL applies only to new empty volumes. Existing volumes require explicit provisioning, never an ordinary `down --volumes`. Previous app image rollback is allowed only when schema compatibility is verified. Release image workflow scans before publication; actual TLS/SMTP/restore and operational gates remain M9.

## Latest user gate — 30/11/2026

Exactly one milestone per implementation cycle. Current: M1, technically verified locally and submitted for review; stop and report, then wait for explicit approval before M2. Prior broad resume wording does not authorize automatic progression. Business Rules v1.1 is integrated with a rule reconciliation matrix; only foundational M1 error semantics are implemented here. Domain thresholds, entitlement/rate policies and later features remain proposed. Branches/docs are tool-neutral; old PR history is retained through replacement PR links.
