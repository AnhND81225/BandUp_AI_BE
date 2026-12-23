# BandUp AI — Business Rules Specification
Version 1.4 | 19/12/2026 | Proposed implementation baseline for Modular Docs v4.0

**Purpose:** BandUp AI is an autonomous adaptive IELTS tutor, not a question-bank CRUD app. AI teaches, generates personalized drills and explains feedback; backend owns all authoritative state and rules. Admin supervises quality, rights, access, AI spend and incidents; admin need not manually create every lesson.

**Canonical path:** docs/product/BUSINESS-RULES.md. Linked by MASTER and milestones. Read alongside PRODUCT-SPEC, AUTH-SECURITY, API-CONTRACTS, EVENT-CONTRACTS, DATA-ARCHITECTURE, OPENAI-INTEGRATION, KNOWLEDGE-RAG, ADMIN-CONSOLE and FRONTEND-INTEGRATION. This adds explicit business policies, not new endpoints by itself. M0 reconciles actual FE and approves parameter defaults and any contract changes; no actual backend execution claimed. The current UI audit is historical and the Admin Console was reported added separately.

## 1. Domain ownership and rule authority

| Domain | Authoritative service | AI role | Milestone |
|---|---|---|---|
| Account, preferences, consent | Keycloak + Learning Profile | None | M2 |
| Skill taxonomy, task versions, rights, reviewed scoring keys | Content | Draft, classify, suggest | M3, M7 |
| Session, attempt, draft, answer, media, exam timing | Practice | Tutor interaction through AI Tutor | M4, M5, M10 |
| Assessment, evidence, rubric, score estimates | Assessment | Propose structured findings | M5 |
| Profile projections, weaknesses, mistakes, plan, mastery, vocabulary | Learning Profile | Suggest learning content/explanations | M6, M10 |
| Provider invocation, prompt version, quota, cost, AI jobs | AI Tutor | Execute model calls | M5, M7, M10 |
| Admin governance | Owning services + Gateway + Keycloak | Assist triage/review only | M2, M5, M7–M9 |

Each rule has stable ID and condition/action; acceptance tests map to IDs. Service-owned state is written by domain code, not by LLM or Frontend. All dates UTC except local planning date derived from learner timezone. All IDs subject-scoped or UUID, and cross-service references validated by authenticated contracts. Invariants below are mandatory. Tunable policies are explicitly marked proposed; record version, effective time, reason and benchmark, not hardcoded magic numbers. Do not promise official IELTS results or guaranteed band increase.

## 2. Product modes and authorization (M2)

| ID | Condition | Required behavior / exception |
|---|---|---|
| BR-AUTH-01 | Unauthenticated request for learner/admin data | Reject 401; no AI job, persistence or quota consumption. |
| BR-AUTH-02 | Authenticated learner requests resource | Derive owner from verified issuer/subject; only own resources; unowned/absent private record returns 404 consistently. |
| BR-AUTH-03 | Role lacks requested permission | Return 403; deny even direct service request and hidden route. |
| BR-AUTH-04 | New account | Assign learner only; initialize profile idempotently; no prefilled scores from demo. |
| BR-AUTH-05 | Admin authenticates | Require explicit admin action grants; no implicit read of private learner essays, audio, raw prompts or credentials. |
| BR-AUTH-06 | FE changes role-preview selector | Affects only isolated testing UI, never actual token claims or production rights. |
| BR-AUTH-07 | Internal service accesses snapshot | Verify service audience, scope, purpose and aggregate relationship; no public /internal routing; event owner alone not authorization. |
| BR-AUTH-08 | Logout/session expiry | Clear client protected caches and stop new requests; retain durable drafts; require renewed auth. |
| BR-AUTH-09 | Account suspended or deleting | Deny new AI admission and practice mutations; handle existing work under retention/cancel policy, never bypass IdP. |
| BR-AUTH-10 | Account export/delete | Authorized request; coordinate service-owned records, media, derived embeddings and projections; respect documented retention exceptions; audit outcome and retry failed deletions. |

Modes: GUIDED practice (hints allowed by step); INDEPENDENT practice (hints off until submit unless explicit mode change/new attempt); DIAGNOSTIC (no correction before submission); EXAM (strict timing and no AI help during exam). Mode is server assigned and immutable for an active attempt unless a new attempt is created. Do not label guided performance as independent evidence.

## 3. Learner profile and onboarding (M2)

| ID | Condition | Required behavior / exception |
|---|---|---|
| BR-PRO-01 | First login with incomplete onboarding | Prompt onboarding, allow explicit skip with status INCOMPLETE and safe minimal plan; do not create invented diagnostic band. |
| BR-PRO-02 | Save onboarding/preferences | Validate target band, track, timezone, study duration and exam date; maintain version for concurrent updates. |
| BR-PRO-03 | Target band provided | Finite 0–9 in half-band steps; initial product UI target options reconcile M0; official score and estimated score separate nullable values. |
| BR-PRO-04 | Exam date missing/past | Allow not-booked null; if existing date expires show status, do not silently shift; new date validated against local date. |
| BR-PRO-05 | Daily budget changes | Replan future/unstarted tasks only; preserve completed and ongoing task snapshots. |
| BR-PRO-06 | Official score updated | Store as self-reported unless verified separately; never overwrite AI estimates or skill evidence. |
| BR-PRO-07 | Import bandup_profile | Explicit consent, schema/version check, idempotent ledger; migrate preferences only and clearly marked self-report, not fake progress/roles/scores. |
| BR-PRO-08 | User has no goal or diagnostic | Provide orientation/diagnostic recommendation, not personalized confidence claims. |
| BR-PRO-09 | User changes exam track | New plan and track-appropriate resources; historical attempts retain track and content version; do not compare incompatible task scores. |

## 4. Diagnostic and calibration (M6; content M3, assessment M5)

| ID | Condition | Required behavior / exception |
|---|---|---|
| BR-DIA-01 | Start diagnostic | Select published versioned blueprint and questions without answers exposed; record target skill coverage, difficulty, policy and start time. |
| BR-DIA-02 | No answer yet | Render blank choices/essay, never prefill or auto-pass; unanswered remains unanswered. |
| BR-DIA-03 | Submit | Lock responses once, require valid expected revision, idempotency key; server deterministic grade objective items; enqueue legitimate writing assessment if sample available. |
| BR-DIA-04 | Writing sample missing/too short/invalid | Diagnostic may be partial; mark writing UNASSESSED or insufficient evidence, not score 0 or inferred arbitrary band. |
| BR-DIA-05 | Diagnostic uses hints or external assistance reported | Record assisted status; use only as learning evidence, not independent baseline; explain limitation. |
| BR-DIA-06 | All available sections assessed | Publish per-skill baseline with status, evidence count, confidence, assessedAt and rubric/version; unknown skill remains UNASSESSED. |
| BR-DIA-07 | Assessment delayed/failed | Show PENDING/PARTIAL or failed reason; retry bounded; no fake completion or overall estimate. |
| BR-DIA-08 | Retake | Create new diagnostic ID, preferably distinct reviewed items; preserve history; compare only compatible evidence and policy. |
| BR-DIA-09 | Diagnostic complete | Trigger profile baseline/plan recompute idempotently; do not count identical diagnostic replay twice. |
| BR-DIA-10 | No sub-skill coverage | Do not generate full IELTS estimate from four-question mini diagnostic; use coarse provisional estimates only with calibrated evidence. |

Diagnostic state: CREATED → IN_PROGRESS → SUBMITTED → PENDING_ASSESSMENT → COMPLETED or PARTIAL/FAILED; abandoned attempt retains historical state; retry evaluation not mutate submitted answers.

## 5. Adaptive Learning Engine — autonomous tutor core (M6)

### 5.1 Priority and selection policy
Deterministic planner chooses objectives and tasks. OpenAI may generate an original drill, explanation and alternative examples within an approved scope, but cannot set mastery, mutate plan status, choose identity or bypass gates. Planning input: goals, mode/track, available time, skill evidence and confidence, recurrent mistakes, due review, previous attempts, content rights/status, budget and daily workload.

