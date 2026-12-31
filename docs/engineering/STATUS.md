# BandUp implementation status

## RAG verification

The [RAG benchmark](RAG-BENCHMARK.md) adds independent dataset and result review, filtered exports and job-level timing. The isolated simulated pilot passed. A synthetic 200-row import verifies capacity only. The owner-reported single rag-v1 OpenAI case scored 1.0 on Faithfulness and 0.0 on Citation Accuracy. Its summary cannot identify the failed claim. The rag-v2 simulated pilot reported one exact supported pair and no missing citations. The SDK response tests used a loopback server. The owner subsequently reported a passing rag-v2 OpenAI pilot on one synthetic case. Hybrid returned one exact supported citation with Faithfulness and Citation Accuracy both at 1.0. Four calls cost an estimated USD 0.00044896. An earlier simulation encountered HTTP 503 during document publication. A separate control run timed out during budget login. After narrowing the disposable stack, three fresh simulations passed the same 20 cases each without retries. Hybrid search p95 was 5, 4 and 4 ms respectively. Both retrieval variants processed all 20 inputs. Hybrid had 16 simulated judgments, four no-context cases and four pending reviews. Each ledger recorded 25 simulated calls. A separate 20/20 simulation injected two publication failures. Two read-backs confirmed one committed publication and allowed one same-key retry before commit. The call count remained 25. These numbers verify the workflow only. The owner-reported 20-case live run ended with a generic failure before a result was printed. Its stopping point, charges and scores are unconfirmed. The pilot now emits a redacted failure receipt before cleanup. Independent labels and a live baseline remain outstanding.

The disposable acceptance harness checks one [Coach source](M15-COACH.md) from direct upload through saved citation and revocation. The fixture uses simulated providers and an isolated publisher. No production behavior, API, grants or migration changes. Revert the harness changes to roll back the check.

## Progress Analytics

The paired [adaptive learning check](M18-PERSONALIZED-LEARNING.md) passed locally with `python3 scripts/local-check.py --adaptive-e2e`. It connects a diagnostic and two transfer attempts to Today, Progress and mistake evidence, including isolation between learners. Browser coverage is limited to synthetic same-day practice. The Learning Profile Maven suite passed 64 tests including 50 adaptive integration tests.

The isolated [Reading and Listening check](M16-SKILL-BANK.md) passed locally with `python3 scripts/local-check.py --skills-e2e`. Two independent attempts produced two mistake patterns and the dashboard showed 15 seconds of active study. A second learner could not read either attempt and their assisted Reading result added no independent evidence. The check captured 11 views at two widths with simulated learner data.

Learning Profile supports optional `studyDays` on the [dashboard](M20-GUIDED-LEARNING.md). The service suite covers default and extended windows, validation and owner isolation. Upgrade Learning Profile before the paired UI for comparisons. The UI supports the seven-day response on rollback. No new migration or change to tracking, grading or streaks is required.

## Practice Library

The isolated [Mock Tests check](M10D-HANDOFF.md) passed locally with `python3 scripts/local-check.py --exam-e2e`. A four-section submission scored 3/6 across Listening and Reading. Writing and Speaking remained unscored. Replaying the final command returned the original attempts. Progress recorded one independent attempt per objective skill and Mistake DNA included both skills. A second learner could neither read nor change the exam. In the two-section expiry case, one saved answer survived, a late write returned HTTP 409 with `EXAM_DEADLINE_EXPIRED` and results stayed unchanged. Playwright captured 15 desktop and mobile pairs using synthetic material and a virtual microphone.

The [Speaking and recording check](M10A-HANDOFF.md) passed locally with `python3 scripts/local-check.py --speaking-e2e`. Playwright verified the timer, consent, permission denial, browser recording, private playback after reload, transcript edits, cited feedback, cross-account isolation, deletion and microphone cleanup. The 13 desktop and mobile pairs use a virtual microphone and simulated speech and language providers. Live provider validation remains separate.

The [published bank](M16-SKILL-BANK.md) supports optional title and objective search, exact difficulty and scoped level discovery. The Content Service suite covers validation, track scope and literal matching. Deploy Content before the paired UI and revert the UI first on rollback. No migration or change to grading, ownership or publication is required.

## 19 December 2026 · M20 guided learning

The paired [first-session test](M20-GUIDED-LEARNING.md) passed locally with `python3 scripts/local-check.py --auth-onboarding`. It captured 22 checkpoints at 1280 and 390 px, including skip and resume, a persisted diagnostic answer and verification of lesson completion after a password reset. In a fresh browser context the learner resumed the same Writing Task 2 draft, submitted once and reloaded an accepted guided correction. This checks recovery and persistence without evaluating model quality. The learner received HTTP 403 for Admin permissions and HTTP 401 for the protected profile after session revocation. The run used a disposable mail sink and simulated AI. No API or database migration is required.

[Paired implementation](M20-GUIDED-LEARNING.md) on `m20-guided-learning`. Three setup steps lead to a daily plan. Learning Hub, AI Studio and Knowledge Hub use shorter action labels with optional Vietnamese guidance. The profile service checks the saved setup revision and preserves an existing plan for the same day and duration. Profile migration V12 stores an optional English or Vietnamese preference. Coach and revision prompts use the saved language.

The paired frontend shares a floating header across public, learner and Admin pages. Admin keeps its independent permission check. The header uses existing contracts. Profile and Adaptive contracts 1.8.0 cover Hard, the latest saved rating and seven days of recorded activity. Learning Profile V13 stores one study clock per learner and daily totals. All 63 Learning Profile tests passed, including 49 adaptive tests covering review replay, invalid ratings, calendar boundaries, multiple tabs and account isolation. The privacy suite checked erasure of both study tables. Playwright exercised all four ratings, focus loss, idle time, conflict and offline recovery, daily chart selection and incomplete weeks. The frontend passed 65 unit tests and OpenAPI validation passed with 25 warnings. Synthetic frontend checks covered seven Admin sections at four widths, RAG uploads at six widths, diagnostic drafts and all 18 routes.

Speaking and My Progress presentation checks passed on 18 routes at six widths. Vietnamese Chrome fixtures at 320, 390 and 1440 px verified the four studio links, a saved voice session, the single-line timer and roleplay selection. The English browser suite covered microphone denial, synthetic recording, preview, consent reset and unconfirmed transcript recovery. The voice controls retain the existing consent and session APIs.

Language verification passed Java 21 Maven verify (232 tests), OpenAPI validation (25 warnings), frontend formatting, type checks, 64 tests and a Vite build with environment file loading disabled. Chrome covered a failed language save and retry, unsaved form text across switches, public and admin layouts, Journey and language practice. A targeted isolated run through the M20 two-session check verified account persistence after reload and the same saved Writing draft. This used disposable identities and simulated providers. Live AI response language remains unverified.

