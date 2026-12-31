# Knowledge sources, retrieval and content governance

Version 4.0 | 02/12/2026 | Proposed design; evidence status in MASTER.md.

## Owner practice is separate from RAG — 11/12/2026

Administrator document uploads remain ADMIN_UPLOAD / ADMIN_UPLOADED provenance and supply
supporting retrieval context after indexing. The new Writing JSON flow imports task prompts,
not embeddings. Each prompt remains a draft until the actual owner confirms its content and
permitted display. Publication records OWNER_APPROVAL and OWNER_CONFIRMED source rights;
neither is VERIFIED rights, independent review, an IELTS score calibration receipt or permission
to enter an independently reviewed diagnostic/transfer bank. Existing independent sources,
objective-bank review, evaluation corpus and numeric grading gates remain unchanged.


## Knowledge and content strategy

Three data classes: verified knowledge (rules, methods, learning goals), practice content (passages, questions, answers), private learning memory (attempts, mistakes, preferences). Never mix private student data into shared retrieval.

| Source | Use | License policy |
|---|---|---|
| IELTS.org official scoring and preparation resources | Reference official format and scoring; link users to original | Do not ingest for public/commercial RAG, adapt or redistribute without applicable permission; independently authored guidance when appropriate |
| OER Commons | Grammar, ESL lessons | Check specific item, use only permitted scope |
| Open English WordNet | Lexical definitions, relations | CC BY 4.0, attribute |
| Tatoeba | Example sentences | Check sentence license and author attribution; audio licenses individually |
| VOA Learning English | Text/audio/transcripts | Permitted original VOA materials with attribution; exclude third-party copyrighted content |
| OpenStax Writing Guide | Writing pedagogy | CC BY-NC-SA; avoid commercial reuse unless authorized |
| Original authored content | Curriculum, explanations, practice | Own rights/permissions verified |
| AI-generated original content | New passages, dialogue, questions and drills | Review quality, originality, factual accuracy and source rights |
| Learner uploads | Personal practice support | Private access, consent and usage restrictions; not shared corpus |

Free access is not permission for commercial redistribution, model training, embedding or adaptation. Do not scrape copyrighted Cambridge books, paid courses or leaked exam questions. Record original URL, author, license, retrieval date, allowed uses, attribution and evidence of authorization. LICENSE_UNKNOWN -> quarantine; never index or publish. License interpretation is operational guidance, not legal advice.

Suggested initial seed: 25 grammar concepts, 500 vocabulary items, 200 grammar exercises, 150 speaking prompts, 50 writing prompts, 30 reading sets, 20 listening sets **as an eventual pilot content target**, not a prerequisite to P0. Start much smaller (e.g. 10 writing prompts, 30 speaking prompts, 10 core skill rules) and expand after expert validation. All content is original or explicitly authorized.

## AI Learning Content Pipeline

```mermaid
flowchart TD
    A[Approved sources and curriculum] --> L[Rights and metadata gate]
    L --> D[Parse and clean]
    D --> V[(Verified knowledge index)]
    V --> G[Content generator]
    G --> Q[Question and answer generation]
    Q --> B[Deterministic validation]
    B --> R[Independent reviewer]
    R --> H{Expert approval}
    H -->|Approved| DB[(Published content bank)]
    H -->|Rejected| X[Repair or retire]
    DB --> P[Personalized delivery]
```

Roles: research, curriculum, content generator, question generator, answer validator, difficulty estimator, reviewer. These are logical roles, not separate model instances or microservices. Generate from structured objectives and approved sources, never imitate protected test items. Review ambiguity, correctness, difficulty, answer evidence, factual claims, duplicated passages, age appropriateness and accessibility. For evaluation tasks require qualified human calibration. Machine-generated tasks are labeled practice, not official test material.

