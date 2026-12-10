# Direct administrator RAG uploads — 10/12/2026

Owner explicitly chose “Upload → index → use immediately” and removed manual source/content
review for files supplied by administrators. This scoped decision supersedes the reviewed-upload
requirement for the new direct-upload endpoint; it does not authorize M10b, a service rewrite,
provider calls by the agent, merge or deployment.

## User behavior

Admin → Content → Documents for AI accepts a TXT, Markdown or text PDF and one Upload and
index action. There are no author, license, source, taxonomy or reviewer inputs. Once all vectors
are successfully stored, the initial index is automatically made active and available as supporting
RAG context. Pending/partial/failed work remains unavailable. The UI polls processing jobs and
shows real indexed/total sections. Retry is explicit; failed requests are not replayed automatically.
Removal immediately revokes shared retrieval and citation release, retaining immutable history.
An explicitly removed file can be uploaded again with a new command key.

Existing reviewed authoring/generation controls remain available inside Advanced content
workflows. The existing reviewed learner library, task bank, answer keys, calibration and hybrid
promotion gates retain their semantics; an upload is not expert review or mastery evidence.

## Implementation and policy

- `POST /api/v1/admin/content/knowledge/uploads` accepts fileName/format/base64 only and returns
  202 plus authoritative upload/job/index status. GET lists the latest100 uploads. Both require
  KNOWLEDGE_PUBLISHER at HTTP and method boundaries; normal authors/learners cannot bypass it.
  Existing Gateway live identity, CSRF and abuse caps apply. Responses are no-store.
- Reuse existing bounded parser (5MB,20PDF pages,20 semantic chunks), private parsed-text
  persistence, chunk writer, vector model/dimension validation, ingestion lease, metered AI Tutor
  embedding calls and publisher retry/removal APIs. No new provider, DB or domain service.
- Record source provenance automatically with `ADMIN_UPLOADED`, not VERIFIED. No checked_at,
  reviewer, fabricated rights evidence or review row is created. Immutable document versions
  carry `publication_policy=ADMIN_UPLOAD`, no reviewer/skill assignment and general_context=true.
  Language `und` means undetermined; no automatic language/taxonomy classifier is claimed.
- General context can support both tracks/skills/languages in exact and hybrid retrieval. Existing
  scoped reviewed documents keep their filters. Both branches and citation verification enforce
  published/active state, permitted usages, source revocation/expiry and matching vector model.
  General uploaded context does not enter the separately reviewed public knowledge library or
  graded task bank, and never counts as independent evaluation-case approval/calibration.
- Index completion acquires the same corpus-control lock as revocation, rechecks authorization
  after provider I/O and activates only the initial complete direct-upload index atomically with
  job completion. Reindex/shadow promotion is not auto-approved. Audit identifies the uploader
  and automatic-publication policy without posing as an independent reviewer.
- Deduplicate by actor plus normalized content/filename/format under an advisory lock, in
  addition to command-key idempotency. Duplicate/unknown retries cannot create a second active
  ingestion or silently spend again. Existing upstream unknown-provider-outcome policy remains.

## Migration and rollback

Only Content V8 is added; V1–V7 and all other applied migration files remain byte-identical.
V8 extends the source-state constraint and adds publication_policy/general_context. Reviewer
and skill may be null only under ADMIN_UPLOAD; INDEPENDENT_REVIEW still requires both.
No taxonomy node, original payload/hash/index pointer, volume or existing user is replaced.
The populated upgrade test verifies old payloads/active vectors and default review policy.

Backout: deploy the previous app, retain V8 and volumes, and revoke uploaded sources through
the authorized operation if withdrawing them. Do not delete Flyway history or rewrite migrations.
Older reviewed-only retrieval excludes ADMIN_UPLOADED sources. The new parser/worker uses
no existing source import as an automatic-review shortcut.

## Local evidence

- Java21 full reactor verify passed; Content was rerun after final reviewed-library preservation.
  Current Surefire reports:164 tests,0 failures/errors/skips. Content39 includes direct upload,
  partial-index exclusion, cross-track/language exact+hybrid retrieval, citation revocation,
  duplicate/conflicting commands, provider failure/retry, queued removal, authorization and
  populated forward migration. Chunked HTTP bounds cover both import and upload routes.
- 20 Python checks and secret-filename/ignore guard pass. Existing architecture checks pass.
- FE lint, formatting, build with Vite envDir:false,43 API+7 Admin+4 legacy checks pass.
- `tests/rag-upload-ui.mjs`: responsive390/768/1440, file-only inputs, CSRF, processing polling,
  no premature availability, explicit retry/removal/cancel, failed writes, malformed/read-error
  recovery and viewer denial pass. Synthetic mobile/desktop screenshots were inspected.
- All14 OpenAPI descriptions validate (23 CLI style warnings). Knowledge contract is1.1.0;
  existing learner-library DTOs remain unchanged.
- Existing M7 native CI rehearsal now covers publisher upload, automatic index/publication,
  cross-track/language preview and immediate removal with declared fake providers. Native CI
  belongs to its exact PR head; local unit/fixture evidence is not presented as a live-provider run.

No env file or owner stack was read/launched/modified, no provider key prompted and no paid
call made. FE verification uses envDir:false. Real provider operation, content correctness and
grading/corpus calibration are not self-certified by these synthetic checks. The owner applies
the reviewed release and V8 through the usual startup/deployment process; no owner launch,
merge or deployment was performed by the agent.

## CI follow-up — 11/12/2026

BE PR24 run48598878724 passed direct upload/index/retrieval/removal but failed the later
native privacy deletion assertion. That assertion now reports only HTTP status and an
allowlisted problem code, retaining strict HTTP200 and all privacy/reauthentication checks.
The original error did not reproduce: all four jobs passed on bd40e3f in
[run48601648975](https://github.com/AnhND81225/BandUp_AI_BE/actions/runs/48601648975),
including complete native Docker/Chrome, operations and Speaking acceptance. Root cause
is unconfirmed; this is a successful rerun with better diagnostics, not a proven fix for
an identified privacy defect. See current PR checks for the final documentation head.
