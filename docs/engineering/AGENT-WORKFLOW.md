# BandUp development workflow

Apply ADL to each scoped task: Discover → Plan → Implement → Test → Review → Publish PR → Handoff → Learn.

Ponytail full: understand callers first, reuse existing code, prefer standard/platform capabilities, add the minimum dependency and code needed. Do not introduce generic base controllers, factories, repositories or future service skeletons. Provider ports are justified by deterministic testing. Deliberate shortcuts with a known ceiling must document that ceiling and the upgrade trigger in a `ponytail:` comment.

Security, validation, ownership, data integrity, accessibility and required behavioral checks are never simplified away. Existing `.env`/secret policies must not be weakened. Do not read, edit, move or overwrite secret-bearing env files; templates contain placeholders only. Do not expose credentials in code, Git, logs, browser bundles, reports or prompts. User supplies existing provider keys separately at staging configuration time; no paid provider calls in CI.

Each task records scope/dependencies, acceptance criteria, migration/backout, exact commands/results and unresolved blockers. Review the full diff, including all callers and security implications. Distinguish implemented, verified, PR-open, merged and deployed. Repeated failures require root-cause investigation; do not hide failures, disable checks or loop without bounds. Escalate an external blocker while continuing independent authorized work.

Current authorization: complete M0 only, then stop. M1–M10 implementation is paused. No direct main pushes, merges, deployments, secret-file access or paid provider calls.