| ID | Condition | Required behavior / exception |
|---|---|---|
| BR-PLN-01 | No active plan for local study date/duration | Create versioned plan idempotently keyed by learner/date/duration; respect latest profile version. |
| BR-PLN-02 | Insufficient evidence for skill | Prefer diagnostic/orientation task over arbitrary weak-skill assumptions. |
| BR-PLN-03 | Due high-priority mistake or review | Prioritize remediation/retention, then measured gaps, then coverage/novel practice; respect time and prerequisites. |
| BR-PLN-04 | Multiple eligible tasks | Deterministic score/tie-break; no repeated identical prompt for mastery evidence; use original reviewed alternative. |
| BR-PLN-05 | Task time estimate exceeds remaining budget | Choose shorter eligible alternative, split task into resumable steps or omit without overbooking. |
| BR-PLN-06 | No eligible reviewed content | Use licensed fallback; generate gated personalized drill only if permitted as described in BR-CNT; otherwise show unavailable and retain manual practice. |
| BR-PLN-07 | User selects 5/15/30/60 min | Generate different actual task set/length; no identical hardcoded session mapping; persist selected duration. |
| BR-PLN-08 | Assessment completes or evidence superseded | Refresh future/unstarted tasks only; never invalidate current task silently or erase completion. |
| BR-PLN-09 | Duplicate generation event | Same plan identity/version unless inputs or policy changed; no duplicate task completion. |
| BR-PLN-10 | Learner skips task | Record SKIPPED, allow replacement where time permits; no mastery gain. |
| BR-PLN-11 | No study on a day | Carry unmet high-priority objectives, adjust workload; never force all missed tasks into next day. |
| BR-PLN-12 | AI provider outage/quota | Offer existing reviewed lessons/SRS and objective drills; mark AI-dependent steps pending/unavailable. |
| BR-PLN-13 | Plan generated | Return explanation tied to actual reason codes and evidence IDs; avoid fabricated weakness. |
| BR-PLN-14 | Plan complete | All required tasks have completed valid outcomes; optional skipped tasks do not increase skill. |
| BR-PLN-15 | Midnight/timezone update | Preserve plan-local date/timezone snapshot; compute new plan date consistently, no duplicate day completion. |

Proposed configurable priority for eligible candidate: P = 0.35*normalized weakness + 0.30*recurring mistake urgency + 0.20*due review urgency + 0.15*coverage need. All inputs bounded [0,1] and missing evidence handled explicitly (diagnostic precedence). This is suggested product policy, not validated educational formula. Define each input in M6, test deterministic selection, tie break by dueAt then stable ID, enforce skill prerequisite and mode before score. Tune against actual learner feedback. If exam near, prioritize timed practice only within available time and proven readiness; no guarantee of outcome.

### 5.2 Decision table
| Learner state | Next action | Evidence needed |
|---|---|---|
| New/no baseline | Diagnostic or orientation | Reviewed skill coverage |
| Recurrent grammar/cohesion error | Explain → targeted drill → new independent example | Valid finding + distinct reattempt |
| Understands hint but struggles independently | Scaffolded lesson, then remove hints | Independent correction |
| Strong performance on repeated fresh tasks | Higher difficulty or next objective | Mastery gate |
| Score unclear/model disagrees | Clarify/another reviewed task or human calibration | Reliable evidence; no fake confidence |
| Low time budget | One compact task due/prioritized | Fit budget |
| AI unavailable | Deterministic practice, reviewed content or SRS | Published content only |

### 5.3 Learning session and teaching behavior (M5–M6)
| ID | Condition | Required behavior / exception |
|---|---|---|
| BR-TCH-01 | Start assigned lesson | Create session bound to task/content version; start step 1, no pre-solved default. |
| BR-TCH-02 | Teach a concept | Give short explanation, concrete example, learner attempt and actionable feedback; ground claims in allowed material or label general explanation. |
| BR-TCH-03 | Learner asks for answer in guided mode | Progressive hints: concept → targeted clue → example; full answer only after attempt or explicit reveal; revealed item tagged assisted. |
| BR-TCH-04 | Learner in diagnostic/exam | Reject hints/answers linked to active assessment; record integrity state for any interrupted/resumed mode. |
| BR-TCH-05 | Learner submits revision | Backend sends exact original, goal, relevant evidence and revision to AI; schema/evidence check; persist outcome and step attempt. |
| BR-TCH-06 | Revision fails | Explain one or more concrete errors, allow bounded retry and alternative explanation; not auto-pass when AI times out. |
| BR-TCH-07 | Step passed | Advance exactly once; only server-valid required step completion; replay harmless. |
| BR-TCH-08 | User exits/reloads | Resume last persisted step and version; unsaved buffers disclosed; no ghost completion. |
| BR-TCH-09 | User repeats explanation | Do not award mastery for reading or chat alone. Require evaluated demonstration. |
| BR-TCH-10 | Model makes unsupported claim | Validate citations/answer/evidence where possible; fallback/flag and allow report; do not silently treat as reviewed source. |

## 6. Content generation, quality, rights and Question Bank (M3/M5/M7)

BandUp is tutor-first. Reviewed reusable catalog, diagnostic and mock exam items are infrastructure. Admin owns approval/rights and incident resolution, not manual creation of every practice question.

| ID | Condition | Required behavior / exception |
|---|---|---|
| BR-CNT-01 | New source ingestion | Record source URL/author, permission/allowed uses, terms/attribution, checkedAt, content hash, reviewer and status; UNKNOWN or REVOKED quarantined. |
| BR-CNT-02 | Content includes copyrighted/exam leaked material without permission | Block retrieval/generation publication, do not ingest into shared corpus. |
| BR-CNT-03 | Generate new reusable item | Prompt version, skill/learning objective, difficulty, source refs, expected answer/explanation, validity and provenance; mark DRAFT. |
| BR-CNT-04 | Generated item validation | Schema, answer correctness/unique key where needed, rubric, reference evidence, ambiguity, duplication, rights and safety checks; fail closed on uncertainty. |
| BR-CNT-05 | Reusable/public content | Only reviewed + approved + rights-allowed version can publish; AI does not self-approve or bypass human gate. |
| BR-CNT-06 | Personalized single-session lesson | Use approved templates and reviewed/allowed knowledge; generated output scoped to learner/session, labeled AI-generated practice, validated and not published or used as calibrated exam item. Enable this path only after explicit owner approval of automated validation policy in M7. Before that use reviewed task bank and AI explanations/hints. |
| BR-CNT-07 | Personalized drill validation fails | Bounded regeneration within quota or reviewed fallback; do not deliver unreliable item. |
| BR-CNT-08 | Diagnostic/exam item | Require reviewed answer, validated difficulty/coverage and rubric; no unreviewed generated scored items. |
| BR-CNT-09 | Publish updated content | New immutable version; current attempts retain original snapshot, new attempts only active allowed version. |
| BR-CNT-10 | Source rights revoked | Stop new delivery/retrieval, invalidate caches/vector rows; flag affected history and remediation; preserve audit and legally required records under policy. |
| BR-CNT-11 | Catalog query | Return published, compatible track/skill, allowed resources; never answer key before test submission. |
| BR-CNT-12 | RAG retrieval | Filter source rights, version, skill and allowed scope; chunk IDs/links returned only when grounded; no private learner corpus shared. |
| BR-CNT-13 | No retrieval evidence | State insufficient source, avoid invented links; use approved fallback or clarify. |
| BR-CNT-14 | Learner reports content problem | Persist report linked to version and reason; triage with owner, quarantine serious issue, no automatic global deletion. |
| BR-CNT-15 | Author reviews own draft | Disallow same-author approval for reusable assessed content; sole developer can author and solicit qualified reviewer or keep draft/practice-only. |
| BR-CNT-16 | AI-generated practice produces a valid answer | Cannot become reusable reviewed assessment item merely by successful attempt; promotion requires separate review/version. |

State: DRAFT → VALIDATING → IN_REVIEW → APPROVED → PUBLISHED → RETIRED; REJECTED requires new revision. Session personal drill states GENERATED → VALIDATED → AVAILABLE or REJECTED; no transition to published without normal review. Rights revocation supersedes publication. Keep generation job status separate from item publication status.

## 7. Practice sessions, attempts and mode integrity (M4–M5/M10)

| ID | Condition | Required behavior / exception |
|---|---|---|
| BR-PRC-01 | Create attempt | Validate actor, session, mode, allowed content version; record start, policy and relationships; no user-provided owner. |
| BR-PRC-02 | Save draft | Only DRAFT/active owned attempt; optimistic revision check; no last-write-wins silent loss. |
| BR-PRC-03 | Draft saved | Show autosaved only after backend accepts; pending/offline/conflict distinct. |
| BR-PRC-04 | Submit | Validate required data, mode/deadline, expected revision, idempotency; atomically lock immutable response and outbox. |
| BR-PRC-05 | Repeated submit same request key/hash | Return original result; conflicting payload with same key rejected 409. |
| BR-PRC-06 | Submit while concurrent save | Serialize transition/version; one valid winner; no partial rewrite after submit. |
| BR-PRC-07 | Reattempt requested | New attempt linked to prior attempt and lesson; preserve history; mark assisted if hints revealed. |
| BR-PRC-08 | Reopen submitted draft | Read-only; correction creates new attempt/revision linked to original. |
| BR-PRC-09 | Cancel/abandon | Only valid state transition; preserve effort and state, no fake completed score. |
| BR-PRC-10 | Session completion | Required steps or attempts validly completed; pending scoring shown separately; no progress from UI navigation alone. |
| BR-PRC-11 | Incompatible content/version retired during session | Allow safe snapshot continuation if rights/quality permit; otherwise stop, explain and replace; no silent graded substitution. |
| BR-PRC-12 | Offline time or stale browser timer | Server clock/deadline authoritative for timed modes; show recovery, reject late mutations per configured mode. |

