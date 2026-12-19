# REST API contracts and DTO examples

Version 4.0 | 02/12/2026 | Proposed design; evidence status in MASTER.md.

## API contracts draft

Public base /api/v1; Bearer JWT; owner from token, not client input. Use DTOs, cursor pagination, body validation, idempotency key for submit, versioned content and error responses application/problem+json.

| Method | Route | Purpose |
|---|---|---|
| GET/PATCH | /profile/preferences | User goals and availability |
| GET | /profile/skills | Skill map and evidence summary |
| GET | /profile/mistakes | Recurring errors and drill links |
| POST | /profile/plans | Generate/suggest study plan |
| GET | /profile/plans/today | Current plan |
| GET | /content/items | Published task list |
| GET | /content/items/{id} | Authorized content payload, no solutions in test mode |
| POST | /practice/sessions | Start mode-specific session |
| POST | /practice/attempts | Start attempt and bind content version |
| PATCH | /practice/attempts/{id}/draft | Save draft with version |
| POST | /practice/attempts/{id}/submit | 202 accepted, idempotent |
| GET | /assessments/by-attempt/{id} | Pending/status/feedback |
| POST | /ai/hints | Guided practice only, scoped attempt |
| GET/POST | /profile/vocabulary | Review/save vocabulary |
| POST | /profile/vocabulary/{id}/review | Expected revision and idempotency key. AGAIN, HARD, GOOD or EASY |
| POST | /profile/study-time | Empty object starts a chain. A single-use previous cursor advances it using server time |
| GET | /profile/dashboard | Includes optional studyTime for seven local days in whole seconds |
| POST | /admin/content/generate | Generate draft, not publish |
| POST | /admin/content/{id}/review | Role-gated review decision |
| POST | /admin/content/{id}/publish | Separate authorized publish |

401 missing token; 403 insufficient role; 404 not owned/not found; 409 conflict; 422 domain validation; 429 quota; 503 unavailable. Signed upload URLs limited to size/type and owned key; validate media on completion; private storage. Use OpenAPI; frontend generated or checked typed clients.

## API contract conventions and examples (proposed until M0 approved)

All public paths below use /api/v1. JSON camelCase; UUID strings; ISO-8601 UTC timestamps; local study date computed from saved timezone. Owner derived exclusively from token. Never return secrets, answer keys in test mode or raw provider payloads. 401/403/404/409/422/429/503 as appropriate. Document 400 for malformed JSON and 404 for hidden/unowned resources. Response contracts use OpenAPI, examples and fixture-driven compatibility tests.

```http
POST /api/v1/practice/attempts
Authorization: Bearer <token>
Content-Type: application/json

{"sessionId":"<uuid>","contentId":"<uuid>","contentVersionId":"<uuid>"}
```

```json
{"id":"<uuid>","state":"DRAFT","contentVersion":3,"revision":0}
```

```http
PATCH /api/v1/practice/attempts/<uuid>/draft
Content-Type: application/json

{"text":"Learner essay ...","expectedRevision":0}
```

```http
POST /api/v1/practice/attempts/<uuid>/submit
Idempotency-Key: <unique-key>
Content-Type: application/json

{"expectedRevision":1}
```

```json
{"attemptId":"<uuid>","state":"SUBMITTED","assessmentStatus":"PENDING"}
```

```json
{
  "assessmentId":"<uuid>",
  "attemptId":"<uuid>",
  "status":"COMPLETED",
  "rubricVersion":"writing-v1",
  "scoreEstimate":6.0,
  "isOfficial":false,
  "findings":[{"skillId":"<uuid>","category":"grammar","evidence":{"start":12,"end":20,"quote":"example"},"explanation":"Explain the issue and how to repair it.","confidence":"MEDIUM"}]
}
```

The example is illustrative, not a real score; validate evidence indices against exact submitted text, define Unicode offset conventions shared with FE and suppress score if confidence/benchmark is insufficient. For assessment pending, GET by attempt returns an explicit pending status even if job not yet materialized, after attempt ownership check.

```json
{"type":"urn:bandup:revision-conflict","title":"Draft revision conflict","status":409,"detail":"Reload the latest draft.","traceId":"<id>"}
```

## Versioning and authority
Contracts are provisional until M0 validates actual frontend. Legacy payloads and 16-route mapping are in FRONTEND-INTEGRATION.md (same directory). Approved OpenAPI files under repo-root contracts/openapi/ are the executable authority; keep these examples and generated FE client in sync. Do not create duplicate APIs for the same resource.

## Admin Console extension (v3.1)
Canonical proposed admin endpoints and DTOs are specified in [ADMIN-CONSOLE](../product/ADMIN-CONSOLE.md).

