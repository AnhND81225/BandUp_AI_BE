# Testing strategy and definition of done

Version 3.0 | 28/11/2026 | Proposed design; evidence status in MASTER.md.

## Testing and acceptance

- Unit tests: learning rules, mastery, spaced repetition, answer checking, revision state, owner checks.
- Integration: PostgreSQL with Testcontainers, Flyway, Kafka duplicate/outbox recovery, provider mock, object storage.
- UI: Vitest, React component tests, Playwright critical flows, responsive/keyboard/accessibility.
- E2E: user registers, submits writing/speaking, receives evidence-backed feedback, self-corrects, profile updates, targeted task appears.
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