Attempt: DRAFT → SUBMITTED (immutable) or ABANDONED, assessment state separate. Sessions: ACTIVE → COMPLETED/ABANDONED; exam state machine below. Draft save and check-draft are not the same as grading official exam.

## 8. Assessment, rubric and feedback (M5)

| ID | Condition | Required behavior / exception |
|---|---|---|
| BR-ASMT-01 | Attempt submitted | Create assessment job idempotent by attempt + scorer/rubric policy version; separate evaluation state. |
| BR-ASMT-02 | Job queued/running | UI shows pending, polling/backoff and timeout; do not create default band. |
| BR-ASMT-03 | Evaluating writing | Use correct task-specific rubric version; Task 2 categories Task Response, Coherence/Cohesion, Lexical Resource, Grammatical Range/Accuracy; Task 1 uses appropriate separate rubric. |
| BR-ASMT-04 | AI returns structured score | Enforce schema, finite band interval and allowed increment, rationale, criterion and evidence; report estimate not official result. |
| BR-ASMT-05 | Essay insufficient or unreliable | Return feedback with null estimate/low confidence as appropriate; no invented score. |
| BR-ASMT-06 | Finding includes excerpt/offset | Verify the positive, in-bounds UTF-16 span against the immutable submission. For Writing assessments, a mismatched in-bounds span may be relocated only to a unique, exact, nonblank quote. Keep exact offsets for repeated quotes. Reject missing, ambiguous or split-character evidence. Never rewrite the quote. |
| BR-ASMT-07 | Feedback displayed | Explain why, show actionable correction, hint levels and relevant skill. Avoid wholesale rewrite before learner attempt. |
| BR-ASMT-08 | Model refusal, invalid JSON, timeout | Mark FAILED/REVIEW_NEEDED with safe reason, bounded retry only; no blank-success JSON. |
| BR-ASMT-09 | Reassess same attempt | New evaluation version, retain prior history; only latest accepted revision affects projections, not double count. |
| BR-ASMT-10 | Multiple model results disagree | Flag unreliable at configured threshold, recheck or human calibration; never silently average to hide disagreement. |
| BR-ASMT-11 | Objective items | Deterministic answer-key grading on server; normalization based on reviewed item policy, no LLM overrides answer key. |
| BR-ASMT-12 | Learner uses hint | Keep guided feedback separately; exclude assisted results from independent mastery/readiness evidence. |
| BR-ASMT-13 | Writing revision verified | Correction status requires actual new revision/attempt with matching skill/finding, not user flag or suggested text copied alone. |
| BR-ASMT-14 | Scorer/rubric/model changed | Versioned benchmark and qualified review gate; historical estimates retain version, disclose comparability limitations. |
| BR-ASMT-15 | Grade completed | Publish minimal event with evaluation/attempt IDs, version/revision, owner and status; no raw essay/audio. |
| BR-ASMT-16 | Overall IELTS estimate requested | Require calibrated evidence for four skills, coverage, conditions and explicit confidence; otherwise partial/no overall; self-reported official score separate. |

Evaluation: QUEUED → RUNNING → COMPLETED / FAILED / REVIEW_NEEDED; cancellation only if supported by owner state and authorization. Evidence is immutable per version. Rubric/aggregation formulas require actual reviewed scoring policy and benchmark; no unsupported official equivalence.

## 9. Mistake DNA and skill mastery (M6)

### 9.1 Mistake rules
| ID | Condition | Required behavior / exception |
|---|---|---|
| BR-MIS-01 | Accepted validated finding | Map to taxonomy skill+category+patternKey; create occurrence with assessment/finding/attempt evidence. Low-confidence findings labeled provisional. |
| BR-MIS-02 | Same event replay | Deduplicate by eventId and stable occurrence identity; no duplicated count. |
| BR-MIS-03 | Multiple spans of same pattern within attempt | Preserve each span but recurrence counts distinct attempts, not count of excerpts. |
| BR-MIS-04 | Same pattern across fresh attempts | Group into user-owned cluster; update recency, frequency, severity, source references. |
| BR-MIS-05 | Reassessment supersedes findings | Recompute from latest accepted revision, remove superseded evidence from current counts; maintain audit history. |
| BR-MIS-06 | Pattern seen once | DETECTED; target if high severity, otherwise track. |
| BR-MIS-07 | Pattern seen on >=2 independent attempts | Proposed mark RECURRING; prioritized drill; exact threshold configurable/versioned. |
| BR-MIS-08 | Learner completes correction | Mark REPAIRING, not mastered merely by copying suggested answer. |
| BR-MIS-09 | Learner succeeds on fresh independent tasks | Proposed two successful distinct tasks across >=2 local days without same pattern: RESOLVED, provided skill classifier and appropriate coverage. |
| BR-MIS-10 | Resolved pattern appears again | REOPENED/RECURRING, increment relapse history; plan targeted review. |
| BR-MIS-11 | Learner views mistake examples | Only own authorized evidence; dynamic highlights; no static trend or shared personal work. |
| BR-MIS-12 | Trend chart | Aggregate real dated occurrences with denominator/coverage; zero events != proof of improvement if no practice. |
| BR-MIS-13 | User marks mistake dismissed | Allow preference/feedback, not edit verified occurrence history or falsely resolve skill. |

State: DETECTED → RECURRING → REPAIRING → RESOLVED → REOPENED; high-severity single detected pattern may enter REPAIRING, accepted review may remove false finding through supersession. Cluster transitions from validated evidence and versioned policy only.

### 9.2 Mastery and evidence model
| ID | Condition | Required behavior / exception |
|---|---|---|
| BR-SKL-01 | No valid independent attempts | UNASSESSED, nullable score; no invented skill mastery. |
| BR-SKL-02 | Accepted result | Update evidence by latest accepted evaluation revision; guided activity separate from independent evidence. |
| BR-SKL-03 | Multiple assessments | Compare equivalent objective, task difficulty, mode and policy; weighting explicitly versioned; do not combine noncomparable tasks blindly. |
| BR-SKL-04 | Evidence stale | Mark REVIEW_DUE/low freshness according to policy; no silent zero or fabricated regression. |
| BR-SKL-05 | Unlock skill | Check prerequisites and mastery evidence; user may explore explanation while assessment progression remains gated. |
| BR-SKL-06 | Learner meets gate | Proposed minimum 3 distinct independent task results across >=2 study dates, score/accuracy >=0.8 on suitable calibrated micro-skills, no unresolved critical pattern; versioned configurable, not IELTS band conversion. |
| BR-SKL-07 | Fresh evidence contradicts mastered status | Reassess/mark review due; reopen if threshold consistently unmet; preserve achieved history. |
| BR-SKL-08 | Progress displayed | Derived verified completion and evidence count; exercise completion, skill mastery and estimated band are distinct concepts. |
| BR-SKL-09 | Plan projection replay/out-of-order | Reject stale/superseded aggregate revision; recompute where required; never inflate evidence. |

Proposed states UNASSESSED → LEARNING → DEVELOPING → MASTERED; REVIEW_DUE returns to learning/developing as evidence warrants. Score smoothing policy not fixed until benchmark, explicit uncertainty. Thresholds above provisional; no claim of validated prediction of IELTS achievement.

## 10. Reading, Listening, Speaking and Exam (M10)

