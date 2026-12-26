# M16 Four-skill practice bank

Learners search current, displayable published versions using `GET /api/v1/content/items`. Optional `q` performs a literal case-insensitive substring search on title and objective before cursor pagination. It accepts up to 100 characters. Optional `difficulty` is an exact match of up to 30 characters. Blank values and control characters are rejected. `includeLevels=true` lists distinct difficulties for the same eligible track, type and skill independently of search, cursor and selected level. Omitting type retains the Writing scope. Practice owns attempt history and the frontend associates it by version. Speaking timer topics remain local.

Content Service owns the [author catalogue](../../services/content-service/src/main/resources/skill-bank-drafts.json). The four topics are repair cafes and rooftop gardens for Academic, night buses and a library of things for General Training. Each topic contains five editable starting points.

| Activity | Contents | Save path relative to /api/v1 |
| --- | --- | --- |
| Reading | Passage, two questions with unique quotes, explanations and a vocabulary entry | POST /admin/content/bank |
| Listening | Two timed lines and two questions with cue indices. Supply a matching recording and correct the timings | POST /admin/content/bank |
| Writing Task 1 | Academic figures or General Training letter | POST /admin/content/items |
| Writing Task 2 | Essay prompt | POST /admin/content/items |
| Discussion | A separate Task 2 prompt for the existing four-skill blueprint | POST /admin/content/items |

GET /api/v1/admin/content/bank/templates requires content:author. The response contains keys, uses no-store and must stay out of learner bundles. Template selection writes nothing. Authors must check the material, select a current verified DISPLAY source that covers it and assign another reviewer. Reading and Listening also require a coverage reference. Listening accepts a 1–20 second 16 kHz mono PCM16 WAV. No supplied recording, rights record or human approval is implied.

Each save creates one draft. Review and publication use existing version checks. A four-skill exam requires eligible same-track Listening and Reading versions and distinct Task 2 versions for Writing and discussion, followed by separate blueprint review. These short exercises provide no calibrated score or full mock test. Personal Speaking Studio roleplays are separate from exam content.

Run `./mvnw -B -pl services/content-service verify` with JDK 21 and Docker. ContentIntegrationTest checks learner denial, cache control and all 20 draft submissions against isolated PostgreSQL. Silent WAV bytes and synthetic rights are test fixtures only.

## Isolated integration check

Run `python3 scripts/local-check.py --skills-e2e` alone from the backend checkout, alongside `BandUp_AI_FE`, with Docker and both frontend and browser harness dependencies installed. This local check requires macOS `say` and the Daniel voice. It creates a short recording from three original sentences, using the generated PCM frame counts for cue boundaries. The test exercises playback and timing, not speech recognition or IELTS calibration. Neither the recording nor the synthetic bank is deployed.

| Exercise | Correct choices in question order | Learner response | Expected |
| --- | --- | --- | --- |
| A garden above the station | Saturday, Herbs, East | Saturday, skipped, West | 1/3, one mistake |
| Library orientation | Nine, Lockers, Thursday | Nine, skipped, Monday | 1/3, one mistake |

The browser filters by difficulty and title, checks the draft for hidden answer data, saves and reloads, cancels once and then confirms one submission. A skipped question is available for review but does not create a mistake. A second learner must be denied the first learner’s attempts. Opening Hint marks the second learner’s Reading attempt as assisted even after reload. Neither standalone exercise completes a plan task.

[Fixture preparation](../../scripts/skills_fixture.py) uses separate author, reviewer and publisher identities. The [browser check](../../scripts/browser/skills.mjs) waits for a real 15-second study pulse and checks the previous server cursor. It checks independent coverage, latest misses, activity and mistake records after assessment. The paired check uses the isolated onboarding port overlay and does not change service contracts, migrations or grading rules.

On 18 December 2026, Chrome connected through the frontend proxy to Keycloak, Gateway, Content Service and PostgreSQL. In two runs, the author saved 20 templates per run and fetched the drafts after reload. A separate learner account could access neither the catalogue nor the drafts. Five activities per track went through submission, review and publication using disposable identities. The learner could then retrieve a four-section exam in each track. Downloaded Listening audio matched the uploaded synthetic WAV files byte for byte.

The test stack required Kafka for Profile readiness. The speech capabilities endpoint returned HTTP 500 while AI Tutor was offline and HTTP 200 after it started. All four roleplay selections worked. The rehearsal used synthetic rights and reviews and made no paid provider calls. The temporary harness and database were local to this check.
