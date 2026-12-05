# Code clarity

Keep methods readable and names explicit. Minimal code means fewer concepts and less duplication; do not compress business logic into one-line methods.

- Java21: Google Java Format2.0.0 through Spotless3.12.0. Run ./mvnw spotless:apply; Maven validate/verify checks formatting.
- FE: pinned Prettier3.10.2, npm run format / npm run format:check, checked in CI.
- HTTP controllers validate/map requests and delegate use cases. Repositories/store helpers own bound SQL/serialization; do not inject a controller into another controller or worker.
- Name the operation and its invariants; split lease/IO/commit phases. Keep database transactions short and all paid IO outside them.
- New interfaces need an actual second implementation (provider ports/fakes are justified). No cross-service base-class framework or service boundary change.
- Use typed records for new request/result/domain contracts. Keep compatibility at existing API boundaries; avoid broad unrelated rewrites.
- Preserve security, ownership, errors, idempotency, immutable evidence and migration checksums. Format Java/TS/TSX only; never reformat applied SQL migrations.

M7 separates formatting-only work from behavioral changes so reviewers can inspect each commit independently.