Before language persistence, verification on 19 December passed Java 21 Maven verify (231 tests), 28 Python checks, secret boundaries, OpenAPI validation (25 warnings), frontend format, type checks, 63 tests and a Vite build with env loading disabled. Chrome covered 18 routes at six widths and Vietnamese hub actions at 320, 390 and 1440 px. Isolated acceptance passed with frontend, operations and Speaking using temporary ports, a prebuilt frontend, synthetic accounts and simulated providers. It reproduced and then verified the fix for stale assignment selection after starting a diagnostic. No production or pilot claim.

## 19 December 2026 · M19 Diagnostic Studio

[Implementation and verification](M19-CONTENT-DIAGNOSTIC.md) on paired `m19-content-diagnostic` branches. Content reports diagnostic and transfer coverage by track and eligible skill. Authors can build manual drafts or request a private suggestion using eligible RAG evidence. Independent review remains required. Learners can filter checks and compare correct, incorrect and skipped answers. The existing M18 planner consumes assessed evidence. No new service or migration.

Java 21 `./mvnw -B verify` passed 230 tests. The Python suite passed 28 tests. OpenAPI lint passed with 25 warnings. The secret boundary check passed. Frontend format, type and production build checks passed with 52 service, 7 admin and 4 legacy tests. Chrome exercised Journey and 18 routes at six widths. Diagnostic fixtures at 390 and 1440 px checked source eligibility, duplicate choices, retained input after a failed coverage refresh, draft submission, pagination and filtering.

The first diagnostic100 run overlapped other checks. It completed 99 of 100 workflows with one HTTP failure and no unexpected 401s. Aggregate p95 was 361 ms and p99 was 1,042 ms. The four delivery counts agreed at 100 including warm-up, one below the expected 101. Per-route latency gates also failed.

The isolated operations and speaking suite passed using temporary loopback port overrides because the default ports were occupied. Coverage included Kafka recovery, private media, role boundaries, alerts, encrypted backup and restore of six databases and controlled erasure. The browser regression suite also passed on rerun after a teardown hang.

The separate `python3 scripts/local-check.py --k6=diagnostic100` rerun passed unchanged thresholds. All 100 learners completed the workflow and retained their sessions after token expiry. There were 10,994 HTTP requests, zero failures, zero unexpected 401s and no Gateway or Keycloak restarts. The 10,566 measured API calls averaged 15.2 ms with p95 43.0 ms and p99 81.2 ms. Submission to observed assessment projection took 2.17 s at p95 including polling. All 101 distinct IDs including warm-up matched across attempts, delivered events, evaluations and active evidence. The first HTTP failure was not reproduced and its cause remains unknown. These are local synthetic results with simulated providers. They do not establish live AI quality or production capacity.

## 19 December 2026 · M18 Personalized Learning Intelligence

[Implementation and rollout](M18-PERSONALIZED-LEARNING.md) on paired `m18-personalized-learning` branches. Learning Profile recommends one action for the selected duration. The frontend checks plan and attempt identity and keeps independent checks separate from guided practice. No new schema, service or provider access.

Java 21 `./mvnw -B verify` passed 224 tests. The Python suite passed 28 tests. OpenAPI lint passed with 25 warnings. Frontend type, format and build checks passed with 50 service, 7 admin and 4 legacy tests. Chrome exercised Journey at 320, 390, 767, 768, 1024 and 1440 px plus regression checks across 18 routes. A separate Chrome run through disposable Keycloak and Gateway covered the initial diagnostic suggestion, unavailable diagnostic bank, saving and reviewing a personal card and returning to Journey. These checks used synthetic records only.

A temporary mixed k6 scenario used the M14 spike stages with 100 synthetic users and 40 seconds at peak. The single-user cold run exceeded start latency limits. The initial spike incorrectly assumed the recommendation stayed PLAN after grading. The corrected scenario checked the saved plan before and, on a change, after the dashboard read. The baseline run passed with 8,495 requests, 100 completed workflows, 100 sessions verified after TTL and zero HTTP failures. API p95 was 41.4 ms and p99 was 69.3 ms. All 201 submissions across warm-up and both spikes matched delivered, evaluated and projected IDs.

The baseline worker processed three plans per run with a five-second delay. For 100 learners the time from evidence receipt to plan update reached 133.7 seconds at p95 and 138.8 seconds maximum. The queue drained without manual intervention.

The tuned worker processes up to 12 due plans sequentially, yields after a 500 ms work budget and waits 500 ms between runs. Idle polling is ten times as frequent by default. Java 21 `./mvnw -B -pl services/learning-profile-service -am verify` passed 54 tests with none skipped, including failure isolation, superseded requests and local midnight. On a fresh disposable stack the single-user warm-up exceeded the Profile API p95 budget. The warm-up is excluded from the spike metrics.

The first optimized 100-user spike completed 7,802 requests with API p95 of 407.0 ms but missed 12 per-route latency thresholds. Plan refresh p95 was 0.938 seconds and maximum was 0.968 seconds. A repeat with 100 new users on the same warm stack passed all unchanged thresholds over 8,427 requests. Plan refresh p95 was 0.493 seconds and maximum was 0.954 seconds. API p95/p99 remained above baseline at 104.8/277.1 ms. Asynchronous grading p95 was 1.57 seconds. Both spikes completed 100 workflows and 100 post-TTL checks each, with zero HTTP failures, unexpected 401s or pending plans. All 201 attempt IDs including warm-up matched delivery, grading and projection. The bank had no eligible diagnostic content. Separate local stacks and warm-up effects limit comparison. These measurements cover short local spikes only.

The Profile read-path changes passed 55 tests. An intermediate spike without a successful learner warm-up completed 100 workflows but plan creation p95 was 552.7 ms. The temporary smoke runner had used the wrong synthetic username prefix. After correcting the fixture and batching skill synchronization, Java 21 `./mvnw -B -pl services/learning-profile-service -am verify` passed 56 tests with no skips. On a new isolated stack, the single-learner smoke passed with the first Profile read at 199.1 ms and plan creation at 219.2 ms. These are first learner requests after service readiness and synthetic provisioning. They do not measure process startup or a distribution across restarts.

The subsequent 100 VU mixed spike passed all thresholds with 8,375 requests, 100 completed workflows, 100 post-TTL checks and zero HTTP failures or unexpected 401s. API p95/p99 was 93.04/161.89 ms. Profile, dashboard and plan creation p95 were 121.24, 92.48 and 201.49 ms respectively. Plan creation and Profile p95 exceeded the previous warm repeat but improved on the previous first spike. Grading p95 was 1.35 seconds. The 100 plan refreshes took 0.531 seconds at p95 and 0.753 seconds maximum with zero pending. All 101 submission IDs including smoke matched delivery, evaluation and projection. These results use the temporary M18 scenario on synthetic data with 40 seconds at peak.

