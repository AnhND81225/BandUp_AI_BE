# IntelliJ backend startup — 10/12/2026

Owner requested BE starts with Run. Branch `dev-intellij-run` starts at merged M10a BE20/main `35eff8b9ebf18d115d1360ff3377ec80c2814965`. This is local developer tooling, not a new milestone/service or a production release.

## Behavior

Open BE as the IntelliJ project and choose **BandUp Backend** → Run. The shared `.run` Shell Script configuration delegates to `scripts/run-local.sh --backend-only`. It starts the existing Gateway, five domain services and six dependencies, waits for readiness and leaves FE/port 3000 alone. **BandUp Full App** preserves the earlier full-stack launcher. **BandUp Backend - Stop** stops only those 12 backend containers in the same Compose project, retaining FE and volumes.

On macOS the launcher can open Docker Desktop if its daemon is unavailable, with a bounded 60 readiness-poll limit. It adds common Homebrew/Docker CLI locations for Finder-launched IDEs, validates command availability and propagates startup failures without claiming readiness or deleting partial state. Build/start readiness uses the native Compose wait timeout 300s. Run exits after readiness; containers keep running until Stop Backend is selected.

Existing `.env` is passed directly to Docker as before; no shell sourcing, key copying into IDE, env edits or configuration dumps. Missing env creation still uses the approved one-time initializer with blank provider keys. Stop does not initialize new config. No application Java, POM, API, migration, service boundary or production gate changes. BR-AUTH/ownership, corpus/calibration/retention and paid-provider opt-in remain unchanged.

## Verification

- Actual installed IntelliJ 2025.3.1 Shell scripts plugin inspected read-only: configuration type and serialized field names match these XML files. No IDE workspace settings/secret file was read or changed. GUI Run with owner runtime secrets was not executed by the agent.
- `sh -n scripts/run-local.sh` — PASS.
- `python3 -m unittest discover -s scripts -p 'test_*.py'` — 18 PASS, including 9 new launcher/config cases. Temporary project paths include spaces. Docker/open/uname/sleep are fakes for launcher tests; existing synthetic env bytes are preserved. Cases cover backend/full/stop selection, Mac startup and bounded timeout, daemon/app/build failure, invalid arguments and no embedded IDE environment values.
- `python3 scripts/check-secret-boundaries.py` — PASS; existing ignore/security rules unchanged.
- `python3 scripts/local-ready-check.py --backend-only` — PASS against a randomly named isolated Compose project with generated in-memory credentials, blank provider keys, temporary loopback ports and explicit `--env-file /dev/null`. Exactly 12 healthy backend containers, no frontend; anonymous BFF HTTP 200, private S3, Mailpit SMTP, fresh bounded policies and zero provider usage. Stop/start retains the existing test volumes and restores BFF readiness. Only that disposable project's containers/volumes were cleaned up. Owner containers and existing secret env files were not touched.

Shared configuration support follows [JetBrains Shell Script Run documentation](https://www.jetbrains.com/help/idea/run-debug-configuration-shell-script.html). These are Docker-backed Run configurations; application debugging still follows the existing per-service boundaries.

The first CI attempt passed 152 Java tests, 18 Python tests, contracts and security, then failed at the existing M9 quarantine restore's first version query. Its Unix-socket readiness probe can observe the PostgreSQL entrypoint's temporary init server before shutdown/restart; the installed image's entrypoint confirms that temporary server sets `listen_addresses=''`. The rehearsal now probes TCP loopback for the final server and fails explicitly after the same 60-probe bound, before attempting restore. This only changes the disposable test fixture; production restore rules and deployment configuration are unchanged. A fresh isolated native quarantine reached readiness and executed the version query; final CI receipts are recorded on the PR.

## Handoff / backout

Files are synchronized into `Downloads/java/BandUp_AI_BE` and the workspace checkout. Reload the BE project if IntelliJ has not detected the new shared configurations. See LOCAL-SETUP for the three names, URLs and detached-process semantics. First build needs installed Docker/Python and registry/Maven network access; real provider/corpus/staging acceptance remains separate.

Backout: revert this tooling commit/configurations and retain the current volumes/env. No DB rollback or service rebuild is required for backout. Stop at PR handoff; no automatic merge or M10b.
