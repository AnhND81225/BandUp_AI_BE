# Database architecture and migration plan

Version 4.0 | 02/12/2026 | Proposed design; evidence status in MASTER.md.

## Data model draft

All IDs UUID, learner owner from verified OIDC subject, timestamps UTC, version/revision fields where needed; Flyway migrations per service.

- Content: source(id, url, author, license, allowed_uses, attribution, rights_status, checked_at); knowledge_document, knowledge_document_version, knowledge_chunk, chunk_embedding (see KNOWLEDGE-RAG); skill(id, parent_id, objective); content_item(id, version, type, skill_tags, difficulty, status); question(id, content_id, type, answer, evidence); review(id, content_id, reviewer_id, decision).
- Practice: session(id, owner_id, mode, state); attempt(id, session_id, content_id, content_version, owner_id, state, submitted_at); response(id, attempt_id, question_id, text_or_choice); media(id, owner_id, object_key, consent, retention_until).
- Assessment: evaluation(id, owner_id, attempt_id, scorer_version, rubric_version, status, estimate, uncertainty); finding(id, evaluation_id, skill_id, category, evidence_ref, explanation, confidence); assessment_job(id, evaluation_id, attempts, lease, error_code).
- Learning Profile: preference(owner_id, target_band, exam_date, time_budget, timezone); skill_state(owner_id, skill_id, mastery, evidence_count, last_updated); mistake(owner_id, skill_id, error_category, recurrence, state); mistake_evidence(mistake_id, assessment_id, finding_id); vocabulary_card(owner_id, lemma, sense, context, due_at); learning_plan(id, owner_id, revision, tasks, state).
- AI Tutor: ai_job(id, owner_id, task_type, provider_version, prompt_version, state, token_count, redacted_result); audit metadata.
- Outbox and processed_events per producer/consumer as needed; no cross-database FK, only validated external IDs.

## Migration inventory

| Milestone | DB | First tables |
|---|---|---|
| M1 | all activated services | Flyway history and role/DB provisioning |
| M2 | profile | learner_preference, onboarding/import ledger |
| M3 | content | source, skill, content_item, content_version, question, answer_key, review, knowledge_document, knowledge_document_version, knowledge_chunk |
| M4 | practice | session, attempt, response, idempotency_record, outbox_event |
| M5 | assessment | evaluation, finding, rubric_version, assessment_job, processed_events, outbox_event |
| M5 | ai | ai_job, prompt_version, usage counters, coach_thread, coach_message |
| M5–M6 | practice | speaking_text_turn, session_step_attempt, diagnostic_attempt/answer, draft_revision |
| M6 | profile | skill_state, mistake, mistake_evidence, learning_plan, plan_task, processed_events |
| M5 | content | pgvector extension, chunk_embedding, ingestion_job, index_revision, retrieval audit |
| M7 | content | generation_job, evaluation_case/result, hybrid index and review audit |
| M10a | practice | media, upload_state, retention metadata |
| M10d | content | exam_blueprint referencing reviewed Listening and Reading versions |
| M10d | practice | exam_simulation, exam_section_attempt |
| M10b/e | profile | vocabulary_card, srs_review_log, shared adaptive_command replay ledger |
| M20 | profile | V13 permits HARD in srs_review_log. study_clock holds one replaceable cursor per owner. study_time_day stores milliseconds per owner and local date for dashboard and privacy export. Controlled erasure removes both tables’ owned rows |
| M10e | content | Guided grammar in reviewed TRANSFER content_version bodies |

Never edit already-applied Flyway migrations. Use additive expand/contract changes, backfill separately, check unique/foreign constraints within owning DB, index owner/state/time query paths, test upgrade from prior release and clean start. No cross-database foreign keys; validate external references by contract. Deletion/retention must also handle outbox, projection, derived results and files under documented policy.

