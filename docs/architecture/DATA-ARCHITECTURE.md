# Database architecture and migration plan

Version 3.0 | 28/11/2026 | Proposed design; evidence status in MASTER.md.

## Data model draft

All IDs UUID, learner owner from verified OIDC subject, timestamps UTC, version/revision fields where needed; Flyway migrations per service.

- Content: source(id, url, author, license, allowed_uses, attribution, rights_status, checked_at); knowledge_chunk(id, source_id, skill_id, text, vector, version); skill(id, parent_id, objective); content_item(id, version, type, skill_tags, difficulty, status); question(id, content_id, type, answer, evidence); review(id, content_id, reviewer_id, decision).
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
| M3 | content | source, skill, content_item, content_version, question, answer_key, review |
| M4 | practice | session, attempt, response, idempotency_record, outbox_event |
| M5 | assessment | evaluation, finding, rubric_version, assessment_job, processed_events, outbox_event |
| M5 | ai | ai_job, prompt_version, usage counters, coach_thread, coach_message |
| M5–M6 | practice | speaking_text_turn, session_step_attempt, diagnostic_attempt/answer, draft_revision |
| M6 | profile | skill_state, mistake, mistake_evidence, learning_plan, plan_task, processed_events |
| M7 | content | knowledge_chunk, ingestion_job, generation_job, review audit; vector index |
| M10a | practice | media, upload_state, retention metadata |
| M10d | practice | exam_simulation, exam_section_attempt |
| M10b/e | profile | vocabulary_card, srs_review_log |

Never edit already-applied Flyway migrations. Use additive expand/contract changes, backfill separately, check unique/foreign constraints within owning DB, index owner/state/time query paths, test upgrade from prior release and clean start. No cross-database foreign keys; validate external references by contract. Deletion/retention must also handle outbox, projection, derived results and files under documented policy.

## Data infrastructure decisions
- One PostgreSQL deployment with logical databases identity_db (Keycloak), content_db, practice_db, assessment_db, profile_db, ai_db. Separate scoped DB role per service. Provision only as services activate. Keycloak manages its own schema, not our Flyway migrations.
- Flyway for business services. Never cross-service JPA relationships/joins or edit applied migrations; IDs and versioned API/event projections.
- Redis when required for distributed BFF sessions, rate limits and short-lived caching; PostgreSQL remains authoritative for business state and durable AI usage.
- pgvector extension in content_db at M7, only permitted source chunks; no standalone vector server initially.
- Kafka at M4 for events, not a database. MinIO local/S3-compatible object storage at M10a for private media. Source documents at M7 may use object storage earlier if ingestion requires files.
- Use Docker volumes locally and backup/restore drills in M9. Store secrets separately; application DB roles cannot read other service DBs.
