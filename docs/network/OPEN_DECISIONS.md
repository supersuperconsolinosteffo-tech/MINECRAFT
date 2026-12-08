# Mace Roulette Network — Decisions and Approval Status

> **Current readiness plan:** [`PHASE2_3_IMPLEMENTATION_READINESS.md`](PHASE2_3_IMPLEMENTATION_READINESS.md) classifies unresolved items as owner decisions, reversible engineering choices, targeted prototypes, or safely deferred. It does not authorize implementation. The Phase 2.2 decision gate remains the architecture evidence baseline; earlier Phase 1 and Phase 2 records below remain in force and are not rewritten.

This register separates user-fixed requirements from source/API evidence, conditional recommendations and unresolved operator approvals. See [PHASE1_TECHNICAL_DESIGN.md](PHASE1_TECHNICAL_DESIGN.md) for baseline rationale and the Phase 2.2 gate for current disposition.

## Status key

- **FIXED — user requirement:** do not reopen without the user explicitly changing scope.
- **EVIDENCE — inspected fact:** current code/docs show this; it is not an implemented network feature.
- **RECOMMENDED — conditional design:** preferred approach, not yet approved or tested.
- **OPEN — needs approval/evidence:** no responsible value can be selected from repository evidence alone.

## 1. Fixed topology and behavior

**Status: FIXED — Option B approved.**

- Configurable existing Hub **or** Minigames Paper front end with Citizens NPC → Velocity → **one** dedicated Mace Roulette Paper backend.
- All simultaneous logical matches run inside that backend's single Paper JVM. Never provision one Paper process/container/Pterodactyl server per match.
- Front end owns NPC identity, entry interaction and transfer intent only. It never owns matchmaking, match state, arenas, worlds, active player membership or cleanup. Backend continues active games if frontend is offline.
- Backend owns every MatchInstance and is the sole authority for admission, players, match lifecycle, audiences, spectators, tasks, worlds, restoration and cleanup. Proxy coordinates transport only.
- Persist Citizens numeric NPC ID **and UUID**; validate both on click. Display name is not identity.
- Choose the lowest numeric ID among currently READY, accepting instances with available capacity; no random/population preference.
- 4–8 admitted players; fourth successful admission starts countdown; late joins do not restart it; falling below four cancels; ninth cannot enter an already full instance. Every count surface reports actual admitted `n/8`; reservations do not count.
- Capacity reservation is not membership. Commit only after safe backend arrival/teleport success and current token/readiness checks. Failure, quit or timeout releases exactly once.
- Each match has independent resources and audiences. Play Again excludes source instance. Safe spectator and return behavior is required. Cleanup/restoration failure quarantines. Legacy BlockJournal is not trusted for recovery.

These are requirements, not proof that the current plugin implements them.

## 2. Source/API evidence and limits

**Status: EVIDENCE — static inspection/API lookup only.**

- Current plugin constructs one global `GameManager`, arena/lobby, clone/mace/freeze/elimination/UI/snapshot managers, listeners and global tick. `GameManager`, `UIManager`, `SwapManager` and `PacketCloneRenderer.sendToAll()` include match-global state/output. One JAR copied to a Hub would currently initialize game/world services and is unsafe.
- `MatchSession`, game state/geometry/combat/value core are largely pure and can be reused per instance. `BlockJournal` is format 1, name-based, direct-save, not fully validated, skips failures and is not safe recovery. Player snapshots are memory-only. `plugin.yml` has optional SkinsRestorer only; no Citizens or runtime role.
- Repo Maven and bundled Paper API target 1.21.4; code comments describe Java 21 and Paper 1.21.1 live target. `api-version: '1.21'` is not a compatibility test.
- Paper 1.21.1 Javadocs expose world creation, async chunk-loading and async teleport API surfaces. This does not prove server behavior/performance or authorize Bukkit access off-thread.
- Official Velocity 3.3.0 Javadocs expose connect results/statuses, `PluginMessageEvent` source/target and handled/forward result, and `ServerConnectedEvent`. These are not a selected deployed version. Connection request and target connection do not prove application admission/return.
- Citizens docs/Javadocs expose right-click event, numeric ID and UUID, and say to wait for Citizens enable/load. Exact compatible Citizens build and optional classloading behavior are not certified.
- No code, tests, build, proxy, Citizens, packet, visual or benchmark run was performed in this phase.

