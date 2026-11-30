# M7 — Knowledge Hub, grounded AI and content pipeline

Status: TODO unless evidence in [tracker](../engineering/STATUS.md).

## Required context (read before coding)

- [Business Rules v1.1](../product/BUSINESS-RULES.md): apply only rules owned by this milestone; proposed parameters remain unapproved until explicitly reviewed.

- [Master](../MASTER.md)
- [STATUS.md](../engineering/STATUS.md)
- [TESTING-QUALITY.md](../engineering/TESTING-QUALITY.md)
- [KNOWLEDGE-RAG.md](../ai/KNOWLEDGE-RAG.md)
- [OPENAI-INTEGRATION.md](../ai/OPENAI-INTEGRATION.md)
- [DATA-ARCHITECTURE.md](../architecture/DATA-ARCHITECTURE.md)

## Scope and implementation checklist

**Scope:** content-service and AI Tutor.

- [ ] Source registry: rights status, permitted usage, author, attribution, URL, verified_at, revision. Default blocked until permission confirmed; no unrestricted scraping or copyrighted books upload to shared corpus.
- [ ] Ingestion jobs: hash/deduplicate, normalize, chunk, embed permitted material; PostgreSQL pgvector migration, source-aware retrieval filtered by publication and rights status.
- [ ] Version embedding model and index; reindex safely, disable retired or revoked content and remove corresponding cached chunks. No private learner essays or voice in shared RAG.
- [ ] Retrieval endpoint internal; ground tutor response in relevant allowed passages; provide actual source IDs/links, fallback when no evidence.
- [ ] Admin pipeline generate → validate schema/answer/evidence → human review → publish as new version. Ingestion/generation jobs retry safely; license gate cannot be bypassed by AI.
- [ ] GET /content/knowledge, GET /content/knowledge/{id}; Admin generation, review, publish, retire. Knowledge Hub and skill references mapped to FE.

**Tests:** blocked license, duplicate ingest, revoked index, injection in retrieved text, malformed generation, retrieval quality sample, answer-key exposure, provider down. **Exit:** reviewed content sourced legitimately, retrieved and cited correctly; no automatic publication of unreviewed material.

## Handoff

Update tracker with PR, commit, actual test output, migration/rollback, remaining risks. Do not start next milestone without owner approval.
