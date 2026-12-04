# M7 — Advanced RAG, Knowledge Hub and content pipeline

Status: TODO unless evidence in [tracker](../engineering/STATUS.md).

## Required context (read before coding)

- [Master](../MASTER.md)
- [STATUS.md](../engineering/STATUS.md)
- [TESTING-QUALITY.md](../engineering/TESTING-QUALITY.md)
- [KNOWLEDGE-RAG.md](../ai/KNOWLEDGE-RAG.md)
- [OPENAI-INTEGRATION.md](../ai/OPENAI-INTEGRATION.md)
- [DATA-ARCHITECTURE.md](../architecture/DATA-ARCHITECTURE.md)

- [ADMIN-CONSOLE.md](../product/ADMIN-CONSOLE.md)

- [BUSINESS-RULES.md](../product/BUSINESS-RULES.md)
- [AGENT-WORKFLOW.md](../engineering/AGENT-WORKFLOW.md)

## Scope and implementation checklist

- [ ] Implement BR-CNT retrieval and generation gates. Session-personal drills only after approved policy; reviewed public content/assessment. Rights/grounding negative tests.

- [ ] Expose content generation/ingestion and review status under existing Content authorization; tag provider costs.

**Scope:** content-service and AI Tutor.

- [ ] Source registry: rights status, permitted usage, author, attribution, URL, verified_at, revision. Default blocked until permission confirmed; no unrestricted scraping or copyrighted books upload to shared corpus.
- [ ] Extend M5 ingestion to supported file parsing, deduplication, semantic chunking, hybrid search (PostgreSQL FTS + vector, RRF), optional measured reranker and evaluation harness.
- [ ] Version embedding model and index; reindex safely, disable retired or revoked content and remove corresponding cached chunks. No private learner essays or voice in shared RAG.
- [ ] Extend existing M5 internal retrieval endpoint compatibly; preserve citation and fallback contract. Evaluate against M5 baseline; roll back if regression.
- [ ] Admin pipeline generate → validate schema/answer/evidence → human review → publish as new version. Ingestion/generation jobs retry safely; license gate cannot be bypassed by AI.
- [ ] GET /content/knowledge, GET /content/knowledge/{id}; Admin generation, review, publish, retire. Knowledge Hub and skill references mapped to FE.

**Tests:** blocked license, duplicate ingest, revoked index, injection in retrieved text, malformed generation, retrieval quality sample, answer-key exposure, provider down. **Exit:** reviewed content sourced legitimately, retrieved and cited correctly; no automatic publication of unreviewed material.

## Advanced acceptance gates
- [ ] BR-RAG-15–18: hybrid/metadata tests, safe index revision switch/rollback, rights recheck, retrieval dashboard and quality regression.
- [ ] At least 100 reviewed evaluation cases as proposed pilot target, including unanswerable queries, prompt injection, revoked sources and mixed IELTS skills; report actual Recall@5, groundedness, citations, p95 and cost. Separate grading calibration set.
- [ ] Admin Knowledge & RAG Operations: sources/revisions/chunks, ingestion state, redacted retrieval debugger, metrics, cost, review and rollback; role tests.
- [ ] Owner explicitly approves automated single-session drill validation; without approval retain reviewed-bank fallback.

## Handoff

Update tracker with PR, commit, actual test output, migration/rollback, remaining risks. Do not start next milestone without owner approval.
