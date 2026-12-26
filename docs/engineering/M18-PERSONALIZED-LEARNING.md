# M18 · Personalized Learning Intelligence

Learning Profile extends the existing dashboard and uses adaptive-v1 thresholds. No migration or new service is required.

## Outcome

A learner opening Learning Journey sees one next action, why it matters and where the evidence came from. Returning after a check or scheduled review refreshes that advice. The four M13 stages and the learner's target remain intact. The target never substitutes for an assessed IELTS score.

## Decision rules

Learning Profile owns the decision. Reuse AdaptivePlanner, JourneyService and VocabularyReviews. Read the authenticated subject, current exam track, local study date and saved plan. Never accept a learner ID from the browser. For the same snapshot return the same result.

1. Resume an active task first. Preserve its attempt and version even across replanning. If access has been withdrawn, show recovery instead of silently opening a replacement.
2. For ready tasks use saved plan order. Keep M13 baseline, due independent transfer, prerequisite, supported gap and coverage priorities. Preserve the time budget, eligibility, freshness, prerequisite, difficulty and fingerprint checks. A due word never displaces an assigned task.
3. Without a runnable task or baseline, offer a diagnostic. Where the bank is unavailable, offer plan setup or an eligible review with an explicit availability message. Never fabricate a task.
4. With a baseline and no runnable task, offer due vocabulary, then guided grammar for an eligible supported pattern, then plan setup or optional studio practice. Recheck display rights when opening review. A count alone cannot authorize text. A completed plan stays complete. When no eligible task fits and a baseline exists, the first uncovered studio in Reading, Listening, Writing and Speaking order can be suggested. Grammar eligibility and source access are checked by Content when opening the lesson.
5. Recompute on explicit plan generation and read again after a saved result. GET requests never create plans, start attempts or advance review dates. Preserve active and completed work on regeneration. New plan rows store the track in internal task metadata. Older tasks lack this marker and rely on existing Practice eligibility checks. Do not auto-replay a failed mutation.

The existing worker selects up to 12 due plans for the current local day, ordered by request time and plan ID. The default fixed delay is 500 ms (`bandup.planner.delay-ms`). After 500 ms of processing it finishes the current plan and yields to other scheduled work. A slow downstream call can extend a run beyond that window. A fresh Content lookup runs outside the write transaction for each plan. The worker rechecks the plan ID and pending flag under the owner lock. A failure defers only the same request for 30 seconds. A subsequent projection can request an immediate refresh. No pool, schema or API change is required.

The Profile MVC servlet initializes at startup. GET `/profile/me` and `/profile/preferences` read existing preferences without a row lock. Concurrent first visits use an insert on conflict followed by a new read. Preference updates retain their row lock and revision checks. GET `/profile/plans/today` uses a read-only repeatable-read snapshot and returns `NOT_GENERATED` without creating preferences for a new learner. The dashboard reads task and word counts together. Separate requests can observe different committed versions, so clients still check task identity and plan version.

Plan creation reads the current track without a write lock for an existing learner and rechecks it under the owner lock after fetching the eligible bank. The same transaction merges the bank's skill definitions in one ordered PostgreSQL statement. It filters unchanged rows before conflict handling and rechecks differences on conflict. Content eligibility is fetched on each request. Reverting the service restores the earlier query path without a migration.

## Evidence and coaching

The relatedPatterns list maps agreement, articles and tense to their corresponding grammar skill. Only matching grammar skills and allowlisted Reading, Listening, Writing and Speaking records on the current track participate. Each entry includes the source skills and a distinct attempt count. Keep skill-specific records and source attempts distinct. Count each independent attempt once per pattern, even if several questions match. Exclude withdrawn, provisional and assisted evidence from recurrence. Retain adaptive-v1 thresholds for recurrence, resolution and mastery. A guided rewrite or GOOD rating changes practice history only. A single matching attempt must never become a repeated error through grouping.

Show the reason locally. Coach may prepare an editable question after an explicit learner action. Reuse the existing owned guided Writing thread and message API only where eligible. Send only on confirmation. Keep admission limits, reviewed retrieval, citation checks and revocation rules. No automatic disclosure of notes, raw answers or cross-skill history. Without an eligible thread or source, retain local guidance and explain availability. Broader Coach access requires separate approval.

## Dashboard contract and failure handling

GET `/api/v1/profile/dashboard?minutes=15` reads a consistent snapshot. The optional minutes parameter accepts 5, 15, 30 or 60 and defaults to 15. Other durations return 422. The [adaptive contract](../../contracts/openapi/adaptive-v1.json) defines nextAction and relatedPatterns. Existing clients may ignore the field. Example for an unassigned vocabulary review follows.

```json
{"nextAction":{"kind":"REVIEW_WORDS","reasonCode":"WORDS_DUE","dueCount":3}}
```

- Use RESUME or START for assigned work. Require planId, taskId and planVersion, plus attemptId for RESUME. Use the existing task reason for START and ACTIVE_TASK for RESUME. Resolve identifiers against the owned plan before navigation.
- Other kind and reason pairs are DIAGNOSTIC / BASELINE_REQUIRED, REVIEW_WORDS / WORDS_DUE, GRAMMAR / SUPPORTED_SKILL_GAP, PLAN / PLAN_REQUIRED and STUDIO / COVERAGE_PRACTICE. Require a positive dueCount for review and an allowlisted skillId for grammar or studio. Never return executable URLs, protected excerpts or answer keys.
- When relatedPatterns is present but nextAction is omitted, refresh the snapshot. Clients can identify a legacy payload by the absence of both fields. Stale projections permit confirmed resume only. Otherwise offer refresh and retain known results without inventing zeroes. On an empty due queue refresh once. On version conflict reread the plan and require a fresh action. Preserve existing session recovery and ownership errors.
- Practice owns attempts, Assessment owns evaluations and Content owns eligibility. Continue consuming existing Kafka projections. No cross-service SQL, new service, scheduler, scoring model or paid request on dashboard load.

## Verification and rollout

Run `python3 scripts/local-check.py --adaptive-e2e` alone with the sibling FE and the same browser setup as `--auth-onboarding`. The disposable stack uses synthetic agreement questions and two Keycloak learners. Playwright checks invalid ranges and duration (422), premature completion (409), draft recovery, active assignment retention on refresh, completion replay, recurring mistakes across independent attempts and a correct answer on fresh content. A second learner must receive 404 for the first learner’s plan, lesson progress and mistake.

The run checks one study day, a real pulse interval, separate planned minutes, the 7/30-day views and no same-day mastery or estimated band. It does not simulate elapsed days or certify grading quality. Desktop and mobile captures are local to `artifacts/adaptive/`.

Test cold start, exhausted bank, active work versus due words, changed time budget, duplicate and revoked evidence, independent transfer, track changes, local midnight, queue depletion and repeated reads. Verify two-user isolation, expired sessions, conflict recovery and unchanged old clients. Reconcile submitted, delivered, evaluated and projected IDs after replay. Run Java verification, OpenAPI checks and paired browser contracts on disposable data.

Exercise a mixed 100 VU Journey, Vocabulary and Grammar workload with the M14 spike profile. Require at least 100 completed workflows, zero failed workflows or unexpected 401s, HTTP failures below 1%, API and per-route p95 below 500 ms and p99 below 1000 ms. Report renewal checks and distinguish asynchronous grading latency. M17 measurements are a reference only.

Release the additive Profile response before the UI. Roll back the UI first and omit the optional field if needed. No data deletion or migration is planned. Human release approval and independent content and calibration gates remain in force.
