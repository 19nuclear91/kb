# Design

## Context

See `proposal.md` for the problem and user-confirmed scope. The current radar is a synchronous single-space read in `kb-app`; the existing problem workflow is owned by `kb-app` and currently has no space/document scope or topic. Embedding vectors are stored per indexed chunk in PostgreSQL with an active profile/epoch; `kb-app` already executes HNSW cosine retrieval. The existing personal conflict checker is a separately authorized, explicitly selected full-material model workflow and MUST remain unchanged.

Relevant contracts are captured in the delta specs: `knowledge-health-radar`, `admin-web-knowledge-health`, `knowledge-gaps`, `user-web-knowledge-gaps`, `admin-web-knowledge-gaps`, `functional-authorization`, `user-web-knowledge-conflicts`, and new `knowledge-gap-topics`.

## Goals / Non-Goals

**Goals:**

- Keep the existing six-signal `KNOWLEDGE_HEALTH_V1` endpoint stable and add insights through a separately versioned read/scan contract.
- Keep problem content within its existing participant visibility and return only thresholded aggregate themes to radar readers.
- Reuse the active indexed embedding profile for bounded candidate generation without sending document text to a model.
- Make each score, aggregate and candidate result reproducible from explicit time, scope, topic revision, profile and fixed version facts.

**Non-Goals:**

- No automatic topic classification, cross-space topic report, content correctness claim, knowledge graph, model-based conflict judgment, candidate disposition workflow, document modification or notification.
- No BM25 fallback for semantic scans and no promise that a candidate pair is a duplicate or contradiction.
- No change to the existing personal conflict-check input, ownership, budget, or evidence rules.

## Decisions

### D1. Preserve the V1 radar contract and add a separate insights resource

Leave `/api/admin/spaces/{spaceId}/health-radar` and its six counts/items untouched. Add a separate space-scoped insights read for score/topic aggregates, plus scan start/status/candidate endpoints under the existing admin-space route family. All new reads and errors use `no-store`; each entry point rechecks `knowledge:health:read` and current target-space management. Scan creation additionally checks `knowledge:health:scan`.

This avoids making the existing six-signal query depend on problem intake, scoring, or vector availability. A failure in one insight section can be represented independently without turning the existing radar into a failed or partial `KNOWLEDGE_HEALTH_V1` response.

Alternative considered: append fields to the existing VO and definition version. Rejected because the scan lifecycle and its failure conditions are asynchronous and have different access/data readiness from the existing synchronous six-signal contract.

### D2. Store scope and topic as separate problem facts

Add nullable `space_id` and nullable `document_id` to `kb_knowledge_gap`; `document_id` requires a space. At creation, app services verify the reporter's current read scope, non-archived space, document membership and current read authorization. Persist only IDs, never a title/body/version snapshot. Later relocation does not rewrite `space_id`; document reference visibility is checked at each read. Existing rows remain unbound and are not backfilled.

Add a global `kb_knowledge_gap_topic` catalog with stable ID, normalized globally unique name, enabled flag and version. Do not seed invented topic names. Add nullable current topic and an independent topic revision to the gap, plus append-only topic history and idempotent topic command receipts. The classification transaction locks the gap, checks a non-terminal state, checks current assign-or-handler qualification and topic revision, then writes the current topic/history/receipt atomically. It does not change the workflow state, workflow version, notifications or original text. Topic catalog CRUD is separately authorized by `knowledge:gap:topic:manage`; disabling preserves the ID and historical assignments.

Maintain one singleton catalog state row with a global non-negative revision. A first successful create, rename, enable, or disable increments it exactly once in the same transaction as the topic and command receipt; a matching replay does not increment it. Classification does not change the catalog revision. Insights reads this revision from the same repeatable-read snapshot as the topic aggregation.

Use the catalog's existing stable-identity pattern: NFC-normalized name, bounded text, uniqueness including disabled names, explicit enable/disable, no physical delete. Do not model aliases, hierarchy or multiple topics in this change. These records and new columns require PostgreSQL table and field comments in the migration.