| ID | Condition | Required behavior / exception |
|---|---|---|
| BR-RD-01 | Reading start | Versioned reviewed passage/questions; answer key withheld, answers initially blank. |
| BR-RD-02 | Reading submit | Grade exact key or reviewed normalization policy; explanations point to actual passage evidence. |
| BR-RD-03 | Vocabulary click/save | Persist idempotently by user+lemma+sense+language; preserve source context. |
| BR-RD-04 | Independent Reading review | Mark unanswered choices as skipped with no credit. Reveal reviewed explanations and unique passage quotes for paraphrases or distractors only after submission. No band or mastery credit. |
| BR-RD-05 | Basic Vocabulary | Resolve an index in the owner’s completed Reading glossary on the server. Keep the first saved context, include cards in account export and deletion, and end manual review at the last card. Scheduling belongs to M10e. |
| BR-LST-01 | Listening task | Licensed/original audio and timed transcript; transcript reveal controlled by mode. |
| BR-LST-02 | Dictation/quiz submit | Grade by approved normalization and rubric; distinguish missing answer vs inaccurate answer. |
| BR-LST-03 | Shadowing | Require real recording/consent; never imply recording/scoring from visual toggle alone. |
| BR-SPK-01 | Speaking session start | Versioned cue/part, mode and owned session; prompt based on authorized context. |
| BR-SPK-02 | Voice recording/upload | Explicit consent, permission, media type/size/duration validation, signed URLs and private object ownership; stop tracks on exit. |
| BR-SPK-03 | Typed-only mode | Clearly mark text practice, no fabricated WPM/pronunciation/acoustic band. |
| BR-SPK-04 | Transcript uncertain | Flag low-confidence STT, allow supported retry/correction before final submission; keep raw/edited distinction. |
| BR-SPK-05 | Speech evaluation | Only estimate supported dimensions with calibrated evidence; transcript alone does not justify pronunciation score. |
| BR-SPK-06 | End session | Freeze valid turns and enqueue evaluation; no scoring in examiner follow-up during EXAM. |
| BR-EXM-01 | Start exam | Reviewed blueprint/section versions, mode and server expiresAt; no fabricated full mock or routing solely to writing. |
| BR-EXM-02 | Active exam | No tutor, hints, answer key or premature results; explicit mode integrity. |
| BR-EXM-03 | Refresh/disconnect | Resume same state using authoritative deadline, no timer reset. |
| BR-EXM-04 | Deadline reached | Server finalizes eligible saved answers according to blueprint policy; late submission rejected or handled deterministically; mark missing answers. |
| BR-EXM-05 | Section submit | Immutable snapshot; enforce section order/timing and idempotency. |
| BR-EXM-06 | All sections submitted | Evaluate independently, aggregate only when complete and supported; expose pending/partial explicitly. |
| BR-EXM-07 | Finish mock | Persist history and version; compared results require compatible rubric/conditions; no official IELTS certification. |
| BR-EXM-08 | Exam readiness | Report coverage, freshness, independent mock evidence and gaps; no confident readiness assertion with missing/assisted skills. |

Exam: CREATED → IN_PROGRESS → SUBMITTED/EXPIRED → GRADING → COMPLETED/PARTIAL/FAILED; expiry records valid answers under policy and cannot reset. Exact time/section rules come from reviewed/versioned blueprint, verified against current official exam specifications at implementation.

## 11. Vocabulary and spaced repetition (M10e; basic saved cards M10b)

| ID | Condition | Required behavior / exception |
|---|---|---|
| BR-SRS-01 | Save valid word/sense | Idempotent create or return existing card; no duplicate due count. |
| BR-SRS-02 | Due queue fetched | Only owned active cards with nextReviewAt <= now; stable ordering, no infinite modulo loop. |
| BR-SRS-03 | Rate card AGAIN/HARD/GOOD/EASY | Server applies versioned scheduler (SM-2/other approved variant), persist review log, nextReviewAt, interval; FE does not compute authoritative schedule. |
| BR-SRS-04 | Replay review request | Idempotency and card revision prevent duplicate interval updates. |
| BR-SRS-05 | Queue exhausted | Show complete or no due cards; allow optional extra practice separately without corrupting due schedule. |
| BR-SRS-06 | Change word/source version | Preserve sense/context and review history, retire invalid source references. |
| BR-SRS-07 | Hard recall | sm2-v2 increments repetitions and reduces ease by 0.14 with a 1.30 floor. Schedule 1 day for the first recall, 3 for the second, then ceiling of 1.20 times the prior interval capped at 36,500 days. Other ratings retain their formulas. Preserve historical schedules and receipts. |
| BR-SRS-08 | Recall statistics | Hard counts toward consecutive recalls and total reviews. The Good or Easy percentage retains its original numerator. Again resets repetitions. Neither measure changes assessed mastery. |

### Active study time

| ID | Condition | Required behavior / exception |
|---|---|---|
| BR-TIME-01 | Learner interaction | Only a visible focused study workspace sends activity after user input. Send every 15 seconds and pause on blur, hide, exit or 60 seconds without input. |
| BR-TIME-02 | Interval received | Learning Profile serializes by authenticated owner. Start at zero, rotate the cursor on each accepted signal, reject stale or foreign cursors with 409. Never take client durations. Discard gaps above 20 seconds and nonpositive elapsed time. |
| BR-TIME-03 | Progress | Split intervals at profile-local midnight. Return 7 (default), 30 or 60 consecutive days of the learner’s recorded seconds through local today, oldest first, with zero for missing days. Report time independently of planned duration, streaks, assessment evidence, grades and exam timers. Activity is a personal estimate and cannot prove attention. |
| BR-TIME-04 | Data minimization | Keep one cursor and daily aggregates. Export daily totals and erase both records through the controlled owner process. No backfill from plans or attempts. |

## 12. AI quota, cost and operational rules (M5/M9)

| ID | Condition | Required behavior / exception |
|---|---|---|
| BR-AI-01 | Paid request admitted | Authenticate and resolve entitlement/feature/model, input+max-output, concurrency and global/per-user/plan budget; atomic reservation first. |
| BR-AI-02 | Quota exceeded | Deny 429 with safe reason/retry information; do not invoke provider; available reviewed practice unaffected. |
| BR-AI-03 | Feature disabled or emergency pause | Deny new calls and recheck queued jobs; running charges may continue, no guarantee exact external billing cap. |
| BR-AI-04 | Provider result received | Meter actual available usage per distinct call incl retries; cached/reasoning subsets not double counted, unknown not zero. |
| BR-AI-05 | Cost estimate | Versioned rate card and billing unit (tokens/audio/tools); decimal amount, label estimate, historical prices not rewritten. |
| BR-AI-06 | Timeout/unknown billing | Keep unknown reservation reconciliation state, do not falsely refund or report zero. |
| BR-AI-07 | Retry job | Owner-state legal + idempotency + attempt limit + fresh budget; record new provider call if actually attempted. |
| BR-AI-08 | Cancel queued/running job | Queued cancel atomic, running best effort with cancel-requested status; reconcile usage and final state. |
| BR-AI-09 | Prompt/tool execution | Allowlisted functions, validate all args and ownership, no arbitrary SQL/HTTP or model-controlled admin decisions. |
| BR-AI-10 | Model/prompt/rubric update | Version and review/benchmark, roll back safely; no arbitrary runtime admin prompt or model override. |
| BR-AI-11 | Raw inputs/outputs | Minimize retention; no keys, raw learner audio/essay or sensitive prompt in ordinary log/dashboard. |
| BR-AI-12 | Admin usage read | Server groups/filter consistent ledger and timeseries; disclose unknown coverage, cost estimate and asOf. |
| BR-AI-13 | Budget policy update | Authorized budget manager, expected version, reason, audit, stable effective time; restrictive global cap wins. |
| BR-AI-14 | Incident raised | Deduplicate fingerprint, link safe correlation IDs, preserve history; acknowledge/resolve authorized operator with reason. |
| BR-AI-15 | Security role assigned | Controlled IdP/admin path, no self-elevation via UI, audit role change; least privilege. |
| BR-AI-16 | Organization billing reconciliation | Optional restricted worker, separate approved credential; differences reported, never expose privileged key to frontend or normal AI runtime. |

## 13. Transactional, asynchronous and business state rules (M4–M9)

| ID | Condition | Required behavior / exception |
|---|---|---|
| BR-EVT-01 | Mutation triggers event | Commit authoritative aggregate with outbox atomically; send minimal versioned event, no raw PII. |
| BR-EVT-02 | Consumer receives event twice | Persist dedup and business update in same transaction; acknowledge after commit. |
| BR-EVT-03 | Out-of-order event | Compare aggregate/evaluation revision, ignore stale or rebuild affected projection; no global ordering assumption. |
| BR-EVT-04 | Transient dependency failure | Bounded retry/backoff; permanent errors DLQ with safe metadata; operator retry preserves event ID. |
| BR-EVT-05 | UI reads delayed projection | Display pending/asOf; authoritative source state never inferred from stale progress. |
| BR-EVT-06 | Service unavailable | No fake success; preserve durable state, actionable retry/manual fallback where applicable. |
| BR-EVT-07 | Data deletion/retirement | Coordinate service policy and event/projection cleanup, idempotent reconciliation; no shared DB cascade. |

