# RAG evaluation and independent review

## 1. Prepare and review the inventory

Content owns labels, immutable report inputs, search and review. AI Tutor owns calls and usage. Use Content migrations V14–15 and AI Tutor V8–9 with the existing gateway. Apply migrations through Flyway before enabling the optional judge. Leave the active retrieval policy and service boundaries unchanged.

Prepare a local JSON array from rights-cleared, non-private question records. Each record includes an original or permitted question, answer, source reference and eligible chunk UUIDs. Never include learner work, real recordings, credentials or provider logs. The offline check trusts the curator's rights declaration. The server separately checks chunk eligibility and reviewer identity.

```json
[{
  "origin": "NEGATIVE", "group": "negative", "cleared": true,
  "question": "Which bus route did the fictional examiner take?",
  "answer": "There is no evidence for a route.", "sourceRef": "synthetic-001",
  "chunks": [], "track": "Academic", "language": "en", "skillId": "writing.task2",
  "purpose": "COACH", "mode": "GUIDED"
}]
```

```sh
python3 scripts/prepare-rag-dataset.py inventory.json drafts.json --name IELTS-v1 --author AUTHOR_SUBJECT --reviewer REVIEWER_SUBJECT --full
```

Omit `--full` for a pilot. The output is created once. The full inventory check requires this distribution. It uses the declared group and rejects repeated normalized questions. Admin can also import partial batches, so check the inventory separately before declaring a baseline.

| Origin | listening | reading | writing | speaking | language | negative |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| LICENSED | 25 | 25 | 20 | 20 | 10 | 0 |
| LIBRARY | 10 | 10 | 12 | 12 | 6 | 0 |
| AUTHORED | 5 | 5 | 8 | 8 | 4 | 0 |
| NEGATIVE | 0 | 0 | 0 | 0 | 0 | 20 |

In Admin → Content → Advanced content workflows → Evaluation and release gates, import drafts (1–200, up to 4 MB). The assigned independent reviewer verifies the reference answer and evidence per case. Submit corrected labels as new drafts. Publishers select the approved IDs, assign a report reviewer and run a comparison against a consistent corpus. Keep the same target index throughout a batch. Use COACH, ASSESSMENT, REVISION, SPEAKING_TEXT and SPEAKING_AUDIO plus GUIDED or INDEPENDENT. Speaking evaluation here uses text evidence. It does not evaluate audio quality.

## 2. Retrieval

Exact and Hybrid share one query embedding. The benchmark records top ten IDs and the first relevant rank in each candidate set. Online retrieval limits remain unchanged. For answerable cases, Recall@5 divides distinct relevant hits by gold count, Precision@5 divides by five even for short lists, MRR averages reciprocal first rank (zero on miss), and binary nDCG@10 normalizes discounted hits by the ideal top ten. Negative cases have separate abstention metrics. Check the comparable flag before interpreting differences. Older reports may lack ranking fields.

## 3. Judge and review

Content defaults to retrieval only. Set BANDUP_RAG_JUDGE_ENABLED only for a controlled evaluation. BANDUP_RAG_JUDGE_HYBRID_ONLY restricts generation to Hybrid. Live AI Tutor also requires BANDUP_RAG_JUDGE_LIVE and existing provider, quota and rate controls. Never enable live calls in CI. The evaluation generator uses up to three retrieved passages and a dedicated prompt. It does not replay the full learner workflow. Reference answers stay out of the prompts. Generation and judgment use the configured text model, so human checks remain necessary.

The rag-v2 generator and judge receive identical one-based source numbers, question and purpose. The question identifies the text being corrected. Only source text counts as evidence. Put the corrected example in the claim and copy the applicable rule verbatim into the quote. The judge evaluates whether that quoted passage justifies the application. Case, whitespace and punctuation must match a contiguous passage in the specified source. No fuzzy matching, source substitution or automatic correction occurs.

Case JSON and CSV include `exactPairs` and machine `citationStatuses` in original claim order. Prior reports can lack both fields. Inspect the assigned review queue for source text and both verdict flags. The first applicable status explains each machine outcome.