Alternative considered: store a free-text label on each gap. Rejected because it cannot provide stable cross-space aggregation or safe renames. Alternative: mutate the gap's ordinary workflow version/event stream for each classification. Rejected because classification is independent of handling state and must not create notification or status-transition semantics; use a separate classification revision/history instead.

### D3. Aggregate only by fixed scope, creation window and current topic

At one database time anchor, convert to the configured business date and use the 90 consecutive business-date window `[asOfDate - 89 days, asOfDate]` in the configured zone. Group explicitly space-bound, non-WITHDRAWN gaps by their current topic; null topics are omitted. RESOLVED and CLOSED remain historical demand. Apply `COUNT(DISTINCT reporter_user_id) >= 3` before returning any topic row. For qualifying topics return the current name, total gaps and open gaps; do not return reporter identity or any gap text. Disabled topics remain reportable when they still have current assignments, labelled as disabled.

Run the aggregation from gap metadata only, not from entry/event text. The API returns the date window and topic catalog revision so the caller can explain which facts were used. The result is space-bound; no global summary endpoint is introduced.

### D4. Calculate score as an average of two independently scoped dimension scores

For each active document, the maintenance dimension scores `UNASSIGNED`, `NEEDS_REASSIGN`, and `OVERDUE` as 0; `DUE_SOON` as 0.5; and `OK` as 1. Applicability considers only a readable current published version: `EXPIRED`=0, `EXPIRING_SOON`=0.5, `EFFECTIVE` or `OPEN_ENDED`=1. `UNDECLARED`, `NOT_YET_EFFECTIVE`, unreadable versions, and documents with no current published version are not applicability observations. Average within each dimension independently, then average the available dimension means equally. Return a one-decimal 0–100 score; if neither dimension has observations, return no score.

Compute coverage internally as the number of active documents with a readable current published version in an evaluable applicability state divided by active documents. Return only `BROAD` (>=80%), `PARTIAL` (>=50% and <80%), or `LIMITED` (<50%); never return the numerator, denominator or exact ratio. This grade describes applicability coverage, not permission completeness or content correctness.

Alternative considered: combine all observations into a single document-weighted mean. Rejected because many stewardship-only documents could overwhelm the applicable-version dimension; the agreed equal dimension weighting makes the two signal families contribute equally.

### D5. Use an app-owned, leased, bounded scan against fixed source identities

The app owns scan admission and execution so it can reuse the authoritative current user, `knowledge:health:scan`, space-manage, view, clearance and lifecycle checks at each batch and before publishing results. Use a dedicated fixed-size executor with no unbounded queue and a PostgreSQL lease/claim row for restart recovery. Permit at most one active scan per space and a separately configured global active limit. Requests are idempotent by request ID. Each scan stores initiator/auth epoch, space, active embedding profile ID/epoch, configuration fingerprint, state and timestamps. A bounded source table freezes eligible document/version identities from the initiating user's currently readable, current-published, indexed set at admission; no document body or chunk text is copied.

Use only an ACTIVE, non-`local` embedding profile and chunks whose profile and epoch match the frozen profile. During batches and before activation, recheck the initiator identity, scan permission, space management, source readability, active profile/epoch and current version. If any required fact changes, cancel/fail without publishing partial candidates. No vector profile, local-only profile, rebuild state, or profile mismatch returns a fixed unavailable outcome; never fall back to BM25.

For each fixed source, query bounded nearest chunk neighbors within the same space and frozen source set using the current HNSW cosine index. Aggregate chunk matches to canonical unordered document pairs, deduplicate, apply the configured cosine similarity threshold, sort deterministically and cap candidate output. `KB_HEALTH_SCAN_MIN_COSINE_SIMILARITY` is required, accepts `(0, 1]`, and has no assumed universal default; if absent/invalid, scan admission returns unavailable. Other source/chunk/neighbor/candidate limits have validated bounded defaults and may be lowered by deployment configuration. Store only scan/document/version identities and bounded similarity ordering metadata; do not select or persist body, title snapshots, quotes or model output. Candidate API projects current titles only after per-viewer read checks. Candidate score is not exposed.

Alternative considered: put the scanner in `kb-worker`. Rejected for this first phase because it would require a new cross-service authorization protocol to keep the initiating user's resource qualification current. Alternative: scan in the synchronous radar query. Rejected because full-space HNSW work has a different latency/capacity profile and must not block the six-signal request.