## 3. Resource/world/recovery design

**Status: RECOMMENDED — world layout not yet approved or measured; recovery safety requirements fixed.**

Recommend one plugin-owned void world per logical instance, with that instance's waiting area and arena, warm reuse after verified reset, and optional cold destruction under a finite resource cap. World-per-instance is not proven to fit target hardware. `max-instances`, preparation concurrency, warm pool, managed root and cold-destroy policy require live benchmark and operator input.

World lifecycle (`CREATING/RECOVERING/PREPARING/READY/RESETTING/UNLOADING/DESTROYED/FAILED_QUARANTINED`) is separate from match state. Only fully verified READY instances allocate. Use monotonically issued IDs, exact generated world names, world UUID, owner marker and canonical path. Failure or ambiguous ownership is quarantine, never reuse/delete.

Legacy format-1 journals are never auto-restored by world name. Future journal must validate the entire schema/identity/path/checksum before writes, retain evidence, use durable preimages and idempotent recovery, and complete before READY. Current generated lobby includes signs, so exact tile state needs an explicit schema or signs must be removed from managed build. Atomic rename/fsync and power-loss guarantees are filesystem-specific. `World#setAutoSave(false)` is not rollback.

## 4. Packaging and Citizens decision

**Status: RECOMMENDED — one role-gated Paper artifact only if optional-linkage tests pass.**

Prefer one Paper JAR in mutually exclusive `frontend` or `backend` role plus a small Velocity coordinator. Gate role before constructing game/world services. Isolate Citizens references in a lazy frontend-only adapter; backend must start/recover with Citizens absent; frontend fails clearly if Citizens is missing or binding mismatched. Citizens docs recommend waiting for enable/load; `softdepend` establishes optional ordering/full functionality but does not prove classloader safety.

If no-Citizens backend launch/classloading tests fail, use a small frontend bridge JAR plus backend match JAR. This packaging decision does not change the Option B topology or backend JVM count. SkinsRestorer remains separate and optional.

## 5. Admission and transfer result semantics

**Status: FIXED safety policy; exact APIs/protocol remain to pin.**

One main-thread authoritative UUID ledger holds active attachment and at most one reservation. For new admission, reserve target capacity, transfer/teleport, revalidate token/player/readiness, then commit; pending reservations never satisfy countdown or display occupancy. For Play Again, source spectator attachment may coexist with a different target reservation, but only one active instance attachment exists; target commit atomically replaces source role after teleport success.

Use a small Velocity coordinator with versioned bounded message schema, random request ID, UUID, source/target/purpose/expiry, strict server-source validation, duplicate/replay rejection and explicit timeout/fallback. Mark the private plugin-message channel handled before parsing and reject client-originated source; never accept player-supplied destination IDs. Keep distinct:

1. message send/receipt;
2. Velocity connection-request result and target server connection;
3. target Paper application acknowledgement (`ADMITTED` or frontend return-arrival).

Only stage 3 is application success. Play Again remains local to backend. Do not promise exactly-once transfer across abrupt failure.

## 6. Minimum versions and operational policy

**Status: OPEN — compatibility/deployment facts needed.**

The 1.21.1 Paper/Java 21 proposal is a candidate API floor, not certified: current build API is 1.21.4 and the proposed full feature set has not been compiled/live-tested on either line. Select exact Paper server/API, Java, Velocity and Citizens versions and run a compatibility matrix. NMS fake-player rendering needs packet and human-client tests. Folia remains unsupported (`folia-supported: false`).

Safety-critical role, target server, managed world root, ID state, protocol version and resource caps must fail closed. Return timeout/retry/fallback, planned drain behavior, shutdown policy and storage/backup/quarantine procedures are not chosen. Abrupt server/proxy/node/storage failure cannot guarantee transfer or in-memory snapshot recovery.

## 7. Genuine unresolved approvals/inputs