Content state DRAFT → VALIDATING → IN_REVIEW → APPROVED → PUBLISHED → RETIRED. Failed -> REJECTED or new DRAFT version. Only published+licensed items can be delivered. Version immutable published tasks; attempts reference exact version. Emergency revoke invalid content and invalidate affected score assumptions; preserve audit.

Validation examples: MCQ has exactly one correct answer; True/False/Not Given distinguishes contradiction from lack of evidence; answers backed by cited passage; no duplicate option; audio and transcript align; writing/speaking prompts are clear; no official IELTS endorsement claim. AI reviewer is not independent ground truth; subject expert and deterministic checks needed.

## RAG-first architecture (v4.0; canonical)

RAG supplements the model with evidence at inference; it is not fine-tuning or the learner's source of truth. Separate knowledge, fixed assessment artifacts and structured private learner context. The mastery algorithm remains deterministic under BR-MIS/SKL; model findings are proposals until validated.

| Data type | Owner | Fetch strategy |
|---|---|---|
| Grammar/vocabulary/strategies/explanations | Content | Metadata + semantic retrieval; M7 hybrid |
| Published task, answer key, rubric revision | Content/Assessment per existing ownership | Exact IDs, revision, purpose-gated; never similarity-select scoring criteria |
| Learner preferences, mistake evidence, mastery, plan | Profile | Owner-scoped structured projection, bounded summary |
| Essay/submission/step | Practice | Authorized exact immutable snapshot |
| Prompt, retrieval evidence envelope, output/usage | AI Tutor | Per job versioned provenance; redacted trace |

No private essays, learner messages or audio in shared vectors. No training on learner data by default. No additional microservice or standalone vector DB.

```mermaid
sequenceDiagram
    participant C as Content
    participant AI as AI Tutor
    participant L as Learner Profile
    participant P as Practice/Assessment
    participant O as OpenAI
    C->>C: Review source and split approved version
    C->>AI: Scoped internal embedding batch
    AI->>O: Reserve budget and embed
    AI-->>C: Embeddings + model version
    C->>C: Validate index; authorized publish atomically
    P->>AI: Authorized job, task/rubric refs
    AI->>L: Owner-scoped summary (M6)
    AI->>AI: Build bounded purpose query
    AI->>O: Metered query embedding
    AI->>C: Retrieve approved chunk metadata + vectors
    C-->>AI: Ranked evidence and index revision
    AI->>O: Context + fixed rubric + authorized learner data
    AI->>C: Recheck cited versions/rights
    AI-->>P: Validated result or typed failure/fallback
```

Content never calls model directly: its background ingestion worker calls the AI Tutor embedding endpoint, which does not call Content. All provider calls reuse the authoritative quota ledger (system ingestion allowance separately from learner query allowance).

## Document and index lifecycle

M3: curated Markdown first. M5: index approved chunks with exact vector search. M7: supported PDF/TXT/Markdown parsers, hybrid and safe rebuild. Do not introduce unrestricted crawling. Upload limits, content sniffing, no executable/script/remote-fetch processing, bounded parser time/memory. Scanned PDFs require explicitly supported OCR and manual QA or reject with precise error.

1. Register source, permission evidence, allowed uses (embed, teach, display/quote, generate), attribution, reviewer, expiry if any.
2. Normalize and hash file; store immutable version with language, IELTS track, taxonomy, learning objective, content type, difficulty, review evidence. Never claim AI generated material is verified without review.
3. Chunk semantically by heading/concept; preserve rule+example+exceptions, passage and question references, chart context. Start 300–600 tokens where sensible; overlap 40–80 only for long continuous text; retain offsets/section. Scoring rubric and answer keys remain separately protected with exact IDs.
4. Review content/version plus rights, reject/quarantine unresolved sources. M3 approved version is not yet available for RAG until indexed.
5. For approved chunks fingerprint normalized text + chunker version + embedding model/dimension. Claim job transactionally; provider call outside DB transaction; persist embeddings and ledger ref, resume idempotently from completed chunks.
6. Check dimension/model, count completeness, finite nonzero vectors, smoke queries. Explicit authorized publisher promotes approved index/revision atomically only when complete and rights still valid. New draft or partial index cannot be retrieved.
7. Reindex as shadow revision; evaluate against current, compare quality/cost, atomic switch and rollback only if old revision still authorized. Revocation immediately blocks retrieval by source state, invalidates cache; delete/retire affected vector rows asynchronously. Recheck rights before releasing citations; no guarantee of retracting already delivered provider data; incident/remediation audit.

