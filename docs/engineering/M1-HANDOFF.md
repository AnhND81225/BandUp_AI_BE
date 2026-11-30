# M1 foundation handoff — resumed 30/11/2026

The user requested pushing the project to GitHub and continuing after M0. M0 docs/contracts and its minimal FE safety test are integrated into feature branches; no PR was merged into main. Prior M0 stop notices are historical. Existing Auth/Profile preview code is retained; this does not certify all M2 identity lifecycle gates or later milestones.

| Work | Concrete implementation and verification |
|---|---|
| M1.1 Build | Java 21, Maven wrapper, Boot 4.1.3/Cloud 2025.1.5 BOM; gateway/profile modules build independently through the root reactor |
| M1.2 Containers | Shared multi-stage Dockerfile builds two independent non-root images, avoiding duplicate Dockerfiles; Compose startup/readiness and private ports verified |
| M1.3 Data | Separate PostgreSQL DB/roles; Flyway fresh/upgrade test; cross-DB access denied; restart preserves data |
| M1.4 Network | Gateway route/token relay, Docker DNS, 2s connect/5s response timeout; DB outage produces 503 within bound and recovers after restart |
| M1.5 Identity | Keycloak/BFF, JWT signature/issuer/audience/expiry/subject validation, role denial, browser PKCE, CSRF and logout checked |
| M1.6 API/errors | Versioned Profile OpenAPI, owner from token, required expectedRevision, 400 malformed / 422 field validation, 404/405/409 plus 503 failures; RFC 9457 without raw exception details |
| M1.7 Config | Required runtime variables, safe templates only, HTTPS/secure-cookie checks for staging/prod; no secret-bearing env file access or edits |
| M1.8 Telemetry | Actuator/Micrometer, Boot 4 OpenTelemetry auto-configuration, W3C trace reaches structured Profile log; no learner text in the logged event |
| M1.9 Verification | JUnit/MockMvc/WebFlux tests, real PostgreSQL/Testcontainers, real Keycloak + Chrome smoke; no paid provider calls |
| M1.10 CI | Build/tests, source dependency/secret scan, OpenAPI lint and Compose image build/browser smoke; Ubuntu 24.04 for reproducible supported browser execution |

## Current local evidence

- `./mvnw -B verify` with JDK 21: 10 tests, no skips. Includes missing expectedRevision rejection, unknown-route 404 and unsupported-method 405 rather than accidental 500.
- `python3 scripts/local-check.py --frontend`: PASS, real FE login/onboarding/Settings/reload, CSRF/IdP logout, signed-token role and owner isolation, W3C trace, private ports, database isolation, outage 503 and restart persistence.
- FE lint/build plus Admin/API/legacy safety suites: 14 passing tests. No UI design changes in this continuation.
- `npm run contracts --prefix scripts/browser`: all 3 OpenAPI files valid, 9 documented metadata/redirect warnings; no ignored rules or invented success responses.
- Trivy 0.76.2 source/dependency scan at Critical severity: 0 findings, 0 secret findings. This is not an image vulnerability or whole-system security certification.
- `scripts/check-secret-boundaries.py`: protected env filenames ignored/untracked; no key values read or printed.

Machine-readable evidence: verification.json. Remote CI outcome is attached to the GitHub PR, not inferred from local success.

## Limits and handoff

Private-repo branch protection remains unavailable on the current GitHub plan (403 requiring Pro/public visibility). Keep the repository private, do not bypass checks, merge or push directly to main. SMTP verification/reset delivery, actual staging TLS/SSH/DNS/backup, image release scans, retention and real provider configuration remain unverified. No staging/production deployment, merge, paid provider call or real grading occurred.

PostgreSQL init SQL provisions new empty volumes only. Flyway migrations are additive; do not edit applied versions. App-image rollback requires schema compatibility. The test script removes only its randomly named disposable stack; no persistent deployment volume is deleted. Complete remaining M2 gates before enabling later learner/paid-AI services.

## Supplemental rules and checkpoint

Business Rules v1.1 is preserved verbatim and linked in MASTER/milestone references. M1 error responses now include stable code/action/retryable/traceId, safe field errors and 400-vs-422 semantics; validation and unknown exceptions never echo rejected payloads. Gateway, resource security responses and FE proxy/client retain the same auth/ownership/CSRF/env policies. Required revision and rollback-original-cause regressions are covered. Readiness reflects unavailable critical storage while liveness remains healthy.

Active branches no longer use a tool-specific prefix; project documents use tool-neutral wording. GitHub closes source PRs on branch rename, so replacement PRs preserve links to the original review history. Commit history is not rewritten.

Current milestone is M1 only. Stop after its report and wait for explicit user approval before M2. Existing Auth/Profile preview is not a reviewed M2 completion; no new M2–M10 features, educational thresholds or budget policies are activated.