## Data infrastructure decisions
- One PostgreSQL deployment with logical databases identity_db (Keycloak), content_db, practice_db, assessment_db, profile_db, ai_db. Separate scoped DB role per service. Provision only as services activate. Keycloak manages its own schema, not our Flyway migrations.
- Flyway for business services. Never cross-service JPA relationships/joins or edit applied migrations; IDs and versioned API/event projections.
- Redis when required for distributed BFF sessions, rate limits and short-lived caching; PostgreSQL remains authoritative for business state and durable AI usage.
- pgvector extension in content_db at M5, only permitted source chunks; no standalone vector server initially.
- Kafka at M4 for events, not a database. MinIO local/S3-compatible object storage at M10a for private media. Source documents at M7 may use object storage earlier if ingestion requires files.
- Use Docker volumes locally and backup/restore drills in M9. Store secrets separately; application DB roles cannot read other service DBs.

## Admin Console extension (v3.1)
AI call ledger, quota/reservation and admin audit schema detail is specified in [ADMIN-CONSOLE](../product/ADMIN-CONSOLE.md).

See [KNOWLEDGE-RAG](../ai/KNOWLEDGE-RAG.md) for version constraints, index/publish lifecycle and safe indexing. No shared learner embeddings.

M3 implementation: services/content-service owns V1__content_registry.sql and V2__writing_skills.sql on content_db. Atomic active-version pointer and immutable payload/chunk/review/audit triggers preserve revisions. No changes to applied Profile V1–V3 or PostgreSQL major. infra/postgres/content.sql is explicit additive provisioning for existing volumes; never rerun original init or delete volumes. See M3-HANDOFF.

M4: Practice owns new V1__practice_and_outbox.sql on practice_db. Immutable session/policy and submitted response triggers, owner/version index, actor-key fingerprint ledger, unique logical outbox event and durable lease/retry state. No foreign keys/joins to Content/Profile DBs. Existing migrations unchanged. Provision existing volume via explicit infra/postgres/practice.sql; do not rerun old init/drop data.

## M5 activation
M5 adds AssessmentV1/ai_db V1, ContentV3 vectors/index/ingestion/retrieval and PracticeV2 correction/text-speaking. Prior migration files/checksums remain unchanged. Postgres17.12 Alpine plus pinned vector extension, admin-only extension provisioning via infra/postgres/m5.sql; no DB reset. Existing-volume upgrade and pre-upgrade dump/restore rehearsed on synthetic volumes. Backout keeps compatible binaries/forward migrations and data; see M5-HANDOFF.

M6 adds Content V4 (bank type expansion and explicit objective micro-skill eligibility), Practice V3 (diagnostic answer/attempt immutable evidence), Assessment V2 (exact-choice rubric and immutable private context), Profile V4 (versioned learning policy, evidence activation, skill/achievement history, mistake spans/transitions, processed events/quarantine/checkpoint, pending correction receipts, transfer requests and duration/local-day plans/tasks). All preceding checksums remain intact. No cross-DB joins/FKs, schema reset, service-boundary change or existing volume deletion. Prompt fingerprints ignore IDs/title/review metadata and normalize question/choice order, so re-versioning a repeated prompt cannot inflate independent evidence.


## M10a implementation update —08/12/2026

M10a appends Practice V6 private_speaking_media and AI Tutor V6 speech_transcription_and_usage;28 prior files unchanged. Practice owns private S3 object lifecycle and immutable confirmed turns/snapshots; AI Tutor owns speech jobs and audio-second reservations. Private exports include bounded base64 WAV segments. Account erasure queues objects and waits for actual S3 deletion.6-DB backups do not include raw audio; object backup/restore is a separate production gate. See engineering/M10A-HANDOFF.md and engineering/LOCAL-SETUP.md via MASTER.

## Content V8 — direct administrator supporting knowledge

Forward migration V8 adds source.ADMIN_UPLOADED plus knowledge_document_version.publication_policy/general_context. ADMIN_UPLOAD requires null reviewer/skill and general context; INDEPENDENT_REVIEW still requires reviewer/skill and preserves historical default behavior. Existing immutable payloads/hashes/active pointers are preserved; no taxonomy row is added. Provenance/audit distinguish uploader permission from independent review. Shared RAG may retrieve completed active direct uploads, while the reviewed learner library and task bank keep reviewed-only rules. See engineering/RAG-DIRECT-UPLOAD-HANDOFF.md.
