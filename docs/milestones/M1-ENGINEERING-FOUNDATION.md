# M1 — Platform foundation

Status: TODO unless evidence in [tracker](../engineering/STATUS.md).

## Required context (read before coding)

- [Business Rules v1.1](../product/BUSINESS-RULES.md): apply only rules owned by this milestone; proposed parameters remain unapproved until explicitly reviewed.

- [Master](../MASTER.md)
- [STATUS.md](../engineering/STATUS.md)
- [TESTING-QUALITY.md](../engineering/TESTING-QUALITY.md)
- [SYSTEM-ARCHITECTURE.md](../architecture/SYSTEM-ARCHITECTURE.md)
- [DATA-ARCHITECTURE.md](../architecture/DATA-ARCHITECTURE.md)
- [CORE-INFRASTRUCTURE.md](../engineering/CORE-INFRASTRUCTURE.md)
- [AUTH-SECURITY.md](../security/AUTH-SECURITY.md)

## Scope and implementation checklist

Execute M1.1–M1.10 from [CORE-INFRASTRUCTURE](../engineering/CORE-INFRASTRUCTURE.md); all ten sub-issues are part of this milestone.

**Scope:** gateway, local infrastructure, one minimal service, CI. No domain logic yet.

- [ ] Maven wrapper + pinned BOM, Java 21 toolchain, modules and independent Dockerfiles.
- [ ] Compose PostgreSQL, Keycloak, gateway, learning-profile-service; separate identity/app DB users, health checks, deterministic seed configuration and dev-only account.
- [ ] Profile service Flyway baseline; actuator health/readiness restricted; gateway routing and problem response middleware; structured logs with correlation IDs.
- [ ] Configure OIDC issuer/audience and test token validation; explicitly allowlist CORS origin.
- [ ] CI: compile/unit/integration tests with Testcontainers, lint/static analysis, dependency/secret scan, OpenAPI check, image build; .env.example without secrets.

**Checks:** `./mvnw verify`, `docker compose -f infra/compose.yaml up -d --build`, smoke health and token rejection, fresh/migrated DB, CI green. **Exit:** reproducible on a clean machine; unauthorized route returns 401, invalid role denied; no exposed DB/management endpoint in production template.

## Handoff

Update tracker with PR, commit, actual test output, migration/rollback, remaining risks. Do not start next milestone without owner approval.
