# M3 — Versioned curriculum and content

Status: TODO unless evidence in [tracker](../engineering/STATUS.md).

## Required context (read before coding)

- [Business Rules v1.1](../product/BUSINESS-RULES.md): apply only rules owned by this milestone; proposed parameters remain unapproved until explicitly reviewed.

- [Master](../MASTER.md)
- [STATUS.md](../engineering/STATUS.md)
- [TESTING-QUALITY.md](../engineering/TESTING-QUALITY.md)
- [KNOWLEDGE-RAG.md](../ai/KNOWLEDGE-RAG.md)
- [DATA-ARCHITECTURE.md](../architecture/DATA-ARCHITECTURE.md)
- [API-CONTRACTS.md](../contracts/API-CONTRACTS.md)

## Scope and implementation checklist

**Scope:** content-service + basic admin content workflow.

- [ ] Flyway source, skill, content_item, content_version, question, answer_key, review; immutable published revision.
- [ ] Seed owned/original or permitted Writing Task 2 prompts, skill taxonomy and explicit provenance; no unauthorized IELTS textbook copies.
- [ ] GET /content/skills, GET /content/items, GET /content/items/{id}; filter by skill/type, cursor pagination; enforce published state, exclude answer keys for learner exam views.
- [ ] Admin draft/review/publish endpoints; role gates, audit trail and license checks. Reject missing provenance. Publication separate from generation.
- [ ] Connect Learning Hub and Writing Studio catalog in FE via typed adapter.

**Tests:** publish version immutability, unpublished invisibility, role checks, answer leakage prevention, seed repeatability. **Exit:** learner starts a real published version from catalog (no hardcoded task required).

## Handoff

Update tracker with PR, commit, actual test output, migration/rollback, remaining risks. Do not start next milestone without owner approval.
