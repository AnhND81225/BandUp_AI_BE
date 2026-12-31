# BandUp AI | AI Coach and RAG evaluation

**Scope** · December 2026 · Synthetic IELTS-style exercises · English and Vietnamese · Local Playwright and Docker runs

The longest completed live test covered **80 browser turns across 11 threads** on Coach v5.3. The latest live attempt, v5.4, stopped at turn 20. The v6.0 evidence below comes from offline tests. Independent review of model quality remains open.

## Acceptance summary

| Evidence | Result | What it establishes |
| --- | --- | --- |
| Coach v6.0 offline | 200/200 passed on rerun, USD 0 paid | Application behavior under controlled inputs |
| Coach v5.4 offline | 100/100 passed on the final run | 30 browser submissions, 50 integration turns replayed in Playwright and 20 fault controls |
| Coach v5.3 simulated browser rehearsal | 80/80 turns, 166 simulated requests | The full browser sequence ran through an isolated deployment |
| Coach v5.3 live | 80/80 turns, 166/166 successful calls, 8 review flags | The workflow completed. Content review is pending |
| Coach v5.4 live | 19/80 turns, 41/41 successful calls | A wrong response kind stopped the run despite successful API calls |
| RAG v2 live pilot | One supported claim–citation pair | Evidence binding worked for a single synthetic example |

## Live Coach runs

The 18 retained multi-turn receipts cover **394 completed turns** across repeated scenarios. Five runs reached the end and received `REVIEW`. Thirteen were `INCOMPLETE`. Early stops, setup failures and repeated versions are included. Earlier single-turn checks and the separate RAG pilots are excluded.

**818 of 822 recorded requests succeeded (99.51%).** The ledger counted three failures and one request still marked `STARTED`. Usage and cost were unresolved for four requests, including the three failed calls. The recorded estimates sum to **USD 0.25570586**. This partial sum does not establish the final bill. The request denominator includes embeddings and generation. It cannot measure the percentage of correct answers or uptime.

<details>
<summary>View all 18 live runs, costs and stop reasons</summary>

| Version or attempt | Turns | Successful / recorded calls | Estimated USD | Outcome or stopping point |
| --- | ---: | ---: | ---: | --- |
| Initial | 0/30 | 3/3 | 0.00120878 | reply |
| v1 | 24/30 | 50/51 | 0.03992582 | after-turn-24 · REVIEW |
| v2 | 18/30 | 39/39 | 0.00981286 | reply-19 · AI_OUTPUT_INVALID |
| v3 | 30/30 | 61/61 | 0.01665102 | REVIEW |
| v4 | 6/30 | 15/15 | 0.00383894 | reply-7 · AI_OUTPUT_INVALID |
| v4.1 | 20/30 | 43/43 | 0.01312998 | after-turn-20 |
| v4.2 | 4/30 | 9/10 | 0.00261566 | reply-5 · PW_WAIT |
| v4.3 | 30/30 | 58/58 | 0.01737382 | REVIEW |
| v4.4 | 30/30 | 58/58 | 0.01841302 | REVIEW |
| v4.5 | 13/30 | 29/29 | 0.01039726 | reply-14 · COACH_AGREEMENT_INCONSISTENT |
| v4.6 | 0/30 | 0/1 | Unknown | index-and-login |
| v4.6.1 | 30/30 | 58/58 | 0.01921582 | REVIEW |
| Index setup | 0/80 | 0/1 | Unknown | index-embedding |
| v5.0 | 10/80 | 23/23 | 0.00759798 | reply-11 · RAG_CITATION_INVALID |
| v5.1 | 42/80 | 87/87 | 0.02365274 | reply-43 · COACH_CITATION_VERSION_MISMATCH |
| v5.2 | 38/80 | 78/78 | 0.02106606 | reply-39 · COACH_CITATION_QUOTE_MISMATCH |
| v5.3 | 80/80 | 166/166 | 0.03816308 | REVIEW |
| v5.4 | 19/80 | 41/41 | 0.01264302 | reply-20 · PW_RESPONSE_KIND |

</details>

The separate single-turn checks first stopped twice on invalid evidence. A later run verified citation persistence, peer isolation and source withdrawal but remained under review for a response format mismatch.

The completed v5.3 run included 74 model replies and six local policy decisions. Estimated spend was USD 0.000477 per completed turn or USD 0.000230 per recorded request, including indexing. Nearest-rank p50 and p95 of the 80 saved turn timings were 3,966 and 8,142 ms. These browser timings include application work and polling. The 19 completed v5.4 turns measured 4,160 and 8,292 ms respectively. The incomplete sample excludes the failed turn. Neither run is a load test.

## Failure analysis and v6.0 changes

| Finding | Engineering response | Remaining uncertainty |
| --- | --- | --- |
| v4.x output, context and provider errors | Language and agreement checks, verified history, timeout and indexing diagnostics | Repeated runs can still produce different model outputs |
| v5.0–v5.2 citation failures | Resolve temporary evidence IDs to current server-owned spans. Check the chunk, version and quote | A valid span can still support the wrong inference |
| v5.3 turns 55, 60, 64 and 68 | Offline replay recognized equivalent figures, contrast, verb comparison and Vietnamese wording | Bounded phrase rules can miss other paraphrases |
| v5.3 turns 38, 49, 62 and 76 | Preserve substitution context, refuse unsupported universal claims, ask which draft sentence to compare and treat quoted commands as data | The original replies still require review. All eight targeted simulated checks matched in v5.4 |
| v5.4 turn 20 | The browser expected `INSUFFICIENT_EVIDENCE` for “Does it say how many students ride the bus?” The source gave a grammar example. v6.0 checks for a numeric answer supported by cited digits on explicit quantity requests | The old receipt recorded `PW_RESPONSE_KIND` without the actual kind. The precise provider reply cannot be reconstructed |

