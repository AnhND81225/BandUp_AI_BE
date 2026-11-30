# M2 — Authentication, Authorization & learner profile

Status: IN_REVIEW; authorized by owner on 01/12/2026 after M1 merge. Evidence in [tracker](../engineering/STATUS.md).

## Required context (read before coding)

- [Business Rules v1.1](../product/BUSINESS-RULES.md): apply only rules owned by this milestone; proposed parameters remain unapproved until explicitly reviewed.

- [Master](../MASTER.md)
- [STATUS.md](../engineering/STATUS.md)
- [TESTING-QUALITY.md](../engineering/TESTING-QUALITY.md)
- [AUTH-SECURITY.md](../security/AUTH-SECURITY.md)
- [DATA-ARCHITECTURE.md](../architecture/DATA-ARCHITECTURE.md)
- [API-CONTRACTS.md](../contracts/API-CONTRACTS.md)

## Scope and implementation checklist

**Scope:** Keycloak, gateway and learning-profile-service. Mandatory security gate before M3–M5. Execute M2-01 through M2-06 in AUTH-SECURITY.md.

- [x] OIDC login/logout/refresh design; roles LEARNER, CONTENT_AUTHOR, CONTENT_REVIEWER, ADMIN; secure FE session handling, no long-lived bearer token in localStorage.
- [x] Flyway: learner preference (owner_id, name, current_level, exam_track, target_band, official_score nullable, interests, exam_date, timezone, minutes/day, onboarding status/time, version); optional import ledger. Estimated band derives from assessments, not user input.
- [x] Implement GET /profile/me, GET/PATCH /profile/preferences, POST /profile/onboarding/complete under /api/v1; use token subject and version conflict checks.
- [x] Validate band range and increments, exam date and timezone; persist defaults safely; initialization idempotent.
- [x] FE integration PR switches Onboarding/Settings auth + data adapter; optional import only for owned current-browser data with user confirmation.

**Tests:** valid/expired/wrong-audience token; two learners cannot access each other; duplicate onboarding; invalid preference; restart persistence. **Exit:** login and refresh work; data survives browser/server restart and different devices; no plaintext secrets.

## Handoff

Update tracker with PR, commit, actual test output, migration/rollback, remaining risks. Do not start next milestone without owner approval.
