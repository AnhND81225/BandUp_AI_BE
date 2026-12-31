# Testing strategy and definition of done

Version 4.0 | 02/12/2026 | Proposed design; evidence status in MASTER.md.

## Testing and acceptance

- Unit tests: learning rules, mastery, spaced repetition, answer checking, revision state, owner checks.
- Integration: PostgreSQL with Testcontainers, Flyway, Kafka duplicate/outbox recovery, provider mock, object storage.
- UI: Vitest, React component tests, Playwright critical flows, responsive/keyboard/accessibility.
- E2E: user registers, submits writing/speaking, receives evidence-backed feedback, self-corrects, profile updates, targeted task appears.
- Disposable Docker checks use the project tag from the backend runner. The existing Compose teardown handles the temporary stack and its own test volumes. Image cleanup runs only after teardown succeeds. It checks project format, repository allowlist and container references before removing exact tags without force, parent pruning or global cache cleanup. A hard kill can leave resources behind. Run `python3 -m unittest discover -s scripts -p 'test_stack_images.py'` to verify the guards.

- Content gates: rights metadata, answer evidence, correctness, versioning, human review.
- AI eval: human-labeled examples, error precision, rubric agreement, uncertain output, prompt injection, non-hallucinated evidence and repeatability.
- Security: cross-account access, untrusted tool args, deletion, upload validation, admin role, secret scans.
- Performance: P95 endpoint/assessment latency measured; provider cost and failure fallback. No invented metrics.

## Definition of done for every milestone

- [ ] Issue includes ID, dependencies, scope, API changes, migration impact, risk and executable acceptance criteria.
- [ ] Core domain/application unit tests + real PostgreSQL integration tests; Kafka tests when events changed; deterministic AI tests with provider fake. No mandatory paid AI/network call for CI.
- [ ] Contract/schema, auth/ownership, negative-path, idempotency and failure recovery tested where applicable.
- [ ] `./mvnw verify` passes on clean checkout; style/static checks and scans green; secrets absent; no test suppression to make CI pass.
- [ ] Migrations forward tested; compatibility and rollback/backout procedure documented.
- [ ] OpenAPI/event schemas, FE contract fixtures, .env.example, run instructions and this milestone tracker updated.
- [ ] Demonstration with recorded test commands and results; no claims of passing if not actually run. PR identifies unresolved risks and limitations.
- [ ] Human review for auth, data migrations, grading, licensing, production configs and automation permissions.

## Admin Console extension (v3.1)
Admin operations, quota concurrency and RBAC acceptance tests are defined in [ADMIN-CONSOLE](../product/ADMIN-CONSOLE.md).

## Business rule verification
Link test cases and acceptance in PRs to applicable [BR IDs and error codes](../product/BUSINESS-RULES.md). Include independent transfer, assisted/non-assisted evidence, exact error codes and statuses, safe recovery, projection lag/duplicate event, quota denial with no provider call, and sanitized diagnostics as applicable. No fake passing results.

## RAG quality gates
M3 rights/review negative tests; M5 real pgvector integration + deterministic fake provider + review-labeled retrieval golden set; M6 owner scope and independent-transfer E2E; M7 hybrid benchmark, reindex and rollback, adversarial/no-evidence and revocation race. M9 measure actual retrieval p95, quality, cost and recovery in staging; proposed thresholds in KNOWLEDGE-RAG. No evaluation result inferred from docs.
