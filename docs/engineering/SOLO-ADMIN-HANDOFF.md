# Solo administrator handoff — 11/12/2026

Paired branches: `solo-admin`, based on BE main5785d89 and FE origin/main7c1c2e2.
This is the owner-approved simplification follow-up, not M10b. No merge/deployment is included.

Owner follow-up 11/12/2026: BE25 / main a07e7ce and FE34 / main143be8c are merged.
Paired `writing-publish-confirmation` branches remove typed reasons for Writing publication.
Both explicit acknowledgements remain required. The server automatically records confirmation
flags and content version/hash in review/audit evidence; actor and timestamp remain in their
existing columns. Optional legacy reason input is bounded and ignored as evidence, retaining
old-client compatibility. No new migration or historical audit rewrite is needed. This follow-up
still stops before merge/deployment or live owner-stack operations.

Owner follow-up 14/12/2026: owner requested selecting multiple Writing drafts together. The
`writing-bulk-publish` FE change reuses existing publication endpoints; this BE branch updates
scope/spec/status/evidence only. BE26/main4a8cd09 and FE35/main ef8eaf0 are merged baselines.
Select drafts (up to 20), Review selected, inspect all saved prompts and acknowledge both
checks for the displayed set before publication. Selection/preview changes reset confirmations.
Each write keeps its own authorization, expected version, idempotency and audit receipt.
Stop on the first unconfirmed result and distinguish Published / Not confirmed / Not attempted;
refresh saved state before retrying remaining drafts. Published/retired rows are not selectable.
There is no new batch API, all-or-nothing transaction, migration or automatic write replay.
Local FE checks: 58 tests plus responsive practice/Admin Chrome suites pass. No backend Java
rerun is claimed for this documentation-only change. Existing 32 migration bytes remain unchanged.

## Delivered behavior

- Admin/Learner account presentation, backed by additive client composite `bandup-admin.ADMIN`.
  It includes existing human permissions, CONTENT_AUTHOR/CONTENT_REVIEWER and LEARNER;
  it excludes worker/service permissions. Legacy realm ADMIN does not gain mutation access.
- Existing granular grants continue to work. Account lookup advertises only Admin; self,
  inherited access, fresh authentication, CSRF, durable audit and observed-state protections
  remain. Revoking Admin leaves separately assigned granular grants intact and visible.
- Content → Writing practice imports bounded JSON packs (1–20 prompts), with full prompt
  previews and explicit import. The bundled starter pack has 8 Task 2 and 2 text-only Task 1
  prompts copied from original pending-review seeds; no official/independent approval is claimed.
- Each immutable saved draft requires explicit human content and permitted-display confirmations,
  expected version and idempotency key. One actual owner may confirm their own draft;
  another owner cannot publish it. Evidence records OWNER_APPROVAL, actual owner and content hash.
  Source rights become OWNER_CONFIRMED, not VERIFIED. Revoked sources cannot be republished.
- Published practice appears in Learning Hub, labeled Owner-confirmed practice. Advanced content
  workflows retain the existing Retire revision action for published owner practice. Unknown
  mutation results require reopening saved state; there is no automatic write replay.
- RAG documents, owner Writing tasks and independently reviewed measurement banks stay distinct.
  Owner practice cannot be the Writing reference in diagnostic/transfer banks. Independent rights,
  source revocation, ownership, usage budgets, objective banks and scoring/calibration gates remain.

## Upgrade and owner operation

All 31 existing migrations are unchanged. Content V9 adds approval-policy provenance and a
specific self-confirmation constraint for Writing only; existing rows retain INDEPENDENT_REVIEW.
A populated Content V8 upgrade test preserves published payloads, review history, active pointers
and ADMIN_UPLOADED sources. Older application code will not expose OWNER_CONFIRMED tasks;
rollback application code only after considering this behavior, retaining V9 and its data.

After paired PR approval and an owner-operated local update, use the existing interactive setup:

```sh
python3 scripts/bootstrap-bandup-admin.py --email YOUR_VERIFIED_OWNER_EMAIL
```

The email must identify an enabled, verified existing human account. Credentials are entered
privately; no env file is opened or replaced. Existing-realm JSON imports alone do not update
roles. The additive script creates/reuses the Admin composite, delegated management setup and
assigns it only to the selected account. Sign out/in afterward. No account elevation was executed
against the owner's current stack by this coding task.

Then Admin → Content → Download starter pack → select JSON → inspect prompts → Import practice
drafts → Preview each saved prompt → personally acknowledge both checks →
Confirm and publish practice. Each publication is a real owner decision. The ten prompts were
not imported or self-approved in the live owner database by the agent.

## Verification

See verification-solo-admin.json for exact commands and counts. Full Maven reactor passes on
Java21 with disposable PostgreSQL; tests cover role denial, cross-owner denial, idempotency,
source revocation, stale writes, bank exclusion, unchanged migrations and populated upgrades.
Isolated Keycloak26.8.2 verifies effective composite expansion, unchanged learner registration,
PKCE and delegated grant/revoke. FE checks use envDir:false and synthetic APIs only. Chrome
checks cover 390/768/1440 practice/identity/RAG and 320/390/768/1440 Admin layout, acknowledgements,
server previews, CSRF, publication and unknown-outcome recovery. No owner stack, secret env,
provider key or paid AI was used. Corpus, numerical grading and external release gates remain open.
