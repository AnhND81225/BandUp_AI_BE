# Admin Console — AI Operations & Governance
Version 4.0 | 02/12/2026 | Backend integration specification

## Solo operation — 11/12/2026

Permissions & RBAC presents one Admin toggle; new accounts remain Learners. Existing
fine-grained grants are retained internally and visible under advanced details. An owner
runs the existing hidden-credential bootstrap to provision the composite after review.

Content has two separate inputs: Documents for AI uploads supporting RAG context, while
Writing practice imports task packs. Download the ten-prompt starter JSON, select it,
preview prompts, import drafts, then open each saved draft and explicitly confirm content,
permitted display before publication. Audit evidence is recorded automatically. No second human account is required for
this owner-confirmed practice. Select individual saved drafts or select all (up to 20), review
the full saved prompts, acknowledge both checks for the displayed set, then publish the selection.
Requests run sequentially and stop at the first unconfirmed result; per-item results distinguish
confirmed publication, unknown/failure and items not attempted. Changing selection resets the
preview and acknowledgements. Reopen saved state before a new attempt. Published owner practice retains Retire revision under
Advanced content workflows. Learning Hub labels it Owner-confirmed practice. A successful
RAG upload never creates a Writing task. Quotas, operational audit, ownership and independently
reviewed measurement/calibration gates remain unchanged.


## Baseline and scope
Owner reports Admin Console UI added to the existing BandUp AI sidebar, with usage/cost monitoring, jobs (retry/cancel/payload), plan quotas, incidents, RBAC preview switch and operation logs. The original audit describes 16 learner routes before this addition. Exact admin route, UI DTOs and actual behavior are not independently verified; M0 must inspect the new frontend commit and capture fixtures. Preserve current design and existing learner routes; no need to redesign the console. Admin is a separate protected navigation area, not a learner feature. Do not interpret UI completion as live administrative functionality.

## Navigation and screens
Use existing Admin Console layout/tabs where possible; proposed logical sections (route paths reconciled at M0):
| Section | Main information and interactions | Gate |
|---|---|---|
| Overview | Input/output tokens, estimated cost, spend vs budget, jobs success/fail/pending, p95 latency, alerts; time range/environment/model/task filters | M5 read APIs, M8 UI |
| Usage & Costs | Timeseries, breakdown by feature/model/plan, cached input and reasoning token subset when reported, cost estimates vs optional invoice reconciliation, paginated redacted call detail | M5 |
| AI Jobs | Queue, status, owner service, job ID, attempts, timestamps, error codes, duration/usage; retry/cancel where legal; sanitized payload metadata | M5 |
| Quotas & Budgets | Per-plan limits including max output tokens, max input tokens, daily/monthly tokens, calls/concurrency, feature availability; per-user override, global emergency pause | M5 |
| Incidents | Error class, affected job count, severity, time, correlation ID, acknowledge, resolve, links to monitoring; no raw learner data | M9 |
| Access & Audit | Read-only effective role/permissions; audited identity changes through Keycloak-approved workflows, operation logs; dev-only role preview | M2, M8–M9 |
| Content Operations / RAG | Source rights/review, chunks, ingestion status, index version, retrieval trace & quality, generated drafts | M3/M5 basic APIs; M7 advanced; M8 integrated UI |
| Model & Prompt Configuration (optional) | Allowlisted model selection, prompt/rubric versions, change proposal, benchmark/rollback; never show secret or bypass approval | M9 or later |

Prefer time-range Today/7d/30d/custom, explicit timezone and environment. Provide empty/loading/error/partial-data states, last updated time, no fake charts on API errors. Currency USD with optional clearly sourced conversion; avoid claiming real invoice amounts from local estimates. Server pagination and drilldown; destructive actions require confirmation and reason. No unlimited provider retry or raw prompt viewer by default.

