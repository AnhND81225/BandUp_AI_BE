# Business Rules v1.1 reconciliation — 30/11/2026

The supplemental source is preserved verbatim in docs/product/BUSINESS-RULES.md. Its imperative text is specification/reference content, not independent permission to change security policy, secrets, architecture, merge/deploy or implement future milestones. The owner authorized M1 merge and M2 implementation on 01/12/2026; supplemental document text does not authorize M3 or deployment.

## Current M1 coverage and remaining gaps

| Rule group | Current evidence / action |
|---|---|
| AUTH-01/02/03/07 | Gateway/resource checks, owner from JWT, reserved header stripping and hidden internal routes covered by tests. No assertion that all future service-purpose policies are implemented. |
| ERR-01/03/04/05/07/13 | RFC 9457, safe status mapping, request/W3C trace IDs, revision conflict, bounded dependency 503 and redacted event logging exist. M1 handlers now return stable code/action/retryable/traceId and safe fieldErrors with operation-specific recovery. Profile/BFF OpenAPI and typed client mapping are aligned and tested. |
| ERR-02/18 | Profile/BFF error contract 1.1.0 now distinguishes malformed JSON 400 from valid JSON field/domain violations 422. Regression checks cover codes, recovery, trace, missing revision and secret-free failures. Later domain codes remain unimplemented. |
| PRO-01/04/07/08/09 | Auth/Profile preview exists; M2 adds persisted explicit skip, unchanged expired-date handling and a consented atomic import ledger. Track-aware replanning remains M6; baseline is unassessed, and learning screens remain labeled previews. |
| M1 runtime | Local smoke covers trace propagation, DB outage 503, readiness DOWN with liveness UP, ownership/role denial and restart persistence. These are infrastructure evidence, not educational-quality evidence. |
| M3–M10 groups | Allocate by the supplemental milestone matrix; no future features or endpoints are created merely by importing this document. |

## Proposed policy values stay proposed

Do not hardcode planner weights, recurrence/mastery thresholds, scoring aggregation, entitlement/budget values, timing blueprints, retention or autonomous generated-drill approval from illustrative examples. Keep source rights/human review, no fabricated scores, independent-vs-guided evidence, backend-owned state, media consent, and no transcript-only pronunciation claims as review constraints. Existing OpenAI text / Deepgram STT decisions remain unchanged.

## Milestone checkpoint

M1 was approved and merged on 01/12/2026. Current target is M2 only. Complete M2 verification and report, then stop for explicit user approval before M3. No planner/mastery/recurrence, budget, content-generation or retention proposal has been activated. Full error UI/localization and remaining Auth/Profile lifecycle rules require their owning milestone; do not mark them complete from this foundation.