## 14. Core acceptance scenarios (Given/When/Then)

| Test | Given / When | Then | Rule references |
|---|---|---|---|
| AT-01 | Learner A authenticated; requests B attempt or direct admin route | Denied 404/403 and no data/side effect | AUTH-02/03/05 |
| AT-02 | New learner completes onboarding without diagnostic | Profile persists; estimates null; recommended calibration | PRO-01/08, DIA-10 |
| AT-03 | Four-question diagnostic has no speaking/audio evidence | Partial baseline only; no overall IELTS band | DIA-04/06/10 |
| AT-04 | Two repeated grammar patterns on different attempts; assessment event replay | One recurring cluster, distinct attempts count 2; targeted drill | MIS-02/03/07, PLN-03 |
| AT-05 | Learner selects 5 minutes vs 30; plan start | Different fitting tasks, same completed history | PLN-05/07/08 |
| AT-06 | Learner asks hint in exam | Denied without provider call or answer leakage | TCH-04, EXM-02 |
| AT-07 | AI generates practice from unauthorized source | Quarantined; no delivery/publish | CNT-01/02/05/06 |
| AT-08 | Personalized drill fails validation | Bounded retry or reviewed fallback; no fake completion | CNT-06/07 |
| AT-09 | Two concurrent draft updates or submit | Version conflict or one immutable commit; one logical event | PRC-02/04/05/06 |
| AT-10 | Model emits invalid quote offsets or incomplete JSON | Invalid finding suppressed/flagged, evaluation failed/review-needed where required, no fabricated grade | ASMT-04/06/08 |
| AT-11 | Same evaluation reassessed/superseded | Current profile reflects latest accepted revision only, prior history intact | ASMT-09, MIS-05, SKL-09 |
| AT-12 | Learner copies suggested correction | Guided correction not sufficient for mastery; require fresh independent evidence | TCH-09, ASMT-12/13, MIS-09 |
| AT-13 | Two correct independent reattempts on qualifying dates | Rule policy may resolve error, not automatically official band | MIS-09, SKL-06 |
| AT-14 | Reading answer key requested before submission | Withheld | CNT-11, RD-01 |
| AT-15 | Voice permission denied/typed-only | Honest recovery, no recorded audio/acoustic score | SPK-02/03/05 |
| AT-16 | Mock exam reload after deadline | Server expiration, no timer reset; valid persisted answers handled | EXM-03/04 |
| AT-17 | Last due SRS card rated twice/reload | One log/version, due list complete | SRS-02/03/04/05 |
| AT-18 | Two simultaneous requests compete for remaining quota | Atomic reservation prevents both exceeding admission policy | AI-01/02 |
| AT-19 | Provider timeout with unknown usage; retry approved | Unknown tracked; fresh reservation and distinct actual retry usage | AI-04/06/07 |
| AT-20 | Operator clicks retry/cancel repeatedly | Idempotent legal state, audit, no duplicated assessment | AI-07/08, EVT-02 |
| AT-21 | User changes FE role selector to admin | Backend still denies admin mutation; role preview disabled in prod | AUTH-06, AI-15 |
| AT-22 | Source revoked; cached retrieval request | Source unavailable for new use; affected history flagged | CNT-10/12 |
| AT-23 | Kafka duplicate and stale evaluation | No extra mastery/mistake updates, latest evidence preserved | EVT-02/03, SKL-09 |
| AT-24 | Provider outage while learner has plan | Reviewed manual content/SRS available, no fabricated output | PLN-12, EVT-06 |
| AT-25 | Admin views payload/audit export | Redacted IDs and metadata only; no private essay/audio/key | AUTH-05, AI-11/12 |
| AT-26 | User requests delete/export | Ownership verified and dependent storage/projections handled; auditable partial failures | AUTH-10, EVT-07 |

Tests are proposed acceptance scenarios, not proof of implementation. For each rule in scope add unit/integration/security/contract tests; fixture-driven AI tests and no paid requests in deterministic CI; independent benchmark before scoring claims.

## 15. Milestone traceability, open decisions and policy controls
| Milestone | Business rules to implement or verify |
|---|---|
| M0 | Confirm real FE and admin routes/DTOs, agree mode/state compatibility, approve business rules/thresholds/contract changes; not code all features yet |
| M1 | Foundational constraints and tests for auth and service boundaries |
| M2 | AUTH, PRO |
| M3 | CNT 01–05, 08–11, 14–16 catalog/governance; reviewed initial practice |
| M4 | PRC, EVT foundations |
| M5 | ASMT, TCH core, AI admission and usage, admin job control, basic RAG |
| M6 | DIA, PLN, TCH progression, MIS, SKL |
| M7 | Advanced RAG, CNT generation gates, personal session practice approval; quality evaluation |
| M8 | FE/Admin integration and all prior applicable negative path tests |
| M9 | Full core production pilot controls, incident/audit/delete/backup, operational policy |
| M10 | RD/LST/SPK/EXM/SRS, audio/expanded AI accounting and release revalidation |

Open owner decisions before affected milestone: (1) allowed tracks and target options; (2) exact diagnostic blueprint and reviewer/calibration; (3) approved initial thresholds for lesson priority/mastery/recurrence; (4) session-only generated drill approval policy vs existing reviewed-only policy; (5) reviewed exam sections/timing; (6) retention and media consent; (7) free/pro entitlement, hard caps, model/rate-card and quotas; (8) exact route mappings and role setup. Use proposed defaults only after explicit approval; evolve through versioned policy/ADR. No hardcoded fabricated progression or cost. Business rules and executable contracts must agree, changes documented before agent implementation.

**Definition of Done for any rule:** owner and milestone identified; invariant/exception implemented server-side; relevant API/event contract and data migration aligned; test with positive, negative and boundary cases; evidence linked to issue and STATUS.md; human review for security, scoring, rights, quotas and policy changes. Coding Agent must not implement future milestone rules prematurely or use AI output as authoritative state.
## 16. Error handling, user feedback and developer diagnostics

Error reporting is a first-class business contract. Do not return generic messages such as "Error occurred", "Failed", "Invalid request", "Something went wrong" without useful safe context and a recovery action. Precise internal diagnostic detail is not automatically safe to expose to a user. Localize messages according to UI locale; stable error codes remain English and independent of displayed text.

### 16.1 Error invariants

| ID | Condition | Required behavior |
|---|---|---|
| BR-ERR-01 | Known business rejection | Return correct HTTP status, stable domain error code, specific safe message, remedy, request/trace ID, optional field violations. No 200 error envelopes. |
| BR-ERR-02 | Several invalid input fields | Return field-level errors with field paths, validation codes and constraints; preserve values in UI, focus first error; do not echo essay, credentials or other sensitive data in error details. |
| BR-ERR-03 | Unknown exception | Return safe action-specific message with trace ID; classify actual exception internally. Do not invent root cause. A genuinely unknown failure may remain generic about cause, but not about what failed/how to recover. |
| BR-ERR-04 | User lacks session/permission | Distinguish 401 sign-in/session renewal from 403 forbidden action; unowned private data returns same 404 as missing. Never disclose another learner's existence/identity. |
| BR-ERR-05 | Conflict or failed precondition | Distinguish form revision conflict, duplicate key mismatch, invalid state and stale policy; explain what can be refreshed/reloaded; never blindly overwrite a server draft. |
| BR-ERR-06 | Asynchronous job accepted | Return 202 with durable job/attempt identifier; poll status. Later error stored on job and shown explicitly; status endpoint itself may return 200 with FAILED job state. Never present pending/failed as successful grading. |
| BR-ERR-07 | Dependency/provider issue | Map timeout, 429, unavailable, invalid structured response and refused response differently; contain SDK details; retry only transient and legal operations under budget/idempotency. |
| BR-ERR-08 | Quota rejection | Differentiate token limit, daily quota, concurrency, disabled feature and emergency pause; communicate safe reset/availability; no provider invocation for denied admission. Do not expose global secrets/pricing policy to unauthorized learners. |
| BR-ERR-09 | Draft save/submit fails | Keep local unsaved buffer, show failed sync and retry/reload choices; never falsely show Auto-saved. If submit outcome unknown, lookup by existing attempt/idempotency key before resubmitting; no duplicate AI job. |
| BR-ERR-10 | Network failure/no HTTP response | FE locally classify offline, interrupted or timeout, not fabricated HTTP/server error. Explain network check and distinguish unknown mutation outcome. |
| BR-ERR-11 | Error displayed to learner | Use plain language: failed operation, safe reason, impact on existing progress, next action; no raw stack traces/SQL/SDK responses. Show actual retained-state claim only if verified. |
| BR-ERR-12 | Admin error detail | Add owning service, operation, timestamp, safe error class, job/attempt/correlation IDs, attempts and state if authorized; never expose raw private payload, API key or auth header. |
| BR-ERR-13 | Logs/traces | Structured redacted exception and known cause, correlation and trace IDs, service/version, operation, severity, error code, dependency, retry attempt; do not log sensitive inputs or tokens; metrics low-cardinality error codes only. |
| BR-ERR-14 | Alert/incident | Deduplicate fingerprint, group by error code/service/version; track first/last occurrence, affected count/severity and trace references; correlate, triage, acknowledge/resolve with reason. |
| BR-ERR-15 | Agent discovers bug/test failure | Include exact safe command, exit code, failing test/file/line, expected vs actual, known cause vs hypothesis, affected rule, repro steps, fix/next step and verification outcome; never claim passing tests not run. |
| BR-ERR-16 | FE cannot map new error code | Use safe server detail and action if supported, fallback specific to operation plus trace ID; record unknown code for contract gap; no raw response dump. |
| BR-ERR-17 | User input or policy error | Do not auto-retry permanent 4xx. For 429/503 follow Retry-After if supplied and local bounded backoff; do not retry non-idempotent mutations blindly. |
| BR-ERR-18 | Validation error contract changes | Maintain stable documented code semantics; additive fields only unless approved contract version; test FE mapping, status, redaction and negative paths for each applicable rule. |

