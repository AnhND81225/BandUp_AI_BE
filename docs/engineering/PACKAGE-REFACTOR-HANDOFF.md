# Java package refactor handoff

08/12/2026. [PR18](https://github.com/AnhND81225/BandUp_AI_BE/pull/18), [Issue17](https://github.com/AnhND81225/BandUp_AI_BE/issues/17), branch `refactor-service-packages`, base merged M9 main `c78107030ef385c9f031cc73d8441d489738ce6f` (PR16). Its tree equals verified M9 head `10b4c0498e049ba54535ad0bc7d7aca85e06221e`; the scoped refactor PR targets `main`. No milestone merge, deployment or M10 implementation is included.

## Result

All five domain services and Gateway use feature packages under unchanged Spring Boot root application names. Relocated112 production classes and24 existing tests; added only two containers for existing Content DTO/security contracts. Technical components now have explicit persistence/client/security/web/exception/messaging/observability/config ownership, with privacy policy in the privacy feature. No framework, dependency, service or API was added.

See [ARCHITECTURE.md](../../ARCHITECTURE.md) for per-service before/after structures, concrete dependency seams, extension rules and remaining debt. [PACKAGE-REFACTOR-MOVES.json](PACKAGE-REFACTOR-MOVES.json) maps every existing production/test filename, including retained root launchers. New Java files are `content/curation/dto/ContentRequests.java` and `content/security/ContentPermissions.java`. Root `ContentApplication.java` changes only its PDF extractor import.

Changes beyond package/import/accessibility are limited to moving existing Content request records and permissions, moving existing SQL eligibility predicates into ContentStore, moving the import request out of KnowledgeController and moving the unchanged failure classifier from AiEngine to ProviderFailure. KnowledgeParser uses the unchanged root launcher name as a CLI string. Existing strings/SQL/validation values are preserved; the only added production string is that unchanged launcher FQCN.

## Verified local checks

| Check | Result |
|---|---|
| Pre-edit Java21 `./mvnw -B verify` | PASS, existing baseline |
| Post-move Java21 `./mvnw -B clean verify` | PASS:122 tests,0 failures/errors/skips; format/compiler/static gates retained |
| Gateway / Profile / Content / Practice / Assessment / AI | 9 /30 /35 /15 /10 /23 Java tests respectively |
| `python3 -m unittest discover -s scripts -p 'test_*.py'` | PASS:6 checks (3 existing operations,3 architecture) |
| `python3 scripts/check-secret-boundaries.py` | PASS; no secret env tracked |
| `npm run contracts` in scripts/browser | PASS:12 descriptions;22 existing warnings retained, no schema changes |
| Trivy source + packaged JAR dependencies | 0 Critical vulnerabilities; separate all-severity secret scan0 |
| Native Docker + Chrome `--frontend --operations` | PASS: full learner/Admin/RAG/PDF/recovery/monitoring/encrypted restore/controlled erasure acceptance, exit0 |
| Compatibility against base | All28 migration contents/SHA-256 checksums unchanged; runtime resources, POMs, infra, API/events and workflow definitions unchanged |
| Java token audit | 122/142 original source/test bodies identical ignoring package/import/public; remaining20 only documented contract/helper moves and qualified references |

[verification-package-refactor.json](verification-package-refactor.json) records module counts and migration checksums. No old test assertion was disabled or removed. The architecture check rejects import cycles, direct cross-service Java references, flat root classes and source/package path mismatch. Existing CI discovers it without a workflow change.

Native packaged validation passed locally using `python3 scripts/local-check.py --frontend --operations` (exit0). The PR's required `compose-smoke` check provides separate CI evidence: consult its **current exact-head** status. A unit-test pass does not substitute for native acceptance. The harness runs synthetic identities/providers in its own disposable Compose project, covers PDF fat-JAR extraction, Spring discovery/security, browser learner/Admin flows, rights/revocation, DB/service recovery, monitoring, encrypted restore and controlled privacy operations. It never reads an owner env or runs paid AI. It deletes only its own disposable test volumes.

## Review and backout

The directory-first request is implemented; it does not make all legacy controllers thin. Existing SQL-heavy controllers and broad store APIs remain explicit architectural debt in ARCHITECTURE.md. Extract them per capability with transaction/security regression tests when changing their behavior. Logger class paths change with packages; service labels/configuration remain stable.

Regression coverage preserves BR-AUTH-02/03/05/07/08/09/10, BR-AI-07/08/11/12, BR-EVT-01–07, BR-ERR-01–19 and existing rights/review/calibration gates. There is no business policy change or claim of real corpus/provider/staging/pilot validation.

Backout is reverting this code-only PR or redeploying the prior application build. Keep existing databases, Flyway history, volumes, env and IDE/owner files. No SQL rollback or data reset is needed. The validated branch is also handed off to the existing Downloads/java checkout; use Java21 and rebuild after switching package layouts to remove stale compiled classes. Stop for owner review before merge/deployment/further milestone work.
