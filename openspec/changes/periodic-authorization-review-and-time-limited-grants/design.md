# Design

## Context

See `proposal.md` and the capability deltas in `specs/`. Current resource grants live in `kb_space_acl` and `kb_document_acl`; user-role bindings live in `sys_user_role`. Space/document access SQL is partly centralized in `AuthorizationRules.xml` and partly expressed directly in Mapper XML. Functional permissions are resolved from live role bindings in `RolePermissionMapper` and related identity/auth queries. The latest delivered Flyway version is V51. Current management protections include the global role-admin invariant and, when lifecycle protection is active, the independent local emergency-admin invariant.

## Goals / Non-Goals

**Goals:**

- Add one consistent database-time expiry rule to all in-scope grants, with no cross-request cache or scheduler-dependent revocation.
- Keep each review row bound to one concrete grant and preserve review/audit history after the grant is changed or removed.
- Preserve current ACL union semantics, functional permission union semantics, resource boundaries, and administrator safety invariants.
- Provide bounded, cursor-based review reads and explicit, idempotent decisions through existing app/gateway/web layering.

**Non-Goals:**

- Automatically revoke grants solely because a review is overdue.
- Background notifications, external IM delivery, approval chains, automatic renewal, group-member expansion, or a global user-by-user impact report.
- Applying expiry to ordinary non-management role bindings in this phase.
- Changing denial/ACL semantics, document confidentiality rules, or existing authorization diagnostics into a write path.

## Decisions

### 1. Extend existing grant rows and give role bindings stable identities

Add expiry, review due, last-reviewed, and optimistic revision fields to `kb_space_acl` and `kb_document_acl`; `(row id, revision)` identifies a grant generation. Add an independent `grant_id` plus the same lifecycle fields to `sys_user_role`, preserving `(user_id, role_id)` uniqueness and existing joins; `(grant_id, revision)` identifies a role-binding generation. A delete/regrant produces a new relation identity, while explicit reactivation of an expired unique relation increments its revision. Neither path can reuse a prior review receipt. This keeps the existing authorization sources authoritative and avoids a second registry that could disagree with them.

Alternative considered: move every authorization into a new generic grant table. Rejected for this phase because it would rewrite the live permission model and create a new dual-write consistency boundary across resource ACL and role membership.

### 2. Keep mutable current state on the grant and append immutable review events

Current `expires_at`, `review_due_at`, `last_reviewed_at`, and `revision` are stored on each source row. Add an append-only `sys_authorization_review_event` keyed by an immutable event ID and request identity, with fixed columns for source kind, source grant ID/revision, actor, action, timestamp, before/after deadline, and before/after review date. Do not rely on a mutable JSON payload for public audit projection. Existing `sys_identity_audit` continues to receive the approved fixed summary in the same database transaction.

Alternative considered: derive all current state by replaying events. Rejected because each high-volume authorization query would require event reduction and could fail to produce a single current fact under concurrent writes.

### 3. Evaluate expiry at the authorization source using PostgreSQL time

Use `statement_timestamp()` semantics: a grant is active when it has no expiry or `expires_at > statement_timestamp()`. Add this predicate to the shared `AuthorizationRules` fragments and every direct ACL authorization query. Filter expired `sys_user_role` rows before constructing effective role IDs, codes, permissions, emergency facts, and management-invariant facts. Keep administrative history/list projections able to show expired records with an explicit status.

The implementation must inventory direct SQL in `kb-app/src/main/resources/mapper` and annotation queries in auth/space mappers, including search, review eligibility, comments, health scans, subscriptions, answer cards, lifecycle management, diagnostics, and user capability checks. A missed access predicate is a security defect; mock-only SQL assertions are insufficient evidence for rollout.

Alternative considered: a periodic worker that deletes expired rows. Rejected because delay, worker outage, or multi-instance scheduling would make access expiry non-deterministic and erase the source row needed by review history.

### 4. Make permission classification explicit and limited to marked management permissions

Add a server-owned boolean classification to each `Permission` entry indicating whether a user-role binding is within this phase's management-role review/expiry scope. Initial marked codes are every current `identity:*` Permission enum value, `audit:read`, `ai:usage:read`, `ai:audit:read`, `operations:reports:read`, `space:create`, `space:manage-all`, `space:grant-manage`, `parse:deadletter:replay`, `authorization:diagnose`, `authorization:review:read`, `authorization:review:act`, `document:security-level:write`, `document:tag:read`, `document:tag:write`, `search:term:read`, `search:term:write`, `answer:card:write`, `answer:card:review`, `embedding:read`, `embedding:rebuild`, all current knowledge-gap permissions, and `knowledge:health:read`/`knowledge:health:scan`. Classification is stored as an explicit per-code value; it is not inferred from role name, code prefix, or title. Any new permission must make an explicit choice.

When a role's permission set changes, update review scope transactionally: newly qualifying bindings receive a review due date 180 days after that change and an immutable per-binding scope event; bindings retain that event after they leave scope. V52 writes the same scope marker for eligible existing bindings so the query can distinguish them from ordinary bindings assigned after a role exits scope. The queue returns historical out-of-scope bindings with `NOT_EVALUATED`; they cannot be confirmed or changed until the role is again in scope. Keep one-time initial permission seeding consistent with existing migration rules: add `authorization:review:read` and `authorization:review:act` to roles that already have the `ROLE_ADMIN` code at migration time, and include the full directory in future formal bootstrap. Do not re-add a permission after an administrator explicitly revokes it.

