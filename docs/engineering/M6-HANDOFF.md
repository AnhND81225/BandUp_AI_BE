# M6 — adaptive-v1 engineering handoff

Owner scope: M6 only, on new m6-adaptive branches from merged M5 mains. Issue [#9](https://github.com/AnhND81225/BandUp_AI_BE/issues/9). Owner approved the experimental policy04/12/2026. Stop before merge, deployment or M7. Verification and PR status are finalized in verification-m6.json and STATUS; no real API key or paid call is required for these checks.

## Prior milestone PR check

| Milestone | BE PR / merge on main | FE PR / merge on main |
|---|---|---|
| M1 | #4 / e7ab6a9961e670109a63ecb2e1a379d913d4f5ff | #4 / 26c0b5f2dc7c3a26f4bc01207b2ad9da7ec063d4 |
| M2 | #5 / 634ff410a32957baf4564458c3ef7b770e7de5a3 | #5 / 9c668f64c30e86c8e047204e7e36d1911149ad27 |
| M3 | #6 / 878b2aa3eedfd8acb689f4843f719e36204329d7 | #6 / d91d7722542bcaf312074c60fd5d344afad33f93 |
| M4 | #7 / f083a64b306790bdd1ea892332be87af824564d1 | #7 / 9854675b4d5a1f42555c786a17ac555eb73ae377 |
| M5 | #8 / 250acf64ede72a1668fc28946acb248e879f866c | #8 / 83c95519e1ed8b97205ea9e5bfb1292330c2ca4d |

Verified with GitHub merged PR records and main history. M0 baseline is integrated through M1; FE also has merged M0 PR3. No previous milestone is rebuilt.

## Implementation and rule evidence

| Rules | Owning implementation | Executable evidence |
|---|---|---|
| DIA01–10, ASMT11 | Content BankController; PracticeController /answers and immutable diagnostic rows; AssessmentWorker native exact-choice grading; DiagnosticView | ContentIntegrationTest.reviewedObjectiveBankNeverLeaksAnswerKeyAndRejectsUnreviewedOrWrongService; PracticeIntegrationTest.diagnosticAnswersAreBlankOwnedVersionedAndSubmittedExactlyOnce; AssessmentIntegrationTest.deterministicBankAssessmentNeedsNoAiAndPreservesUnansweredCoverage; scripts/browser/m6.mjs and scripts/m6-smoke.py |
| MIS01–14, EVT02/03 | ProfileProjection, AssessmentConsumer; durable pending correction receipts and transfer uniqueness | AdaptiveIntegrationTest replay/concurrent/multi-span/supersession/Kafka-outage/failed-grade tests; verifiedAssistedCorrectionSchedulesOneTransferAndNeverMastery; correctionBeforeAssessmentIsRetainedAndReconcilesExactlyOnce |
| SKL01–10 | AdaptiveRules; versioned learning_policy; immutable achievement history; nullable unassessed state and expiry from reviewed blueprint | AdaptiveIntegrationTest assisted/provisional/repeated-prompt, 24h-midnight, fresh spaced successes, different difficulty and stale evidence tests; native browser proves same-day work cannot establish mastery |
| PLN01–16, TCH07–09 | AdaptivePlanner; local-day/duration plans, reason codes, reviewed prerequisites, fresh attempt binding, expectedVersion; durable automatic future READY refresh on profile/projection changes; server-verified completion | AdaptiveIntegrationTest plansFitAllDurationsAndRefreshPreservesStartedCompletedWorkAndTimezone; existingBaselineSelectsTransferRatherThanRepeatingDiagnostic; planCannotCompleteWithoutAcceptedOutcomeAndSkippedTasksDoNotGainMastery; ContentClientTest.directAttemptAdmissionCannotBypassReviewedPrerequisites |
| RAG11, AUTH/ERR19 | AI Tutor job binding + Profile worker verification, exact azp/scopes; bounded owner context; taxonomy-only shared query; pending/asOf metadata | AdaptiveIntegrationTest owner/job/context tests; AiIntegrationTest ownerContextAddsOnlyTaxonomyToSharedQueryAndStaleContextDegradesExplicitly / mismatchedContextNeverCallsTextProvider; native signed-worker Compose acceptance |

Only reviewed exact-choice evidence on explicitly eligible grammar micro-skills can establish that measurement's mastery. Writing AI findings remain provisional. A recognition quiz cannot resolve uncalibrated productive-writing findings or produce an IELTS band. No-hint independent mode, reported assistance, distinct normalized prompt fingerprints, comparable track/difficulty/policy and dated evidence are enforced separately from completion. A successful targeted objective task requires its covered target items correct; the mastery gate additionally checks the comparable evidence accuracy threshold. These definitions are experimental and require the production curriculum/scoring review before learner rollout.

Planner ordering is deterministic: missing baseline → diagnostic; due repair/transfer; reviewed prerequisite unlock; supported skill gap; coverage. Time fit and stable ID break ties. No unvalidated weighted score formula or M7 generated personal drill. After baseline, assigned practice uses transfer rather than repeat diagnostics; explicit retakes remain possible.

## Contracts, storage and backout

- New executable adaptive-v1.json / m6-internal-v1.json; additive Content/Practice/Assessment/AI public extensions.
- Existing writing event schema/topic v1 unchanged. Objective bank submissions use attempt-submitted-v2.json / bandup.practice.events.v2. Assisted correction proof uses correction-completed-v1.json / bandup.practice.corrections.v1. Profile consumes assessment events plus correction topic; business transaction commits before ACK, stable event replay does not inflate evidence. Transient failure rewinds with bounded backoff; invalid/source-unavailable evidence is quarantined, valid evaluation retained.
- New migrations only: Content V4, Practice V3, Assessment V2, Profile V4. All10 existing migration files are byte-identical to main. Upgrade tests preserve prior preferences, sources/drafts and submitted writing; no existing Docker volume reset or deletion.
- New profile-worker is a confidential Keycloak caller, not a domain service. Explicit grants in realm.json; no implicit learner/admin/realm access. Existing realms require reviewed additive client/role/scope changes; importing a fresh realm does not update an existing realm. Do not delete/reset identity data.
- Service credentials remain runtime-only. PROFILE_SERVICE_CLIENT_SECRET is a new placeholder in .env.example. Existing secret env files/keys are not accessed or edited. The disposable harness generates its own temporary credentials; no paid provider is called. Kafka staging still requires authenticated TLS and reviewed ACLs including new topics/group.
- Backout: stop new admissions/workers, retire new bank publications through the publisher workflow before reverting old Content/FE binaries, restore previous service images and keep all new tables/evidence/offsets/volumes. Do not drop migrations or modify checksums. Repair then replay retained original Assessment/Practice outbox IDs when needed. Never fabricate a passing projection during outage.

## Verification and remaining release gates

Local verification:90 BE tests (0 failures/errors/skips),32 FE tests (22 API +7 Admin +3 legacy), FE lint/build,10 OpenAPI specs valid (19 informational warnings), source Critical0/secrets0 on both repos, npm production audit0, and full isolated Chrome/Keycloak/PG/vector/Kafka acceptance PASS. M6 native checks also run in BE compose-smoke without requiring FE. Final exact-head CI receipts are attached to [BE PR10](https://github.com/AnhND81225/BandUp_AI_BE/pull/10) / [FE PR9](https://github.com/AnhND81225/BandUp_AI_FE/pull/9). Commands/results are in verification-m6.json. Checks include Maven verify with real PG/vector/Kafka, FE lint/build/native tests, strict contracts, isolated Chrome/Keycloak/Compose fake-provider acceptance, source vulnerability/secret scans, npm production audit and exact-head paired PR CI. Do not infer production learning quality from synthetic fixtures.

The disposable bank's answer-key/coverage reviews use independent test identities; these are not expert attestations for production. M3's20 seed candidates and M5's30 retrieval candidates still need real independent review; productive-writing scoring/coverage needs the expert benchmark. All API keys/live tests are deferred to final integration by owner. No staging/production deployment, live AI quality claim, M6 merge or M7 implementation is authorized by this handoff.
