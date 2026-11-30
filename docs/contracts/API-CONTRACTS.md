# REST API contracts and DTO examples

Foundation implementation: contracts/openapi/profile-v1.json covers the implemented profile/BFF routes. Browser clients use same-origin BFF session plus CSRF; Gateway relays bearer access tokens internally. PATCH /profile/preferences sends the complete editable preference revision with expectedRevision; omitted optional score/date clear them and missing currentLevel defaults to Not sure yet. Unknown fields are rejected. The planned Writing Task 1/2 journey is contracts/openapi/writing-v1.draft.json and is explicitly not yet implemented.

Version 3.0 | 28/11/2026 | Proposed design; evidence status in MASTER.md.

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

{"sessionId":"<uuid>","contentId":"<uuid>","contentVersion":3}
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

## M1 error extension — Business Rules v1.1

The implemented Profile/BFF contract is version 1.1.0 in contracts/openapi/profile-v1.json. Malformed JSON returns 400 REQUEST_MALFORMED; valid JSON failing field/domain constraints returns 422 with fieldErrors, without rejected values. Existing authentication, authorization, ownership and env policies are unchanged. Error bodies add stable code, action, retryable and actual trace/request reference. Unknown failures describe the attempted operation and safe next step without inventing a cause. Mutation failure never grants blind retry; query current state first.

Foundation codes: AUTH_REQUIRED (401), ACCESS_DENIED (403), RESOURCE_NOT_FOUND (404), REQUEST_MALFORMED (400), REQUEST_METHOD_NOT_ALLOWED (405), VALIDATION_FAILED / PROFILE_TARGET_BAND_INVALID / PROFILE_EXAM_DATE_INVALID (422), PROFILE_REVISION_CONFLICT (409), SERVICE_TEMPORARILY_UNAVAILABLE (503), SERVICE_TIMEOUT (504) and UNEXPECTED_OPERATION_FAILURE (500). Recovery intents: SIGN_IN, RETURN_TO_AUTHORIZED_PAGE, CHECK_REQUEST, EDIT_PROFILE, RELOAD_PROFILE, RETRY_REQUEST and CHECK_CURRENT_STATE. These are enum-like instructions, not backend-selected navigation URLs.

The API helper retains these fields, keeps native network errors distinct from HTTP failures, and does not dump non-JSON upstream bodies or auto-retry mutations. Full field highlighting, localization and later feature-specific mappings remain their owning milestones.

## M2 Profile extension (OpenAPI 1.2.0)

- `POST /profile/onboarding/skip`: explicitly acknowledges setup while retaining `INCOMPLETE`; saves `onboardingSkippedAt`. First skip/complete increments revision; repeated calls are idempotent. Completed accounts cannot become incomplete by skipping.
- Responses expose `onboardingStatus`, `onboardingSkippedAt`, and `examDateStatus` (`NOT_BOOKED`, `SCHEDULED`, `EXPIRED`) plus server-computed `daysUntilExam` in the saved timezone. Exam dates serialize as ISO local dates, never timestamps. An unchanged expired date remains valid when editing other preferences; a replacement date must be today/future in the submitted valid timezone. Null clears the booking.
- `POST /profile/imports`: `{source:"bandup_profile",schemaVersion:1,consent:true,preferences:<complete editable revision>}`. Unknown fields, missing consent/version and invalid preferences are rejected. Import updates preferences and records an owner/source/schema ledger atomically. Once recorded, repeat requests return current owned preferences without overwriting later changes, even with a stale imported revision. Original browser data is retained. Never import roles, progress, estimated scores, ownership or completion state. Sensitive/unrecognized fields are excluded by the FE allowlist and rejected by the server DTO boundary.
- Profile mutations use only verified subject; method security and route security both require LEARNER. Completion/skip/import share the row lock with preference updates, and the first two remain distinct from diagnosed baseline or planner state.