| Status | Interpretation |
| --- | --- |
| MISSING_SOURCE | Source zero. Counts as missing and excluded from cited pairs. |
| INVALID_SOURCE | A nonzero index outside the supplied list. Counts as an incorrect pair. |
| EMPTY_QUOTE | A source was identified but the quote is blank. |
| QUOTE_MISMATCH | No exact match in that source, even if another source matches. |
| UNGROUNDED | The quote matches but the evidence does not support the claim. |
| UNSUPPORTED_QUOTE | Grounded claim with an exact quote that does not justify it. |
| SUPPORTED | Exact match, grounded claim and supporting quote. |

Any status except SUPPORTED requires review. On v2, the reviewer can change semantic judgments within the exact-match count. Machine statuses remain available after review. Older reports retain their original scoring and review bounds. A changed prompt fingerprint cannot replay a previously charged request under the same ID.

Faithfulness divides supported claims by claims. Citation Accuracy divides supported, exact-quote matches by cited pairs. Missing citations are counted separately. Empty denominators are unavailable. The reviewer checks a stratified 20% of judgments rounded up, plus every flagged judgment, counting overlaps once. Required decisions block final approval. Reviewed counts supersede machine counts while the original ratios remain available. Report review still requires independent evidence. Simulated results cannot authorize activation.

## 4. Time and cost

Benchmark timing separates shared embedding, each search, paired retrieval elapsed time, extra ranking work, generation and judging. Never sum the two variants' shared embedding cost. The linked estimate deduplicates call IDs. Unknown prices stay unavailable. It is an estimate, not an invoice.

GET /api/v1/admin/ai/usage/rag groups finished learner jobs created in the last 30 days by feature and state. End-to-end measures creation through completion including queue and retries, excluding browser rendering. Stage percentiles use observed samples. Mean USD per request excludes jobs with incomplete recorded prices. Compare known counts to request totals.

## 5. Reports

Use GET /api/v1/admin/content/rag/reports/{id} with optional skill and purpose filters. Editors can inspect /results. Use /export with format csv or json and scope summary or cases. Match report ID, reportVersion, reviewVersion and filters across downloads. Cases have one row per variant. Exports omit question text, answers, raw passages and reviewer notes. Only assigned reviewers may read /reviews and submit versioned decisions. Recheck corpus rights if a review fails after source changes.

## 6. Verification and release

```sh
python3 -m unittest discover -s scripts -p 'test_rag*.py'
./mvnw -B -pl gateway,services/content-service,services/ai-tutor-service test
python3 scripts/rag-pilot.py --simulate
python3 scripts/rag-pilot.py --simulate-20
python3 scripts/rag-stability.py
python3 scripts/rag-recovery-check.py
```

The two repeatability checks take no arguments. The stability runner starts three fresh stacks sequentially and stops at the first failure. Each run requires 20 passing cases, 40 result rows across both retrieval methods, 16 Hybrid judgments, four abstentions, four pending reviews and exactly 25 simulated embedding calls. The recovery check runs a separate 20-case simulation. It injects an HTTP 503 before the first document reaches publication and drops the success response for the second. It checks the publication keys, the number of requests per document and the same embedding budget.

The pilot starts Gateway, Redis, Keycloak, PostgreSQL, Content and AI Tutor in a disposable project. It reuses one budget actor and creates a reviewed source without importing unrelated Writing drafts. The pilot allows 45 seconds for individual HTTP requests. Admin reads retry at most twice on network interruptions or HTTP 502, 503 or 504. If a keyed publication has an uncertain outcome, the pilot reads back the exact document and version. It requires one matching index with one embedded chunk. ACTIVE at the next version confirms publication. READY at the original version permits one repeat with the same idempotency key. Ambiguous state stops the run. Indexing, report creation, generation and judging are never replayed by this recovery logic. The 20-case receipt includes recovery counts.

