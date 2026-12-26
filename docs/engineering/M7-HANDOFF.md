# M7 — reviewed knowledge pipeline and code clarity

Owner authorized M7 on 06/12/2026. Work is on new `m7-rag` branches from merged M6 mains. Issues: [BE11](https://github.com/AnhND81225/BandUp_AI_BE/issues/11), [FE10](https://github.com/AnhND81225/BandUp_AI_FE/issues/10). Stop before merge, deployment or M8. Production corpus review, scoring calibration and real-provider verification remain separate gates; the owner deferred all keys to final integration.

## Baseline and review boundaries

M6 is merged through [BE PR10](https://github.com/AnhND81225/BandUp_AI_BE/pull/10), main `7b18927ab518d3b6ab4d7c1baf907050d4e27d3b`, and [FE PR9](https://github.com/AnhND81225/BandUp_AI_FE/pull/9), main `4c3fda336d79899cac7ca52516204842816a169b`. Approved heads `cca7d18` / `c5cdc10` had successful exact-head CI. M1–M5 paired PR history is retained in M6-HANDOFF; no previous milestone is rebuilt.

Formatting is separated into BE `bd846da` / FE `7898e8b`. Baseline after formatting passed90 BE +32 FE tests. Java uses pinned Spotless3.12.0 / Google Java Format2.0.0; FE uses Prettier3.10.2, checked in CI. No old SQL migration was formatted. See CODE-STYLE.md.

## Implementation evidence

| Rules / concern | Files | Verification |
|---|---|---|
| Readable HTTP / domain boundaries | ContentController, BankController, RagController delegate to application services; ContentStore owns shared SQL/idempotency/rights/audit helpers; PublishedCatalog owns existing delivery; IndexWorker separates claim, provider IO, validation, commit, completion and failure | KnowledgeParserTest.httpAdaptersDoNotDependOnOtherControllersOrJdbc; all prior Content/AI tests |
| CNT01–02,05,09,15; RAG01–04 | KnowledgeParser, PdfTextExtractor, ImportRequestLimit, KnowledgeLibrary, KnowledgeDrafts; immutable raw normalized text and UTF-16 chunk offsets; source/author/metadata/file digest dedup | parser Unicode/paragraph/UTF-8/signature/active/encrypted/scanned/size tests; import dedup/rights/immutability; ContentMigrationCompatibilityTest |
| RAG06,12,15 | RagSearch performs exact-vector and FTS over the same authorized model/track/skill/language/version corpus before RRF; both branches exclude revoked/expired/inactive sources; exact-v1 remains default | hybridFusesKeywordsAfterRightsTrackSkillAndLanguageFilters; existing no-context/citation/model tests; native m7-smoke.py |
| RAG04–05,12,16 | RagOperations, IndexWorker; immutable version with multiple shadow index revisions, complete-vector checks, explicit state/version transitions, shared corpus mutation lock; atomic activation and authorized rollback | shadow pointer retention; provider revocation race; synthetic approved-decision atomic switch/rollback; revoked rollback and stale corpus denial; repeated paragraph index completion |
| RAG17–18 | RagEvaluation, RagEvaluationWorker; independent case/review/report/policy records, frozen case snapshots, corpus/model fingerprints, measured exact baseline vs candidate, quota-metered query embeddings; guarded policy/index promotion | reviewedEvaluationReportsMeasuredResultsButSimulatedRunCannotPromote; staleReviewedReportCannotEnableHybridAfterRightsChange; actual two-case simulated Compose report |
| CNT03–08,12–13,16; AI quotas | AI KnowledgeGenerationService / KnowledgeOutput / provider port; Content KnowledgeGeneration; source GENERATE permission before and after IO; strict schema, exact quotes, unique quotation answer; final immutable DRAFT only | metered idempotency, pause before provider, pre-provider recovery, unknown-outcome retention, malformed answer/evidence rejection, provider HTTP wire schema, native Content→AI scoped worker acceptance |
| AUTH / ERR | Separate KNOWLEDGE_GENERATE client permission; exact content-indexer azp; independent author/reviewer; publisher-only debugger/index/policy; AI_VIEWER/budget roles see aggregate metrics; AI_OPERATOR retries eligible ingestion but cannot publish | narrow role / wrong worker / owner tests; role-specific methods and security matchers; signed Keycloak acceptance |
| Learner and Admin UI | KnowledgeHubView; KnowledgePipelineForm, RagAdminView, RagIndexPanel, RagEvaluationPanel, RagDebugger, RagMetricsView; additive knowledge.ts adapter/contracts | API adapter/CSRF/error/size tests; mobile native browser Knowledge Hub, cited detail, no-context state, Admin file import, no publisher controls for authors |

All domain service boundaries remain. No vector database service, ANN, reranker, Redis RAG cache or generic framework was added. No physical source binary is retained: bounded upload is parsed, normalized text becomes a private immutable draft, and temporary files are deleted. Source URLs are metadata and never fetched.

Generation intentionally creates reusable KNOWLEDGE drafts. Its private quotation self-check verifies one exact source answer; it is not a calibrated diagnostic/exam item and never establishes mastery. Human semantic/safety/rights review remains mandatory. Automated single-session drills remain disabled; reviewed-bank learner fallback is retained. The previous Knowledge Hub demonstration source is preserved as KnowledgePrototypeView.tsx for the later SRS scope and is not imported by the production library.

## Parser and operational limits

- UTF-8 TXT/Markdown or unencrypted text PDF; file1 byte–5MB, JSON body at most7100000 bytes including chunked reads; PDF at most20 pages; normalized text at most80000 UTF-16 units,20 semantic chunks of at most8000 each. Oversized indivisible paragraphs require semantic splitting by the author.
- PDFBox3.0.8 runs in a disposable child JVM with96MB heap,8-second timeout, at most2 concurrent parses and a cleared child environment. Active actions/annotations/forms/name dictionaries and scanned/unsupported PDFs fail closed. Child files/font cache are under a private temporary directory and are removed. This adds no durable object store or remote fetch capability.
- RRF60 / branch20 / policy hybrid-rrf-v1 are versioned experimental settings. M5 requests without queryText remain exact. AI Tutor supplies bounded approved objective/taxonomy terms, never an essay, private conversation or learner history. Keyword query uses PostgreSQL simple text search; real bilingual relevance remains a reviewed evaluation concern.
- One chunk or evaluation case per bounded worker lease. Claim and commit transactions are separate from all provider IO. Expired leases cannot commit another worker's result. Generation/embedding retry reuses the exact durable call key/fingerprint; an unknown or charged outcome requires operator reconciliation, never blind paid replay. Only zero-call pre-provider failures may resume safely.
- Import/generation never publish; reviewed initial publication retains the M5 gate. Reindex/hybrid changes require an approved current real-provider report and independently approved owner threshold policy.100 reviewed cases, all6 adversarial/category classes, at least2 skills, comparable baseline, known cost, non-regressing recall and approved quality/latency metrics are enforced. Synthetic reports cannot activate production retrieval.

## Quality evidence and limitations

For rag-v2 see the [citation diagnostics](RAG-BENCHMARK.md). AI Tutor checks numbered quotes and claim support. Content retains review limits and exposes machine statuses in case exports. The benchmark uses its own prompt. The [20-case pilot](RAG-BENCHMARK.md#6-verification-and-release) reuses M5 fixture publication and existing dataset, review, reporting and quota endpoints. It needs no new migration or learner route. Learner verification and policy activation remain unchanged.

The [RAG benchmark](RAG-BENCHMARK.md) adds independent dataset and result review, filtered exports and job-level timing. The isolated simulated pilot passed. A synthetic 200-row import verifies capacity only. Independent labels and a live baseline remain outstanding.

No real source permission or qualified human review is invented by automated tests. The native acceptance suite creates2 explicitly synthetic evaluation cases to test measurement and release denial; it is not the100-case production set. Existing M3 candidates remain drafts and M5 candidate labels remain pending genuine review.

Reports record actual Recall@5, abstention precision/recall, retrieval-only p95, per-case result IDs, corpus/model/provider mode, linked embedding ledger estimates and unknown cost counts. Linked cached calls are not claimed as incremental invoices. Groundedness/citation correctness require independent measured review with evidence. The local harness is a sequential engineering sample, not a production-load latency or real-provider semantic benchmark. No IELTS score/calibration claim follows from RAG metrics. Production activation stays blocked until those evidence requirements are met.

## Contracts, migration and backout

`contracts/openapi/knowledge-v1.json` defines public library and Admin operations. m5-internal-v1 gains optional queryText/chunkerVersion and generation under a narrow worker grant. Existing fields/routes/errors remain compatible. No Kafka event schema changed. Reuse current OpenAI runtime controls; no new secret key or secret env edit is required.

Content adds V5: FTS generated column/GIN; INACTIVE versus REVOKED index lifecycle, revision counters; import provenance; generation queue; reviewed case/report/threshold records and exact-v1 control row. Repeated paragraphs retain distinct chunk identities/offsets while reusing one provider embedding. AI adds V2 knowledge_generation_call, separate from learner jobs. All14 baseline SQL migrations remain byte-identical. Populated M6 upgrade tests verify retained payloads, pointers, vectors, jobs/idempotency and repeat migration validation.

Before any future deployment, a human must review the two migrations and Keycloak configuration. Existing realms are not updated by re-import: add KNOWLEDGE_GENERATE only to bandup-ai-tutor, content-indexer's service-account role mapping and its explicit client scope mapping. Other identities get no generation permission. No realm grant or deployment is applied by this handoff.

Use a maintenance/provider-worker pause for mixed-version rollout: AI V2 first, Content V5 next, then resume workers together. New AI queryText requires M7 Content; new Content chunkerVersion requires M7 AI. Backout must first restore exact-v1 and an authorized prior active index, then drain/pause semantic ingestion, generation and evaluation jobs. Retain all migrations, evidence and volumes; never run Flyway clean/down or delete user data. M6 application images remain usable for existing M6 features once M7 workers/queued work are drained/paused; old workers cannot process new semantic generation jobs. Current pointer rollback rechecks source permission/expiry, model/dimension/completeness, prior activation and optimistic version; revoked revisions cannot be revived.

Verification receipts, paired PRs and exact-head CI are finalized in verification-m7.json and the owner handoff. M7 merge/deployment and M8 remain unauthorized.

## Final engineering verification

Paired review: [BE PR12](https://github.com/AnhND81225/BandUp_AI_BE/pull/12) / [FE PR11](https://github.com/AnhND81225/BandUp_AI_FE/pull/11). Maven verify116 tests,0 failures/errors/skips; FE37 tests (27 API,7 Admin,3 legacy), lint/build/format checks;11 OpenAPI specs valid with21 informational warnings; Critical0/secrets0 for both source scans, including packaged BE dependencies; npm production vulnerabilities0. All14 prior migrations byte-identical. Full native Chrome/Keycloak/PG/vector/Kafka acceptance, packaged PDF child parsing, M7 UI/mobile/auth and M1–M6 persistence/outage/recovery regression PASS.

The actual sequential2-case SIMULATED run measured Recall@5=1 for exact and hybrid, abstention precision/recall=1, retrieval-only p95 exact6ms / hybrid4ms. Both linked costs remain unknown (2 calls); groundedness/citation correctness are null pending independent human measurement. These are engineering sample values, not evidence of production quality, a performance improvement, calibrated grading or a zero bill. Hybrid activation was denied and the original active index stayed in service. Full sample metadata is in verification-m7.json and the owner artifact M7-SYNTHETIC-RAG-REPORT.json.

Baseline116-test BE CI was green at5cd0ba0 (run47553125118), with downloaded JUnit artifacts confirming0 failures/errors/skips. FE exact head7df21b4 is green. The final follow-up contains only test-harness evidence/reauthentication handling and these receipts; its exact-head checks are attached at handoff. No product auth policy, secret env or real provider was changed. Earlier local harness failures were corrected rather than counted as passes.
