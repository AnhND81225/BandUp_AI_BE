# M15 · Saved Coach replies and RAG evidence

## Learner flow

A learner can look up a reviewed explanation across skills, choose among the first five matches and inspect an excerpt. This lookup uses Content only. Guided Writing remains the context for personalized Coach messages. Opening another studio does not turn its task into a Writing attempt.

For each generated answer, AI Tutor checks the quote against the selected document version and asks Content to verify the citations. The saved conversation now shows the quote, attribution and an HTTPS link where available. Source eligibility does not establish the correctness of an explanation. Simulation and missing learner context have separate notices.

## Data and authorization

The [v1 thread response](../../contracts/openapi/ai-tutor-v1.json) adds optional citations, provider mode and learner context status on grounded replies. Only the owner can read a thread. AI Tutor checks sources again when reading the latest 40 messages and when constructing provider history from the previous eight messages. Verification failure hides the affected assistant text and citations. User messages remain available. The provider gets only roles and text for retained history. The current question is sent once. The embedding and lexical searches receive the same bounded taxonomy query.

Flyway V7 in AI Tutor registers grounded-coach-v1. The existing reservation, audit and settlement flow records the prompt version for Coach text calls. No change to reviewed bank publication, hybrid ranking activation, usage limits or grading calibration.

## Verification and rollback

- Run `./mvnw -B -pl services/ai-tutor-service verify` with Java 21 and Docker. The tests include source revocation, ownership, prompt accounting, migration compatibility and local HTTP fixtures for the OpenAI SDK.
- Run `python3 scripts/local-check.py` for the disposable stack with simulated providers. The Coach check compares the saved citations with the job result. A disposable publisher uploads a single synthetic passage matching the Writing objective. The next reply must cite that exact version and quote in the job and saved thread. After revocation, a fresh thread read must hide the affected reply and citations, retain the question and preserve the earlier unrelated citation. This checks evidence handling with a deterministic provider. It does not measure relevance with real embeddings.
- Build the frontend with Vite using `envDir: false`, then run `node tests/settings-ui.mjs --coach` with the browser harness configured.
- For an explicitly confirmed operator test, `python3 scripts/local-paid-check.py --coach` selects a guided draft instead of submitting an assessment. This mode can incur charges. It retains the three-call budget for one document embedding, one query embedding and one structured response. The script assigns temporary loopback ports to the gateway and Keycloak and uses a dedicated Compose project. Enter the key only at the hidden prompt. Keep paid runs outside CI. Do not repeat a failed or ambiguous run without checking usage and obtaining fresh authorization.
- The [transport exercise](../../scripts/fixtures/coach-writing.json) supplies a synthetic Academic Writing Task 2 draft and one agreement rule. The expected sentence and three near misses stay in the local evaluator. The saved reply and completed job must agree on the text, OpenAI mode, grounding and citations. Every quote must contain at least three words from the indexed version. The first sentence must match the answer after case, spacing and opening formatting normalization. More text must follow. A format mismatch needs manual review. The test cannot judge the explanation, ranking among multiple documents or examiner agreement.
- Run `python3 -m unittest discover -s scripts -p 'test_coach_smoke.py'` for offline receipt checks. These include a wrong document version, an invented quotation, incorrect corrections and a failed job without replay. Passing them provides no live provider evidence.

Deploy AI Tutor before the frontend. Existing clients ignore extra fields. To roll back, restore the previous UI and service binaries and retain the immutable prompt row and migration history. Reverting AI Tutor also removes the new history checks, so suspend generated chat if source revalidation is required during rollback.
