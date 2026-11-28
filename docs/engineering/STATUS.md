# Milestone tracker — M0-only handoff

Updated 28/11/2026. Latest user instruction: finish M0, then stop.

| Milestone | Status | Evidence / next action |
|---|---|---|
| M0 | IN_REVIEW — work complete | Source baseline, 18-route traceability, legacy shapes, API drafts, ADR/backlog and minimal FE safety patch verified. See M0-HANDOFF.md. Await contract/code review; no next milestone starts automatically. |
| M1 | PAUSED / outside M0 | Earlier experimental code is isolated in draft PR #1; not merged or deployed. |
| M2 | PAUSED / outside M0 | Earlier experimental code is isolated in draft PR #1; not merged or deployed. |
| M3–M10 | NOT_STARTED | Handoff backlog only. No implementation authorized after the M0 stop instruction. |

Current M0 branch contains documents/contracts only, with a paired M0 FE dependency/safety patch. No Java code, Docker foundation, BFF login, database migration, learner integration, live AI or infrastructure deployment is included. All original design specs remain proposed until implementation and evidence in a later authorized milestone.

Verification: FE lint/build, 7 Admin tests, 1 legacy safety test and npm audit pass. Both OpenAPI drafts pass Redocly 2.84.0 with documented warnings and no ignored rules. No secret-bearing env file was read/changed; no paid provider request was made. Source audit history is preserved separately from verified current-state evidence.