Alternative considered: classify all roles or all permissions as management roles. Rejected because it would turn ordinary product role assignment into global governance work and create a large, noisy queue.

### 5. Use one review workflow with domain-specific write authorization

The workbench uses independent `authorization:review:read` and `authorization:review:act` gates. Each operation then checks the existing domain gate: current space manager for space ACL, current owning-space manager for document ACL, plus `space:grant-manage` when revoking manage; `identity:role:read` and `identity:role:assign` for management role bindings. The new review permissions never grant resource management or role assignment by themselves.

Review queries return one direct grant per item, use cursor pagination bound to filters and actor, and return no hidden totals. Confirmation, revoke, and expiry edits lock the source row and compare its revision in the same transaction. Confirming an active limited grant updates review metadata only; it never changes expiry. An expired grant cannot be reactivated by confirmation.

Alternative considered: a separate reviewer-owner table and assignment workflow. Deferred because the current domain already has a responsible manager (resource manager or identity-role manager), and adding another owner hierarchy would create an independent authorization system. The item is omitted from an actor's list once that actor loses the corresponding domain authority.

### 6. Use calculated states and no expiration scheduler

`UPCOMING_REVIEW`, `REVIEW_DUE`, `CONFIRMED`, `EXPIRED`, and `REVOKED` are derived from row fields, event history, and database time; an active grant is upcoming when its review or expiry is within 30 days. Historical role bindings whose role has left management scope return `NOT_EVALUATED` while retaining their authorization status. The initial review cycle is 365 days, selectable values are 90/180/365 days, and an existing grant's first review baseline is 180 days after feature activation. A grant's next review date is capped at its expiry. No scheduled job is needed to transition access; the access predicate takes effect at the exact database-time boundary. No external reminders are included.

Alternative considered: scheduled expiration jobs that mutate grant rows. Rejected for access enforcement; optional future notification jobs may read the same due-date facts without changing authorization state.

### 7. Roll out as an app-owned migration with a forward-compatible rollback boundary

Use the next free Flyway version, expected V52 after confirming the branch baseline. The app migration adds the columns, grant identity, indexes, event table, and explicit one-time permission seed; existing authorization remains no-expiry and receives a first review date at migration time plus 180 days. All app nodes must be drained before the new permission directory and migration are active. Then deploy the new app, gateway routes, and web assets in the existing coordinated order.

Do not reverse V52 or delete review facts on rollback. An older app that does not recognize the new permission codes cannot start while those bindings exist. Rollback therefore means a compatible build that understands the new directory or a forward fix; it does not mean returning to a pre-change binary after permission seeding.

## Risks / Trade-offs

- [Risk] A direct ACL SQL path misses the expiry predicate and continues to authorize after deadline → centralize common rules, inventory all direct SQL, add static SQL-load coverage, and block rollout on real PostgreSQL query tests.
- [Risk] Expiry of a role binding removes the last usable administrator → require permanent bindings for the global administrator invariant and, while lifecycle protection applies, the emergency administrator invariant; test concurrent expiry edits under the existing management lock.
- [Risk] A single initial review date creates a later review spike → use a 180-day baseline grace and bounded pagination; review scheduling/notifications can be refined without changing expiry semantics.
- [Risk] Changing a permission set turns an existing role into a management role → update affected review metadata in the same transaction and preserve prior history.
- [Risk] Database time and API timestamp precision differ → normalize to UTC instants, document boundary precision, and perform all allow/deny checks in PostgreSQL rather than browser time.
- [Risk] Older app binaries reject the newly seeded permission codes → drain old nodes before migration and retain the repository's unknown-permission startup failure rule.

## Migration Plan

1. Confirm V51 is the deployed baseline and take the normal database backup.
2. Add V52 columns/indexes and the append-only event table with Chinese table/field comments. Backfill existing ACL review dates and role-binding review dates to migration time plus 180 days; keep every existing `expires_at` null. For bindings whose roles have an explicitly marked management permission, append a `SCOPE_ENTERED` event marker at the same baseline so later role-scope exits remain distinguishable from ordinary bindings.
3. Add the two permission codes to the server directory and formally seed current `ROLE_ADMIN` once; ensure future bootstrap uses the full catalog and repeated startup never restores a revoked code.
4. Drain pre-change app nodes; deploy all app instances with migration support and expiry-aware authorization SQL before enabling the new UI.
5. Deploy gateway route protections, then web assets; verify role gates, resource gates, review receipts, diagnostics, and no-store behavior.
6. The implementation task list covers process-local tests and static SQL/migration checks. Production readiness remains conditional on a separate release gate for real PostgreSQL migration/concurrency, cross-instance expiry, and browser end-to-end validation; this change does not track or claim those external tests as completed.
7. On rollback, preserve V52 data and permission bindings. Do not run reverse migration or start an app version that rejects the new permission catalog.

## Open Questions

- The initial maximum temporary-grant duration is 365 days, review cycles are 90/180/365 days, and the upcoming window is 30 days. Product owners may lower these values per environment before implementation; increasing the maximum requires an explicit policy decision.
- Whether a future phase should send in-app reminders for upcoming/due reviews is intentionally deferred; the first release exposes the bounded review queue only.