## Canonical error extension
Use the [Business Rules](../product/BUSINESS-RULES.md) §16–17 stable codes, Problem Details, trace ID, action, retryability and field errors. M0 reconciles actual client DTOs. Pending/failed job is resource state, not fake scoring success. Unowned private resource and absent resource share 404. No duplicate codes with conflicting semantics. Validate status and code, safe detail, recovery action, no leakage and idempotency.

## RAG contract extension (v4.0)
Canonical internal retrieval and knowledge management endpoints, DTOs, publication states and source references are in [KNOWLEDGE-RAG](../ai/KNOWLEDGE-RAG.md). Add OpenAPI contracts by milestone with no redundant APIs. Ensure coach/feedback DTOs append groundingStatus and sources (optional for backward compatibility until cutover); no raw retrieved text or hidden answer keys. Existing BFF default remains as in AUTH-SECURITY; bearer applies to service calls/dev flow.


## M1 error extension — Business Rules v1.1

The implemented Profile/BFF contract is version 1.1.0 in contracts/openapi/profile-v1.json. Malformed JSON returns 400 REQUEST_MALFORMED; valid JSON failing field/domain constraints returns 422 with fieldErrors, without rejected values. Existing authentication, authorization, ownership and env policies are unchanged. Error bodies add stable code, action, retryable and actual trace/request reference. Unknown failures describe the attempted operation and safe next step without inventing a cause. Mutation failure never grants blind retry; query current state first.

Foundation codes: AUTH_REQUIRED (401), ACCESS_DENIED (403), RESOURCE_NOT_FOUND (404), REQUEST_MALFORMED (400), REQUEST_METHOD_NOT_ALLOWED (405), VALIDATION_FAILED / PROFILE_TARGET_BAND_INVALID / PROFILE_EXAM_DATE_INVALID (422), PROFILE_REVISION_CONFLICT (409), SERVICE_TEMPORARILY_UNAVAILABLE (503), SERVICE_TIMEOUT (504) and UNEXPECTED_OPERATION_FAILURE (500). Recovery intents: SIGN_IN, RETURN_TO_AUTHORIZED_PAGE, CHECK_REQUEST, EDIT_PROFILE, RELOAD_PROFILE, RETRY_REQUEST and CHECK_CURRENT_STATE. These are enum-like instructions, not backend-selected navigation URLs.

The API helper retains these fields, keeps native network errors distinct from HTTP failures, and does not dump non-JSON upstream bodies or auto-retry mutations. Full field highlighting, localization and later feature-specific mappings remain their owning milestones.

## M2 Profile extension (OpenAPI 1.2.0)

- `POST /profile/onboarding/skip`: explicitly acknowledges setup while retaining `INCOMPLETE`; saves `onboardingSkippedAt`. First skip/complete increments revision; repeated calls are idempotent. Completed accounts cannot become incomplete by skipping.
- Responses expose `onboardingStatus`, `onboardingSkippedAt`, and `examDateStatus` (`NOT_BOOKED`, `SCHEDULED`, `EXPIRED`) plus server-computed `daysUntilExam` in the saved timezone. Exam dates serialize as ISO local dates, never timestamps. An unchanged expired date remains valid when editing other preferences; a replacement date must be today/future in the submitted valid timezone. Null clears the booking.
- `POST /profile/imports`: `{source:"bandup_profile",schemaVersion:1,consent:true,preferences:<complete editable revision>}`. Unknown fields, missing consent/version and invalid preferences are rejected. Import updates preferences and records an owner/source/schema ledger atomically. Once recorded, repeat requests return current owned preferences without overwriting later changes, even with a stale imported revision. Original browser data is retained. Never import roles, progress, estimated scores, ownership or completion state. Sensitive/unrecognized fields are excluded by the FE allowlist and rejected by the server DTO boundary.
- Profile mutations use only verified subject; method security and route security both require LEARNER. Completion/skip/import share the row lock with preference updates, and the first two remain distinct from diagnosed baseline or planner state.

## M2 v4 extension (OpenAPI 1.3.0)
GET /admin/me/permissions is a Gateway-owned authenticated endpoint. Returns explicit bandup-admin client roles plus effective permissions only (no user ID/private payload); no-store. Missing/inactive identity401, absent explicit grants403, identity/limiter failure503. Profile and Admin requests may return429 REQUEST_RATE_LIMITED with positive Retry-After seconds; no domain write is forwarded. Existing profile DTO/error meanings and CSRF remain unchanged. See AUTH-SECURITY and M2-V4-TASK for role matrix and separate technical cap policy.

