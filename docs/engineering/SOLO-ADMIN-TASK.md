# Solo administrator follow-up — 11/12/2026

Owner approved reducing account management to Admin/Learner and permitting the same owner
to create and explicitly confirm Writing practice. This supersedes independent-author/reviewer
requirements only for the new OWNER_APPROVAL practice path. It is not M10b or a scoring release.

- Provision one composite client role `bandup-admin.ADMIN` containing existing human grants
  and learner/content realm roles. Keep legacy realm ADMIN inert for mutations. Do not add
  worker grants, automatically elevate existing users, or run owner bootstrap from the agent.
- Retain granular grants as internal/legacy compatibility contracts. Present Admin access as
  one role, protect self changes, and retain fresh authentication, CSRF, audit and observed-state
  checks when granting/revoking Admin to another human account.
- Import at most 20 bounded Writing Task 1/2 prompts as immutable owner drafts. No provider
  calls. Show full prompt previews; publication requires explicit content and permitted-display
  confirmations, optimistic version and idempotency. Confirmation evidence is generated server-side;
  no typed publication reason is required. Record the actual owner,
  version/hash and OWNER_APPROVAL; never create independent-review evidence.
- Add Content V9 only. Existing migrations/volumes, immutable history, original sources,
  published indexes and private learner data remain preserved. Owner-confirmed practice is
  excluded from independently reviewed diagnostic/transfer banks and calibration/evaluation.
- Verify isolated authorization/lifecycle/migration tests, real Keycloak composite expansion,
  FE API/behavior/responsive checks, repository formatting and contracts. Use fake providers
  and generated disposable identities only; FE builds set envDir:false.

Stop with paired PRs and test evidence. Owner performs real provisioning and deployment.
