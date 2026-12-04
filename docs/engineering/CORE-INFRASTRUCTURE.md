# Engineering Foundation — Core system and Docker
Version 3.2 | M1 implementation specification. Proposed, not yet executed.

Read [System Architecture](../architecture/SYSTEM-ARCHITECTURE.md), [Data Architecture](../architecture/DATA-ARCHITECTURE.md), [Authentication & Authorization](../security/AUTH-SECURITY.md), [Testing](TESTING-QUALITY.md). M1 implements a working thin foundation, not business logic. M2 completes identity policies. Later milestones activate Kafka, vector retrieval and media.

## M1 engineering work breakdown

| Issue | Deliverable | Verification |
|---|---|---|
| M1.1 Bootstrap | Java 21 toolchain, Maven wrapper/root parent and BOM, gateway + profile skeleton, independently buildable images | Clean checkout Maven verify; framework compatibility documented |
| M1.2 Docker | Multi-stage Dockerfiles, non-root runtime, pinned base images, Compose networking, volumes, health checks | Compose config, build, startup and restart; no production secrets or public DB |
| M1.3 Data | PostgreSQL role/database provisioning, Flyway baseline for profile, Keycloak own schema | Fresh DB + restart + upgrade; cross-DB role denied |
| M1.4 Gateway/network | External gateway, Docker DNS, route table, CORS, service HTTP client | Smoke route through Gateway, internal service inaccessible externally; failed dependency bounded |
| M1.5 Identity infra | Keycloak realm/client template, JWT issuer/audience, sample protected route | Missing/invalid/expired tokens denied; role denial; full registration and RBAC follows M2 |
| M1.6 Common behavior | Problem Details, validation, error mapping, correlation, pagination conventions, OpenAPI | Consistent 400/401/403/404/409/422/429/503; no stacktrace/leaked PII |
| M1.7 Configuration | Spring profiles, .env.example, safe environment precedence, secrets from runtime | dev/test/staging/prod configuration documented; fail fast for missing required config |
| M1.8 Telemetry | Actuator, Micrometer metrics, structured logging, OpenTelemetry trace propagation bootstrap | Correlate Gateway and profile request; minimal health endpoint; telemetry contains no raw learner data |
| M1.9 Testing | JUnit/Mockito, Testcontainers PostgreSQL, HTTP stubs (WireMock or equivalent), security smoke | Tests run without paid AI or remote production dependency |
| M1.10 CI | GitHub Actions compile/test/scan/contract/image build, protected checks | CI passes on clean branch; reproducible build output; no prod deploy yet |

M1.1 → M1.2/3 → M1.4/5 → M1.6/7/8 → M1.9/10, with iterative testing. No need to create empty service deployables for all future domains; create their Dockerfiles and Compose entries when implemented.

## Repository blueprint (paths proposed)

```text
bandup-ai-backend/
  AGENTS.md
  docs/MASTER.md
  pom.xml
  mvnw
  mvnw.cmd
  .mvn/
  gateway/
    pom.xml
    Dockerfile
  services/
    learning-profile-service/
      pom.xml
      Dockerfile
      src/main/resources/db/migration/
    # later: content, practice, assessment, ai-tutor
  contracts/openapi/
  contracts/events/
  infra/
    compose.yaml
    postgres/
      init/
    keycloak/
      realm-export.json
    monitoring/
      prometheus.yml
      otel-collector.yml
      grafana/
  scripts/
    smoke/
  .env.example
  .dockerignore
  .gitignore
  .github/workflows/ci.yml
```

No shared domain entity JAR; only narrowly scoped technical conventions if duplication warrants it. Servlet domain services and Gateway reactive stack may differ; choose compatible framework versions and pin BOMs during M1. No guessed current version numbers.

## Docker Compose and networking

Core services: postgres, keycloak, gateway, learning-profile-service. Run core by default; optional profiles messaging (Kafka M4), cache (Redis when BFF/rate-limit needed; required when using Redis-backed BFF in target environment), media (object storage M10a/M7 if needed), observability (collector/dashboard stack). Add all future service containers only with their milestone. Use separate internal network for data and services; ingress only gateway and identity browser endpoint. Debug host ports only opt-in dev binding to loopback. Gateway routes to service DNS name and container port, not localhost. Managed production equivalents may replace Docker Compose infrastructure.

- Define readiness health checks for DB, service and Keycloak as supported; startup dependency condition is convenience, not substitute for retry/reconnect after restart. Probe process liveness separately from downstream readiness.
- Named volumes for postgres and relevant broker/storage; no accidental destructive down -v in ordinary scripts. Init scripts provision logical DBs/roles for new volumes only; adding DBs later needs explicit non-destructive provisioning script.
- Build Java applications with multi-stage container builds and minimal runtime, non-root process, resource constraints appropriate to host; pin dependency/image versions; no credentials in layers, build args, repository or sample env.
- Per-service HTTP timeouts and bounded retries for safe/idempotent operations only; never auto-retry an unsafe submission without idempotency. Integrate Resilience4j (or equivalent) circuit breaker/bulkhead when real remote service/provider calls appear in M4–M5. No mandatory Eureka or Config Server; Docker DNS and environment configuration suffice initially.
- Configure dev/test/staging/prod profiles. Fail closed on missing auth configuration; no auth bypass in production. Test-only fixtures run isolated with fake AI. External configuration for database credentials, IdP issuer/audience, service clients, origins, quotas, model IDs. Secrets managed by deployment environment.
- OpenAPI route definitions and problem+json mapping. Do not expose protected Swagger/Actuator endpoints publicly in production. Correlation ID, W3C trace context, structured redacted logs, metrics for request duration/error/rate. M9 completes Prometheus/Grafana, collector and centralized log sink (e.g. Loki) plus alerts/runbooks; telemetry vendor choice validated then.

## Proposed executable smoke commands

Run these after implementation, not as proof that current docs already work. Scripts/flags must match actual repository.

```bash
./mvnw verify
docker compose -f infra/compose.yaml config
docker compose -f infra/compose.yaml up -d --build
docker compose -f infra/compose.yaml ps
# invoke agreed gateway readiness/smoke endpoints with and without test token
# restart profile + postgres and verify persisted data, then run smoke tests again
docker compose -f infra/compose.yaml down
```

Do not copy actual tokens to reports. CI verifies clean start and migration; security tests cover wrong issuer, audience, signature, expiration, denied role, direct-route access, and isolated DB roles. Include contract checks and a dependency vulnerability/secret scan. No auto-merge or production credentials in untrusted CI.

## M1 exit gate
- [ ] Full M1.1–M1.10 evidence, clean build, Docker Compose core up, healthy, accessible via intended routes; restart persistence.
- [ ] JWT validation and representative role denial; no direct sensitive endpoint access.
- [ ] Consistent errors, OpenAPI, configuration and database isolation; no secret leak.
- [ ] Automated tests, smoke checks and CI green; correlation across gateway/profile; compatible version manifest.
- [ ] Approved handoff to M2; documented limitations, rollback and next tasks.

Production hardening remains M9; Kubernetes/service mesh/central config server deferred until justified. Do not represent this proposed foundation as deployed.

## M5 pgvector infrastructure delta
Upgrade PostgreSQL image to compatible pinned pgvector-enabled build (same major where possible); verify extension availability, provision only content_db extension with migration/provisioning role, preserve existing volume and logical databases. Backup and test restore first; never down -v or edit applied migration. Testcontainers uses matching extension image for RAG tests; document dimension/model config, health/readiness and rollback. M1 remains intact; no provider key in Content.
