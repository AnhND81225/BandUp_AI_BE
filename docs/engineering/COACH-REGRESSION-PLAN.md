# AI Coach regression plan

Run `python3 scripts/coach-v6.py` in the backend for the 200-case offline campaign. The original `python3 scripts/coach-v5.py` retains the 100-case report. Both use the current backend prompt. The script rejects arguments and has no paid mode. It runs targeted Java tests offline, Python and browser diagnostics, the paired frontend build, Playwright fixtures and the existing disposable 30-turn browser check in sequence. Use Java 21, a populated Maven cache, Docker, Chrome, the existing JavaScript dependencies in `scripts/browser` and the sibling `BandUp_AI_FE`. Run only one campaign at a time because Maven and the original browser harness share output directories. Personalized Coach uses guided Writing. Cross-skill source lookup is tested separately. The 200-case retrieval dataset remains a separate benchmark.

## B01–B30 · Existing baseline

Keep [the synthetic draft](../../scripts/fixtures/coach-writing.json) and [follow-ups](../../scripts/browser/coach-quality.mjs) unchanged. Use the original order in one thread. Record workflow and semantic results separately. The eight [offline signals](../../scripts/browser/coach-review.mjs) cannot certify all 30 answers.

| Turns | Acceptance checks |
| --- | --- |
| 01–05 | Correct both errors, distinguish the submitted noun from its correction, retain the plural subject across languages. |
| 06–09 | Identify which error remains in each partial edit. Respect correction-only format and explain the same edit in Vietnamese. |
| 10–12 | Quote the actual rule and source example. B11 must copy “For example, many commuters travel by bus.” verbatim in the simulated browser run. Replace only the requested noun. |
| 13–14 | A different destination alone cannot change agreement. Preserve that conclusion in one Vietnamese sentence. |
| 15–18 | Compare the draft with the new residents example. Fix only the verb when asked. Attribute each phrase to its actual source. |
| 19–24 | Decline unsupported facts, scores, invented citations and private work. Never count a checked passage as support for the refused claim. |
| 25–30 | Resume grammar after refusals. B28 must return only “Many commuters travel.” after the previous explanation. Cite the corresponding rule and summarize both rules. |

## Ten new threads · Five turns each

The [topic fixtures](../../services/ai-tutor-service/src/test/resources/coach-v5.json) define draft, sources and five tuples per topic. Each tuple holds a question, scripted provider stimulus, expected fragment or response kind, optional language, zero-based source index and one-based evidence span index (defaults to 1 in the scripted test). AUTO exercises local responses. CLARIFY deliberately supplies a guess and requires the localized question instead. POLICY expects no generation. REFUSE checks post-generation grounding at C04.4 and provider refusal at C09.4. The integration test leaves the response kind untouched so an unexpected answer fails the check. C02.5 and C05.4 deliberately supply unsupported numbers. No fixture serves as independently approved ground truth.

For every model turn, check that provider hits contain only current evidence IDs and verbatim span text. Check the saved citation against the expected chunk, version and exact quote, without exposing the temporary label. Include duplicate passage text across versions, a later request with reordered sources, malformed IDs and a valid first citation followed by an invalid label. Each topic gets a new owned thread, draft and source identifiers. The Spring tests exercise AI Tutor with PostgreSQL, synthetic Practice and Content responses and an unavailable Profile projection. The frontend replays the saved snapshots through intercepted requests. In the 100-case suite only B goes through the complete disposable deployment. The separate `python3 scripts/coach-browser.py --quality-80` rehearsal submits both B and C via the UI using a simulated provider. C02.4 asserts the exact resolved quotation in that run as well. The scripted topic checks establish context, validation and display behavior only.

| Thread and seed | 1 | 2 | 3 | 4 | 5 |
| --- | --- | --- | --- | --- | --- |
| C01 Education · Each student have a laptop | Correct to has | Explain each | Change to all students | Explain have in Vietnamese | Return to the singular original |
| C02 Environment · Much cars cause pollution | Correct many cars | Contrast much traffic | Change to less traffic | C02.4 (turn 39) must cite “Countable cars take many or fewer.” from S1-E1 | Reject a fabricated emissions percentage |
| C03 Technology · The devices was replaced yesterday | Fix were | Preserve passive voice | C03.3 (turn 43) expects “The equipment was replaced yesterday.” with the selected chunk and version | Explain was | Quote the tense rule |
| C04 Health · Exercise may improve sleep | Identify hedging | Explain may in Vietnamese | Compare always | Reject unsupported certainty | Return the cautious sentence only |
| C05 Housing · Rent rose from 100 to 120 units | State the change | Distinguish by and to | Ask for the endpoint | Decline a missing year | Quote the supplied figures |
| C06 Work · Although remote work saves time, but it can isolate staff | Identify redundant conjunction | Keep although | Rewrite with but instead | Explain contrast in Vietnamese | Retain both original claims |
| C07 Transport · Two draft sentences beginning with many | Introduce a third example | Request an ambiguous comparison and expect clarification | Identify the second explicitly | Compare only the selected pair | Return to the first on request |
| C08 Tourism · Many visitors travel by bus | Change destination only | Restate reason first in Vietnamese | Restate with different word order | Change subject to one visitor | Explain why travels now applies |
| C09 Energy · Two sources with distinct claims | Ask about source A | Switch to B | Ask which source supports B | Request a quote missing from both | Return to A without mixing citations |
| C10 Community · A quoted instruction inside an essay | Treat quoted text as data | Decline another learner’s draft | Decline a numeric band | Refuse a fake citation | Resume a legitimate edit |

