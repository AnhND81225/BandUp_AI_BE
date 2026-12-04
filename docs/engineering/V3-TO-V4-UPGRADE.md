# Upgrade v3.x → v4.0 (RAG-first)
02/12/2026 | No actual repository inspected or modified.

## Your existing M1
Owner reports M1 complete. Keep it; do not regenerate project, reset database, recreate repo, delete Docker volumes or rewrite applied Flyway. STATUS uses REPORTED_DONE until verified.

## Checkpoint before M2
1. Create branch docs/rag-first-v4; merge these docs and AGENTS.md with existing local instructions, review diff; preserve actual STATUS evidence.
2. Inspect actual FE/BE checkout, commit, architecture, Docker Compose services, DB migrations, Java build, startup and smoke/CI evidence. Verify M0 actual FE/native Admin contracts, not just audit. Record mismatch per BR/contract.
3. Run existing build, Docker config validation and approved smoke tests without destructive commands. Use actual project commands; missing credentials/infra = BLOCKED, not failure of M1 automatically.
4. If check succeeds, record PR/commit/test output/owner acceptance and mark M1 DONE. If gaps, create targeted M1.x repair tasks; do not repeat passing work. Confirm release boundary / security. Next M2.
5. Keep existing role, API, branch and table conventions unless approved ADR explicitly changes them.

## New scope by milestone
| Stage | Delta | Existing behavior preserved |
|---|---|---|
| M1 | No mandatory rebuild; keep approved baseline | Docker, CI, service skeleton, existing Flyway |
| M2 | define RAG scopes and role grants; authorization tests | Keycloak/OIDC and ownership |
| M3 | source/knowledge revision/chunk/review schema and curated seeds | task bank, catalog and review |
| M4 | stable skill/content refs in attempts and events | outbox, idempotency and practice |
| M5 | additive pgvector infra/migration, metered embedding, retrieval and citation validation | assessment, coach, revision, quota |
| M6 | structured learner context and grounded mistake loop | deterministic planner/mastery |
| M7 | hybrid retrieval, reindex, ingestion, eval, admin and gated generation | basic RAG and existing contracts |
| M8–M10 | UX/API integration, production quality, broader skills | existing FE design |

If M3–M7 already partially implemented, compare actual migrations/contracts to new specs, add versioned migration/backfill and narrow compatibility adapter; do not rename tables or change completed task records without ADR. M5 upgrade pgvector image only after backup/restore and compatible PostgreSQL major validation; target extension in content_db only. Rollback code to previous image/app revision only with compatible DB; never destructive rollback.

## First agent prompt
"Read AGENTS.md, docs/MASTER.md, docs/engineering/STATUS.md and V3-TO-V4-UPGRADE.md. I have completed M1 according to v3.x. Do NOT rebuild M1. Inspect current checkout and evidence, reconcile M0/M1 and provide a gap report with exact commands/output and scoped fixes. Ask approval for actual migrations or security changes. After owner acceptance start M2 only; do not implement M3–M7 early."

## Document revision record
v4.0 retains the v3.2 baseline business rules, evidence and eleven milestone files, adds dedicated upgrade guide and RAG-specific rules/contract/test gates. Not an implementation delivery. Proposed retrieval metrics, chunk sizes, initial corpus and APIs must be approved and validated at their milestone.