### D6. Publish only the latest successful candidate result per space

Maintain one active result pointer per space. A new scan does not remove the last successful result while running or on failure; the UI labels it with its original scan time and separately shows the current attempt. A complete successful scan atomically switches the pointer and retires the previous candidate set. Do not expose scan history or keep unbounded generations. A failed/expired scan never replaces the successful pointer; partial candidates remain in staging and are deleted during failure cleanup.

Other administrators with `knowledge:health:read` and current space management may read the current scan. Filter each candidate pair again by the viewer's current access to both fixed versions; omit inaccessible pairs entirely and do not return hidden counts. When the current published version differs from the frozen source, retain the candidate only as stale metadata if both fixed versions remain readable; do not make it eligible for conflict-check navigation.

### D7. Keep conflict-check navigation within the existing user-initiated contract

Candidate links pass fixed document/version identities as an untrusted prefill in in-memory navigation state, never in URL query, browser storage or telemetry. The existing create page lets the user assign main/reference roles; the page and server re-read current publication, applicability revision, and `MAIN view+edit` / `REFERENCE view` access. The user must reconfirm and explicitly submit. The scan never creates conflict checks, selects a main/reference role on behalf of the user, calls the conflict model, or transfers scan permission into document permissions.

### D8. Migration and rollout are coordinated through app and gateway

The repository currently has V48. Reserve the next free migration version at implementation time (expected V49 only if still free). It adds topic/scope/classification and scan tables/constraints/indexes with Chinese PostgreSQL comments, and one-time role bindings for the two new permissions. `kb-app` remains the only Flyway runner. Drain old app instances that do not recognize the new permission directory before migration; deploy all compatible app instances, then gateway no-store protection, then web assets. No Worker upgrade is needed for the chosen app-owned scan path. Rollback removes new UI/entry points and uses a permission-aware compatible app; do not remove scope/topic/history/scan facts or delete permission bindings.

## Risks / Trade-offs

- [A high similarity score can still pair unrelated material] → Label results only “可能相关”, expose no numeric confidence, require human review, and tune the configured threshold against a controlled corpus before enabling production scans.
- [HNSW nearest-neighbor quality changes with profile, index and candidate bounds] → Freeze profile ID/epoch per scan, record a config fingerprint, bound source/chunk/neighbor/result counts, and reject mismatched indexes.
- [Access changes during a long scan could stale its scope] → Recheck initiator and source eligibility per batch and before atomic publication; cancel on uncertainty and preserve the previous successful result.
- [Topic classification can lag behind issue resolution] → Keep classification optional and terminal actions unblocked; unclassified issues stay out of theme frequency until classified while still participating in other existing issue workflows.
- [A qualitative coverage grade still reveals coarse scope information] → Return only the three agreed bands, no exact counts, ratios, hidden rows or per-document applicability details.
- [Adding global permissions can prevent old app startup] → Follow the existing one-time permission migration protocol and drain incompatible app binaries before rollout.
- [The third-party parser is not present] → Scans only cover fixed current-published/indexed versions; new uploads are not represented until they complete the existing parse/index pipeline.

## Migration Plan

1. Confirm the next free Flyway version and add the bounded topic/scope/history/scan schema with database comments and non-destructive defaults; old issue rows migrate as unbound and unclassified.
2. Add `knowledge:gap:topic:manage` and `knowledge:health:scan` to the server permission catalog and one-time admin bindings; add empty full-catalog bootstrap entries and tests that revocation survives restart.
3. Deploy app after draining older binaries, run migration, verify role directory compatibility, then deploy gateway private-response protection and finally web assets.
4. Populate topic catalog through the new independently authorized management UI; do not seed business-specific vocabulary.
5. Configure a non-local active embedding profile and `KB_HEALTH_SCAN_MIN_COSINE_SIMILARITY` after controlled corpus calibration. Until configured/eligible, scan start returns a fixed unavailable response; the radar and topic aggregate remain usable.
6. Roll back by disabling new web entry points and using a compatible app/gateway build. Preserve new rows, scan result pointers and role bindings; do not revert the database migration.
