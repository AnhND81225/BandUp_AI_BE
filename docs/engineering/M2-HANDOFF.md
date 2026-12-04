# M2 Auth/Profile — ready for owner review

M1 was approved and merged on 01/12/2026: BE PR #4 (`e7ab6a9`) and FE PR #4 (`26c0b5f`). M2 implementation is complete on `m2-auth-profile`, pending CI and owner review. Stop here: no M2 merge, deployment or M3 work is authorized.

## Delivered behavior

- Keycloak hosted registration verifies email before setting the password, then provisions LEARNER only. Hosted login, password change/reset and IdP logout are exercised with disposable accounts and a local email sink.
- BFF uses the Boot 4 Redis Session starter and the shared-session authorized-client repository. Refresh after actual access-token expiry and persistence across Gateway restart are verified. Profile routes check live token activity before forwarding; disabled/revoked identity denies requests, and identity outages fail closed with bounded calls. Both resource audience and BFF introspection audience are explicit; no audience compatibility bypass is enabled.
- Resource JWT validation, method/route LEARNER checks, owner from subject and revision checks remain independent of the BFF. Real signed-token tests deny ADMIN, author, reviewer and unprivileged service identities acting without LEARNER. A role never grants another learner's data.
- Explicit skip persists an INCOMPLETE setup acknowledgement; completion/skip are idempotent and increment revision only on the first state change. No diagnostic result or plan is invented.
- Dates cross JSON as local dates. Unchanged expired dates remain editable, replacement dates validate against the saved timezone, and the server computes status/countdown using Java ZoneId consistently. Fractional schema/revision numbers are rejected instead of truncated.
- Optional legacy preference import requires consent, source/schema allowlists, complete preference validation and optimistic revision. A row lock plus owner/source/schema ledger makes import atomic and idempotent. Roles, ownership, estimated scores and progress cannot be imported. Original browser data remains intact.
- FE logout/401 abort protected requests and unmount account data. Drafts in the existing practice preview are separated by verified subject and retained on this device; same-browser account-switch testing edits the actual essay editor and verifies the next account cannot see that draft. Server-owned practice drafts remain M4.

## Executed local verification

- JDK 21 `./mvnw -B verify`: 15 tests, zero failures/errors/skips. Real PostgreSQL/Testcontainers, fresh V1–V3 and upgrade preserving existing preference data, auth/ownership/roles, validation/revision, consent/import atomicity/idempotency, expired-date/UTC-offset handling, identity inactivity/outage and safe errors.
- `python3 scripts/local-check.py --frontend`: PASS. Actual FE/Chrome + Keycloak registration/verification/password reset/change/logout, HttpOnly/SameSite cookie, refresh after expiry, independent devices, Gateway restart, account-switch draft isolation and disabled-account UI clearing. Also signed-token role matrix, private ports/DB permissions, W3C trace, bounded DB outage/readiness/liveness and restart persistence.
- FE lint/build and 17 tests (API/profile/server 9, Admin 7, legacy safety 1): PASS; npm audit reports zero vulnerabilities. Vite's existing native-config `__dirname` warning remains non-blocking.
- Redocly: 3 OpenAPI files valid, 9 pre-existing metadata/redirect warnings, no ignored rules. Implemented Profile/BFF version is 1.2.0.
- Env filename boundary check: PASS. Trivy source/dependency scan: zero Critical vulnerabilities and zero secret findings; secret-bearing env paths excluded. This does not certify container images or the whole system.

Machine-readable evidence: [verification-m2.json](verification-m2.json). Exact-head remote CI is authoritative on the paired PRs; local results do not imply a deployed environment.

## Migration, rollout and backout

V3 adds nullable `onboarding_skipped_at` and the import ledger with an owner FK and unique source/schema key. V1/V2 are unchanged. Keep deployment volumes and user data; correct schema with forward migrations. App backout must retain V3 metadata and verify compatibility before selecting a prior image; no destructive down migration is supplied.

Before a later approved rollout to an existing realm, apply the BFF audience mapper through reviewed Keycloak configuration management. Realm import only configures fresh realms. Users of the former memory-session wiring need a fresh login. Publish BE/OpenAPI 1.2.0 before the paired FE; old FE sessions/tokens may require reauthentication. Redis restart may require login, while Profile data remains in PostgreSQL.

The mail sink is test-only, accepts only `@example.invalid` and has no relay. It is excluded from normal/staging Compose. Real SMTP/TLS, VPS/DNS/SSH, image scans, operational protections and backup/restore remain release gates. No paid provider call, real-user email, provider key access or secret-env edit occurred. Existing provider keys remain for owner-supplied staging configuration.

M3–M10 remain unimplemented. Learning/Admin demo screens remain explicit previews. Private branch protection is unavailable on the current GitHub plan; preserve repo privacy and the owner review gate.

## v4 follow-up
The 02/12/2026 delta supersedes the earlier Admin/operational-rate deferrals within M2. See [M2-V4-HANDOFF.md](M2-V4-HANDOFF.md) and verification-m2-v4.json. Historical results above remain unchanged.
