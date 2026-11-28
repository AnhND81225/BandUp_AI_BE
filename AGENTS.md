# BandUp AI agent instructions

Read [docs/MASTER.md](docs/MASTER.md) first. It is the navigation entry point, not a giant context dump. Select exactly one milestone and read its required documents. Read nearest existing repository instructions before edits. If this file already exists, merge these project-specific directions rather than overwriting existing instructions.

- Do not implement future milestones or silently change architecture/contract.
- Keep gateway and service authorization, per-service DB ownership, versioned API/event schemas, and Flyway migration boundaries. No secrets, production data, or live paid AI in deterministic tests.
- Preserve existing design/screens. Do not replace failing data calls with fake success.
- Verify actual code before claiming tests pass; report commands, evidence, blockers and changed files.
- Update docs/engineering/STATUS.md and applicable spec. Stop for missing prerequisites. Human approval required before next milestone or risky PR merge/deploy.

## Current user scope
Finish M0 only, then stop. Do not implement M1–M10, merge, or deploy without a new user instruction. Apply ponytail full without changing security/env rules; never read/edit secret-bearing env files. Existing keys will be supplied separately for staging.