The disposable pilot creates a synthetic source, indexes it, prepares one case and exercises both retrieval variants with Hybrid-only answer and judge. The simulated judge copies evidence locally. Its scores have no academic significance. The pilot prints only metrics, counts and status codes. Expect REVIEW if any citation needs attention, even with perfect Faithfulness. Never infer the cause of an older zero score without claim diagnostics. For an explicitly authorized owner-only live run use `python3 scripts/rag-pilot.py --live` once in a private interactive terminal. Check the [text](https://developers.openai.com/api/docs/models/gpt-4.1-mini) and [embedding](https://developers.openai.com/api/docs/models/text-embedding-3-small) prices first. The isolated quota covers four calls, 60,000 tokens and USD 1 at the configured rates. Enter credentials only at the hidden prompt. Stop on error or unknown outcome. Never repeat a paid run automatically.

The owner-reported rag-v2 OpenAI pilot on one synthetic Coach case returned one claim, one cited pair, one exact match, one SUPPORTED decision and zero missing citations. Hybrid Recall@5, MRR, nDCG@10, Faithfulness and Citation Accuracy each measured 1.0. Precision@5 measured 0.2 with one gold chunk. Search took 11 ms. Four calls totaled an estimated USD 0.00044896, including USD 0.0002632 for generation and USD 0.0001844 for judging. This single observation cannot establish a system-wide improvement or explain the earlier rag-v1 failure.

The 20-case pilot uses five original synthetic documents and one disposable report. Both search methods receive all 20 queries. Hybrid alone generates answers and judgments for retrieved evidence. The 16 positive cases include bilingual questions and misleading instructions across Coach, Assessment, Revision and both Speaking purposes. The audio purpose uses a text transcript. Four negative cases exercise track and skill filters. Two Writing sources compete in the same scope. Reference answers document intended behavior and are withheld from generation. A supported response still needs human checking against the expected answer.

The owner-only command is `python3 scripts/rag-pilot.py --live-20`. Use a private terminal after checking the displayed rates and budget. At the single-pilot usage level, 20 times USD 0.00044896 is about USD 0.009. Actual token counts vary. The isolated ledger limits the run to 57 calls (5 ingestion, 20 shared queries, 16 answers and 16 judgments), 200,000 tokens, one concurrent reservation and USD 0.10 by rate card. Never retry a failed or uncertain paid run automatically. Simulated mode records only the 25 embedding operations because local judgments do not use the provider.

On failure, the pilot prints a redacted `INCOMPLETE` JSON receipt to standard error before removing the disposable stack. It includes the last stage, the number of completed case outcomes observed at the last poll and, when available, the HTTP status and an allowlisted error code. Once the budget identity exists, the script attempts read-only snapshots of usage totals and call states. It never repeats generation or indexing for diagnostics. Cleanup failure is reported separately.

Save the receipt locally. A missing or null ledger, missing cost field, unknown usage, STARTED calls or an interrupted run can leave charges unresolved. Counts reflect the local ledger at observation time. A request may have reached the provider even if no case finished. Check the provider project usage for the run interval before authorizing any new paid test. Never paste keys, request bodies or container logs.

Use the stable pilot IDs to locate findings in the printed JSON. A positive case passes when Hybrid ranks the gold passage first and all claims have supported citations. Both variants must return no context on negative cases. REVIEW flags mismatches. A ledger mismatch or incomplete report stops the run. The disposable stack is removed at exit, so retain the sanitized output. The pending count indicates judgments requiring independent review. Pilot approvals use synthetic identities and provide no academic sign-off.

A production baseline needs 200 independently approved labels, actual provider results, completed human review, reconciled costs and stable corpus/model versions. No new thresholds are set by this change. Disable judge flags to stop new evaluation generation. Keep audit records and migrations in place.

The Content integration test uses a disposable database, mock embeddings and mock judgments. It exercises 200 fixture approvals, 400 variant rows, 180 cases with evidence and 20 without, 360 judgments, 72 sampled reviews and 40 cases per purpose. The separate overlap test requires 47 distinct reviews for 40 samples and 12 disputes with 5 overlaps. The simulated approvals and local test IDs must never be reused as reviewed IELTS labels.

For planning only, 200 fresh query embeddings and two calls for each of 360 generated answers would consume 920 provider calls before ingestion, retries or unexpected hits. Estimate spend from the measured token distribution and current rate cards before requesting any larger run. The single-case pilot budget does not cover a full run.
