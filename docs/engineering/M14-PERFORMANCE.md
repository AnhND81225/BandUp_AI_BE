# M14 · Performance engineering and reliability

## Run locally

Use Docker Compose 2.24.4 or later with the existing local-check prerequisites. From the backend repository root run one profile at a time. The duration excludes build, startup, fixture creation, warm-up, graceful shutdown and verification.

| Command | Virtual learners | Timed phase |
| --- | --- | --- |
| `python3 scripts/local-check.py --k6=smoke` | 5 | 1 minute |
| `python3 scripts/local-check.py --k6=load` | 50 | 5 minutes |
| `python3 scripts/local-check.py --k6=stress` | 100 to 200 to 300 | 4 + 4 minutes, then 2 minutes at peak |
| `python3 scripts/local-check.py --k6=spike50` | 10 to 50 to 10 | 3 minutes |
| `python3 scripts/local-check.py --k6=spike100` | 10 to 100 to 10 | 3 minutes |
| `python3 scripts/local-check.py --k6=spike200` | 10 to 200 to 10 | 3 minutes |
| `python3 scripts/local-check.py --k6=spike` | 10 to 300 to 10 | 3 minutes including two 10-second ramps |
| `python3 scripts/local-check.py --k6=soak` | 50 | 30 minutes |

Only smoke runs in CI. Larger profiles are opt-in and can saturate a laptop. Each command creates a new Compose project, generated credentials, loopback ports and disposable databases. There is no target URL flag. The benchmark uses the existing Gateway, native Keycloak login, CSRF, quotas and abuse limits. Provider responses are simulated. No account, database or environment file from the developer stack is required.

## Resource limits and queues

All spike profiles hold ten learners for one minute, ramp up over ten seconds, hold the peak for 40 seconds, ramp down over ten seconds and give the initial ten another minute. Each invocation starts clean. These results measure bursts. Sustained concurrency needs a separate run.

- The base Compose configuration bounds Keycloak at 12 HTTP worker threads, 16 database connections and a 256–768 MiB heap. Password hashing policy and token checks are unchanged. Check host memory and connection budgets before reusing these settings on other machines.
- Gateway isolates live introspection in a pool of 48 connections, with up to 256 pending acquisitions and a two-second acquisition timeout within the existing three-second introspection deadline. It still checks every protected request. No positive authentication result is cached.
- Dashboard reuses the skills checkpoint and groups measurements and achievements once per request inside a read-only transaction.
- The assessment scheduler may start up to 16 jobs per tick. It stops taking work after 500 ms or when the queue is empty. Each job keeps its own lease and transaction boundaries. A slow in-flight job can exceed the time budget.
- The [performance overlay](../../infra/compose.performance.yaml) raises the Profile Hikari maximum to ten and reduces the relay, consumer, assessment and simulated AI delays. The overlay also caps heaps on the shared Docker VM. Domain JVMs use up to 224 MiB each, Gateway 320 MiB, Keycloak 512 MiB and Kafka 320 MiB. Domain services use serial GC and bounded servlet threads. Gateway has smaller Netty arenas. The Spring and Keycloak JVMs use first-tier compilation for short sessions. These sizes and compiler settings are limited to the disposable benchmark. Long-running services and workloads with large media or imports require separate sizing. These settings trade idle polling for shorter queues. Results include these settings and cannot isolate the effect of any individual change.

## Workload

The harness publishes synthetic data using separate test identities, indexes a synthetic document and checks hybrid retrieval once during fixture setup. One extra learner exercises all five paths before the measured phase. The API warm-up trend is separate. HTTP request counts and error rates include login and warm-up. Each measured learner performs one write or lookup workflow on entry.

| Group | Business check |
| --- | --- |
| Reading | Submit answers, wait for assessment, save a word and review the due card |
| Writing | Save a draft, submit, read back the text and require citations from simulated assessment |
| Exam | Submit both timed sections and require a submitted exam |
| Planning | Generate a five-minute plan |
| Knowledge | Look up reviewed material in the library |

Each learner then reads the dashboard, skills, mistakes, today's plan, exams and due vocabulary with a five-second pause between rounds. Reading and Writing also reopen the completed assessment to check that its identity and feedback remain available. Initial polling and subsequent reads have separate latency thresholds. The long profiles primarily measure sustained reads and session continuity. They do not simulate continuous writes, live model latency or browser rendering. The retrieval preflight does not establish vector search capacity.

## Acceptance and diagnosis

- Ordinary API operations must each stay below 500 ms at p95 and 1,000 ms at p99. Login and asynchronous completion have separate timing. Smoke provides few samples on write routes. Use repeated runs on comparable hardware for decisions.
- Unexpected HTTP responses must stay below 1%. Any 401, failed workflow or missing required completion fails the run. Only the assessment poll accepts transient 404 responses, with a 20-second completion budget.
- Each learner must retain the same subject after the 30-second test token lifetime. Each spike requires at least ten confirmations because transient learners may leave early.
- Reading and Writing replay one confirmed submit with the original idempotency key and require the same event ID. After the run, compare the distinct submitted attempt IDs with delivered outbox events, completed evaluations and active profile evidence in the isolated databases. Expect four attempts per five learners plus four warm-up attempts.
- Gateway and Keycloak restarts fail the run. The summary keeps the received, delivered, evaluated and projected counts even if latency fails. Matching IDs only establish consistency for received attempts. The expected count is checked separately.
- Prometheus accepts remote write only inside the test network. The harness checks received request, API and assessment metrics and verifies Grafana provisioned [the dashboard](../../infra/observability/performance/k6.json). Prometheus time trends are seconds. JSON trends are milliseconds. Teardown removes the project's volumes.