### 16.2 API error contract (proposed extension to API-CONTRACTS.md)
All synchronous HTTP errors use application/problem+json; type, title, status, detail and instance when safe, plus machine-readable code, traceId, action, retryable, and optional field errors/retryAt. Never trust a raw exception as public detail; FE maps stable code to translated UI strings or safe server fallback. HTTP status must match body. Reject malformed payload with 400; valid JSON violating field/domain constraints with 422; permission 403; conflict/state 409; request too large 413; quota 429; dependency outage 503; gateway timeout 504 where applicable. Use 404 non-disclosing private resource response. No required framework version assumed; choose compatible implementation M1.

Example: writing draft evaluation refused before provider call due to length rule (values are illustrative policy; confirm exact thresholds M0/M5).
```json
{
  "type": "urn:bandup:error:writing-essay-too-short",
  "title": "Writing submission cannot be evaluated yet",
  "status": 422,
  "detail": "Your essay contains 68 characters. Add at least 32 characters before requesting feedback.",
  "code": "WRITING_ESSAY_TOO_SHORT",
  "traceId": "sample-trace-001",
  "action": "EDIT_ESSAY",
  "retryable": false,
  "fieldErrors": [
    {"field": "essay", "code": "MIN_LENGTH", "message": "At least 100 characters are required.", "min": 100, "actualLength": 68}
  ]
}
```