M17 merged through [BE #54](https://github.com/AnhND81225/BandUp_AI_BE/pull/54) and [FE #70](https://github.com/AnhND81225/BandUp_AI_FE/pull/70). All PR checks passed before merge. The first Compose run recorded one HTTP 503 during the 125-request rate check. The unchanged job passed on retry. The cause remains unconfirmed.

## 18 December 2026 · M17 Vocabulary and Grammar

[Implementation and rollout](M17-LANGUAGE-STUDIO.md) on paired `m17-language-studio` branches. Java 21 verification passed 50 Profile and 48 Content tests. OpenAPI passed with 25 warnings. Frontend TypeScript, formatting, Vite build with envDir disabled, 48 API tests, 7 admin tests and 4 legacy tests passed. Chrome covered 18 routes at six widths, the four guided grammar modes, M16 template round trips and Reading, Listening and Coach regression fixtures.

In isolated Chrome sessions, four skill labels, duplicate handling, reload, separate learner accounts, a scheduled rating and progress totals passed. An edited Admin lesson went through synthetic review and publication. An independent answer was graded correctly and the learner returned to My Progress. No live AI, owner data, production publication or deployment was used.

## 18 December 2026 · M16 Four-skill practice bank

[Author templates](M16-SKILL-BANK.md) on paired `m16-skill-bank` branches. Content Service verification passed 48 tests with isolated PostgreSQL. OpenAPI validation passed with 25 warnings. Frontend TypeScript, 48 API tests, 7 admin tests and the Vite build with envDir disabled passed. Chrome fixtures covered all 20 template submissions, four roleplay selections, Reading and Listening administration and 18 routes at six widths.

An isolated Chrome run verified draft persistence, learner denial and four-section exam access for both tracks with synthetic identities and audio. No live content was published. Rights verification, matching recordings, independent review and separate exam blueprint approval remain operator steps.

## 18 December 2026 · M15 Coach and RAG

The [v6.0 evaluation](../AI-EVALUATION.md) extends the offline matrix with 100 numeric evidence probes. The [Coach check](M15-COACH.md) covers 30 simulated turns and a separate owner-confirmed live workflow. The v5.2 live run stopped at turn 39 with a quote mismatch after 38 completed turns. Coach v5.3 binds evidence IDs to exact excerpts and checks plain rewrites at turn 28. The public citation format is unchanged. The v5.3 browser rehearsal passed 80/80 with 166 settled simulated requests. The earlier PW_SUBMIT at turn 49 did not recur. Comparing response kinds exposed incorrect simulated answers at C04.4 and C09.4. Both now return insufficient evidence and are checked through the UI. The v5.3 live run completed 80 turns with 166 settled requests and eight review flags. Coach v5.4 asks which draft sentence to compare when multiple parallel matches remain and checks unsupported claims of certainty. The v5.4 live check stopped at turn 20 with `PW_RESPONSE_KIND` after 19 turns and 41 settled calls. The v6.0 rerun passed 200/200 offline checks, including the missing bus count on turn 20. Live v6.0 remains unverified. The v5.4 offline run passed 30 browser submissions, 50 backend turns with Playwright replay and 20 controls. All eight targeted synthetic replies matched the review checks. Paid cost was zero. The [v5.4 offline campaign](COACH-REGRESSION-PLAN.md) adds ten five-turn integration threads with frontend replay and 20 controls. Its first topic pass exposed uncited percentages and years and a lost agreement constraint during repeated Vietnamese restatement. The fixes stay in AI Tutor. Model grading and independent review remain separate. Flyway V12 adds Coach v4 example isolation, language selection and verb-only edit limits. The v2 live check verified 18 turns and stopped at reply 19. V3 passed 76 AI Tutor tests and 30 simulated browser turns with 61 settled simulated requests, peer isolation and withdrawal. The paired frontend passed the Coach recovery fixture and 18 routes at six widths. The v3 live run completed all 30 turns with 61 settled requests and a REVIEW verdict. V4 passed 81 AI Tutor tests and the 30-turn Playwright workflow with 61 simulated requests, peer isolation and withdrawal. V4 stopped at reply 7 in the live check. V13 adds the Coach v4.1 bilingual prompt and AI Tutor distinguishes language, structure, edit and citation failures. V4.1 passed 86 AI Tutor tests, 68 Python tests, seven browser helper tests and 30 Playwright turns with 61 simulated requests. The browser verified language recovery at turns 7 and 9, peer isolation and withdrawal. Live v4.1 stopped after 20 confirmed turns. V14 introduces the v4.2 prompt and Coach now checks score requests before text generation. V4.2 passed 93 AI Tutor tests, 69 Python tests, seven browser helper tests and 30 Playwright turns with 58 simulated requests. Turns 21, 23 and 24 skipped text generation. Peer isolation and withdrawal passed. The v4.2 live run stopped at reply 5 after four verified turns. Nine requests succeeded and one had unknown cost and usage. Coach v4.3 separates provider timeouts and interrupted connections from browser wait failures. It preserves unknown reservations for review without automatic replay. V4.3 passed 97 AI Tutor tests, 69 Python tests, eight browser helper tests and the 31-second frontend recovery fixture. All 30 Playwright turns passed with 58 simulated requests, no failed calls and no unknown usage or cost. Peer isolation and withdrawal passed. The saved v4.3 live run finished 30 turns with 58 successful requests (estimated USD 0.01737382) and remained in REVIEW. Offline checks flagged turns 13, 14 and 18. The v4.4 live run completed 30 turns with 58 successful requests (estimated USD 0.01841302) and remains in REVIEW. All eight original v4.4 wording checks matched, but turn 13 incorrectly claimed a destination change could alter agreement with the same subject. Turn 14 correctly contradicted it. Turn 18 distinguished the two examples. The v4.5 offline check flags the saved v4.4 answer and its restatement together. V4.5 passed all 30 Playwright turns with 58 simulated requests, including the bilingual agreement checks at turns 13–14 and the draft comparison at turn 18. V4.5 passed 110 AI Tutor tests, 73 Python tests and 10 browser helper tests. The v4.5 live check stopped at turn 14 with `COACH_AGREEMENT_INCONSISTENT` after 13 completed turns and 29 successful requests (estimated USD 0.01039726). Turn 13 correctly kept agreement unchanged. The rejected Vietnamese reply was not retained, so the evidence cannot distinguish a contradiction from an unsupported paraphrase. Turns 15–30 remain untested on the live provider for v4.5. V4.6 passed all 30 simulated Playwright turns with 58 simulated requests, including a Vietnamese restatement with the reason first at turn 14. The fixture checks exact displayed text and workflow. It does not measure live model accuracy or reproduce the discarded reply. The v4.6 live attempt stopped during `index-and-login` before turn 1. One request had `AI_CALL_OUTCOME_UNKNOWN` with unknown usage and cost. No automatic retry was made. That attempt did not reach turn 14. V4.6.1 passed source indexing, browser login, all 30 Playwright turns and source withdrawal with 58 simulated requests. The v4.6.1 live run completed all 30 turns (27 provider responses and three policy decisions). All 58 OpenAI requests completed with known usage and an estimated USD 0.01921582 total. All eight offline signals matched, including the consistent English and Vietnamese answers at turns 13–14. The runner always marks completed live quality runs as REVIEW pending independent assessment. Verification also passed 128 AI Tutor tests, 57 Content tests, 75 Python tests, 10 browser helper tests, the Admin upload and Coach browser fixtures and 79 frontend regression tests. All 124 AI Tutor tests, 73 Python tests and 10 browser helper tests passed.

[Implementation and operator check](M15-COACH.md) on paired m15-ai-coach branches. Java 21 AI Tutor verify passed 55 tests, including migration compatibility and revoked-source exclusion from provider history. Python discovery passed 28 tests. Secret boundary and whitespace checks passed. The frontend passed TypeScript, formatting, 48 API tests, a Vite build with envDir disabled, Coach browser fixtures and the 18-route Chrome suite at six widths.

The isolated acceptance run used the freshly built images and temporary host ports 28980 and 28981 because default ports were occupied. Simulated Coach citations matched the saved thread and provider mode. Database restart recovery passed. Paid OpenAI access, human quality evaluation, deployment and hosted CI remain unverified.

## 18 December 2026 · M14 Practice connections

[Before and after](M14-PERFORMANCE.md#practice-connection-usage) on a five-connection pool. Practice moved Content calls outside write transactions. Java 21 `./mvnw -B -pl services/practice-service verify` passed all 34 tests including concurrent draft changes during lookup. The isolated spike100 retest passed with 100 completed workflows, 9,411 requests, 84 matching submissions through profile evidence and no unexpected HTTP errors. Peak acquisition time fell from 106.93 to 15.08 ms. The earlier 300-learner result predates this change.

## 18 December 2026 · M14 burst optimization

[Measurements and limits](M14-PERFORMANCE.md) cover two ordered sweeps of 50, 100, 200 and 300 learners and a separate 300-learner follow-up. A confirmed Gateway OOM exit on the shared Docker VM motivated explicit JVM sizing in the performance overlay. The resized sweep passed at 50, missed the exam list latency target at 100, missed latency targets at 200 and completed 273 workflows at 300. After the Gateway pool adjustment, 300/300 completed, 244/244 submissions matched through projection and no HTTP errors were unexpected. The final 300 test still failed latency gates. No production capacity claim.

Local checks passed for Gateway, Learning Profile and Assessment via `./mvnw -B -pl gateway,services/assessment-service,services/learning-profile-service verify` on Java 21 (81 tests), a repeat Gateway verify after the final change (20 tests), three additional worker tests, Python discovery (27 tests), secret boundaries and whitespace checks. No merge or deployment.

## 17 December 2026 · M14 performance engineering

[Runbook and scope](M14-PERFORMANCE.md) on BE `performance-testing` from 236dc43. The local `python3 scripts/local-check.py --k6=smoke` run passed with 483 HTTP requests including warm-up, zero unexpected responses, zero 401s and five of five sessions verified after token expiry. Across 421 measured API requests p95 was 95.37 ms and p99 was 214.23 ms. The separate 38-request warm-up had p95 of 330.41 ms. Two timed submissions reached visible assessment in 5.41 and 6.41 seconds including polling. Eight submitted attempts including four warm-up attempts matched delivered events, completed evaluations and active profile evidence. Grafana provisioning and Prometheus remote write passed. The disposable project was removed.

An earlier cold run exceeded 500 ms at p95 for session creation, exam start and planning. An earlier warm run recorded 1,213 ms at p95 for initial evaluation reads. The final run tracked initial polls and reopened feedback independently at 60.50 and 159.05 ms p95. The slow poll was not consistently reproducible. No runtime latency fix or production capacity claim. All five profiles passed k6 inspect. Only smoke ran with traffic. Hosted CI and larger benchmarks remain unverified. Secret boundary checks and 27 Python tests passed.

## 17 December 2026 · Keycloak form alignment

The native BandUp theme uses the study palette and local brand assets for sign-in, registration and password recovery. `python3 scripts/check-identity-native.py` passed in isolated Keycloak 26.8.2 with Chrome at 320, 390, 767, 768 and 1440 px. The fixture checks horizontal alignment, overflow, primary button colors, password visibility and PKCE sign-in. It captures invalid credentials at 390 px and password recovery at 320 and 1440 px without sending email. No change to authentication policy or realm configuration.

## 17 December 2026 · M13 Adaptive Journey

[Scope and rollback](M13-JOURNEY.md) covers the paired local branches. No release or production data. Existing four stages, service boundaries, calibration and reviewed content gates remain. Replanning considers yesterday's ready versions when a plan is generated. No automatic creation on page load. The Coach suggestions use reviewed lookup and contextual guidance. Saved generated chat still requires guided Writing.

- Java 21 `./mvnw -o -B verify` passed 215 tests after fixing a mock varargs compilation warning. Python unittest discovery passed 21 tests including the operator origin regression. Secret boundary checks passed. Browser package `npm run contracts` passed with 25 warnings.
- Frontend production build with envDir disabled, TypeScript, Prettier and 59 tests passed. Chrome fixtures covered 18 routes at six widths, seven Admin tabs, Journey including a repeated mistake and studio suggestion, Exam, M12, Coach, M10e, Reading, Listening, banks and public pages.
- Disposable local-check with frontend, Speaking and operations used isolated ports and synthetic identities. Browser, token renewal, Kafka and DB recovery passed. The operator drill used a fixed identity port and returned 400. It now uses the isolated harness identity origin. The operations-only rerun with Speaking passed including encrypted backup and restore, observability and controlled erasure. No live providers or calibrated band claims.


## 17 December 2026 · M12 four-skill follow-up

[Connected learning](M12-LEARNING.md) now adds Content V13 and Practice V8. They are forward migrations. The existing two-section flow stays available. Four-skill practice uses a reviewed essay and a different discussion prompt. Speaking and Writing remain unscored. The dashboard shows independent evidence within its review period. Coach can retrieve a reviewed reference for the selected track.

Gateway now shares one authorization within a request and uses a five-second refresh skew. This eliminates redundant same-request authorization at short token lifetimes. The earlier intermittent 401 lacked a trace, so the historical cause is unconfirmed. The isolated acceptance check uses two browser sessions and concurrent profile, dashboard and mistakes requests after actual expiry. No replay on 401.

- Java 21 offline Maven Spotless and tests passed for Gateway 20, Profile 47, Practice 33, Assessment 12 and AI Tutor 54. Two Content upgrade assertions counted the pre-V13 migrations. Updated counts and reran the whole Content module with `./mvnw -o -B -pl services/content-service spotless:check test`. All 47 passed with payload preservation checks intact. Combined total 213. Three architecture tests and contract validation passed with 25 contract warnings.
- FE build with envDir disabled, TypeScript, Prettier and 59 tests passed. Browser fixtures passed for 18 routes at six widths, seven Admin tabs, Journey, Coach, M10e, Reading, Listening, both banks, public pages and Exam. The four-skill browser fixture now locates the essay by accessible textbox name after reload and passed on rerun. It covers saving, restoration, section lock and microphone consent. The Java integration test rejects unrelated media and exercises skipping Speaking. No independently published four-skill owner exam was used.
- The initial isolated stack stopped before login on HTTP 503 while polling a synthetic RAG generation. Further runs exposed a race when choosing a Journey duration, a disappearing form after identity revocation and a catalog timeout. The harness now waits for the plan and activity, checks that disabled accounts lose all protected UI even if a pending read already cleared the form and logs catalog status without identity details.
- The final uninterrupted isolated run of `python3 scripts/local-check.py --frontend --speaking` (temporary copy with remapped ports, isolated Docker image tags, Vite envDir disabled) exited 0. Both catalog reads returned 200. Chrome verified simultaneous profile, dashboard and mistakes reads across two expired-token sessions, Redis/Gateway restart, Admin grant removal, disabled account 401, privacy export and controlled approval, chunk recovery, recording, Kafka interruption, database isolation and outage recovery. Synthetic identities, fake microphone and provider simulators only. No CI, deployment or real-provider acceptance claimed.
- The Gateway module was rechecked after distinguishing temporary OAuth failures and missing introspection data (503, fail closed) from confirmed inactive credentials (401). `./mvnw -o -B -pl gateway spotless:apply spotless:check test` passed. This protects against a false logout on a transient renewal error. An unrelated intermittent production cause cannot be excluded without a trace.

## Earlier M12 local verification before the four-skill follow-up

[Connected learning](M12-LEARNING.md) on paired `m12-complete-learning` branches includes the uncommitted M11h calendar. Existing Gateway and five services, no migration. No paid provider, production data, deployment or release approval.

- Java 21 `./mvnw -o -B -fae spotless:check test` initially failed one Content test because its approved report fixture lacked case outcomes. After fixing that fixture, all 47 Content tests passed. Combined with the other modules, 210 Java tests passed. Three Python architecture checks passed. `npm run contracts --prefix scripts/browser` validated the contracts with 25 warnings.
- FE Vite build with envDir disabled, lint and format checks passed. API, Admin and legacy tests passed (48 + 7 + 4). Chrome with synthetic responses passed Journey, Coach, M10e, Exam, Reading, Listening, both authoring screens, public pages and M12. The final route sweep covered 18 routes at six widths and seven Admin tabs. The M12 test caught an old session overriding scenario selection and passed after the fix.
- Isolated Chrome acceptance uses disposable accounts and simulated providers. The first run stopped at a stale Writing feedback heading. The browser harness now checks the highlighted passage and unavailable band separately, with updated controls for Coach, Journey and the empty studios.

- The isolated `scripts/local-check.py --frontend --speaking` run used unique Compose tags, remapped ports and an envDir-disabled FE build in a temporary checkout. Chrome verified a new dashboard, multi-device Writing, grounded correction, saved Coach, typed and recorded Speaking, diagnostic and transfer, Kafka projection, Knowledge Hub, offline recovery, registration, account isolation and Gateway restart. An earlier attempt returned HTTP 401 on the first M6 mistakes read after a rate-limit pause. It passed unchanged on retry. Cause unresolved.
- That run stopped at an obsolete Admin sign-in selector. After updating it, a scoped isolated operator rerun passed grant checks, knowledge import and mobile Writing draft creation, M12 readiness and review submission. This is combined evidence. There is no single green end-to-end run. Later privacy, disabled-user and chunk recovery checks and remaining post-browser tests were not verified in this run.

Full four-skill mock and human calibration remain open. See the linked specification for limits on the diagnostic, reminder, planner and chat.

## 17 December 2026 · M11h My Progress calendar

[Weekly activity](M11-JOURNEY.md) aligns My Progress with the local seven-day window in Learning Journey. M11g is on main through BE #48 and FE #65. M11h reuses that dashboard contract and changes only documentation on the backend. Frontend checks include lint, formatting, an isolated Vite build with envDir disabled and 59 API, admin and legacy tests. Chrome passed Journey and My Progress checks at six widths, including keyboard day selection and earlier dates. The rounded UI suite passed across 18 routes and seven Admin tabs. Browser fixtures use synthetic data. No live accounts, provider calls or deployment.

## 17 December 2026 · M11g local verification

[Study day details](M11-JOURNEY.md) on paired m11-study-days branches. The Learning Profile suite passed 46 tests including distinct daily skills and account isolation. Spotless and OpenAPI lint passed with 25 OpenAPI warnings. Frontend lint, formatting, 58 API, legacy and admin tests, the isolated Vite build and six Chrome Journey widths passed using synthetic data. The rounded UI regression suite also passed across 18 routes and seven Admin tabs. Live accounts and providers were outside this check.

## 16 December 2026 · M11f local verification

[Seven-day activity comparison](M11-JOURNEY.md) on paired m11-weekly-review branches. Learning Profile passed Spotless and 45 tests. OpenAPI lint passed with 25 warnings. Frontend passed lint, formatting, 58 API, legacy and admin tests, an isolated Vite build and Chrome Journey checks at six widths with synthetic data. No live learner or provider verification, merge or deployment.

## 16 December 2026 · M11e in review

[Study streaks and achievements](M11-JOURNEY.md) on paired m11-milestones branches. The isolated Learning Profile suite passed 44 tests. Frontend checks passed 58 tests, lint, formatting, an isolated Vite build and the Chrome Journey fixture at six widths. No live learner or provider verification.

## 16 December 2026 · M11c and M11d merged into unified-ai-coach via BE #43 and FE #61

[Journey](M11-JOURNEY.md) adds a daily session summary and replans remaining lessons after a skip. Based on the paired unified-ai-coach branches. Learning Profile passed 42 tests with Testcontainers, including replacement, replay and exhaustion. Frontend passed 58 API, Admin and legacy tests plus the synthetic Chrome Journey checks. No live bank, provider, deployment or owner environment verification.

## 16 December 2026 · M11a and M11b merged into unified-ai-coach via BE #42 and FE #60

[Learning Journey](M11-JOURNEY.md) adds per-skill starting results and a suggested calendar to the dashboard. Paired m11-journey branches build on unified-ai-coach after the Journey merges. The learning profile service passed 40 tests with isolated data. Chrome Journey checks used synthetic responses. Live content, calibration and deployment remain outside this verification.

## 16 December 2026 · M10e merged via BE #38 and FE #55, integration fixes in review

[Handoff](M10E-HANDOFF.md) covers Profile V10, scheduled reviews, retirement of invalid source references, 14 author templates, guided practice and independent transfer. Backend tests passed 127/127 and FE tests passed 58/58. Free practice navigation and guided rewrite comparisons run locally in the frontend. Live Brave checks reached empty Academic banks and all 14 author templates. Independent review and live positive submission remain open.

## 16 December 2026 · M10d timed simulation merged via BE #37 and FE #53

M10b and M10c landed through BE #34–36 and FE #50–52. [M10d handoff](M10D-HANDOFF.md) covers Content review and publication, Practice timing and expiry, and two independent section results. 122 BE and 58 FE tests passed. Browser checks used synthetic data. Live integration, rights and release approval remain open.

## 16 December 2026 · M10c Listening Studio merged

[Implementation and verification](M10C-HANDOFF.md) cover the independent quiz, reviewed audio bank and consent-based local playback. 120 backend tests passed. Live licensed content and broker verification remain open.


## 15 December 2026 · M10b Reading Studio and basic Vocabulary merged

[BE PR 34](https://github.com/AnhND81225/BandUp_AI_BE/pull/34) (implementation 42970ed) and [FE PR 50](https://github.com/AnhND81225/BandUp_AI_FE/pull/50) (2028bdf) on m10b-reading.
[Handoff](M10B-HANDOFF.md) covers the bank payload, forward migrations, Kafka v3, rollback and verification commands.

- JDK 21 offline reactor passed Profile 33, Content 44, Practice 29 and Assessment 11 with zero failures, errors or skips. Spotless passed. OpenAPI validated with 25 warnings.
- FE lint, format, isolated Vite build and 58 tests passed. Chrome passed synthetic Reading and vocabulary flows, public UI, 18 routes at six widths and seven Admin tabs on mobile and desktop.
- Pending integrated stack verification, Kafka topic and ACLs, independently approved passages and release approval. No merge or deployment. Grammar and scheduled reviews remain planned for M10e.

## 14 December 2026 · Workspace redesign in review

[FE PR 38](https://github.com/AnhND81225/BandUp_AI_FE/pull/38) on `ui-redesign` builds on merged FE37.
The redesign covers shared presentation, saved Writing, diagnostic availability, exam history,
Settings disclosures and Admin job filtering, quota and publication controls.
The copy follow-up removes duplicate headings and helper text across seven workspaces. Writing Studio retains its device recovery warnings and Admin retains all confirmations.
Local FE checks passed for formatting, TypeScript, 47 API + 7 Admin + 4 legacy tests and
Vite with envDir disabled. Chrome fixtures exercised 18 routes at 320/390/768/1024/1280/1680,
all seven Admin tabs, account protections, Writing batch recovery, RAG uploads, Learning Journey
and public pages. See FE docs/UI-ROUNDED-HANDOFF.md for the commands. Local comparisons cover
390 and 1680px with synthetic data. No real account or provider actions.
BE changes are limited to this status and the UI/UX specification. No Java test run required
for this documentation-only diff. No merge or deployment.

Owner UI follow-up 14/12/2026 — IN_REVIEW: FE `content-status-ui` from merged FE36/main17da484
makes hyperlinks use button presentation across the project and replaces visible raw enums with
readable status/task labels and shared semantic-colour badges. Native navigation/download and
server state/authorization/confirmation behavior stay intact. BE changes here are documentation
only in existing BE27; no Java/API/schema/runtime change. Formatter/TypeScript, 58 FE tests,
envDir:false build and practice/RAG/public/Admin Chrome suites pass. All18 routes pass at1680/1280/1024/768/390/320px; Learning Journey also passes. Rendered
links retain button-sized targets and status contrast is >=4.5:1. No owner-stack/env/provider/data changes.

Owner follow-up 14/12/2026 — IN_REVIEW on `writing-bulk-publish`: Writing multi-selection with
up to 20 saved drafts, full fresh previews and explicit content/display confirmations. Reuse
single-item publication endpoints sequentially; stop on the first unconfirmed result, show per-item
outcomes and require saved-state inspection before another attempt. FE checks PASS: 47 API +
7 Admin + 4 legacy tests, format/TypeScript/envDir:false build, responsive solo-practice and
Admin-style Chrome fixtures. BE runtime/API/schema unchanged; all 32 migration files unchanged.
See SOLO-ADMIN-HANDOFF and multiSelectionFollowUp in verification-solo-admin.json. No owner-stack
launch, live publication, paid call or merge/deployment by this task.

Follow-up 11/12/2026: solo-admin BE25 and FE34 are merged. Owner approved removing typed Writing
publication reasons. Paired `writing-publish-confirmation` branches retain both acknowledgements
and generate confirmation evidence server-side; existing audit actor/time and version/hash
history remain. No migration, live account/content changes, owner-stack launch or deployment.
Scoped verification PASS: 43 Content Java tests, 47 FE API tests, formatter/TypeScript/envDir:false
build, Chrome solo-practice fixture and 14 OpenAPI descriptions (23 existing warnings). All 32
existing migration files are unchanged; compatibility includes legacy reason input.

Updated 11/12/2026: scoped solo-administrator follow-up implemented on paired `solo-admin`
branches, pending owner review/merge/deployment. Composite Admin and explicit owner-confirmed
Writing practice reuse existing services. Local verification: 169 Java tests, 20 Python tests,
47 FE API + 7 Admin + 4 legacy tests; isolated native Keycloak and four Chrome UI suites pass.
All 31 existing migration files are byte-identical; Content V9 is additive. See
[SOLO-ADMIN-HANDOFF](SOLO-ADMIN-HANDOFF.md) and [verification-solo-admin.json](verification-solo-admin.json).
No live account provisioning, owner-stack update, paid call or corpus/calibration approval.

Updated 10/12/2026. M10a engineering is merged through BE PR20/main 35eff8b and FE PR21/main 61835ed. Current owner-requested follow-up: one-click IntelliJ backend startup on dev-intellij-run, retaining existing local Docker/env/data boundaries. Stop with the scoped PR before merge/deploy or M10b. See INTELLIJ-RUN-HANDOFF and LOCAL-SETUP; historical checkpoint notes below remain evidence.

| Milestone | Status | Evidence / remaining work |
|---|---|---|
| M0 | BASELINE INTEGRATED | Source audit, 18-route baseline and contracts included through M1. Historical BE PR #3 closed as superseded; FE PR #3 was merged through M1. |
| M1 | DONE — approved and merged | Owner explicitly approved merge on 01/12/2026. BE [PR #4](https://github.com/AnhND81225/BandUp_AI_BE/pull/4), merge `e7ab6a9`; FE [PR #4](https://github.com/AnhND81225/BandUp_AI_FE/pull/4), merge `26c0b5f`. Exact approved heads had green CI before merge. |
| M2 | DONE — approved and merged | BE PR5 merge634ff41 and FE PR5 merge9c668f6 verified on main, accepted by owner04/12. Correct-head CI PASS before merge. |
| M3 | Engineering accepted and merged; corpus review pending | BE PR6 merge878b2aa and FE PR6 merge d91d772 verified on main. Correct-head CI PASS.20 seed candidates still need real independent rights/content review; no auto-publication. |
| M4 | Engineering accepted and merged | Paired PR7 merged BE f083a64 / FE9854675, correct-head CI green.39 BE +24 FE and full local browser acceptance. |
| M5 | Engineering accepted and merged; live/quality gates pending | BE PR8 merge250acf64 / FE PR8 merge83c95519 verified on main, exact-head CI green.66 BE +28 FE and full local acceptance at M5. Owner now defers keys/live checks to final integration. Numeric scores remain disabled; corpus review/calibration gates retained. |
| M6 | MERGED | BE PR10 / main7b18927; FE PR9 / main4c3fda3. Exact approved M6 heads green. Existing adaptive-v1, corpus/calibration gates and90 BE +32 FE baseline retained. |
| M7 | MERGED — production quality gates pending | BE PR12 / main dc4d58f8dbecd1bfe16d35593aae1985459b3be5; FE PR11 / main dba1f0e32168fb921f19092de29f947059b93b96. Approved heads5374773 /7df21b4 green.116 BE +37 FE baseline, complete native acceptance. Independent corpus/calibration/live-provider gates retained. |
| M8 | MERGED — engineering accepted | BE PR14/main89ec038450556608f4e8088a04a7c1d3965903f6; FE PR13 + fixes PR15/17/main8c2affda408cee6797541f23753ab74f83362960. Exact heads green. Prior M8-HANDOFF remains historical evidence. |
| M9 | MERGED — local engineering; external release gates open | [BE16](https://github.com/AnhND81225/BandUp_AI_BE/pull/16) / [FE19](https://github.com/AnhND81225/BandUp_AI_FE/pull/19), merged08/12 via BE c781070 / FE66890f6.122 BE +49 FE +3 operator checks; native Chrome privacy/incidents and isolated monitoring/encrypted6-DB restore/controlled erasure pass. All16 baseline migrations preserved; only forward additions. See M9-HANDOFF / verification-m9.json for receipts and exact-head CI. No real staging/TLS/SMTP/provider/SLO/legal-retention closure/human pilot claim. No production deployment/M10 included. |
| Package refactor | MERGED — PR18/main c218d09 | [BE PR18](https://github.com/AnhND81225/BandUp_AI_BE/pull/18). Five domain services plus Gateway;122 Java +6 Python checks,12 OpenAPI descriptions and full native Docker/Chrome operations acceptance pass. Feature packages, unchanged runtime/contracts/all28 migrations. See PACKAGE-REFACTOR-HANDOFF, verification-package-refactor.json and root ARCHITECTURE; exact-head native acceptance is a required PR check. M9 engineering is merged; external release gates remain. |
| M10a | MERGED — engineering; external release gates remain | [BE20](https://github.com/AnhND81225/BandUp_AI_BE/pull/20) / [FE21](https://github.com/AnhND81225/BandUp_AI_FE/pull/21), BE 35eff8b / FE 61835ed.152 Java +9 Python +54 FE checks,13 contracts, private S3/wire integration, full native Docker/Chrome/operations and personal-local blank-key startup verified at that checkpoint. Missing ignored envs created once0600 with blank API keys; Downloads/java synchronized. Exact final-head CI receipts live on paired PRs. See M10A-HANDOFF/verification-m10a.json. Live provider, quality/calibration, staging and M10b remain separate. |
| IntelliJ startup follow-up | IN_REVIEW — scoped local tooling | dev-intellij-run from BE 35eff8b. Shared Backend/Stop/Full App Run configs; backend-only launches 12 existing containers without FE, preserves env/volumes and reuses the existing launcher. 18 Python checks and isolated real Docker backend readiness/stop/start pass. See INTELLIJ-RUN-HANDOFF; no owner-secret launcher execution or paid calls by agent. |
| M10b–e | TODO — not authorized in this checkpoint | Reading, Listening, Exam, SRS/roleplay/reminders. |

## Current verification

M1 evidence remains in [M1-HANDOFF.md](M1-HANDOFF.md). M2 local results are recorded in [M2-HANDOFF.md](M2-HANDOFF.md) and [verification-m2.json](verification-m2.json). Exact-head CI is attached to the paired PRs. No successful identity/provider test is inferred from a template or mocked response.

## Deployment boundary

M1 has been merged. No staging/production deployment or real-user grading has occurred. Real VPS/DNS/SSH/SMTP/backup and provider configuration remain release prerequisites; existing OpenAI credentials will be supplied separately by the owner at staging. No existing secret env/provider key is read or edited and no paid AI call is made in these checks. M10a owner explicitly permits creating a missing ignored env once with blank provider keys/generated internal secrets. Core Writing/adaptive/reviewed-library screens use durable APIs, with route-specific partial/unavailable states; legacy AI routes remain disabled (410).

V3 is an additive Profile migration; V1/V2 checksums remain unchanged. Use a new forward migration for schema corrections; do not drop user data or deployment volumes. Existing Keycloak realms need the new BFF audience mapper applied through reviewed realm configuration before this gateway rollout; fresh-realm imports do not update existing realms automatically.

## Owner checkpoint — 01/12/2026

User authorized merging M1 and implementing M2. Finish M2, report the concrete PRs/results, then STOP. M2 merge, staging deployment and M3 require separate explicit approval. No learning thresholds, quota, planner or retention proposal has been activated. Private-repository branch protection remains unavailable under the current GitHub plan; preserve repository privacy and review/check requirements.

## v4 reconciliation
M1 remains accepted/merged. v4 package REPORTED_DONE and M10 reported-complete labels were reference errors, not implementation state. Actual baseline is 18 routes. M2 v4 implementation verified locally 02/12/2026; paired PR5 remains unmerged. See M2-V4-TASK.md for acceptance and exact verification. M3 rights registry, M5 basic RAG, M6 owner context, M7 hybrid; no future domain code is activated by this documentation update.

CI continuation 04/12: repaired expired test-control identity in browser smoke (run46929548948 HTTP401). Final PR checks must refer to the repaired head; no stale CI result substitutes for it. See M2-V4-HANDOFF.

## Latest owner checkpoint — 04/12/2026
Owner accepted M2 merge and authorized M3 on new branches, then STOP/report for review. Prior M2-only stop entries are historical. M3 merge/deploy and M4 require separate approval. M0–M2 PR reconciliation: PR-HISTORY-CHECK.md.

## Latest owner checkpoint — M4 (04/12/2026)
Owner explicitly requested M4 plus FE lazy loading. M3 is already merged on both mains; engineering scope may proceed while unreviewed corpus stays gated. Work only on new m4-practice branches, stop/report for review before M4 merge/deploy or M5. Prior milestone-only stop entries are historical.

## Writing assessment evidence · 14 December 2026

Branch `fix-writing-evidence` addresses BR-ASMT-06. An isolated fake-provider job returned
AI_EVIDENCE_INVALID before the fix when a Unicode character shifted both offsets by one.
For a valid range with mismatched text, AI Tutor now resolves a single verbatim occurrence
on the submitted snapshot before strict validation. No fuzzy matching, additional provider
request or automatic replay. Ambiguous passages still require review unless the supplied
range is exact. Logs distinguish quote/span, rubric/skill and finding detail failures
without recording learner text. The original live error alone cannot identify its cause.

Java 21 verification passed all 54 AI Tutor and 10 Assessment tests with isolated PostgreSQL and Kafka containers and local providers.
Run `./mvnw -o -pl services/ai-tutor-service,services/assessment-service verify`.
The AI integration fixture disables the unrelated speech poller so it cannot access
the disposed test database. No runtime configuration, API or migration changes.
Revert the branch commit to roll back. Existing evaluations remain unchanged.

## Latest owner checkpoint — M5 (04/12/2026)
M4 PR7 is merged in both repos. Owner authorized M5 and selected local real-provider verification with safe hidden key entry. M5-HANDOFF.md and verification-m5.json distinguish engineering, paid test and human quality gates. No agent secret-env/key access or paid calls. Stop before M5 merge/deploy/M6.


Latest owner authorization (04/12/2026): M5 paired PR8 is merged (BE250acf64 / FE83c95519). Implement M6 only on new m6-adaptive branches; stop with tests and PR evidence before merge/deploy/M7. Owner approved adaptive-v1 after discussion: recurrence2 independent attempts; resolution2 fresh independent successes on2 local dates spanning at least24h; mastery3 distinct fresh independent tasks on2 dates spanning24h, calibrated micro-skill accuracy>=0.8 and no unresolved critical pattern. These are experimental product parameters, not IELTS equivalence. All provider keys/live checks deferred by owner to final integration; no key prompt or secret-env access. Prior milestone-only/paid-smoke preferences are historical. Preserve independent corpus/calibration gates. See M6-TASK.md.

## Latest owner checkpoint — M7 (06/12/2026)
M6 merged on both mains. Owner authorized M7 and explicitly requested cleaner code. Preserve existing migrations, five services, volumes, env/security rules, reviewed-bank fallback and final-integration key deferral. Stop with paired PR and verification evidence before merge/deployment/M8. Prior milestone-only checkpoints above are historical.

## Latest owner checkpoint — M8 (07/12/2026)
M7 paired PRs are merged on both mains. Owner authorized M8 only on new branches. Preserve all16 SQL migrations, volumes, five domain services, security/env rules, design and final-integration key deferral. Stop with paired PR/test evidence for approval before merge, deployment or M9. Historical M7-only checkpoints above no longer limit authorized M8 work.

## Latest owner checkpoint — M9 (07–08/12/2026)

M8 paired PRs and FE follow-up fixes are merged on both mains; all previous milestone PRs remain ancestors. Owner authorized M9 local preparation/rehearsal, explicitly approved controlled export/delete with retention exceptions and declined automatic deletion by age. Existing16 migrations/volumes, five domain boundaries, design/lazy routes and secret-env rules remain. Stop with paired PR/evidence before M9 merge/deploy/M10. Prior scope-only checkpoint notices are historical.

## Auth/Admin follow-up — 10/12/2026

IMPLEMENTED / LOCAL_VERIFICATION — owner authorized retaining Keycloak with branded native authentication and controlled in-app application-role management. Paired codex/bandup-auth-admin branches. See AUTH-ADMIN-HANDOFF.md for behavior, owner-only bootstrap and verification evidence. Existing account grants are not modified by the agent; live activation requires owner setup.

Auth/admin local evidence: full Java reactor passed; final changed modules rerun,20 Python,54 FE checks,14 OpenAPI descriptions and isolated native Keycloak/Chrome plus responsive synthetic FE checks passed. Native26.8.2 uses optional kc-admin-api scope only at elevated reauthentication; no audience check disabled. No owner account/stack mutation, merge or deployment. See AUTH-ADMIN-HANDOFF for the initial Vite default-build env-loading limitation and safe subsequent build command.

Final auth/admin local reports:160 Java tests,0 failures/errors/skips;20 Python and54 FE checks pass. All14 API descriptions validate (23 CLI style warnings). Native Keycloak+Chrome login/registration entry, optional admin scope, additive bootstrap and real grant/revoke pass. Paired PR handoff remains the review boundary; owner activation is pending.

## Direct RAG upload follow-up — 10/12/2026

IMPLEMENTED / LOCAL_VERIFIED — owner approved file-only administrator upload, automatic index/publication and no manual source/content review for this path. Paired codex/rag-direct-upload branches from merged BE23/FE29.164 Java current reports (full reactor plus final Content rerun),20 Python,54 FE checks,14 OpenAPI descriptions and responsive synthetic UI checks pass. Content V8 is forward-only; no applied migration rewrite or owner volume/account/stack change. ADMIN_UPLOADED is explicitly distinct from independent review. Native CI rehearsal is extended; exact-head CI and PR receipts are required at handoff. See RAG-DIRECT-UPLOAD-HANDOFF. No env access, paid calls, merge/deployment or M10b.

CI follow-up11/12/2026: BE PR24 initially failed the native deletion request assertion in
`scripts/browser/m9.mjs:36`; direct RAG upload had passed in that run48598878724. Added
HTTP status and allowlisted problem-code diagnostics without response bodies or secrets.
All four checks passed on bd40e3f in run48601648975, including the complete isolated
Docker/Chrome operations and Speaking rehearsal. The original failure did not reproduce;
its root cause remains unconfirmed, and no privacy/authentication guard was weakened.
Local20 Python checks, secret-boundary check, Node syntax and diff checks passed.
Final PR check status belongs to its current head; no env access, paid calls or merge/deploy.

## 14 December 2026 · Correction results and edited drafts

Paired with [FE PR 43](https://github.com/AnhND81225/BandUp_AI_FE/pull/43) on fix-correction-revision. Practice reads the stored correction text and verifies AI job binding. No schema or event changes. The frontend supports older responses using the known submitted text for the check ID.

Local verification with Java 21 and isolated containers passed all 28 Practice tests using ./mvnw -o -B -pl services/practice-service spotless:apply test. Coverage includes separate submissions, mismatched job/attempt/feature, ownership and repeat reads. The Practice OpenAPI JSON parsed successfully. FE 9e80a2a passed lint, format, Vite build with envDir disabled, 58 API/admin/legacy tests and settings-ui.mjs --all-routes. Local Chrome at 390 and 1280 px verified that edits and reload hide the previous result and restoring the original text shows it without a new POST. Browser HTTP responses and AI jobs were simulated. No live provider or owner stack.

### 2026-12-14 · Mistake DNA follow-up

Paired fix-mistake-dna branches (FE PR #44). Profile V8 and startup repair group eligible legacy Writing findings without editing original evidence. See M6-TASK for rollout constraints. Local verification with ./mvnw -o -B -pl services/learning-profile-service spotless:apply test passed 32 tests including PostgreSQL repair, repeated startup, ownership and correction linkage. FE lint, format, Vite build with envDir disabled, 58 unit tests and synthetic Chrome all-routes checks passed at six widths. No owner stack, real learner data or paid calls used. Pending review and rollout.

## 16 December 2026 · Unified AI Coach UI in review

The frontend consolidates the saved guided conversation in the app shell and resumes pending replies after reload. The [UI specification](../product/UI-UX-SPEC.md) describes the shared desktop and mobile experience. Chrome verification used synthetic responses. Backend APIs, data access and service boundaries are unchanged.

## 16 December 2026 · Learning Journey stages in review

[Learning Journey](../product/UI-UX-SPEC.md) now presents four practice milestones around the learner’s target. The frontend reads existing plan, dashboard, diagnostic and timed exam data. Recent history limits apply. No schema, scoring, authorization or service changes.
