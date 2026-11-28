# BandUp AI — M0 audit and contracts

This branch contains only M0 source audit, proposed OpenAPI contracts, ADR, traceability and handoff documentation. No Java backend, infrastructure, learner integration or AI provider is implemented here.

- Start: [M0 handoff](docs/engineering/M0-HANDOFF.md).
- Source baseline: frontend commit 494f16c3376daa949ee7f148e36067460782295a, 18 routes.
- Proposed first contracts: contracts/openapi/profile-v1.draft.json and writing-v1.draft.json.
- User instruction: finish M0 and stop. M1–M10 implementation is paused.
- Existing M1/M2 experimental PR #1 is parked; it is outside this M0 change and must not be merged as M0.

Security/env rules are preserved. No secret-bearing env file was read/edited and no paid AI provider was called. The paired FE M0 patch disables the four anonymous paid routes and fixes the minimum dependency conflict needed for reproducible baseline checks.