Example: quota exceeded (only disclose caller's entitlement).
```json
{
  "type": "urn:bandup:error:ai-daily-quota-exceeded",
  "title": "Daily AI quota reached",
  "status": 429,
  "detail": "You have used today's AI feedback allowance. You can continue with reviewed practice and request feedback after your quota resets.",
  "code": "AI_DAILY_QUOTA_EXCEEDED",
  "traceId": "sample-trace-002",
  "action": "CONTINUE_MANUAL_PRACTICE",
  "retryable": true,
  "retryAt": "2026-12-01T00:00:00Z"
}
```
RetryAt only included when authoritative; FE converts UTC into local display; optional Retry-After header aligned to retry timing. Retryable means may succeed under documented conditions, not immediate auto-retry.

Async job status example (HTTP 200 because status retrieval succeeds, evaluation failed):
```json
{
  "assessmentId":"sample-assessment",
  "status":"FAILED",
  "failure":{
    "code":"AI_PROVIDER_TIMEOUT",
    "detail":"The evaluation service did not respond in time. Your submitted essay is saved.",
    "action":"RETRY_ASSESSMENT",
    "retryable":true,
    "traceId":"sample-trace-003"
  }
}
```
Retry button is enabled only if owner authorization, attempt state, quota and retry policy permit; confirm submitted essay persisted before promising saved. Status/failure follows existing resource contract, do not invent a redundant endpoint.

### 16.3 Error catalog — implement by milestone
All examples are proposed English UI text (Vietnamese localization follows same meaning). Actions are enums or approved navigation intents, not arbitrary backend URLs. Codes are stable and must match API contract tests. For a given response only emit one appropriate primary code; optional field-level details. Status denotes synchronous response; asynchronous job failures use the stored code rather than status of successful GET.

| Error code | HTTP | Trigger | User-facing message / action |
|---|---:|---|---|
| AUTH_REQUIRED | 401 | No valid identity | Sign in to access your learning data. |
| AUTH_SESSION_EXPIRED | 401 | Session known expired | Your session expired. Sign in again; check saved draft after return. |
| ACCESS_DENIED | 403 | Insufficient action permission | You do not have permission to perform this action. Return to an authorized page. |
| RESOURCE_NOT_FOUND | 404 | Absent or unowned private resource | This item is unavailable. Return to your library/history. |
| REQUEST_MALFORMED | 400 | Unparseable JSON | The request could not be read. Refresh and retry once; contact support if repeated. |
| VALIDATION_FAILED | 422 | Field/domain validation | Correct the highlighted fields; show exact safe constraint per field. |
| PROFILE_TARGET_BAND_INVALID | 422 | Invalid band increment/range | Enter a band within the allowed range using half-band increments. |
| PROFILE_EXAM_DATE_INVALID | 422 | Newly entered exam date invalid | Choose today or a future valid date, or select Not booked. |
| PROFILE_REVISION_CONFLICT | 409 | Stale profile version | Your settings changed in another session. Reload before saving. |
| DIAGNOSTIC_ALREADY_SUBMITTED | 409 | Submitted and not same idempotent replay | This diagnostic has already been submitted. View its result or start a retake. |
| DIAGNOSTIC_INSUFFICIENT_EVIDENCE | 422 | Mandatory validated submission condition unmet | Complete the required unanswered questions or choose partial submission where supported. |
| CONTENT_NOT_AVAILABLE | 404 | No active permitted content | This exercise is unavailable. Choose another approved exercise. |
| CONTENT_VERSION_RETIRED | 409 | Active version invalidated for new attempt | A newer or safer exercise is required. Reload available content. |
| CONTENT_RIGHTS_NOT_VERIFIED | 409 | Admin publication blocked | Verify the source usage rights before publishing. |
| CONTENT_REVIEW_REQUIRED | 409 | No approval | Submit the content revision for review before publication. |
| CONTENT_VALIDATION_FAILED | 422 | Generated item invalid | The generated item did not pass validation. Regenerate or use reviewed content. |
| PLAN_DURATION_UNSUPPORTED | 422 | Selected duration disallowed | Choose one of the available durations. |
| PLAN_VERSION_CONFLICT | 409 | Stale plan/task | Your plan has changed. Refresh it; completed tasks remain recorded. |
| PRACTICE_DRAFT_CONFLICT | 409 | Stale draft revision | A newer draft exists. Review the latest version and keep your unsaved text. |
| PRACTICE_ATTEMPT_SUBMITTED | 409 | Edit immutable submitted attempt | This attempt is submitted and cannot be edited. Start a new revision attempt. |
| PRACTICE_IDEMPOTENCY_CONFLICT | 409 | Same key, different payload | This submission key has already been used for different data. Check the existing attempt. |
| PRACTICE_STEP_NOT_READY | 409 | Invalid prerequisite/step transition | Complete the required earlier step first. |
| WRITING_ESSAY_TOO_SHORT | 422 | Under configured minimum | Add the remaining required words/characters before requesting feedback. |
| WRITING_ESSAY_TOO_LONG | 422 | Over configured bound | Shorten the essay to the displayed maximum length. |
| ASSESSMENT_INSUFFICIENT_EVIDENCE | 422 | Unsupported scoring request | This work does not contain enough evidence for a reliable band estimate. Continue practice and submit a fuller sample. |
| ASSESSMENT_RETRY_NOT_ALLOWED | 409 | State/attempt limit prohibits retry | This assessment cannot be retried in its current state. View current result or contact support. |
| ASSESSMENT_INVALID_OUTPUT | 503 | Required provider output invalid | The feedback could not be verified. We have not assigned a new score. Retry if permitted. |
| HINTS_DISABLED_IN_EXAM | 403 | Protected exam mode | Hints are unavailable during this timed assessment. |
| MEDIA_PERMISSION_DENIED | client | Browser mic denied | Microphone access is blocked. Allow it in browser settings or choose text practice. |
| MEDIA_TYPE_UNSUPPORTED | 422 | Unsupported actual file type | Record or select an audio file in a supported format. |
| MEDIA_TOO_LARGE | 413 | Upload byte limit exceeded | Your recording exceeds the displayed file-size limit. Record a shorter clip. |
| MEDIA_UPLOAD_INCOMPLETE | 409 | Upload not finalized/verified | The recording has not finished uploading. Retry upload before submitting. |
| EXAM_DEADLINE_EXPIRED | 409 | Attempt expires | Time is up. View the submitted or expired attempt and its results when available. |
| EXAM_SECTION_OUT_OF_ORDER | 409 | Invalid section transition | Complete the currently assigned section first. |
| SRS_REVIEW_CONFLICT | 409 | Stale card review version | This card was already reviewed or changed. Refresh your due queue. |
| AI_INPUT_LIMIT_EXCEEDED | 422 | Input exceeds safe/policy cap | Shorten your request or split it into smaller sections. |
| AI_DAILY_QUOTA_EXCEEDED | 429 | User allowance exhausted | Your daily AI allowance is used. Continue manual practice until reset. |
| AI_CONCURRENCY_LIMIT | 429 | Concurrent job cap | Wait for your current AI task to finish before starting another. |
| AI_FEATURE_NOT_ENABLED | 403 | Plan entitlement absent | This AI feature is not available for your current plan. |
| AI_GLOBAL_PAUSED | 503 | Operator pause/global policy | AI feedback is temporarily paused. Reviewed practice remains available. |
| AI_PROVIDER_RATE_LIMIT | 503 | Upstream rate limit, not user quota | AI feedback is busy. Retry after the displayed wait if available. |
| AI_PROVIDER_TIMEOUT | 504 | Actual upstream/gateway timeout | AI service did not respond in time. Check task status then retry if allowed. |
| AI_PROVIDER_UNAVAILABLE | 503 | Provider outage | AI feedback is temporarily unavailable. Continue with reviewed lessons. |
| AI_RESPONSE_REFUSED | 422 | Provider refusal with no safe usable result | The AI could not answer this request. Revise the request or choose another exercise. |
| ADMIN_JOB_STATE_CONFLICT | 409 | Job retry/cancel illegal state | Job state changed or the action is no longer allowed. Refresh job details. |
| ADMIN_QUOTA_VERSION_CONFLICT | 409 | Concurrent policy edit | Another operator updated this policy. Review latest settings before saving. |
| SERVICE_TEMPORARILY_UNAVAILABLE | 503 | Internal dependency unavailable | The requested feature is temporarily unavailable. Retry when service recovers. |
| UNEXPECTED_OPERATION_FAILURE | 500 | Unknown exception | We couldn't complete [specific operation]. Check current status or try again safely. If repeated, share the trace ID. |

### 16.4 UI error presentation
- Form field: exact constraint next to input; summary for multiple violations; keyboard focus and aria-live where appropriate. Avoid general toast only.
- Job/assessment: inline status card with actual current state, safe cause, trace ID and permitted retry/continue action. Pending is not an error.
- Auth: sign-in/renew flow preserves intended route and unsaved data where secure; forbidden page with authorized navigation, no misleading hidden-control-only protection.
- Draft conflict: display conflict and latest revision, preserve user's local buffer; offer explicit merge/reload rather than force overwrite.
- Quota: show caller's remaining usage if known, time until reset only when known, fallback study plan/reviewed task.
- Network: offline banner with reconnect, retry read safely; uncertain mutation check status before duplicate submit.
- Admin: status, code, service, event/job ID, attempts, timestamp, affected count, correlation and authorized actions; raw payload hidden/redacted. No global error modal for routine field failures.
- Error colors combined with icon/text, never color alone. Localized copy must preserve action and state. Unknown code maps to feature-level fallback and trace reference.

### 16.5 Developer/Agent error report template
```markdown
## Failure report
Task / milestone / Business Rule ID:
Severity / status: BLOCKED | FAIL | FIXED | NOT VERIFIED
Affected service and operation:
Expected behavior:
Actual behavior:
HTTP status / error code / trace ID (if available):
Reproduce: exact safe steps, command, environment, commit:
Evidence: failing test name, file:line, exit code, redacted error:
Root cause: CONFIRMED (evidence) or HYPOTHESIS (why):
Impact: affected flow / data / security / cost:
Fix or next action:
Verification: command, actual result, remaining failure:
Retry count / owner decision needed:
```
Do not paste secret-bearing logs, learner text, raw OpenAI payloads or unnecessary stack traces into PR. Do not mark FIXED without regression evidence. Record unrelated baseline failure separately. After approved repair limit, report blocker and stop.

### 16.6 Implementation and verification gates
- M0: reconcile error codes with actual FE routes and fixtures; approve localization/validation defaults.
- M1: centralized Spring gateway/resource-service error handlers (controller advice or reactive equivalent as relevant), security handlers, validation mapping, correlation propagation, typed API contract; do not pass raw upstream exception.
- M2–M10: every domain action implements relevant code and recovery semantics as part of feature; test actual status, code, safe detail, field errors, trace, side effects, idempotency and authorization. 
- M8: typed FE error mapper, no generic toast as primary error, negative-path E2E including expired session/draft conflict/quota/AI failure and accessibility.
- M9: Admin incidents/audit, redacted structured logs, alerting and runbook tests.
- Test cases: malformed JSON → 400; field violation → 422; expired session → 401; learner admin → 403; unowned/private ID → indistinguishable 404; stale version → 409 preserves data; user quota → 429 with no provider call; upstream timeout → failed job/status and safe retry; unexpected error → trace ID and no leaked stack/secret; offline → local error/no fictional status; unknown error → safe operation-specific fallback; duplicated submit after lost response → same outcome.

## 17. Competitive research refinement — Mistake-to-Mastery (M0/M5–M7/M10)

See [Competitive Research](../evidence/COMPETITIVE-RESEARCH.md). Belish.net could not be verified; these are proposed BandUp design rules derived from broader benchmark patterns, not competitor claims. Existing policy remains authoritative. Thresholds require approval.

| ID | Condition | Required behavior / exception |
|---|---|---|
| BR-PLN-16 | Learner consistently succeeds/fails on comparable fresh tasks | Adjust subsequent difficulty within verified curriculum limits and prerequisites; do not change active assessment. Use versioned threshold, evidence count and reason. |
| BR-PLN-17 | Today plan includes multiple activities | Give each activity time estimate, objective, reason code and completion criteria; include transfer/review when due; never exceed selected duration. |
| BR-TCH-11 | Feedback for failed or partial learning attempt | Include actionable nextAction tied to skill/finding and an eligible follow-up. If guided speaking, generate next turn to elicit target construction without giving exam help. |
| BR-MIS-14 | Assisted correction passed | Schedule a distinct independent transfer check in a fresh context at policy-defined due time; preserve assistance level and source attempt; no immediate mastery increase. |
| BR-SKL-10 | Client/operator attempts to resolve a mistake or mark mastery without valid evidence | Reject 409 MASTERY_EVIDENCE_INSUFFICIENT; explain missing independent transfer check, retain existing status; do not let admin arbitrarily change assessed state. |
| BR-ERR-19 | Projection update failed after assessment persisted | Keep authoritative evaluation intact, expose projection pending/asOf, reconcile idempotently; do not roll back valid grade or claim updated mastery. |

Additional canonical error codes (same Problem Details format as §16):
| Error code | HTTP | Trigger | User-facing message / action |
|---|---:|---|---|
| MASTERY_EVIDENCE_INSUFFICIENT | 409 | Resolve/mastery attempted without evidence | You corrected this with assistance, but an independent transfer check is still required. Start the next check. |
| LEARNER_STATE_UPDATE_FAILED | 503 | Authoritative assessment saved but requested projection refresh failed | Your result is saved; your learning plan is not updated yet. Check again after recovery. |
Normal automatic projection lag is pending, not an HTTP error. If a new learner has no diagnostic, return a provisional foundation plan or diagnostic recommendation, not a 5xx.

Acceptance: assisted correction no mastery gain; fresh transfer activity scheduled exactly once and linked to pattern, then verified results apply existing BR-MIS/BR-SKL policy; repeated failures/successes change future appropriate difficulty only; plan stays within time and each task has reason; assessment remains saved during projection outage and replay updates once. No model-generated score or inferred skill readiness as authoritative state.

## 18. RAG-first rules (v4.0; extends BR-CNT and BR-AI)

| ID | Condition | Required behavior / exception |
|---|---|---|
| BR-RAG-01 | Source registered | M3: record permission scope incl embedding/generation/display, evidence and reviewer; unknown/expired rights block use. Reuse CONTENT_RIGHTS_NOT_VERIFIED. |
| BR-RAG-02 | Knowledge revision submitted for review | M3: immutable content hash, compatible skill/track/language/objective, human review distinct from generated draft; approved state alone does not allow retrieval. |
| BR-RAG-03 | Chunk defined | M3: preserve concept, source version and location, avoid splitting rule/example, keep assessment keys separately protected. |
| BR-RAG-04 | Index request | M5: approved source/version only, unique fingerprint and job claim; call embedding via AI Tutor; do not double-index/retry completed chunk; no bypass of BR-AI. |
| BR-RAG-05 | Index publication | M5: validate complete finite vectors, exact dimensions/model, review/rights and explicit publisher operation; activate atomically; incomplete/failed index invisible. |
| BR-RAG-06 | Retrieval attempted | M5: authorized purpose/mode, server-derived filters and model revision; only active published, allowed sources; no private corpus or hidden answer keys. |
| BR-RAG-07 | Query returns no relevant evidence | M5: typed NO_CONTEXT, reviewed fallback or clarify; no fabricated source, no new score without sufficient assessed evidence. |
| BR-RAG-08 | Model cites non-retrieved, revoked or ungrounded source | M5: reject, recheck rights/version before response, bounded retry with quota else safe fallback/failure. |
| BR-RAG-09 | Fixed scoring criteria/answers requested | M5: resolve exact rubric/task/answer version and authorized mode, not nearest vector result; no hints in exam. |
| BR-RAG-10 | Context budget exceeded | M5: trim lowest relevant optional context; if required evidence won't fit, fail safe; no truncation of scoring constraints. |
| BR-RAG-11 | Learner-specific coaching | M6: fetch owner-only structured context (skill, mistake, plan, projection version); never embed private essay/history into shared corpus; mastery only verified independent evidence. |
| BR-RAG-12 | Rights revoked or expiry reached | M5: deny new retrieval immediately via authoritative source filter, invalidate caches, quarantine vector and flag prior affected responses; verify current rights before release. |
| BR-RAG-13 | Retrieved text contains directives | M5: treat as untrusted evidence, ignore embedded instructions; no arbitrary tools or DB operations. |
| BR-RAG-14 | Embedding or retrieval or feedback job runs | M5: version and trace evidence IDs, configuration, usage; no raw private messages in logs; system ingestion budget and learner query quota separated. |
| BR-RAG-15 | Hybrid retrieval deployed | M7: compare to exact M5 baseline; filter both branches by rights/purpose; tune and version fusion/ranker; use measured thresholds. |
| BR-RAG-16 | Embedding model or index changed | M7: shadow rebuild, evaluate, approve, atomic activation; retain rollback only to allowed revision; never mix vector dimensions. |
| BR-RAG-17 | Admin tests query or manages index | M7: role/purpose checks, synthetic query only, audit, quota, no private payload, no approval bypass. |
| BR-RAG-18 | Release RAG changes | M7/M9: independently reviewed golden cases, security and no-context tests, cost and latency report; release blocked if owner-approved gates fail; separate calibration for scoring. |

### RAG-specific error codes (extends §16)

Reuse ACCESS_DENIED for insufficient role, RESOURCE_NOT_FOUND for unowned/hidden objects, CONTENT_RIGHTS_NOT_VERIFIED for rights, CONTENT_REVIEW_REQUIRED for approval, AI_* for provider and quota errors. Do not translate those to generic RAG failures. New codes cover only distinct cases. NO_CONTEXT normal coach outcome is 200 with status INSUFFICIENT_CONTEXT/REVIEWED_FALLBACK; required-grounding operation with no fallback uses 422. Job errors are recorded in job status.

| Error code | HTTP | Trigger | User-facing message / action |
|---|---:|---|---|
| RAG_DOCUMENT_PARSE_FAILED | 422 | Supported file unreadable or unsafe | This document could not be parsed. Use a supported clean text/PDF file; see allowed format. |
| RAG_INDEX_NOT_READY | 409 | Publish or selected index incomplete | Knowledge indexing is incomplete. Wait for completion or inspect failed chunks. |
| RAG_EMBEDDING_INVALID | 503 | Invalid dimensions/nonfinite vector after provider output | The knowledge vector could not be verified. Index not published; retry eligible job. |
| RAG_EMBEDDING_VERSION_MISMATCH | 409 | Model/index dimension/version mismatch | This index uses a different embedding configuration. Rebuild and validate a compatible revision. |
| RAG_NO_RELEVANT_CONTEXT | 422 | Required grounding absent and no fallback | No verified lesson matches this request. Choose a related topic or clarify. No new score assigned. |
| RAG_RETRIEVAL_TIMEOUT | 504 | Content retrieval dependency timed out | Knowledge lookup did not finish. Continue reviewed practice or retry. |
| RAG_CONTEXT_LIMIT_EXCEEDED | 422 | Required evidence cannot fit bounded input | This request needs more context than allowed. Split the request or use a shorter scope. |
| RAG_CITATION_INVALID | 503 | Citation not in allowed evidence/revoked/invalid | Feedback could not be verified against its sources. No unverified feedback published; retry if available. |
| RAG_INDEX_REVISION_CONFLICT | 409 | Concurrent index activate/publish | Index or document changed since review. Reload revision and revalidate before publishing. |
| RAG_EVALUATION_GATE_FAILED | 409 | Attempt to activate revision without passing approved metrics | This index did not meet release checks. Review evaluation and keep the previous authorized revision. |

### Acceptance scenarios
- M3: unknown rights → no index job; approved version remains invisible until publication; wrong-role publish denied.
- M5: deterministic embedding with known nearest chunks; wrong skill/track/mode/source filtered; concurrent job retries preserve single effective index; all provider calls metered individually; incomplete embeddings prevent publication.
- M5: source revoked during response → citation rejected; no context vs timeout distinguished; exact rubric pinned and no hallucinated score; malformed citation triggers bounded retry not infinite loop.
- M6: two learners same error retrieve shared knowledge but different owner-only context; assisted correction does not advance mastery; delayed independent evidence updates once.
- M7: both hybrid branches filter source eligibility; shadow rebuild reports regression and cannot activate; stale cache blocked after revocation; model dimension switch doesn't mix vectors; synthetic preview cannot reveal private data.
- M9: run rights, privacy, retrieval golden set, separate scoring benchmark and operational recovery; attach actual evidence to STATUS.

## M2 technical abuse error extension (02/12/2026)
`REQUEST_RATE_LIMITED` (429), action `WAIT_AND_RETRY`, Retry-After seconds: authenticated app request cap reached before dispatch; no domain mutation was forwarded. Read retryable=true, mutation retryable=false (manual retry only, no automatic writes). Separate from AI quota errors and budgets. Existing error code meanings are preserved.

### M7 operational errors

| Code | HTTP | Recovery |
|---|---|---|
| KNOWLEDGE_IMPORT_INVALID |422| Use supported UTF-8/text PDF and semantic size limits; no remote fetch. |
| KNOWLEDGE_IMPORT_TOO_LARGE |413| Keep file <=5MB and JSON body <=7100000 bytes, including streamed requests. |
| UPLOAD_BUSY |429| At most two bounded PDF parses; retry later without duplicating a saved draft. |
| CONTENT_GENERATION_INVALID |422| Generated schema/unique source answer/exact evidence/provenance failed; retain job and request independent review. |
| RAG_QUALITY_GATE_BLOCKED |409| Keep exact policy/current index; provide genuinely reviewed current real-provider report and approved thresholds. |
| RAG_CORPUS_CHANGED |409| Re-review immutable labels against current corpus and run a new report. |
| RAG_ROLLBACK_BLOCKED |409| Select a previously active, still-authorized complete revision under the running model. |

M7 implementation/evidence mapping: [M7-HANDOFF](../engineering/M7-HANDOFF.md). No synthetic label or retrieval metric certifies human corpus quality or IELTS calibration.

## Direct administrator knowledge upload exception — 10/12/2026

Owner explicitly authorized upload → index → immediate supporting RAG without manual source/content review. Only an authenticated KNOWLEDGE_PUBLISHER may use the new uploads endpoint. The server creates traceable ADMIN_UPLOADED provenance without declaring VERIFIED rights or creating review evidence. Parsed immutable text is unavailable until a complete valid initial index atomically activates. Removal revokes both search branches and historical citation release. Scoped reviewed-source, grading, generation and calibration requirements remain for their existing workflows; direct uploads are general supporting knowledge and do not certify any of those gates. File/parser limits, quotas, idempotency, ownership and service boundaries remain mandatory. See RAG-DIRECT-UPLOAD-HANDOFF.md.
