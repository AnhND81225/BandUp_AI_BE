# Package refactor — directory-first scope

Owner request 08/12/2026: implement directory restructuring first, using the attached architecture requirements. [Issue](https://github.com/AnhND81225/BandUp_AI_BE/issues/17). Branch `refactor-service-packages`, rebased on merged M9 main `c78107030ef385c9f031cc73d8441d489738ce6f` (PR16). Its source tree is identical to the verified M9 head `10b4c0498e049ba54535ad0bc7d7aca85e06221e`; target the scoped PR at `main`. No merge/deployment/M10 is authorized by this task.

## Discovery and design

Audited all 118 main Java files and 24 tests across five domain services plus Gateway, their imports/callers, root launchers, provider alternatives, shared stores, Content/RAG coupling and isolated PDF execution. Baseline `JAVA_HOME=<JDK21> ./mvnw -B verify` passed before edits. Feature-based target conventions and reasons are in [ARCHITECTURE.md](../../ARCHITECTURE.md).

Preserve behavior first: move existing classes/tests and update imports/accessibility, remove package dependency cycles through existing contract/helper ownership. Do not introduce a new service, layer framework, interface per class or unrelated business rewrite. Existing combined controllers are explicit follow-up debt, not falsely reported as fully separated use cases.

## Acceptance

- Each of six modules compiles and passes existing tests after package moves; final `./mvnw -B clean verify` removes old class files.
- All existing 122 Java tests retained. All 28 SQL migrations and runtime/config/contract files identical to baseline. No secret-env read/write, volume reset, paid call, future milestone or suppressed check.
- No package import cycle/direct cross-service Java reference/root feature class. Executable stdlib checks are included in existing CI discovery without workflow/POM changes.
- Contract validation and isolated Docker/native Chrome acceptance cover component discovery, method-security proxies, DTOs, PDF child/fat-JAR launch, RAG and M9 operations with synthetic data.
- Record exact old/new paths, build/test/scan evidence, residual risks and backout. Create scoped PR and sync validated branch to Downloads/java, preserving owner files/env. Stop for review.

## Business rules and risk

No business rule is changed. Regression coverage preserves BR-AUTH-02/03/05/07/08/09/10, BR-AI-07/08/11/12, BR-EVT-01–07, BR-ERR-01–19 and existing rights/review/calibration gates. Their existing endpoint/security/quota/negative/event/privacy tests remain the source of behavioral evidence; package checks are structural evidence only.

Risks are Java access across packages, Spring scanning/proxies, test root discovery, provider DTO binding and isolated PDF launch. Keep root application FQCNs unchanged and validate the packaged stack. No migration/backout SQL exists: revert this refactor or redeploy the prior build, keeping all DB histories/volumes. API/event/env/Docker/workflow definitions remain identical.
