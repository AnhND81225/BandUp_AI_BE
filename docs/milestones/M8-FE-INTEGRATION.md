# M8 — Frontend migration & system integration

Engineering implementation is in paired BE PR14 / FE PR13; owner review and exact-head validation gates in [handoff](../engineering/M8-HANDOFF.md) and [tracker](../engineering/STATUS.md). Production release remains M9.

## Required context (read before coding)

- [Business Rules v1.1](../product/BUSINESS-RULES.md): apply only rules owned by this milestone; proposed parameters remain unapproved until explicitly reviewed.

- [Master](../MASTER.md)
- [STATUS.md](../engineering/STATUS.md)
- [TESTING-QUALITY.md](../engineering/TESTING-QUALITY.md)
- [API-CONTRACTS.md](../contracts/API-CONTRACTS.md)
- [FRONTEND-INTEGRATION.md](../contracts/FRONTEND-INTEGRATION.md)
- [UI-UX-SPEC.md](../product/UI-UX-SPEC.md)

## Scope and implementation checklist

**Scope:** backend contracts plus separate FE PRs. Core Writing is production candidate; unsupported skill workflows explicitly marked preview/unavailable, not fake-success.

- [x] M0 route matrix updated with implemented API, contract version, status and gaps. Central FE client handles auth, error envelope, request ID, cancellation/backoff.
- [x] Switch each screen from mock/localStorage to Java under a feature flag or controlled rollout. Keep legacy adapter until verified; no silent dual writes. Explicit migration/import ledger, rollback plan and no default fallback to fabricated score.
- [x] Route old Express endpoints to Java via controlled compatibility layer if needed; remove credentials/legacy routes only after traffic cutover and acceptance.
- [x] Add end-to-end tests: login → onboarding → task → draft → submission → feedback → mistake → plan → reattempt; login expiry, reload, no-network, quota, 5xx, keyboard accessibility.
- [x] Contract checks against FE actual DTOs; document intentional preview surfaces (Speaking audio, Reading/Listening bank, Exam if not yet implemented).

**Exit:** full core workflow uses durable backend, no core mock data, no AI secrets in browser bundle; legacy scoring endpoint removed or limited to explicit controlled fallback; no regression in tested screens.

## Handoff

Update tracker with PR, commit, actual test output, migration/rollback, remaining risks. Do not start next milestone without owner approval.