| ID | Question | Safe default until resolved |
|---|---|---|
| O1 | Select the existing front end: Hub or Minigames; what are its Velocity ID and fallback destination? | Keep configurable; bake in neither; no return route claim. |
| O2 | Exact Paper server/API + Java runtime support floor; can Paper 1.21.1 be compiled and live validated, or should minimum move to tested 1.21.4? | 1.21.1 is proposal only; no certified support statement. |
| O3 | Exact Citizens build for chosen Paper patch; does one-JAR role-gated classloading pass no-Citizens backend test? | Keep conditional single JAR preference; split frontend artifact if linkage test fails. |
| O4 | Which Velocity release, coordinator owner, forwarding mode/channel and threat model? Require shared-key MAC or configured server-source validation only? | No protocol artifact/secret chosen; reject client messages and validate trusted server identity at minimum. |
| O5 | Target hardware budgets for p95/p99 MSPT, heap, world count, storage, startup/recovery time and active players. | Require finite caps; choose no numeric values until measured and accepted. |
| O6 | Managed world root, filesystem, backups/retention and manual quarantine procedure? | Preserve evidence; no auto-delete or legacy name-based restore. |
| O7 | Return retry/timeout/fallback and planned drain policy; finish or abort active matches; wait for ack before process stop? | Bounded retry, no false success; safe staging; abrupt failure remains best effort. |
| O8 | Existing `/forcestart` allows two-player games. Does network backend enforce four admitted players, or may admin explicitly bypass min? | Enforce four-player network baseline unless user approves a below-four gameplay exception. |
| O9 | Which server owns pre-entry playerdata; is playerdata isolated/shared; should frontend persist a pre-entry checkpoint; is crash-safe restoration required? | Keep frontend and backend snapshots server-local; retain pre-entry checkpoint until confirmed restoration; do not claim exact return until data authority/save ordering/shared inventory plugins are tested. |
| O10 | Tile-state policy for baseline: preserve signs with full tile serialization or remove tile blocks from managed waiting area? | Do not claim exact restore until solved and tested. |

Fixed Option B/backend-JVM and player-count constraints above are not open questions. O8 is a compatibility edge because current legacy admin behavior is below the fixed 4-player network baseline; it is not permission to change normal gameplay silently.

## 8. Approval and implementation gates

1. Review [PHASE1_TECHNICAL_DESIGN.md](PHASE1_TECHNICAL_DESIGN.md) and choose/assign O1–O10. Some require evidence collection before a product choice.
2. Approve exact future test environment and resource acceptance budgets.
3. Authorize implementation separately. Until then, repository changes are restricted to `docs/network/` Markdown only.
4. Treat every future phase exit as evidence-specific: compilation is not live world safety; packet capture is not visual proof; a test run on one host is not a universal capacity guarantee.

Do not push, merge, deploy or claim tests/build/benchmark success as part of this planning record.

## 9. Phase 1.6 correction status — A1–A7

**Authority:** [`PHASE1_CORRECTED_ARCHITECTURE.md`](PHASE1_CORRECTED_ARCHITECTURE.md) adds recommendations and gates without changing fixed requirements or rewriting this historical register. This section is a current status update; none of the findings is implemented or test-closed.

- **A1 — legacy journal:** retain legacy arena/lobby journals immutably for manual review; no name-based restore, migration, deletion or modification. New journal must be versioned, fully preflight-validated, identity/path-bound, evidence-preserving and fail-closed. Operator disposition procedure and new recovery proof remain open.
- **A2 — clones:** recommend instance-scoped exact recipients plus backend-wide live fake-ID lifecycle and verified removal/quiescence before reuse. Exact NMS ID strategy remains unverified; require packet capture and real-client proof.
- **A3 — entry:** recommend backend-authoritative short-lived reservation before proxy transfer; arrival and safe teleport still precede committed occupancy. The backend-to-proxy reservation channel, TTL and fallback are open. Optimistic transfer is not equivalent and requires explicit approval if pre-reservation is infeasible.
- **A4 — restoration:** recommend durable staged/idempotent restore, separate per-server locations/checkpoints and retaining state until verified. Playerdata authority, sync plugins, field set, save order and crash requirement need operator decisions and exact-stack tests.
- **A5 — cleanup:** require structured per-resource outcomes and fail-closed `READY` barrier; unknown cleanup blocks reuse/deletion and retains evidence. Tile-state and verifiability acceptance need implementation tests.
- **A6 — compatibility:** pin exact Paper/API, Java, Velocity and Citizens builds. Try lazy frontend-only Citizens adapter only if backend-without-Citizens startup passes; otherwise separate Paper artifacts. No exact matrix is certified.
- **A7 — transfer lifecycle:** recommend durable owner per backend membership/reservation, proxy transport correlation and frontend checkpoint/application ack; restart loss means unknown until reconciled. Record schema, retention, timeout/retry/fallback and planned drain remain open.