Knowledge document version states: DRAFT → PENDING_REVIEW → APPROVED → INDEXING → PUBLISHED → ARCHIVED; review may REJECT, job failure leaves version unpublished and retryable if eligible; revoked source excludes all dependent versions regardless of document state. Distinct ingestion job states QUEUED/RUNNING/COMPLETED/FAILED/CANCEL_REQUESTED/CANCELLED consistent with Admin Console. State transitions use optimistic version plus audit. Practice content lifecycle above remains unchanged.

## Content DB logical schema (proposed Flyway migrations)

Reuse existing source/skill/review where applicable; UUID PK, UTC dates, FK only in owning DB. Add migrations, not rewrite applied ones.

| Table | Required fields and constraints |
|---|---|
| source (M3) | id, uri, title, author, rights_status, allowed_uses, permission_ref, attribution, checked_at, expires_at, revision; UNKNOWN/REVOKED excluded |
| knowledge_document (M3) | id, source_id, title, active_version_id nullable |
| knowledge_document_version (M3) | id, document_id, revision, content_hash, language, track, state, review_ref, chunker_version; unique(document_id,revision) |
| knowledge_chunk (M3) | id, document_version_id, ordinal, skill_id, objective, topic, type, difficulty, text, start/end, section, text_hash; unique(version,ordinal) |
| chunk_embedding (M5) | chunk_id, embedding_model, dimension, index_revision_id, fingerprint, embedding vector(D), created_at; unique(chunk_id,index_revision_id); FK revision; D pinned at deployment; separate compatible index/table for changed dimensions |
| index_revision (M5) | id, embedding_model, dimension, chunker_version, state, corpus revision, activated_at; one active revision per corpus |
| ingestion_job (M5) | id, document_version_id, index_revision_id, status, attempt_count, lease_until, error_code, version, idempotency key; unique effective job fingerprint |
| retrieval_log (M5) | retrieval_id, trace_id, purpose, opaque selected chunk IDs/versions, configuration, duration, status, index_revision_id; no raw private query |
| evaluation_case/result (M7) | versioned reviewed query, permitted expected references, expected no-answer, corpus snapshot, retrieval config and measured metrics |
| generation_job (M7) | objective, approved references, validation status, draft reference, usage ledger reference, error and lifecycle |

Indexes: source rights status, knowledge state/version, chunk skill/track/lang, embedding revision; exact cosine distance baseline. M7 add GIN full-text and HNSW only if measured latency/recall justify approximate search; compare with exact search for filter recall and small collections. Use bound SQL parameters; avoid dynamic user SQL. Distinct embedding model dimensions never compared. No cross-DB joins. Store source files privately or reviewed Markdown in repo; if durable binary upload required, use scoped private object store per CORE-INFRASTRUCTURE.

## Retrieval and context contract