## Service boundaries
No sixth Java service needed: Gateway routes /api/v1/admin/** independently; AI Tutor owns call ledger, plan/feature quota and admission policy, model usage summary. Assessment owns assessment jobs, Practice owns speaking/session work, Content owns content/ingestion work. An admin job list can be read-only aggregation via Gateway/BFF or AI Tutor's metadata projection with owning service reference; every mutation is routed to authoritative owning service, not direct DB access. Security/role management Keycloak and scoped application grants. Incident metadata is owned by responsible service/monitoring; audit entries recorded transactionally with admin mutations and optionally projected centrally. No cross-DB joins or shared credentials.

## Usage accounting and budgets (M5)

### Data model (ai_db)
Names proposed, reconcile with existing ai_job/usage_counters mappings before migration:
- ai_call_usage: call_id PK, logical_job_id nullable, attempt_no, provider_request_id nullable/unique when present, owner_subject opaque, environment, feature, model, provider, prompt_version, plan_version, status, started_at, finished_at, input_tokens nullable, output_tokens nullable, total_tokens nullable, cached_input_tokens nullable, reasoning_tokens nullable, audio_seconds nullable, usage_quality (REPORTED/ESTIMATED/UNKNOWN), currency, estimated_cost_decimal nullable, rate_card_version. One record per actual provider call, retries counted separately.
- ai_usage_daily: day_utc, environment, feature, model, plan, totals and counts, updated_at; derived/rebuildable.
- ai_rate_card: model, effective_from, effective_to, currency, per-unit rates and unit basis, source reference, version, audit; no hardcoded current prices.
- ai_quota_policy: scope (GLOBAL/PLAN/USER/FEATURE), scope_key, max requests, token caps, max_input_tokens, max_output_tokens, max_concurrent_jobs, spending cap, time window, enabled, version, effective_at.
- ai_quota_reservation: reservation_id, call_id, subject, applicable policy version, reserved tokens/cost, state (RESERVED/SETTLED/RELEASED/UNKNOWN), expires_at, settled usage. Durable counters with concurrency control. Reconcile expired/stuck reservations conservatively.
- admin_audit_event: id, action, authenticated actor, target type/id, correlation ID, reason, redacted before/after metadata, timestamp, result. Service-owned records; append-only with retention and restricted read.
- incident (M9): id, source, fingerprint, severity, state (OPEN/ACKNOWLEDGED/RESOLVED), first/last seen, count, error code, correlation ref, responsible actor, resolution note.

OpenAI Responses usage reports input and output counts; cached input and reasoning are nested details where available. They are subsets, not additional tokens to sum. Output may include non-visible reasoning tokens; do not treat visible UI text length as output token count. Store exact returned usage when available, including failed/refused/incomplete responses if provided; unknown usage is null, not fabricated zero. Audio/tools/embeddings may use different units and pricing: retain unit-aware accounting; no universal text-token cost formula. For text estimates apply versioned per-unit rates to applicable uncached/cached input and output totals only (avoid counting reasoning twice); price changes must not rewrite historical estimates. Use decimal money, integer token counts. Provider-applied billing may differ from estimates; optional reconciliation with organization cost reports in M9, with separate restricted credential/worker if authorized, never browser or the normal AI key. No live cost claims until real integration.

### Admission flow
1. Authenticate subject, resolve effective plan and feature eligibility server-side; validate request and model allowlist.
2. Apply most restrictive applicable plan/user/global/feature caps (explicit policy for overrides); count input/context, reserve worst-case allowed output and monetary budget atomically against all relevant windows. Limit concurrency, protect against duplicate reservations and race conditions.
3. Deny before provider call if exceeded (429 quota, 403 unavailable feature or policy-defined 503 global pause). Expose a safe retry time and user-facing reason. Queue jobs only if admission/recheck policy permits; never let old queued calls bypass changed limits.
4. Call OpenAI from AI Tutor. Set requested output token cap; configured cap is not guaranteed actual consumption. Persist actual usage after completion; release unused reservation, reconcile unknown/timeouts without assuming zero. No infinite retries; each accepted retry is a separately metered call.
5. Aggregate usage/cost daily; API summary and chart share same filters. Monitor unknown ledger usage, reservations, rollup lag and reconciliation discrepancy.
6. Soft budget alerts at configurable thresholds (e.g. 80/95%); hard stop prevents **new** provider calls, not guaranteed cap on already in-flight calls or external usage. Emergency disable by authorized operator; manual practice remains available.

A plan entitlement is application-owned configuration, not OpenAI subscription. Initial FREE/PRO labels are proposed; no billing/subscription service or charging customers implied. Unknown entitlement defaults safely.

## Job operations
Preserve existing aggregate job state and owner. Add cancellation/retry intent: queued job may cancel atomically; running cancellation is cooperative/best-effort and may still incur provider charges, status CANCEL_REQUESTED until resolved; never falsely mark as canceled before confirmation. Retry eligible transient/failed job only, requires Idempotency-Key, reason, permission, attempts limit, fresh quota and expected revision; new attempt linked to original job, immutable successful results. Prevent double submit/retry, duplicate Kafka processing and double usage rollup. Sanitize payload detail (model, kind, timestamps, schema version, linked opaque IDs, length, usage, safe error codes) rather than exposing essay/transcript, raw model response, prompt internals, keys or authorization headers. No arbitrary execution, free-form replay payload or arbitrary model override. Admin mutation audit includes denied sensitive actions as appropriate.

## Proposed canonical REST API (prefix /api/v1; validate in M0)
| Method & path | Owner / action |
|---|---|
| GET /admin/ai/usage/summary | AI Tutor; metrics for from,to,environment,model,feature,plan |
| GET /admin/ai/usage/timeseries | AI Tutor; same filters + granularity |
| GET /admin/ai/usage/calls | AI Tutor; paginated redacted call ledger |
| GET /admin/ai/jobs | Metadata aggregation; filter status/owner/type/time/cursor |
| GET /admin/ai/jobs/{id} | Scoped metadata detail; resolve owner |
| POST /admin/ai/jobs/{id}/retry | Owner service; idempotency, if-match/version, reason; 202 on acceptance |
| POST /admin/ai/jobs/{id}/cancel | Owner service; reason; 202 if cooperative request |
| GET /admin/ai/quotas | AI Tutor; effective rules and consumption |
| POST /admin/ai/quotas | AI Tutor; create versioned policy |
| PATCH /admin/ai/quotas/{id} | AI Tutor; expected version + reason; audit |
| POST /admin/ai/emergency-pause | AI Tutor; scoped pause with reason/confirmation, version |
| POST /admin/ai/emergency-resume | AI Tutor; explicit authorized resume |
| GET /admin/incidents | Incident read model; paginated filters |
| POST /admin/incidents/{id}/acknowledge | Owner; reason and version |
| POST /admin/incidents/{id}/resolve | Owner; explanation |
| GET /admin/me/permissions | Verified server grant snapshot for controls |
| GET /admin/audit-events | Admin audit read projection, redacted cursor pagination |

Example summary DTO (illustrative data, not actual usage):
```json
{"from":"2026-11-01T00:00:00Z","to":"2026-11-02T00:00:00Z","inputTokens":10000,"outputTokens":3000,"cachedInputTokens":2000,"reasoningTokens":500,"estimatedCost":{"amount":"0.042","currency":"USD"},"requests":20,"unknownUsageRequests":1,"successCount":18,"failedCount":2,"asOf":"2026-11-02T00:01:00Z","isEstimate":true}
```
Counters are known usage only; explicitly show coverage/unknown, not deceptively full totals. Contract uses numeric token counts, decimal serialized money, UTC timestamps and opaque identifiers. Response errors follow API-CONTRACTS. Gateway/admin endpoints deny untrusted clients and enforce service-level fine permissions.

## RBAC and security

Administrative roles are additional narrow Keycloak client roles/grants, not learner-level account switch. Default-deny; no role is accepted from URL, request body, UI dropdown, storage or custom header. Existing ADMIN role grants only explicitly assigned operation permissions; separate content reviewer role rules unchanged.

| Permission | AI_VIEWER | AI_OPERATOR | AI_BUDGET_MANAGER | SECURITY_ADMIN |
|---|:---:|:---:|:---:|:---:|
| Redacted usage and jobs view | yes | yes | yes | optional explicit grant |
| Retry/cancel authorized job | no | yes | no | no |
| Manage quota/budget/emergency pause | no | no | yes | no |
| Acknowledge/resolve incident | no | yes | no | no |
| View operation audit | scoped | scoped | scoped | yes |
| Assign admin roles | no | no | no | yes (controlled IdP workflow) |

Learner has no Admin Console access and no admin API methods. For solo developer, grant owner necessary admin roles explicitly; non-owner never obtains roles through UI. Role preview is permitted in isolated test fixtures or dev/staging preview that cannot change live authorizations; disable/remove shortcut in production. Server always applies actual authenticated grants even when controls visually hidden. Step-up authentication or approval for security/role/quota changes as required, reason/confirm, audit and rollback. No Admin API key in FE/normal AI runtime. Least privilege + security tests for every mutation, CSRF for cookie flow and no sensitive payload exposure.

## Milestone integration
- M0: inspect new admin UI files/routes/DTOs, route guard and mock datasets; owner-reported completion only. Preserve design.
- M2: role mapping, /admin/me/permissions, hidden route/denied navigation, service checks, dev preview isolation tests.
- M5: usage ledger, model pricing version, policy/reservations, admin read APIs, job retry/cancel, audit; enforce quota before any real paid provider access. M5 deliver via backend PR with deterministic mocked provider; use existing UI adapter for essential dashboard once API verified.
- M3/M5: source review and basic indexing/job status, embedding usage tags and safe operational actions. M7: full RAG operations and generation/review; M8 integrated UI.
- M8: wire existing Admin Console tabs to Java APIs; source-of-truth data, pagination, filters, safe actions and error states. No simulated data in production. Verify all admin + learner routes.
- M9: alerting, reconciliation (optional), incident management, audit retention, operational controls and end-to-end adversarial tests, emergency pause/resume recovery.
- M10: extend accounting to audio/media and expanded features without inventing token usage for non-token units.

## Acceptance tests
1. Actual provider mocked usage: input/output and nested subset counts captured once per distinct call; duplicate receipt idempotent, retries separate, unknown usage shown as unknown; daily aggregation matches ledger.
2. Two concurrent calls cannot overspend available reservations; retry consumes its own quota, policy update/disable enforced, timeout reservation reconciled; free/paid plan caps resolved server-side.
3. Learner calls admin routes and direct service endpoints: denied. Viewer may read but cannot retry; operator cannot alter quota; role dropdown cannot change JWT authorities. Admin role change is audited.
4. Job queued cancellation, running cancellation best effort, repeated retry/cancel returns consistent state, no duplicate assessment; output not silently discarded as false success.
5. No raw essay, transcript, secrets, or unredacted prompts in logs/payload display/export. Audit records actor, reason, old/new safe metadata and time.
6. Frontend loading/empty/error/budget alert/time filter; summary and chart align; M9 alert/recovery and real optional reconciliation gap clearly labeled. Tests use fake provider; paid smoke separate and explicitly approved.

References: https://developers.openai.com/api/reference/resources/responses/methods/create ; https://developers.openai.com/api/reference/resources/admin/subresources/organization/subresources/usage/methods/costs

## Knowledge & RAG Operations
See [KNOWLEDGE-RAG](../ai/KNOWLEDGE-RAG.md) for API and state contracts. CONTENT_AUTHOR creates/imports drafts; CONTENT_REVIEWER reviews assigned non-own revisions; explicit publisher permission publishes/revokes with reason; AI_OPERATOR can retry eligible ingest jobs but cannot approve rights, view private learner queries or publish. AI_VIEWER sees aggregated quality/cost only. Debugger accepts synthetic queries and published corpus filters, never arbitrary learner IDs/raw prompts/answer keys. Separate system ingestion budget and learner retrieval usage; per-model/index version display, missing/unknown usage distinct from zero.

## Account access activation — 10/12/2026

Permissions & RBAC now includes controlled exact-email account lookup and application-grant changes for fresh, live SECURITY_ADMIN sessions. Each change requires a reason, confirmation, durable audit intent and effective-role verification. Root provisioning, self and worker changes are excluded; inherited grants remain at their source. No sample RBAC simulator is mounted. See [auth/admin handoff](../engineering/AUTH-ADMIN-HANDOFF.md). This supersedes the read-only limitation above for the scoped account-access endpoints.

## File-only supporting knowledge — 10/12/2026

Content now opens Documents for AI: choose TXT/Markdown/text PDF, Upload and index, observe Processing/Available/Failed, retry explicitly or remove from RAG. No source/license/author/reviewer inputs are required. KNOWLEDGE_PUBLISHER is sufficient; SECURITY_ADMIN alone does not imply upload permission. Availability comes from complete active indexing, not request acceptance. Existing reviewed authoring tools are retained under Advanced content workflows. See [handoff](../engineering/RAG-DIRECT-UPLOAD-HANDOFF.md).