## 18 December 2026 · Local spike measurements

The first sweep used the bounded Keycloak pool, Gateway introspection pool, Dashboard changes, worker batches and shorter polling intervals. With the original JVM sizing the 50 and 100 spikes passed, 200 completed 159 workflows and 300 completed 157. Docker emitted an OOM event and exit 137 for Gateway during the 300 spike. The VM had about 48 MiB available at the preceding sample. Keycloak also restarted. This evidence identifies the Gateway failure. It cannot establish why every Keycloak restart occurred.

The next sweep kept the same thresholds, constrained the JVMs on the 8-CPU, 7.75 GiB Docker VM and used a one-second connection acquisition timeout. Every row is a separate run. HTTP totals include warm-up. Max and percentile columns measure successful or expected API responses in milliseconds. Delivery includes four warm-up attempts.

| Peak | Workflows | Unexpected / HTTP | p95 | p99 | Max | Delivered / expected | Result |
| ---: | ---: | ---: | ---: | ---: | ---: | ---: | --- |
| 50 | 50 | 0 / 5,511 | 44 | 99 | 1,058 | 44 / 44 | Pass |
| 100 | 100 | 0 / 9,023 | 207 | 398 | 1,110 | 84 / 84 | Exam list p95 reached 518 ms |
| 200 | 200 | 0 / 13,664 | 775 | 1,603 | 2,032 | 164 / 164 | Latency failed |
| 300 | 273 | 33 / 17,938 | 1,019 | 1,673 | 3,012 | 222 / 244 | HTTP 503s, incomplete workflows and latency failures |

All four runs recorded zero 401s and zero Gateway or Keycloak restarts. Delivered IDs matched the received submission IDs. The 300-user shortfall occurred before all expected attempts could be recorded. There were no missing records between received submissions and active evidence at teardown. The 100-user exam list had only 20 samples. Neither this variation nor a single successful run defines a capacity limit.

### Targeted follow-up at 300

Increasing the Gateway pool acquisition window from one to two seconds within the original three-second overall deadline was followed by 300 completed workflows, 300 post-expiry subject checks and 0 unexpected responses in 20,234 HTTP requests. Practice, outbox, evaluations and profile evidence contained the same 244 distinct attempt IDs. Neither Gateway nor Keycloak restarted. The smoke and lower peak results above predate this adjustment.

The run **failed latency thresholds** with p95 677 ms, p99 1,809 ms and max 2,070 ms. End-to-end assessment averaged 5.31 seconds over 120 timed submissions. Prometheus sampled up to 19 pending Practice database acquisitions with five active connections. This prompted the Practice comparison below. Other services also exceeded latency budgets, so this sample cannot establish a single cause. One run per configuration cannot separate the timeout change from run-to-run variation.

## Practice connection usage

Practice checks Content availability outside the write transaction for attempts and timed exams. It checks the saved command before remote work and repeats the idempotency check under lock. Submission rechecks ownership, draft revision and content identity before writing. Linked Writing stays in the same transaction as the diagnostic and outbox records. Exams check the visible section and any section the submission would reveal, then verify their identities against locked state and enforce the database deadline.

Both local runs used `python3 scripts/local-check.py --k6=spike100`, the same Gateway acquisition timeout of two seconds and five Practice connections. A sampler inside the disposable Grafana container read Practice's internal Actuator Prometheus endpoint approximately once a second from learner preparation through teardown. Mean times use changes in Hikari acquire and usage timer sums divided by changes in their counts. This window includes warm-up and background work. Gauge samples can miss short queues.

| Local spike100 metric | Before | After |
| --- | ---: | ---: |
| Hikari acquisitions | 4,319 | 4,702 |
| Total acquisition time | 1.700 s | 0.077 s |
| Mean / max acquisition | 0.394 / 106.93 ms | 0.016 / 15.08 ms |
| Total connection usage | 8.300 s | 1.329 s |
| Mean / max usage | 1.922 / 226 ms | 0.283 / 95 ms |
| API p95 / p99 | 233 / 571 ms | 32.55 / 64.10 ms |
| HTTP requests | 9,019 | 9,411 |
| Failed latency thresholds | 10 | 0 |

Both runs completed 100 workflows, matched 84 distinct submissions through assessment evidence and recorded zero unexpected HTTP errors, 401s or connection timeouts. Neither run sampled a pending connection. The first run failed k6 thresholds (exit 99). The second passed (exit 0). Preflight reads increase acquisition count while reducing total usage. One pair of runs on a shared VM cannot attribute all API changes to Practice or confirm that the queue at 300 learners has cleared.

## Compare results

Save a verified run before repeating a profile. The harness overwrites the same profile report on each completed run.

```sh
cp artifacts/k6/smoke.json artifacts/k6/baseline.json
python3 scripts/local-check.py --k6=smoke
python3 scripts/k6/compare.py artifacts/k6/baseline.json artifacts/k6/smoke.json
```

Inspect `failures`, `exitCode` and `verified` before interpreting a report. Compare on the same machine and Docker resource limits. The report excludes credentials, request bodies, headers and user identifiers. A failed bootstrap can exit before a report exists. See [implementation status](STATUS.md) for measured evidence.

## Rollback

Remove the performance job and stop using the optional overlay. Revert the base Keycloak settings and the Gateway, Practice, Profile and Assessment changes together to return to the prior runtime behavior. No API or migration rollback is required.