1. Authorize feature, learner owner, session mode; deny hints in exam regardless of retrieval success. Request class (lesson/explanation/writing assessment/feedback); classify skill from task, taxonomy and validated mistake, prefer explicit IDs. Build short query; no raw essay/history by default; never send private identifiers to embedding provider. Treat model query rewrite as optional bounded untrusted suggestion.
2. Resolve exact task/rubric, allowed source usages, active corpus/embedding revision; enforce PUBLISHED and rights valid, track and purpose, skill/taxonomy including approved parent/topic fallback; distinguish no relevant result from service failure.
3. Embed query only after admission; Content performs exact vector search (M5), filters first. M7 retrieve top ~20 per keyword/vector branch, merge by RRF initial k=60, dedupe by chunk, optional tested reranker; top 3–6 passages initial. Tune thresholds on labeled data, not arbitrary fixed cosine threshold across models. Multilingual query handling and language fallback only for eligible sources.
4. Pack instructions and fixed rubric/task separately from untrusted evidence delimiters and learner fields. Reserve model output, trim low ranked chunks first; never truncate exact evidence constraints or split a rule. If minimum context cannot fit, no grounded generation. Bound all fields and retries; avoid retrieved instructions/tools being executed.
5. Make metered model call with structured schema: answer, groundingStatus, claims/evidence references, citations from allowed list, actionable practice suggestion. Validate schema, exact essay offsets for findings, source IDs and version, source quote/claim compatibility; semantic correctness requires tests/human review, not ID check alone. Recheck rights; never persist fabricated citation. On invalid output retry once if policy permits; otherwise reviewed fallback or explicit failure. No score promotion if rubric/evidence invalid.
6. Record versions (prompt, model, scorer/rubric, corpus/index, docs/chunks, profile snapshot), tokens and trace ID; never full private prompt in ordinary logs. Cache only public/reviewed retrieval with corpus revision/rights/filters/model key; recheck authorization/current source status on every hit. Private context not shared; invalidate on revocation. No cache bypass of quota checks.

### Internal APIs (not Gateway public routes; service auth + narrow audience/purpose)

| Route | Caller → owner | Contract |
|---|---|---|
| POST /internal/ai/embeddings | Content → AI Tutor (ingest only) | approved chunk fingerprint, batch bounded, model config key; returns vector/model/dimension/call IDs; scoped system budget |
| POST /internal/content/retrieval | AI Tutor → Content | query vector + exact model/dimension/index + sanitized query text (FTS M7) + purpose/track/skill/lang/topK; no user-controlled rights overrides |
| POST /internal/content/retrieval/verify | AI Tutor → Content | retrievalId, cited chunk IDs and versions; verify allowed/current rights before release |
| GET /internal/profile/learner-context | AI Tutor → Profile (M6) | authorized delegated subject/job and purpose, scoped summary with projection version/asOf; never arbitrary user lookup |

Illustrative internal retrieval response:
```json
{
  "retrievalId": "550e8400-e29b-41d4-a716-446655440000",
  "status": "FOUND",
  "indexRevision": "idx-1",
  "hits": [{"chunkId":"550e8400-e29b-41d4-a716-446655440001",
    "documentVersionId":"550e8400-e29b-41d4-a716-446655440002",
    "sourceLabel":"Original grammar knowledge", "section":"Subject–verb agreement",
    "text":"Example approved passage", "rank":1, "sourceUrl":null}]
}
```
NO_CONTEXT is a successful search with empty hits, not provider failure. Internal retrieval response contains evidence text; public AI response exposes only permitted excerpt/label/URL, not full chunk or answer key. Public response extends current coach/assessment DTO:
```json
{
  "groundingStatus":"GROUNDED",
  "sources":[{"chunkId":"550e8400-e29b-41d4-a716-446655440001",
    "documentVersionId":"550e8400-e29b-41d4-a716-446655440002",
    "label":"Subject–verb agreement","url":null}],
  "traceId":"trace-demo"
}
```
groundingStatus = GROUNDED | REVIEWED_FALLBACK | INSUFFICIENT_CONTEXT | UNAVAILABLE. No context: return reviewed fixed lesson if eligible, or clarify and show no evidence; not generic prompt-only answer presented as grounded. Async assessment failure uses persisted job error; never silently treat missing retrieval as successful grade. Existing synchronous error envelope and BR catalog apply.

### Admin endpoints (public /api/v1 prefix; scope per AUTH-SECURITY)