These recommendations do not change Option B, 4–8 rules, audience/resource independence, source-excluding Play Again or legacy journal quarantine. No tests, builds, experiments or deployment validation were performed in Phase 1.6. Use the corrected architecture's pre-implementation checklist before separately authorizing implementation.

## 10. Phase 1.7 independent acceptance review

See [`PHASE1_ACCEPTANCE_REVIEW.md`](PHASE1_ACCEPTANCE_REVIEW.md) for the independent requirement trace, A1–A7 review, cross-finding failure matrix and newly identified risks. Review verdict: **CONDITIONALLY ACCEPTED for P2 discovery only**. In particular, do not begin affected admission, packet-ID, durable restore, recovery, or distributed restart implementation until the report's R1–R7 gates and owner decisions are addressed. This status does not alter any fixed requirement or authorize runtime work.

## 11. Phase 2.2 architecture decision gate

[`PHASE2_2_ARCHITECTURE_DECISION_GATE.md`](PHASE2_2_ARCHITECTURE_DECISION_GATE.md) is the current cross-document disposition. It does not replace O1–O14 or D01–D20; it consolidates their implementation impact and makes no unapproved service, dependency, artifact, port, policy, or compatibility promise.

**Current status: NOT CLEARED FOR IMPLEMENTATION.** The following remain unresolved/blocking for the affected work:

- **Pre-transfer control plane:** retain backend-authoritative reservation-before-transfer as target ordering, but Phase 2.1's exact Velocity source finding does not establish a playerless request/ack path with zero connected backend players. Owner must approve a proven channel or explicitly authorize a separately reviewed alternative; no optimistic transfer or external service is silently chosen.
- **Fake player IDs/audiences:** require instance-scoped recipients and backend-wide lifecycle ownership, but no collision-free namespace, client removal proof, safe reuse or exhaustion strategy is established. Owner must accept evidence or decide whether the packet renderer is supported in network mode.
- **Player data:** server-local finite snapshots are not durable or exact. Data authority, synchronization plugins, field set/exclusions, save ordering, stale-write fence, checkpoint persistence and crash conflict procedure need owner decisions and exact-stack evidence.
- **Crash/recovery/cleanup:** abort/no-resume is a recommendation pending owner approval. Legacy format-1 journals remain manual-only and untouched. New WAL/world identity, tile state, storage/durability boundary, observable cleanup results, quarantine and operator disposition remain open.
- **Citizens/platform/package:** exact Paper/API/Java/Velocity/Citizens/client matrix is not selected or certified. One Paper artifact is conditional on backend-without-Citizens linkage/startup evidence; split artifacts require approval if needed.
- **Security/operations/capacity/return:** server roles and trust/forwarding, command policy, SLOs and finite cap, return/retry/fallback/drain, backups, retention and recovery runbooks need explicit operator inputs. No numeric cap is claimed.

The fixed Option B topology, one-backend-JVM constraint, lowest eligible numeric instance ID, 4–8 committed occupancy/countdown rules, actual `n/8`, source-excluding Play Again and no-capacity spectator behavior remain fixed. This update authorizes documentation only. It does not close Phase 1.7 gates or authorize code, builds, tests, runtime experiments, deployment, push or merge.

## 12. Phase 2.3 implementation-readiness plan

See [`PHASE2_3_IMPLEMENTATION_READINESS.md`](PHASE2_3_IMPLEMENTATION_READINESS.md) for the current blocker-by-blocker classification, concise owner packet, first safe code milestone, and prototype stop criteria. The classification deliberately separates owner authority (frontend/route, any new infrastructure or changed admission order, playerdata/crash policy, storage/security/support envelope/SLOs) from reversible engineering choices (pure lifecycle/ledger/config/restore contracts), targeted evidence prototypes (control path, fake IDs, playerdata restore, WAL/cleanup, classloading/capacity), and work deferred until its integration milestone.

**Recommended first code slice:** Phase 3A, an isolated pure-Java domain foundation encoding only fixed rules and lifecycle/cleanup outcomes, with deterministic tests and no plugin startup wiring. It requires a separate, narrow implementation authorization. The control-plane, packet clone, cross-server restore and world lifecycle integrations remain independently gated; a failing prototype stops only its dependent subsystem, not the domain foundation.
