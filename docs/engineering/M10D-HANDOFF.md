# M10d · Timed Listening and Reading

16 December 2026 · Review on paired m10d-exam branches, based on BE 6f6ce2e and FE e184454. See BR-EXM-01 through BR-EXM-08.

## Scope and integrity

An independently reviewed blueprint pairs one published Listening version with one published Reading version from the same track. The reviewer must differ from both authors. The publisher can publish or retire the pair. Content V12 stores references, review evidence and state. Publication and learner availability recheck active versions, source rights and display permission. No default exam or review is seeded. Retirement removes new starts. Existing snapshots keep their version, with content access checked on resume and autosave.

Practice V7 owns the simulation, ordered immutable snapshots and revisioned answers. Start checks both versions and skill prerequisites before starting one database clock for the sum of the two durations. One active exam per owner. Mode EXAM and policy timed-choice-v1 describe the simulation. Its internal practice session uses INDEPENDENT for the existing assessment pipeline and rejects ordinary attempt creation. Only the current section is returned. The room omits coaching, hints, transcript and graded answers. This is practice on the reviewed bank. It does not prevent reuse of familiar material or external help in another tab.

Use a fresh UUID Idempotency-Key for each POST and reuse it for retries. PATCH replaces the current zero-based answer map with expectedRevision. An empty map skips the section. A stale tab must reload. Submission locks a section permanently. Deadline checks run under a simulation lock and again on the write. GET can finalize expiry. A scheduled scan locks batches of up to 20 expired simulations every ten seconds. Late writes fail. Only confirmed saves count after disconnection.

Both ordinary attempts, responses, objective answers and outbox events become visible together at finish. Assessment reuses attempt.submitted v4 Listening and v3 Reading with exact-choice-v1. Profile receives existing independent evidence. The learner can reopen the latest 50 simulations, including expired ones. The UI aggregates correct answers only after both assessments complete. Missing questions count as skipped. Results show the date and missing skills. No calibrated band, cross-exam comparison, four-skill mock or readiness claim is supported.

## Verification and rollout

- JDK 21, ./mvnw -o -B -fae -pl services/content-service,services/assessment-service,services/practice-service,services/learning-profile-service test passed 45 Content, 12 Assessment, 32 Practice and 33 Profile tests. Coverage includes review gates, isolation, ordering, revision conflict, replay, expiry and outbox counts.
- scripts/browser npm run contracts validated OpenAPI with 25 warnings. See content-v1 and practice-v1. No new topic or service.
- Paired FE tests use synthetic HTTP and WAV fixtures. Before release, verify actual licensed material, independent review, permissions, gateway, broker delivery, grading and profile projection together. The M10c short WAV storage limitations still apply.
- Back up both databases. Apply forward migrations via their owning services before enabling FE. For rollback stop new starts and drain active exams and outbox before reverting to a compatible application. Retain both migrations and ensure privacy processing still covers exam rows. No owner stack launch, provider call, merge or deployment in this handoff.