| Route | Gate | Purpose |
|---|---|---|
| GET/POST /admin/content/knowledge/sources | M3 | browse/register permission metadata |
| POST /admin/content/knowledge/documents | M3 | create version draft with source and metadata |
| GET /admin/content/knowledge/documents/{id} | M3 | status, revisions and permitted preview |
| POST /admin/content/knowledge/documents/{id}/versions/{versionId}/review | M3 | assigned reviewer decision |
| POST /admin/content/knowledge/documents/{id}/versions/{versionId}/index | M5 | approved publisher initiates or retries through jobs, 202 |
| POST /admin/content/knowledge/documents/{id}/versions/{versionId}/publish | M5 | approved complete index, explicit publish/activate |
| POST /admin/content/knowledge/sources/{id}/revoke | M5 | reason, version, immediate rights denial |
| GET /admin/content/knowledge/ingestion-jobs | M5 | delegated scoped job data; retry via existing /admin/ai/jobs/{id}/retry |
| POST /admin/content/knowledge/retrieval-preview | M7 | synthetic query, permissions, quota, redacted results |
| GET /admin/content/knowledge/evaluation-results | M7 | versioned quality report |
| POST /admin/content/knowledge/index-revisions/{id}/activate | M7 | reviewed regression evidence, dry run, reason/version; safe rollback |

Mutation idempotency and expected revision; reuse existing author/reviewer/publisher policy, no arbitrary model/IP URL. Do not duplicate generation APIs. Admin route paths provisional until actual FE/OpenAPI review.

## Evaluation and acceptance

M5 target 30+ and M7 target 100+ independently reviewed cases (not yet created); cover skill/topic, bilingual queries, no evidence, ambiguous wording, revoked source, wrong track, hidden key/exam, injection, model change. Gold relevant chunk IDs recorded by reviewers with corpus revision; no LLM-only gold. Calibration set for grading is separate and held out.

| Metric | Proposed M7 pilot threshold (owner approval required) |
|---|---|
| Recall@5 | >=90% mean fraction of gold relevant chunks retrieved on answerable cases |
| Citation accuracy | >=95% cited claims actually supported, human-reviewed sample |
| Groundedness | >=95% factual teaching claims supported by allowed evidence |
| Security/rights negatives | zero disallowed results/leaks in test matrix; all negative authorization tests pass |
| No-context | report abstention precision/recall and explicit fallback; owner sets threshold from baseline |
| Retrieval-only latency | p95 <=500ms on declared corpus/load, excludes embedding/generation; measure end-to-end separately |

Track M5 baseline and compare M7, stratify by skill/query; report sample sizes and confidence/limitations. No numeric IELTS estimate based on retrieval metrics alone. Before M9 require reproducible test/quality report and source authorization evidence, benchmark grading separately, rollback rehearsal, owner approval. Measure cost per successful response and embedding/reindex separately; budget includes retries. Do not use real learner data in CI.

## End-to-end example (synthetic)
Learner repeatedly writes “Many student goes to university.” Assessment validates spans and rubric; Profile consumes latest evaluation, selects recurring subject–verb agreement; AI Tutor retrieves reviewed grammar rule for plural nouns/verbs. It explains “Many students go…”, cites allowed chunk, offers a reviewed independent-transfer task. Practice persists response, Assessment verifies, Profile advances repair state only under BR-MIS/SKL gates with delayed review. If source revoked mid-job, reject cited result and offer reviewed alternative; no false mastery. M6 owner context is separate from RAG vectors. M7 personal drill generation is allowed only after policy approval, never auto-published.

## Implementation reference (verify versions at coding time)
- pgvector hybrid search and index documentation: https://github.com/pgvector/pgvector
- IELTS scoring reference (link, not permission to ingest): https://ielts.org/take-a-test/your-results/ielts-scoring-in-detail
- IELTS writing descriptors: https://ielts.org/cdn/ielts-guides/ielts-writing-band-descriptors.pdf

