# M2 — Authentication, Authorization & learner profile

Status: IN_REVIEW — v4 implementation and local acceptance complete; see [tracker](../engineering/STATUS.md) and [handoff](../engineering/M2-V4-HANDOFF.md). Owner merge/acceptance pending.

## Required context (read before coding)

- [Master](../MASTER.md)
- [STATUS.md](../engineering/STATUS.md)
- [TESTING-QUALITY.md](../engineering/TESTING-QUALITY.md)
- [AUTH-SECURITY.md](../security/AUTH-SECURITY.md)
- [DATA-ARCHITECTURE.md](../architecture/DATA-ARCHITECTURE.md)
- [API-CONTRACTS.md](../contracts/API-CONTRACTS.md)

- [ADMIN-CONSOLE.md](../product/ADMIN-CONSOLE.md)

- [BUSINESS-RULES.md](../product/BUSINESS-RULES.md)
- [AGENT-WORKFLOW.md](../engineering/AGENT-WORKFLOW.md)

## Scope and implementation checklist

- [ ] Implement BR-AUTH and BR-PRO; ownership and role-switch isolation, exact 401/403/404 and field errors.

- [ ] Add admin role grants and /admin/me/permissions; enforce server-side access, keep role-preview switch test-only.

**Scope:** Keycloak, gateway and learning-profile-service. Mandatory security gate before M3–M5. Execute M2-01 through M2-06 in AUTH-SECURITY.md.

- [ ] OIDC login/logout/refresh design; roles LEARNER, CONTENT_AUTHOR, CONTENT_REVIEWER, ADMIN; secure FE session handling, no long-lived bearer token in localStorage.
- [ ] Flyway: learner preference (owner_id, name, current_level, exam_track, target_band, official_score nullable, interests, exam_date, timezone, minutes/day, onboarding status/time, version); optional import ledger. Estimated band derives from assessments, not user input.
- [ ] Implement GET /profile/me, GET/PATCH /profile/preferences, POST /profile/onboarding/complete under /api/v1; use token subject and version conflict checks.
- [ ] Validate band range and increments, exam date and timezone; persist defaults safely; initialization idempotent.
- [ ] FE integration PR switches Onboarding/Settings auth + data adapter; optional import only for owned current-browser data with user confirmation.

**Tests:** valid/expired/wrong-audience token; two learners cannot access each other; duplicate onboarding; invalid preference; restart persistence. **Exit:** login and refresh work; data survives browser/server restart and different devices; no plaintext secrets.

## Handoff

Update tracker with PR, commit, actual test output, migration/rollback, remaining risks. Do not start next milestone without owner approval.

## RAG preparation (no embeddings yet)
- [ ] Define narrow internal retrieval/embedding and knowledge author/reviewer/publish grants; test default-deny and service audience. Implement endpoint enforcement with M3/M5.

The broad BR-AUTH export/delete and BR-PRO planner/assessment rules retain their owning M6/M9 milestones. RAG endpoint enforcement ships with M3/M5; M2 declares resource roles and tests the inactive/default-deny boundary. Existing sample Admin source is retained but no simulator is mounted.
