# BandUp implementation status

Updated 04/12/2026. Current scope: M2 only. This tracker supersedes historical ZIP/handoff status statements; document snapshots are not execution evidence.

| Milestone | Status | Evidence / remaining work |
|---|---|---|
| M0 | BASELINE INTEGRATED | Source audit, 18-route baseline and contracts included through M1. Historical BE PR #3 remains open; FE PR #3 was merged through M1. |
| M1 | DONE — approved and merged | Owner explicitly approved merge on 01/12/2026. BE [PR #4](https://github.com/AnhND81225/BandUp_AI_BE/pull/4), merge `e7ab6a9`; FE [PR #4](https://github.com/AnhND81225/BandUp_AI_FE/pull/4), merge `26c0b5f`. Exact approved heads had green CI before merge. |
| M2 | IN_REVIEW — v4 implementation complete | Existing identity/profile lifecycle plus explicit Admin client grants, effective permission API, protected FE entry, RAG grant preparation and Redis app abuse caps. 18 BE + 19 FE tests, full browser/Compose acceptance PASS. See M2-V4-HANDOFF.md; paired PR5 exact-head CI and owner acceptance are separate gates. Not merged/deployed. |
| M3 | TODO | Content service, source rights/review/publish, Writing Task 1/2 catalog. |
| M4 | TODO | Practice, durable draft revisions, immutable submit, Kafka/outbox/idempotency. |
| M5 | TODO | Assessment and AI Tutor, metered embeddings/basic pgvector RAG, citation/rights checks, calibration, Admin operations. |
| M6 | TODO | Diagnostic, skill/mistake projection and planner. |
| M7 | TODO | Advanced ingestion, hybrid retrieval, reindex/evaluation and controlled generation. |
| M8 | TODO | Complete learning-screen integration and cutover. |
| M9 | TODO | Actual staging, SMTP/provider configuration, registry/image scans, monitoring, restore and release rehearsal. |
| M10a–e | TODO | Deepgram STT/audio, Reading, Listening, Exam, SRS/roleplay/reminders. |

## Current verification

M1 evidence remains in [M1-HANDOFF.md](M1-HANDOFF.md). M2 local results are recorded in [M2-HANDOFF.md](M2-HANDOFF.md) and [verification-m2.json](verification-m2.json). Exact-head CI is attached to the paired PRs. No successful identity/provider test is inferred from a template or mocked response.

## Deployment boundary

M1 has been merged. No staging/production deployment or real-user grading has occurred. Real VPS/DNS/SSH/SMTP/backup and provider configuration remain release prerequisites; existing OpenAI credentials will be supplied separately by the owner at staging. No provider key or secret-bearing env file is read/edited, and no paid AI call is made in these checks. Learning screens outside Auth/Profile remain explicitly labeled previews; legacy AI routes remain disabled (410).

V3 is an additive Profile migration; V1/V2 checksums remain unchanged. Use a new forward migration for schema corrections; do not drop user data or deployment volumes. Existing Keycloak realms need the new BFF audience mapper applied through reviewed realm configuration before this gateway rollout; fresh-realm imports do not update existing realms automatically.

## Owner checkpoint — 01/12/2026

User authorized merging M1 and implementing M2. Finish M2, report the concrete PRs/results, then STOP. M2 merge, staging deployment and M3 require separate explicit approval. No learning thresholds, quota, planner or retention proposal has been activated. Private-repository branch protection remains unavailable under the current GitHub plan; preserve repository privacy and review/check requirements.

## v4 reconciliation
M1 remains accepted/merged. v4 package REPORTED_DONE and M10 reported-complete labels were reference errors, not implementation state. Actual baseline is 18 routes. M2 v4 implementation verified locally 02/12/2026; paired PR5 remains unmerged. See M2-V4-TASK.md for acceptance and exact verification. M3 rights registry, M5 basic RAG, M6 owner context, M7 hybrid; no future domain code is activated by this documentation update.

CI continuation 04/12: repaired expired test-control identity in browser smoke (run46929548948 HTTP401). Final PR checks must refer to the repaired head; no stale CI result substitutes for it. See M2-V4-HANDOFF.
