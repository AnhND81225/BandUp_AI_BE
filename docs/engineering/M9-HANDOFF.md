# M9 local operations checkpoint

Owner authorized07–08/12/2026, approved confirmed request-based export/delete with per-service review and **no automatic age-based deletion**. Owner has no VPS/domains: this is a local engineering checkpoint, not a production/pilot release.

Paired draft PRs: [BE16](https://github.com/AnhND81225/BandUp_AI_BE/pull/16) / [FE19](https://github.com/AnhND81225/BandUp_AI_FE/pull/19). Issues BE15/FE18. Branches `m9-operations`. Stop before merge/deploy/M10. Keys/live calls remain deferred; no secret-bearing env/key file was read or changed.

## Prerequisites preserved

M8 BE14 merged to `89ec038450556608f4e8088a04a7c1d3965903f6`; FE13 plus Vite15/auth-width17 fixes merged to `8c2affda408cee6797541f23753ab74f83362960`, approved exact heads green. M1–M7 merge history remains in M8-HANDOFF. All16 baseline migration files are byte-identical against merged main. Five domain-service boundaries and persistent deployment volumes retained. No M1 rebuild.

## Implementation and rule evidence

| Concern / business rules | Affected files | Evidence |
|---|---|---|
| Private metrics, redaction, unknown usage; BR-ERR-13, BR-AI-11/12 | Six application-ops profiles and security configs; five OperationalMetrics; Kafka consumer binders; compose.observability; Grafana/Prometheus rules | Private9090 socket-only metrics authorization, constant queue/state labels, NaN unknown DB/cost, native consumer lag, rejected-event totals, existing W3C trace regression. Readiness probes corrected for separate management port. Central log/trace hosting remains external. |
| Deduplicated audited incidents; BR-ERR-14/17, BR-AUTH-03/05/07 | IncidentService/Controller, AI V3, ops-monitor realm grants, alert_receiver, Gateway route/caps/session gate; FE OperationsPanel | AiIntegrationTest native PostgreSQL dedup/escalation/version/idempotency/RBAC, two stdlib alert/deploy checks; actual Alertmanager delivery and FE transitions are required native gates. No annotations/private payload forwarded. |
| Authorized owner data workflow; BR-AUTH-02/03/07/08/10 | PrivacyService/Controller/DownloadController; five purpose-bound PrivacyExportController; Profile V5; FE PrivacyPanel/operations adapter; BFF privacy reauth | PrivacyIntegrationTest recent-auth/confirmation/owner404/admin403/version/idempotency/nonce/expiry/partial-stream/recovery tests. FE incomplete/foreign/oversized export rejection and single mutation/version adapter tests. No automatic mutation replay or success before durable evidence. |
| Erasure freeze/replay/retained scope; BR-AUTH-09/10, BR-EVT-01–07 | Five forward privacy-erasure migrations and PrivacyGuard; Assessment/Profile consumers; privacy_process.py | Indexed owner tombstones, app API denial, DB write rejection, no consumer lookup/projection after tombstone; offline operator-only own-DB transactions; per-service audit/receipts; retained scopes explicitly pending. SQL downgrade, online broad erasure endpoint and automatic day-based purge absent. |
| Runtime/staging integrity; BR-AUTH-07, BR-ERR-15/17 | FE Dockerfile/Nginx/container check; BE frontend overlay/TLS template/deploy preflight/manual image workflows; Profile Kafka staging config | Nonroot readonly FE image, no secret build args, private/dotfile/legacy denial, bounded outage RFC9457, TLS syntax rehearsal, all14 immutable image pins and concrete operator evidence before deployment. Profile broker auth/ACL runtime settings now complete. |
| Recovery and image security | database_backup.py, m9_smoke, vector-upgrade-check; postgres-vector and alert-receiver Dockerfiles | Encrypted all6-DB backup/quarantine restore; AEAD/checksum/no-overwrite checks; actual table/vector/migration/role evidence required. CRITICAL gosu/certifi findings remediated by native su-exec and removing unused pip; no scan suppression. Existing PostgreSQL17.12, libc/data layout/vector0.8.7 retained. |

## Verification record

Java21 `./mvnw -B spotless:apply verify`:121 tests,0 failures/errors/skips. Additional targeted PrivacyIntegrationTest replay check passes. FE format/TypeScript/build plus49 tests (38 API,7 Admin,4 legacy) pass.12 OpenAPI specs valid,22 informational warnings. Two stdlib operator boundary checks pass. Source and actual packaged JAR Critical scans and separate all-severity secret scans were clean; final runtime scan/rehearsal receipts are recorded in verification-m9.json once completed. No paid provider call.

Nonroot FE runtime and actual TLS configuration syntax pass with a synthetic self-signed certificate. This does not attest public trusted TLS. Existing-volume upgrade/restore with PostgreSQL17.12/vector and synthetic M3/M4 records passes. Dedicated encrypted six-DB restore preserves a real vector value. Full native Chrome/Keycloak/PG/vector/Kafka/Prometheus/Alertmanager/Grafana rehearsal and exact-head CI remain mandatory before this PR becomes ready for review.

## Rehearsal findings and fixes

| Safe check / expected vs actual | Cause / affected rule | Fix / verification |
|---|---|---|
| Maven RealmPolicyTest expected only four service-account clients; new monitor made five | Test allowlist lagged explicit new scoped client; BR-AUTH-07 | Add monitor to worker allowlist, retain no browser/direct grants/full-scope/realm-role assertions; verify passes. |
| Isolated `local-check --frontend --operations` expected ready application probe; got404/401 while private management was up | Actuator moved to9090; old health path and Gateway allowlist were stale; BR-ERR-15 | Opt-in app `/readyz`/`/livez`, matching private management probes/Compose checks; fresh startup passes. |
| Runtime Trivy expected Critical0; PostgreSQL gosu and receiver pip vendor were flagged | CVE-2025-68121 and CVE-2026-144304; runtime-image security | Replace entrypoint user-switch invocation with installed Alpine su-exec, remove unused pip; verify startup/same-volume/restore and repeat actual image scans. |
| New native privacy fixture expected successful hosted login; got required profile form | Synthetic user lacked required first/last names; no auth policy defect | Supply complete synthetic identity fields, preserve hosted policy and repeat native privacy flow. |

## Recovery and external release gates

See [M9-OPERATIONS](M9-OPERATIONS.md) for exact operator commands, privacy limitations and backup/rollback steps. New migrations are forward-only. Quarantine restore never activates data; current post-backup erasure ledger must be reapplied before writers/broker consumers resume. M8 images cannot be rolled back into service after erasure because they lack tombstone guards. Preserve a compatible prior M9 image or pause and fix forward. No volume reset/drop or stale restore over deployment data.

Real staging/trusted TLS/SMTP/secrets, hosting of central telemetry, approved RPO/RTO/SLO based on real load/provider latency, provider data handling/retention review, retained-copy erasure closure, independent corpus/calibration and consenting human pilot remain open gates. Private branch/environment protections depend on the current GitHub plan; unavailable protections are not represented as enforced. No automatic registry publication, deployment, merge or M10 work was executed.
