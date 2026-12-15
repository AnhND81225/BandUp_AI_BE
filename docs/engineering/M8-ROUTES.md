# M8 route and durable-data cutover — 07/12/2026

Current implementation matrix; supersedes the historical M0 source inventory. All endpoints below are same-origin `/api/v1`, executable OpenAPI v1; route state is enforced by FE `src/services/routes.ts`. LIVE means implemented engineering flow, subject to authorized published content and provider/calibration availability. It does not certify a production release.

| Route | State | API and executable specification | Remaining boundary |
|---|---|---|---|
| today | LIVE | Profile dashboard, plans/today and plans POST; adaptive-v1 | New learners receive reviewed-bank/diagnostic fallback; projection pending explicit |
| onboarding | LIVE | Profile preferences, complete/skip; profile-v1 | Legacy profile import requires explicit consent and server ledger |
| diagnostic | PARTIAL | Practice diagnostics, attempt answers/submit; adaptive-v1, assessment-v1 | Reviewed objective micro-skills only; no overall band |
| learning-hub | LIVE | Content items; content-v1; Practice recent writing; practice-v1 | Honest empty list until independent review/publication |
| ai-studio | PARTIAL | AI owned coach threads/messages/jobs; ai-tutor-v1 | Guided Writing/text; roleplay, shadowing unavailable |
| writing-studio | LIVE | Content exact version; Practice session/attempt/draft/submit; content-v1, practice-v1 | Task2; immutable submitted revision, explicit recovery and linked reattempt |
| writing-task1 | LIVE | Same typed flow with WRITING_TASK_1 content | Requires reviewed Task1 stimuli; no fabricated example fallback |
| speaking-studio | PARTIAL | Practice text speaking sessions/turns; practice-v1; AI jobs | Text only; Deepgram, microphone and pronunciation M10a |
| reading-studio | PARTIAL | Reviewed Reading bank, independent draft and submission, exact review and glossary | Requires published passages. Timed sections in Exam Center. Assisted mode deferred |
| listening-studio | PARTIAL | Reviewed audio, independent quiz, transcript after grading and local shadowing | Requires published clips. Timed sections in Exam Center. Dictation deferred |
| mistake-dna | LIVE | Profile mistakes/detail, assessment evidence; adaptive-v1, assessment-v1 | Assisted correction does not assert mastery |
| my-progress | LIVE | Profile skills/dashboard; adaptive-v1 | Unknown/unmeasured skill remains unassessed |
| knowledge-hub | PARTIAL | Content knowledge list/detail; knowledge-v1 | Cited library and private Reading flashcards via profile-v1. Scheduled reviews and independent Grammar transfer via adaptive-v1. Requires reviewed material |
| exam-center | PARTIAL | Assessment history and timed Listening → Reading via content-v1, practice-v1 and assessment-v1 | Reviewed pairs only. No four-skill band |
| learning-session | LIVE | Profile assigned plan task start/complete/skip; adaptive-v1; Practice attempt/step checks | Existing reviewed-bank path; no unapproved generated drills |
| assessment | LIVE | Assessment by-attempt/id; assessment-v1; Practice correction/reattempt | Explicit pending/failure, immutable evidence, nullable calibrated scores |
| settings | LIVE | Profile preferences/profile-v1; confirmed privacy requests and complete learning-data export/operations-v1; hosted identity/logout | Controlled deletion with explicit retained-scope review; no age-based purge |
| admin | PARTIAL | Timed blueprint review and publication, scoped Content/RAG/AI/Assessment plus live incidents and SECURITY_ADMIN privacy approvals; operations-v1 | No role simulator or private learner payloads; real staging/quality/pilot gates remain |

## Data authority and compatibility

The core store composes real Profile and saved Coach hooks, plus UI selection/drawers. It no longer seeds essay, assessment, flashcards, score or progress. `usePrototypeStore` and legacy reading/listening/writing/knowledge screens remain source-only development previews, guarded with `import.meta.env.DEV` plus explicit `VITE_LEGACY_PREVIEW=true`; production build excludes their graph even if the flag is supplied. Default routes display unavailable features without simulated results.

Writing recent work is an additive optional-filter extension of the existing attempts list. `contentVersionId` callers retain an array; default limit50, maximum50, optional owned UUID cursor, deterministic descending startedAt/id. `writingOnly=true&limit=10` returns title/type/version/mode/track/state metadata without text, snapshot or owner. JWT ownership is applied to list, cursor and detail. Native tests cover same-timestamp rows, next pages, invalid bounds and other-account denial. No offset scans or per-row fetches on the recent list.

Resource hashes carry UUID `attempt`, paired `content`/`version`, or `attempt`/`evaluation`; the server rechecks ownership/version. Invalid/missing/unowned resources never fall back to another draft. Subject-scoped older hints remain backward compatible when no resource link exists. The hash contains IDs only, never text, tokens or email. A fresh device can use server links without browser hints.

Profile import remains the M2 explicit-consent, validated, server-ledger action; it does not import authorization/estimated scores. Existing legacy draft/score/progress keys are neither automatically imported nor deleted. No second import ledger is invented for unsupported data. Writing server drafts are authoritative; local recovery buffers and stable mutation intents are private subject-scoped recovery aids, never receipts. Blocked storage uses volatile memory and explicitly reports device backup unavailable. Logout clears volatile private recovery and cancels protected reads/jobs; durable server work remains.

## Errors and retry policy — BR-ERR01–11,16–19 / BR-EVT-05

The shared client sends correlation UUIDs, displays returned safe trace/request IDs, preserves status/code/action/field errors and aborts on route/session cleanup. Network/offline/timeout errors have their own type and retain the native cause; they have no fabricated HTTP status. One15s request budget includes CSRF and backoff. GET/HEAD/OPTIONS may retry once on429/503/504 only when Retry-After is absent or valid and <=2s; a larger/invalid declared wait remains visible. No network retry or automatic mutation replay, including CSRF, submit and AI messages. Unknown mutation result directs the learner to inspect saved state. Autosave debounces actual changes and reconciles revisions; it does not continually replay a failed save.

Offline/reconnect is announced; reconnect does not submit queued changes. Explicit server checks show local/server text for choice, including multi-device conflict and a response lost after successful submission. Session expiry requires authentication and stops private work; existing M1–M7 native expiry and second-account tests remain in the harness.

## Rollout and backout

Paired M8 PRs are the controlled cutover, owner approval before merge/deployment. Legacy paid Express paths remain410; no public compatibility scoring proxy is enabled. No secret files or provider keys change. There are no new or edited SQL migrations: all16 M7 files remain byte-identical. Retain current volumes and database backups. Roll forward BE first, then FE; on backout restore FE first, then BE. Back out paired FE/BE images/commits to M7 if needed; additive response fields are ignored by old FE, and old contentVersionId queries remain compatible. Do not drop schemas/volumes or delete recovery buffers. M7 production corpus, human calibration and current real-provider gates remain independent; M9 release rehearsal is required before a real pilot.

## M9 operational delta (08/12/2026)

The18-route structure is unchanged. Settings and Admin now include the operations-v1 contract above. The historical M8 backout paragraph describes the pre-erasure cutover only: **after M9 erasure, never resume M7/M8 images without tombstone enforcement**. Use the M9-compatible image/forward migration and quarantine restore procedure in [M9-OPERATIONS](M9-OPERATIONS.md). All16 baseline migrations remain byte-identical; M9 adds forward-only privacy/incident/indexed-guard migrations. No automatic retention-by-age or full-account/legal-erasure completion is inferred. See M9-HANDOFF and verification-m9.json for local receipts and external release gates.
