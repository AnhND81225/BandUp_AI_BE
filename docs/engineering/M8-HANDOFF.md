# M8 — durable core FE integration

Owner authorized M8 on07/12/2026, on new `m8-integration` branches from merged M7 mains. Issues [BE13](https://github.com/AnhND81225/BandUp_AI_BE/issues/13) / [FE12](https://github.com/AnhND81225/BandUp_AI_FE/issues/12); paired PRs [BE14](https://github.com/AnhND81225/BandUp_AI_BE/pull/14) / [FE13](https://github.com/AnhND81225/BandUp_AI_FE/pull/13). Stop before merge, deployment or M9. All keys/live-provider checks remain deferred to final integration.

## Prerequisites and implementation evidence

M7 is merged through BE PR12 / main `dc4d58f8dbecd1bfe16d35593aae1985459b3be5`, and FE PR11 / main `dba1f0e32168fb921f19092de29f947059b93b96`. Approved heads `537477361a5f7b03aae0891de400d3f982c311b1` / `7df21b49e75ede1208d48d017e3b943349a4c0d0` had green CI. M1–M6 remain ancestors; no milestone was rebuilt. Existing five domain-service boundaries,16 SQL migrations and volumes are retained.

| Rule / concern | Affected files | Executable evidence |
|---|---|---|
| BR-AUTH-02/04/08; no fabricated learner state | FE store/useAppStore, hooks/useLearnerPreferences, hooks/useSavedCoach, store/usePrototypeStore, data/assets, App | Real Profile loading boundary; saved Coach messages only; production-bundle test excludes fake essays and prototype modules; native account-switch/expiry/second-device regressions |
| BR-AUTH-02; bounded owner-only saved work | BE PracticeController, RecentAttemptQuery; practice-v1; FE services/practice, RecentWriting | PracticeIntegrationTest.recentWritingIsOwnedBoundedCursorStableAndBackwardsCompatible; native recent list, exact links, unowned cursor and maximum limit |
| BR-ERR-04/05/09; resource and immutable evidence | FE services/routes, CatalogWritingView, AssessmentFeedbackView, MistakeDNAView, ExamCenterView, LearningSessionView | UUID/duplicate resource parsing; fresh device without pointers; missing/invalid resource never opens another draft; evaluation must match attempt ID and submitted revision; existing server ownership tests |
| BR-ERR-01–11/16–19; BR-EVT-05/06 | FE services/api, recoveryStorage, ConnectionStatus, AppShell, practice/ai adapters | Typed HTTP/network distinction, returned references and fields; native timeout and session cancellation tests; one transient read retry; real rate-cap/Retry-After regression; no mutation replay |
| BR-ERR-05/09/10/11 | CatalogWritingView, recoveryStorage, stable mutation intents | Native offline edit, explicit conflict choice, server save; accepted submit with lost response then saved-state lookup, one POST only; storage blocked after native document reload reports backup unavailable and retains current-tab text |
| BR-ASMT / BR-SKL / BR-MIS / BR-PLN / BR-RAG presentation invariants | Live learner views; existing M1–M7 domain logic unchanged | Existing full login→onboarding→task→draft→submit→feedback→correction→mistake→plan→independent reattempt suite; no calibration/mastery or corpus-policy changes |
| Honest capability and accessibility | App lazy routing, UnavailableFeature, AIStudio/Onboarding/AppShell; routes manifest |18 routes declared; Reading/Listening production unavailable; mobile375×812 keyboard opens native drawer, traps focus, Escape closes and returns focus; no horizontal overflow; existing Admin mobile390×844 regression |
| Executable HTTP contracts | scripts/browser/validate-http.mjs, scripts/m8-smoke.py, local-check.py | Pinned existing Redocly validator validates14 captured real HTTP bodies/errors against7 specifications; positive control and malformed-DTO negative control prevent false pass; no new production/test framework. Profile response allows the actual initial empty name; PreferenceUpdate remains minLength1 and server @NotBlank unchanged |

See [18-route/API matrix and cutover](M8-ROUTES.md) for actual API specifications, profile import ledger, retained recovery keys, remaining M10 capabilities and ordered rollout/backout. No automatic draft/score/progress import, legacy deletion, fake human review or default score fallback.

## Verification

Local Java21 `./mvnw -B verify`:117 tests,0 failures/errors/skips (8 Gateway +27 Profile +35 Content +15 Practice +10 Assessment +22 AI Tutor). FE `format:check`, `lint`, `build`, `test:api`, `test:admin`, `test:legacy`:47 tests pass (36 API +7 Admin +4 legacy/bundle). Existing pinned formatting is retained; no production dependency added. Production entry246242 bytes, gzip77115 bytes,24 JS chunks; lazy learner/Admin boundaries remain tested. These are bundle sizes, not runtime latency claims.

All11 OpenAPI documents lint successfully;21 informational warnings retained. Trivy on tracked/nonignored source plus actual packaged Java JAR dependencies: Critical0; a separate secret-only scan with no severity filter reports secrets0 in both repos. `npm audit --omit=dev`:0 vulnerabilities. Secret-bearing env files are ignored and untracked; none were read/edited. All16 baseline SQL files compare byte-identical against merged M7 main, no new migration.

Native M8 mobile resilience and M1–M7 browser flows pass on actual Chrome/Keycloak/Redis/PG/vector/Kafka with the isolated SIMULATED provider. Full authentication, captured HTTP DTO and database-outage/restart acceptance are mandatory release checks in scripts/local-check.py. Final acceptance/CI receipts are recorded on the paired PRs; verify their current head, never a previous head's green check. PRs become ready for owner review only after those gates pass.

## Recovery, handoff and release boundary

No new schema or production configuration. Roll forward BE then FE; back out FE then BE to the paired M7 versions without deleting schemas, volumes or browser buffers. Old contentVersionId-filtered attempt requests keep their array shape and50-row default. Local demo drafts remain untouched; they are not server work. Existing consented Profile import uses the M2 validation/owner ledger, and M4 real server drafts remain authoritative.

IntelliJ handoff checkout: `/Users/ducanh/Downloads/java/BandUp_AI_BE` for IntelliJ, preserving owner-local files, env and IDE settings. No staging/production deployment or paid provider call has occurred. M7 independent production corpus/retrieval review, separate scoring calibration, final runtime keys and M9 operational release rehearsal are still required. No M9 or M10 work is authorized by this handoff.

## M1–M7 PR reconciliation

GitHub merged records and local `git merge-base --is-ancestor <merge> origin/main` verified07/12/2026 for every pair:

| Milestone | Backend main | Frontend main |
|---|---|---|
| M1 | [PR4](https://github.com/AnhND81225/BandUp_AI_BE/pull/4) `e7ab6a9` | [PR4](https://github.com/AnhND81225/BandUp_AI_FE/pull/4) `26c0b5f` |
| M2 | [PR5](https://github.com/AnhND81225/BandUp_AI_BE/pull/5) `634ff41` | [PR5](https://github.com/AnhND81225/BandUp_AI_FE/pull/5) `9c668f6` |
| M3 | [PR6](https://github.com/AnhND81225/BandUp_AI_BE/pull/6) `878b2aa` | [PR6](https://github.com/AnhND81225/BandUp_AI_FE/pull/6) `d91d772` |
| M4 | [PR7](https://github.com/AnhND81225/BandUp_AI_BE/pull/7) `f083a64` | [PR7](https://github.com/AnhND81225/BandUp_AI_FE/pull/7) `9854675` |
| M5 | [PR8](https://github.com/AnhND81225/BandUp_AI_BE/pull/8) `250acf6` | [PR8](https://github.com/AnhND81225/BandUp_AI_FE/pull/8) `83c9551` |
| M6 | [PR10](https://github.com/AnhND81225/BandUp_AI_BE/pull/10) `7b18927` | [PR9](https://github.com/AnhND81225/BandUp_AI_FE/pull/9) `4c3fda3` |
| M7 | [PR12](https://github.com/AnhND81225/BandUp_AI_BE/pull/12) `dc4d58f` | [PR11](https://github.com/AnhND81225/BandUp_AI_FE/pull/11) `dba1f0e` |
