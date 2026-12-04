# M2 v4 — implementation handoff

02/12/2026. Owner approved completing M2 after the v4 compatibility report. Implementation/local verification complete, IN_REVIEW. M1 remains merged; M2 merge/deployment and M3 require explicit owner acceptance. Paired PR5 is the review unit; no new service or applied migration change.

## Result

- Gateway-owned GET /api/v1/admin/me/permissions, additive OpenAPI1.3.0. Explicit bandup-admin client roles only; realm ADMIN/UI/header claims cannot grant access. Introspection uses the refreshed access token, no-store response; deny401/403 and fail-closed503. Fine permission matrix in AdminController matches v4 Admin policy.
- FE checks actual grants, hides Admin navigation for learners, protects direct entry/deep-link return, supports Admin-only accounts without requiring a learner profile, and shares existing CSRF/IdP logout. Original Admin sample source retained; production contains neither simulator nor sample operations. Sections show honest unavailable states until owning M5/M8 work.
- Bearer-only Content/AI Tutor resource role definitions, no service account credentials/default worker grants or active RAG endpoints. Caller/audience/scope/purpose matrix in M2-V4-TASK. Tests reject RAG-only audiences at Profile and all public internal paths. This is preparation, not implementation of retrieval/embedding authorization in future services.
- Redis per-subject read/write app admission: 120 reads and 30 writes per 60-second fixed TTL window; atomic across instances, bounded keys, 429 + Retry-After, Redis failure503 before dispatch. Separate from paid AI quota. Existing Keycloak brute-force protection retained.
- v4 RAG-first docs reconciled with actual M1 merge/M2 PR and 18-route evidence. Basic RAG M5, personalized context M6, hybrid/reindex M7. Deepgram/env/session decisions retained.
- Native Java unchecked/deprecation static checks fail compilation. Deprecated HTTP422 aliases changed without changing response status or assertions. No scanner/test suppression or new runtime dependency.

## Validation

Commands executed in BE/FE roots unless specified:

| Command | Result |
|---|---|
| JAVA_HOME=/Library/Java/JavaVirtualMachines/jdk-21.jdk/Contents/Home ./mvnw -B clean verify; final ./mvnw -B verify | PASS, 18 tests, 0 failures/errors/skips; actual PostgreSQL and Redis Testcontainers |
| npm run lint; npm run build; npm run test:api; npm run test:admin; npm run test:legacy | PASS, 19 FE tests (10+7+2); simulator exclusion tested against production bundle |
| npm run contracts (scripts/browser) | 3 specs valid, 9 existing metadata/redirect warnings, no ignored rules |
| python3 scripts/local-check.py --frontend | PASS: real Chrome/Keycloak register/verify/reset/change/logout, token renewal, two devices, Redis session restart, ownership/draft isolation, live disable, Admin-only grants/revocation/deep link/mobile, real gateway120-read cap, database outage/restart and private network boundary |
| python3 scripts/check-secret-boundaries.py; git diff --check | PASS |
| Trivy0.76.2 fs vuln/secret CRITICAL (BE/FE, skip secret env paths and generated dirs); npm audit --audit-level=critical | 0 Critical vulnerabilities/secret findings; npm audit0 |
| Byte comparison to M2 baseline0b9211a | V1/V2/V3 unchanged; hashes in verification-m2-v4.json |

Full positive/negative BR mapping: M2-V4-TASK.md. Source scans do not certify runtime image/OS or staging; CI results belong to exact PR head and are not inferred from local tests. FE build retains existing Vite native-config warning about __dirname; no suppression introduced.

Failures repaired: new test helper initially returned the wrong exchange subtype; expiry test targeted the write bucket instead of the read bucket. New strict static gate exposed deprecated Jackson/Spring aliases, replaced by equivalent supported calls. Admin fixture creation helper incorrectly decoded empty201 response as JSON; now handles201/204. OpenAPI required explicit security on the new operation; added the existing session/bearer alternatives. The first complete remote run exposed a non-UI smoke fixture error: context had logged out, so learner Admin denial asserted403 against an anonymous401. The assertion now uses the still-authenticated resetDevice context. `python3 scripts/local-check.py` (the exact CI mode, without FE) then passed locally, including real Gateway caps. No application authorization change, weakened assertion or disabled guard. Exact-head CI must pass again after this test-only correction.

## Rollout and limits

Add resource client definitions/roles and BFF Admin role mapper through reviewed Keycloak configuration management; assign roles explicitly and renew sessions. Fresh-realm import does not update an existing realm. Preserve users, logical DBs, volumes and all migrations; do not reset realm or rerun fresh-volume init. Backout reverts compatible application changes/removes new grants, not data.

Role claims are token snapshots (configured300s max; renewal test uses15s); account disable is checked live. High-risk operations remain absent, so no fake grant means executable budget/role mutation. Technical caps permit fixed-window boundary bursts; ingress anonymous flood controls and production sizing remain deployment gates. Real SMTP/TLS, staged configuration and branch-protection plan limitation remain documented. No env/secret read/edit, paid provider request or production action occurred.

Stop here for owner review and merge decision. No M3 implementation.

## CI continuation — 04/12/2026
Remote run46929548948 failed in Admin fixture setup with HTTP401 after a slow browser lifecycle. The fixture held the original master-realm Admin access token throughout; it did not renew it. Browser fixture operations now refresh the control identity before dispatch and retain rotating refresh tokens in memory. Python reacquires its own control token after the browser lifecycle. No Admin mutation is replayed, no token TTL/security policy is extended. A regression stage waits past the original token expiry before exercising Admin fixture operations. Java verify rerun:18 tests passed. Full smoke evidence and final remote CI are recorded in the user-facing M2-V4-RESULT and PR checks. This follow-up changes test tooling only, no application/migration/env behavior.