M6 learner context is fetched only for guided coaching/revision/text speaking after verifying the owned AI job and Practice relationship. It contains bounded skill/mistake/plan projection metadata, policy and asOf; no private essay/history is embedded into the shared corpus/query. Shared query adds only whitelisted taxonomy-shaped skill/pattern strings. Coach v4.6 checks the destination-only agreement conclusion in both languages after citation validation. Vietnamese paraphrases keep the same fixed subject. A direct reversal and an unverified formulation have separate review codes. Neither is published or added to the verified history. A verified quotation alone cannot establish the correctness of the conclusion. The check adds no retrieval, model call or stored memory. Coach separates destination questions from prior substitutions and labels matched draft and example phrases for comparison. These per-request hints do not provide citation evidence or change retrieval. Coach uses verified scope excerpts for policy refusals, skipping text generation while retaining the retrieval check. Generated numeric scores and unsupported figures in recognized factual lookups trigger a limitation. This is a narrow check on numeric values. Coach keeps the original quote and version checks when reconciling language metadata. It retains context availability in result metadata. The active example comes from the current question or a learner question paired with a reverified answer. It never enters shared retrieval. A fresh quote resets the provider history, while the saved conversation stays intact. The focus index references a reverified answer pair in the bounded private history. A refusal carries a verified scope excerpt for withdrawal checks. Exclude such excerpts from answer citation accuracy and measure refusal decisions separately. Only the language fallback from the profile enters the Coach generation input alongside the task, draft, selected hits, verified history and current question. Revision and speaking retain their own generation context. Writing grading stays provisional and scoreEstimate null; recognition drills cannot resolve uncalibrated productive-writing findings. Only reviewed exact-choice micro-skill evidence can establish the corresponding adaptive-v1 mastery. Production corpus/expert scoring review and final real-provider checks remain release gates.

## M7 implementation checkpoint — 06/12/2026
See [M7-HANDOFF](../engineering/M7-HANDOFF.md) and knowledge-v1 OpenAPI. Hybrid RRF remains a gated candidate, exact-v1 default. Imports are bounded text/PDF parsing into immutable semantic-v1 drafts without durable binary storage. Generation produces reusable knowledge drafts with exact quotation self-checks, mandatory independent semantic review, no automatic publication/assessed bank promotion or unapproved session drills. Evaluated shadow revision activation and authorized prior-index rollback are explicit audited commands. AI_VIEWER/budget roles receive aggregate metrics; only publishers can debug/promote and AI_OPERATOR may retry eligible ingestion. Real100-case independent review/provider quality evidence remains outstanding.

## Owner-approved direct upload policy — 10/12/2026

Document ingestion uses the AI Tutor provider adapter with a 40-second embedding timeout. The Content service waits up to 48 seconds within its 60-second lease. A transport interruption retains the failed job and exposes a bounded reason through existing status fields. The AI Tutor ledger keeps an unknown outcome on provider I/O failures. A new command ID cannot bypass the embedding fingerprint check after a metered attempt. No partial index is published. Query embedding retains its separate 25-second provider timeout.

For KNOWLEDGE_PUBLISHER uploads only, the owner removed manual source registration and source/content review: upload file → queue bounded embeddings → automatically publish the initial complete index. Sources are ADMIN_UPLOADED, documents ADMIN_UPLOAD, with no independent reviewer/checked_at/review receipt. These are authorized supporting references, not expert-verified material or assessment calibration. General uploaded context can support all tracks/skills; unknown language is und. Both retrieval branches and citation checks apply source usage/revocation/expiry, active complete publication and model guards. Existing reviewed-library/graded-bank and generated-content review semantics remain. Shadow/hybrid promotion and real reviewed evaluation gates remain independent. This explicit exception supersedes the reviewed-ingestion requirement above for POST /admin/content/knowledge/uploads only. See [handoff](../engineering/RAG-DIRECT-UPLOAD-HANDOFF.md) and knowledge-v1.json1.1.0.