In v6.0 a missing numeric value on a recognized lookup triggers the existing server-authored refusal. Quoted questions used as language exercises are excluded from the new requirement. Digit checks cannot establish the correct entity, units or time period. Numbers written as words can lead to conservative refusals.

On live baseline turns 19, 20 and 22, an unexpected `ANSWER` instead of `INSUFFICIENT_EVIDENCE` records the expected and actual kinds and a `KIND` flag for review. The browser can then gather later findings. Policy, privacy, citation integrity, provider, budget and job-state checks remain blocking. Simulated runs still require the expected kind. No automatic paid retry is part of the offline campaign.

## Offline regression design

The v6.0 matrix extends the original 100 cases. All inputs are synthetic. No OpenAI key is required.

| IDs | Scope | Cases |
| --- | --- | ---: |
| B01–B30 | Browser submissions in one conversation, including correction, follow-up, refusal and recovery | 30 |
| C01.1–C10.5 | Ten five-turn backend threads with saved responses replayed in Playwright | 50 |
| F01–F20 | Failure controls including timeouts, session expiry, isolation, budget and duplicate prevention | 20 |
| Q01–Q20 × 5 | Ten English and ten Vietnamese questions, each tested with a missing figure, invented figure, partial number, exact number and quoted exercise | 100 |

The Q cases invoke the backend validator directly. Each tests one comparison, including whether a value such as 42 can be incorrectly extracted from 142. They are not 100 extra model conversations or the independently labeled RAG dataset.

The final v6.0 run passed **200/200 distinct IDs**. All 58 baseline requests were simulated and settled. Turn 20 returned `INSUFFICIENT_EVIDENCE`. The B group recorded p50 1,844 ms and p95 4,201 ms. Supporting checks passed 255 Java tests, 36 Python tests and 14 JavaScript tests. These counts overlap the campaign and should be reported separately.

The first v6.0 run passed 198/200. The Vietnamese question “Dịch vụ bắt đầu năm nào?” was treated as a translation request. A separate browser timeout occurred during reference selection in F08. The revised test uses keyboard activation for session recovery and retains pointer activation in the normal flow.

## Retrieval and citation evaluation

The project owner supplied the two isolated OpenAI pilot results. Each used one synthetic query. The v2 pilot recorded one claim, one exact pair, one supported citation and no missing citation.

| Metric | v1 | v2 | Interpretation |
| --- | ---: | ---: | --- |
| Recall@5 | 1.00 | 1.00 | Fraction of labeled relevant passages retrieved in the top five |
| Precision@5 | 0.20 | 0.20 | One relevant passage per five positions |
| MRR | 1.00 | 1.00 | The first relevant passage ranked first |
| nDCG@10 | 1.00 | 1.00 | Ranking gain relative to the ideal order |
| Faithfulness | 1.00 | 1.00 | The judge found the claim supported by the retrieved material |
| Citation accuracy | 0.00 | 1.00 | The specific claim–citation link passed in v2 |
| Search latency | 9 ms | 11 ms | Retrieval only |
| Estimated USD per pilot | 0.00038336 | 0.00044896 | Four calls per pilot |

Three isolated simulated runs each passed 20 cases. Each exercised 16 evidence questions and four no-context checks with Exact and Hybrid retrieval. Hybrid search p95 was 5, 4 and 4 ms. A separate recovery rehearsal passed 20/20 after two injected publication faults. The 20-case live pilot ended without a verified result. Its scores and cost remain unknown.

A 200-row synthetic import demonstrated capacity. A release baseline still needs independent labels, a frozen corpus and model configuration, completed live evaluations and review of all disagreements plus a stratified 20% sample. No validated IELTS band accuracy, hallucination reduction or production readiness claim follows from these tests.

## Reproduction and evidence

Use the paired backend and frontend checkouts with JDK 21, cached Maven dependencies, Docker, Chrome and the existing frontend and browser dependencies. Run one campaign at a time from the backend root.

```sh
python3 scripts/coach-v6.py
```

Inspect `artifacts/coach-v6/<run>/report.json`, `cases.csv` and `baseline/receipt.json`. The baseline ledger covers the B group only. Simulated token prices do not represent paid spend. The runner rejects command-line options. See the backend files `docs/engineering/COACH-REGRESSION-PLAN.md`, `docs/engineering/M15-COACH.md` and `docs/engineering/RAG-BENCHMARK.md` for protocols. The live table summarizes local `coach-live*/receipt.json` records. Raw replies, screenshots, credentials and private logs are excluded from the public report.

## Portfolio wording

**CV** — Built a bilingual IELTS Coach regression suite with Playwright, Spring Boot and Docker. Tested 200 offline scenarios and completed an 80-turn OpenAI workflow across 11 threads with 166 successful requests and eight quality flags for review.

**Tóm tắt cho báo cáo đồ án** — Hệ thống kiểm thử tách kết quả vận hành API, độ chính xác của trích dẫn và chất lượng câu trả lời. Trong 18 đợt kiểm thử nhiều lượt với OpenAI, hệ thống ghi nhận 394 lượt hội thoại hoàn thành và 818/822 yêu cầu API thành công. Năm đợt đi hết kịch bản nhưng vẫn cần duyệt nội dung. Lần chạy thật gần nhất dừng ở lượt 20 do sai loại phản hồi. Phiên bản v6.0 mới được kiểm tra ngoại tuyến. Chưa đủ dữ liệu để kết luận độ chính xác chung của AI.