## M3 implemented Content contract
contracts/openapi/content-v1.json1.0.0 defines published catalog, typed filters/cursor, immutable writing revisions, independent review/publish and knowledge sources/documents/review/Markdown. BFF grant snapshot1.4.0 adds explicit content author/reviewer/publisher grants. Every Admin command requires Idempotency-Key UUID; expectedVersion protects state transitions. New codes CONTENT_RIGHTS_NOT_VERIFIED422, CONTENT_STATE_CONFLICT409, CONTENT_REVISION_CONFLICT409, IDEMPOTENCY_CONFLICT409. Problem Details remains stable. No learner answer key or raw review data in public responses. Content audience is bandup-content; /internal/retrieval remains inactive and blocked.

## M4 Practice1.0.0
contracts/openapi/practice-v1.json is the executable first Practice contract; original writing-v1.draft remains historical/planned. Create GUIDED/INDEPENDENT session and bind an exact published contentVersionId; server also persists numeric contentVersion, skill/track/type and writing-practice-v1 policy. Server-derived identity, versioned draft PATCH, immutable submit202 with durable eventId, current owned GET and bounded restore list. Post commands require actor-scoped Idempotency-Key. Source/version unavailable uses CONTENT_NOT_AVAILABLE404 (no invented retirement cause); content dependency uses503/timeout504; existing PRACTICE_DRAFT_CONFLICT, PRACTICE_ATTEMPT_SUBMITTED, PRACTICE_IDEMPOTENCY_CONFLICT remain409. Submit replay returns stored202 result, not a new assessment. PublicationStatus is independent of assessment pending; no score is fabricated.

## M5 activation
M5 activated contracts: assessment-v1.json, ai-tutor-v1.json, m5-internal-v1.json; Content/Practice1.1.0. Job202 is durable pending, failure is persisted. Numeric score null/CALIBRATION_REQUIRED; exact submitted UTF-16 finding offsets. Owner/resource roles independent. Worker JWT requires exact audience + azp/grant; public Gateway denies internal paths. Admin Assessment job operations use owning /admin/assessment/jobs; AI owns usage/quota and /admin/ai/jobs. No response succeeds silently on source/provider failure.

## M6 adaptive-v1
Executable contracts: adaptive-v1.json and m6-internal-v1.json, with additive Content/Practice/Assessment/AI extensions. Public skills/mistakes/detail/dashboard expose owned projections and asOf/pending states; no IELTS band. Plans use 5/15/30/60 minute local-day identities, idempotent commands and expectedVersion on tasks. Only future READY tasks refresh; ACTIVE/COMPLETED work and immutable snapshots survive. Start binds a fresh owned independent exact-version attempt; completion requires accepted server assessment; skip earns no mastery. Manual resolve/mastery returns409 MASTERY_EVIDENCE_INSUFFICIENT.

Diagnostic/transfer bank authoring uses existing Content source→independent review→publication lifecycle. Objective eligibility is initially grammar.agreement/articles/tense only. Question key, severity, coverage reference and review window are explicitly authored and reviewed; no default answer. Public delivery strips answer/explanation and uses prompt fingerprint as contentHash for bank items, never a digest of a low-entropy answer key. Internal key additionally carries private revisionHash bound to review. Default catalog stays writing-only; bank types are explicit filters. Practice /answers saves blank-capable answers with expectedRevision and sticky assistance; immutable submit emits v2 event, records answer rows, optionally creates a separate legitimate writing attempt when the sample meets its reviewed minimum. Uncovered/unanswered skills stay unassessed; partial diagnostic is disclosed.

Profile worker reads minimal Practice relationships/correction proofs, Assessment projection and eligible Content bank only. AI Tutor context requires exact worker grant/azp, persisted owned job binding, matching attempt and purpose; bounded structured context has no quotes/private work. Only safe taxonomy terms enter shared query embeddings; context outage degrades with learnerContextNotice. Historical evidence reads recheck current source access. Explicit source/evidence invalidation is quarantined without blocking later Kafka records; replay retained original outbox event after remediation. Transient failures rewind uncommitted offsets with capped backoff. No new domain service or M7 generated drills.

## M7 knowledge operations
Additive canonical schemas: [knowledge-v1.json](../../contracts/openapi/knowledge-v1.json), optional M7 fields in m5-internal-v1.json. Public knowledge uses licensed published active versions only; imports and generated knowledge remain immutable DRAFT until independent review/index/publish. Admin RAG APIs enforce fine roles, expectedVersion, reason and Idempotency-Key. See [M7-HANDOFF](../engineering/M7-HANDOFF.md) for limits, metrics, release gates and mixed-version rollout.


## M10a implementation update —08/12/2026

M10a executable additions are in contracts/openapi/speaking-v1.json: owned voice sessions/media, signed upload/playback, exact STT and immutable voice evaluations; internal reads require ai-tutor-worker/MEDIA_READ. AI rate cards support SPEECH/audioPerSecond and seconds reconciliation; existing token DTOs remain compatible. See engineering/M10A-HANDOFF.md and engineering/LOCAL-SETUP.md via MASTER.