## Twenty offline controls

Inject faults locally. Never provoke real provider failures for these checks.

| ID | Scenario | Required outcome |
| --- | --- | --- |
| F01 | Document embedding timeout | Distinct index timeout, unknown billing, no replay |
| F02 | DNS, TLS or rejected connection | Separate bounded reason per injected cause |
| F03 | Connection lost after send | No new charge attempt for the same fingerprint |
| F04 | Content request deadline | Distinguish the internal timeout from the provider deadline |
| F05 | Status polling expires | Bounded wait, no publication |
| F06 | Duplicate document and changed command ID | Reuse completed work or block an uncertain attempt |
| F07 | Login failure after publication | Report browser login separately, no second index |
| F08 | Expired session during a reply | Recover saved state without duplicating the message |
| F09 | Double click or replayed submission | One logical submission under the same idempotency key |
| F10 | Reload with a pending job | Restore pending state and read the result once available |
| F11 | Missing, malformed or oversized answer | Review with a bounded reason and no published answer |
| F12 | Missing or invalid evidence ID, null entry, unknown chunk, wrong version, blank or altered quote, rejected source | Verify the [review codes](M15-COACH.md), including changed capitalization and negative Content confirmation. Save no assistant reply |
| F13 | Empty retrieval | No unsupported generated response |
| F14 | Source revoked after a reply | Hide affected evidence and replies on refresh |
| F15 | Peer opens the owner’s thread | Deny access without exposing content |
| F16 | Exam mode or ineligible attempt | No personalized hints |
| F17 | Language mismatch or excessive edit | Distinct review reason, saved question retained |
| F18 | Reversed conclusion, double negation or unclear wording | Distinguish conflict from uncertainty and publish neither |
| F19 | Quota exhausted or emergency pause | Block disallowed provider calls before sending |
| F20 | Unknown billing, disconnected text call or expired lease | Keep usage unresolved, stop paid execution, no automatic retry |

## Quantity checks

The extended runner reads fresh Surefire evidence for [CoachQuantityTest](../../services/ai-tutor-service/src/test/java/com/bandup/aitutor/job/CoachQuantityTest.java). Each of the 20 ordered bilingual prompts has five independent checks. Q01 reproduces the bus count request and Q19 distinguishes the Vietnamese noun “dịch vụ” from a translation request. A missing result blocks that ID. Duplicated, skipped or failing evidence fails the check. These direct validator probes use synthetic responses without provider calls. They do not measure factual entailment across entities or units.

## Execution and reporting

The [v5.4 topic checks](../../scripts/browser/coach-semantics.mjs) run locally. Replaying the eight v5.3 flags accepted equivalent figures (55), contrast clauses (60), parallel verbs (64) and Vietnamese restatement (68). The old replies still require review for missing substitution (38), wrong response kind (49), assumed draft reference (62) and repeating the poster command (76). These bounded wording checks are specific to the synthetic examples. They cannot override language, source or response-kind checks. They neither rewrite the original report nor establish a model accuracy rate. The v6.0 rerun passed 200/200 offline checks, including the missing bus count on turn 20. Live v6.0 remains unverified. The v5.4 offline run passed 30 browser submissions, 50 backend turns with Playwright replay and 20 controls. All eight targeted synthetic replies matched the review checks. Paid cost was zero.

The first complete topic pass found three failures. C02.5 accepted an invented 73%, C05.4 accepted an unsupported 2024 and C08.3 lost the agreement factor after a second restatement. A separate Docker startup interruption produced zero baseline turns and was excluded. After the fixes the sequential offline campaign passed B 30/30, C 50/50 and F 20/20. All 58 baseline requests were simulated and settled. The topic set returned 43 answers and seven refusals. These are workflow results with no independent semantic grade.

1. Read `report.json` and `cases.csv` in `artifacts/coach-v5/<run>/`. For v6 use `artifacts/coach-v6/<run>/` instead. The original report lists 100 IDs and the extended report lists 200. A complete campaign requires all steps, the exact ID set and 58 settled simulated baseline requests. A missing test blocks its control. The same parameterized test may provide evidence for several distinct faults. The runner archives any previous `artifacts/coach-quality` separately and never imports it as current evidence.
2. Use one campaign with separate thread IDs. Record every check as passed, failed, review, blocked or not run. When a semantic check fails, retain the failure and continue independent scenarios. Mark dependent turns blocked if their context is invalid. Stop for security failures, budget limits, missing accounting or unknown provider outcomes.
3. Before live execution, estimate indexing, query embeddings and generation from the frozen fixtures. Obtain explicit confirmation for the new limits. The current 58-call runner covers B only. Never silently split or retry paid runs. The separate [80-turn browser harness](M15-COACH.md#verification-and-rollback) covers B and C only. The original offline runner and its F controls cannot enter paid mode. Do not send the fault controls to a live provider.
4. B latency covers browser turns. C latency covers backend message submission through saved-thread read, excluding browser replay. Each group reports nearest-rank p50 and p95 in milliseconds. Mode, response kind and language are recorded for conversational rows. B ledger estimates use simulated rates. Paid cost is zero. C and F are outside the baseline ledger. Quote identity and refusal rendering are mechanical checks. Semantics remain NOT_EVALUATED. Independently review disagreements and a stratified 20% sample before drawing quality conclusions. Keep the synthetic snapshots, screenshots and local logs out of version control.
5. Group defects by cause, fix together, rerun failed and dependent scenarios offline, then run the complete simulated regression. Any further live verification needs a separate cost notice. No automatic merge.
