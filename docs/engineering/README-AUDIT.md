# BandUp AI documentation audit

Reviewed on 16 December 2026 against the M11e checkouts of [Backend at fdae6d0](https://github.com/AnhND81225/BandUp_AI_BE/tree/fdae6d0a69e3f9e7aacaac12c116bd1b9920fccf) and [Frontend at 3ed1d72](https://github.com/AnhND81225/BandUp_AI_FE/tree/3ed1d72d7726d4312d2cf8adf6a34a5f74dd7e2d). These identify the source inspected before documentation edits. Branch contents and deployed releases can differ.

## Corrections and evidence

| Area | Finding | Implementation evidence |
| --- | --- | --- |
| Release scope | Older introductions stopped at M10a and included historical milestone pauses. Both checkouts include M10b–e and M11 Journey functionality. Several screens still have limited coverage | [Route manifest][routes], [Learning Profile](../../services/learning-profile-service/src/main/java/com/bandup/profile/learning/), [Journey notes](M11-JOURNEY.md) |
| Progress | A target, activity streak, assisted repair and independent mastery have distinct meanings. No conversion from skill accuracy to band is documented | [Adaptive rules](../../services/learning-profile-service/src/main/java/com/bandup/profile/learning/AdaptiveRules.java), [profile tests](../../services/learning-profile-service/src/test/java/com/bandup/profile/learning/) |
| Authentication | Java Gateway owns the browser session. Express forwards requests in development. Backend grants and ownership checks remain authoritative | [Gateway security](../../gateway/src/main/java/com/bandup/gateway/security/), [proxy][proxy], [client][client] |
| Delivery | Outbox publication can repeat. The assessment consumer deduplicates, retries processing failures and records invalid envelopes in a database quarantine | [Relay](../../services/practice-service/src/main/java/com/bandup/practice/messaging/OutboxRelay.java), [consumer](../../services/assessment-service/src/main/java/com/bandup/assessment/messaging/AttemptConsumer.java) |
| Retrieval | Vector search and hybrid fusion coexist. Hybrid requires a policy decision and query text. Uploaded sources do not automatically satisfy independent content review | [Search and evaluation](../../services/content-service/src/main/java/com/bandup/content/rag/), [upload rules](RAG-DIRECT-UPLOAD-HANDOFF.md) |
| AI | Structured responses and evidence checks constrain output. Simulated jobs, estimated costs and retrieved quotes cannot certify model quality or billing accuracy | [Providers](../../services/ai-tutor-service/src/main/java/com/bandup/aitutor/provider/), [jobs](../../services/ai-tutor-service/src/main/java/com/bandup/aitutor/job/), [usage](../../services/ai-tutor-service/src/main/java/com/bandup/aitutor/usage/) |
| Operations | The active admin view loads permissions. The legacy console and browser fixtures are unsuitable as proof of live operations | [Admin entry][admin], [operator controls][controls], [AI admin API](../../services/ai-tutor-service/src/main/java/com/bandup/aitutor/operations/AiAdminController.java) |
| Release | Manual image publication and Compose templates exist. No external cloud infrastructure or successful production rollout was verified | [Release workflow](../../.github/workflows/release-staging.yml), [runbook](M9-OPERATIONS.md) |

## Verification boundaries

- Compared setup examples with the launcher, package scripts, workflow files and test harnesses. Checked shell syntax with `sh -n scripts/run-local.sh`. The owner stack, provider calls and full acceptance suite were outside this documentation run.
- `npm run contracts --prefix scripts/browser` completed with 25 warnings. OpenAPI linting does not check every handler against a running server. Keep draft contracts separate from current ones.
- Rendered three backend diagrams and one frontend diagram with Mermaid 11 in headless Chrome. Checked relative paths, pinned cross-repository paths and image references locally. Remote visibility depends on repository access.
- Reviewed screenshots from the built frontend with synthetic HTTP responses. The lesson capture follows **Continue learning** in the [Journey harness][harness]. These images do not establish real provider performance or a populated production catalog.
- Reviewed changed documentation and images for sensitive content. No secret configuration was opened. No changes to runtime code, dependencies, migrations or release settings.

## Human verification still needed

Confirm reader access to both repositories, cold startup and upgrades on the intended host. Before a pilot, verify content rights, reviewer independence, calibration, provider quality and billing with authorized data. Check keyboard and screen-reader behavior, TLS, mail delivery, monitoring, backups and restoration in the target environment. See [status](STATUS.md) for the wider release record.

## Files in scope

- Backend — [README](../../README.md) and this audit.
- Frontend — `README.md` and six files under `docs/screenshots/` named `journey.png`, `session.png`, `assessment.png`, `mistake-dna.png`, `my-progress.png` and `admin.png`.

[routes]: https://github.com/AnhND81225/BandUp_AI_FE/blob/3ed1d72d7726d4312d2cf8adf6a34a5f74dd7e2d/src/services/routes.ts
[proxy]: https://github.com/AnhND81225/BandUp_AI_FE/blob/3ed1d72d7726d4312d2cf8adf6a34a5f74dd7e2d/server.ts
[client]: https://github.com/AnhND81225/BandUp_AI_FE/blob/3ed1d72d7726d4312d2cf8adf6a34a5f74dd7e2d/src/services/api.ts
[admin]: https://github.com/AnhND81225/BandUp_AI_FE/blob/3ed1d72d7726d4312d2cf8adf6a34a5f74dd7e2d/src/features/admin/AdminAccessView.tsx
[controls]: https://github.com/AnhND81225/BandUp_AI_FE/blob/3ed1d72d7726d4312d2cf8adf6a34a5f74dd7e2d/src/features/admin/AiOperationsView.tsx
[harness]: https://github.com/AnhND81225/BandUp_AI_FE/blob/3ed1d72d7726d4312d2cf8adf6a34a5f74dd7e2d/tests/journey-ui.mjs
