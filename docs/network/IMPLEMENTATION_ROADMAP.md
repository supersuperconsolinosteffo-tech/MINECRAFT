# Mace Roulette Network — Implementation Roadmap

**Planning only.** Option B and the one-backend-JVM constraint are user-approved. Phase 1 through Phase 2.3 are investigation/readiness planning; no implementation has been authorized by those phases. Phase 2.2 did not clear network integration. Phase 2.3 identifies a separately authorizable, isolated Phase 3A domain foundation that can proceed without resolving network infrastructure blockers. See [PHASE2_2_ARCHITECTURE_DECISION_GATE.md](PHASE2_2_ARCHITECTURE_DECISION_GATE.md), [PHASE2_3_IMPLEMENTATION_READINESS.md](PHASE2_3_IMPLEMENTATION_READINESS.md), and [OPEN_DECISIONS.md](OPEN_DECISIONS.md). Each implementation/prototype scope still requires explicit authorization. Detailed target design: [PHASE1_TECHNICAL_DESIGN.md](PHASE1_TECHNICAL_DESIGN.md).

## Dependency order

```text
Phase 2.3 readiness plan
 ├─ separate narrow authorization → Phase 3A pure domain foundation (independent)
 └─ owner inputs + exact test artifacts + local-only prototype permission
      ├─ Proto-1 control plane → blocks only entry/transfer integration
      ├─ Proto-2 fake IDs → blocks only packet-clone concurrency
      ├─ Proto-3 playerdata → blocks only cross-server restore/return
      └─ Proto-4 journal/cleanup → blocks only world lifecycle/READY
             ↓
P2 exact reproducible baseline / support matrix
 → P3 durable IDs, owned-world manifest and journal/recovery (Proto-4 gate)
 → P4 world provider/resource lifecycle + measured readiness
 → P5 per-instance engine/managers/audiences/listener routing (Proto-2 gate for packet renderer)
 → P6 backend membership ledger + deterministic admission
 → P7 Citizens entry, Velocity protocol, spectators/return saga (Proto-1/3 gates)
 → P8 operations, packaging and compatibility acceptance
 → P9 packet/client isolation + load/soak/release gate
```

Do not add a production allocator before per-instance ownership, recovery, and cleanup have passed. All match/game rules remain regression invariants; changing them requires separate approval. One Paper backend hosts every logical match. Never create a Paper process/container/server per match.

## Phase 2.2 — Architecture Decision Gate (documentation complete; implementation blocked)

The authoritative disposition is [`PHASE2_2_ARCHITECTURE_DECISION_GATE.md`](PHASE2_2_ARCHITECTURE_DECISION_GATE.md). It preserves Option B and all fixed behavior, selects no unapproved control service or fallback, and identifies unresolved gates for pre-transfer reservation, fake entity IDs, player-state ownership/fencing, crash/recovery, Citizens packaging, exact versions, security, capacity and operations. Its verdict is **not cleared for implementation**. Owner decisions and evidence must be resolved before the relevant P2–P9 work is separately authorized. No build, test, runtime experiment or implementation was performed for Phase 2.2.

> **Phase 1.6 correction:** Use [`PHASE1_CORRECTED_ARCHITECTURE.md`](PHASE1_CORRECTED_ARCHITECTURE.md) for the foundational risk/gate authority where this older roadmap conflicts, especially legacy journal handling, pre-transfer reservation, player-state transactions, cleanup/READY, version/classloading and durable return reconciliation. Phase 2.2 adds a current decision-gate status; neither document authorizes implementation.

## Phase 2.3 — Implementation readiness (plan complete; no code authorized)

The dependency-aware readiness plan is [`PHASE2_3_IMPLEMENTATION_READINESS.md`](PHASE2_3_IMPLEMENTATION_READINESS.md). It assigns each remaining decision to owner approval, reversible engineering choice, targeted prototype, or later deferral. It does not reopen fixed gameplay/topology requirements or repeat Phase 2 research.

**First production-code milestone:** Phase 3A, pure-Java domain models and deterministic tests only—instance lifecycle, lowest-eligible selector, fixed admission/countdown rules, generation checks and structured cleanup outcomes. It must not wire runtime startup, route players, create worlds, persist playerdata, or choose a fake-ID range. It starts only after a separate narrow authorization.

**Dependencies:** Phase 3A may proceed independently of network prototypes. Control-plane proof gates entry integration; fake-ID proof gates packet-clone concurrency; playerdata authority plus restore proof gates cross-server return; journal/cleanup proof gates world creation, reuse and `READY`. Prototypes may run in parallel where the plan allows, only after exact artifacts and local-only test permission are established. A failed prototype stops its dependent subsystem, not the safe pure domain milestone.

## P1 — Full technical design (historical planning phase; not implementation authorization)

- Audit current source ownership, tasks, listeners, UI/broadcasts, packet renderer, config and recovery limitations.
- Define Option B roles, class-to-target mapping, orthogonal lifecycle, membership ledger, reservation/commit/rollback, deterministic lowest-ID selector, world design and recovery requirements.
- Specify Velocity request/transport/application acknowledgement, Citizens identity/classloading boundary, operations settings, compatibility matrix, benchmark, tests, risks and genuine open decisions.
- Update `docs/network/PHASE1_TECHNICAL_DESIGN.md`, `ARCHITECTURE.md`, `IMPLEMENTATION_ROADMAP.md` and `OPEN_DECISIONS.md` only.

**Exit:** docs reviewed for cross-file consistency; fixed constraints stay fixed; recommendations and unresolved approvals labelled; no code/tests/config/dependency/runtime changes. This documentation pass does not certify the architecture by execution.

## P2 — Reproducible baseline and compatibility pin

- Reproduce current headless test runner on Java 21; preserve output and environment. Classify `tools/live` scripts by their actual purpose; they include diagnostics/fixes and are not all tests.
- Select exact Paper API/server, Java, Velocity and Citizens builds. Existing Maven/bundled Paper API is 1.21.4 while code comments cite Paper 1.21.1; compile/live validation decides the supported floor.
- Record single-match rule, configuration migration, NMS renderer and spectator regressions. Add static ownership/main-thread/audience checks only after code authorization.
- Validate one-JAR role gating with Citizens absent on backend and present on frontend. If optional class linkage is unsafe, split frontend bridge and backend match artifact.

**Exit:** reproducible build/headless baseline, exact version matrix, acceptable packaging and tests documented. API Javadoc presence alone is not acceptance.

## P3 — Durable identity, journal and recovery

- Add monotonic ID store, generated world-name grammar, per-instance owner marker and canonical managed-root validation. Failed/ambiguous ID allocation burns ID; do not reuse.
- Replace legacy `BlockJournal` recovery. Quarantine format 1; never restore by world name.
- Implement versioned full-parse journal/WAL: ID, world name+UUID, owner/path proof, version/count/checksum, coordinate/state bounds, tile-state coverage, durable preimage before mutation, idempotent restore, retained evidence through verified completion.
- Test crash windows, invalid/corrupt files, path traversal/symlink, mismatch, partial restore, disk write/flush/atomic move failure and restart-before-matchmaking.

**Exit:** corrupted/unowned journal causes zero writes and quarantine; valid replay is idempotent; recovery complete before any instance READY. Atomicity guarantees limited to tested filesystem.

## P4 — Owned world provider and resource lifecycle

- Implement candidate one-plugin-owned-void-world-per-instance architecture, each with a separate waiting area and arena. Frontend/public lobby is not managed by backend.
- Create/load/unload exact generated world on main thread; bounded chunk prep, safe locations and explicit `READY` barrier. Async chunk/teleport API completions are marshalled to main and revalidated.
- Implement `CREATING/RECOVERING/PREPARING/READY/DRAINING/RESETTING/UNLOADING/DESTROYED/FAILED_QUARANTINED`, safe warm reuse, optional cold destruction and operator diagnostics.
- Any creation/load/chunk/reset/unload/restore/ownership ambiguity excludes instance and retains evidence.

**Exit:** two or more owned worlds coexist in one Paper JVM; no extra process; failures never become allocation candidates; world baseline can be verified.

## P5 — Instance-owned engine, tasks, audience and listeners

- Extract singleton `GameManager` into one `MatchEngine` per instance; inject world, arena, lobby, MatchSession/state, clones, mace, UI, elimination, freeze and swap context.
- Use one registered listener set routed by the sole UUID ledger and entity instance ownership. Remove global online-player match broadcasts and all `PacketCloneRenderer.sendToAll` calls.
- Track exact UI viewers, fake-profile/entity viewers, owned entities, tasks, freeze state, player snapshot ownership and cleanup status per instance.
- Preserve pure core (`MatchSession`, geometry, combat rules, state machine and text) where possible; preserve existing combat/swap/clone behavior unless separately approved.

**Exit:** existing single-match behavior regression passes; two manually created instances have independent lifecycle, tasks, worlds, entities, spectators and audience; no unmanaged global match state remains.

## P6 — Backend ledger, allocator and transactional admission

- Add one backend `MembershipLedger` and idempotent pending reservation tokens. Reserve consumes target capacity but does not count as admitted.
- Implement eligibility and lowest numeric ID selection; skip full/running/unready/resetting/quarantined IDs; create next never-issued instance only within configured limits.
- Commit after successful arrival + safe waiting-lobby teleport + online/readiness/token revalidation. Release exactly once on quit, timeout, stale callback or failure.
- Enforce 4–8 admitted players, fourth-player countdown, late-join deadline preservation, cancellation below four, actual `n/8` count and ninth-player rejection from full instance.
- Implement Play Again with source instance excluded and safe source spectator held until new target commit.

**Exit:** deterministic selector/property tests; live eight/ninth, duplicate/simultaneous requests, pending failure, countdown threshold, restart and disconnect tests; counts equal committed membership, not reservations.

## P7 — Citizens bridge, Velocity coordinator and return saga

- Implement frontend-only Citizens adapter using numeric ID plus UUID; backend classloads/starts without Citizens; frontend fails clearly when missing or mismatched binding.
- Implement versioned bounded protocol, trusted server-source validation, handled-before-parse channel, request IDs/expiry/deduplication, allowlisted server targets, and separate connection result, target arrival and app ack.
- Add Back to Lobby and automatic return, `RETURN_PENDING`, safe transit staging, no-choice spectator, bounded retries/fallback and cleanup fence. Return failure never re-enters gameplay or falsely reports success.
- Add planned backend drain; distinguish plugin disable, graceful server stop and abrupt crash.

**Exit:** Velocity integration tests for entry/return success, wrong source/target, forged/replayed/stale messages, each timeout stage, backend/frontend unavailable, frontend outage with active matches and planned backend drain. No exactly-once promise under abrupt failure.

## P8 — Configuration, packaging and operations

- Finalize role-specific config, server IDs, finite resource caps, return/fallback policy, managed root, backup/retention, recovery quarantine and permissions.
- Finalize one-JAR vs two-Paper-artifact decision using classloading tests; coordinator remains a separate proxy artifact and does not own matches.
- Document install, update, rollback, backup, startup checks, status/diagnostics, drain and manual quarantine recovery. Do not require operators to hand-create match worlds/lobbies/arenas.
- Safety-critical roles, world roots, ID store, journal schema and resource settings fail closed; avoid unsafe defaulting to a public `world`.

**Exit:** clean install/config walkthrough; fresh deployment can follow docs; backup/recovery/rollback and role isolation demonstrated.

## P9 — Isolation, failure, load and release acceptance

- Execute full matrix from [TEST_PLAN.md](TEST_PLAN.md) and §15 of the technical design on exact supported versions.
- Packet capture and real-client tests for clones, profiles, entity removal, UI, spectators and concurrent matches.
- Run 100+ warm reset cycles and cold create/destroy series; measure worlds/chunks/heap/GC/MSPT/tasks/entities/viewers/journals/disk and proxy packet output.
- Benchmark 1/2/4/... full instances on production-like hardware. Set explicit operator budgets first; derive finite `max-instances`, `max-preparing` and warm pool from repeated results with headroom.
- Test valid/corrupt journal recovery, normal shutdown, planned drain and abrupt kill separately. No player snapshot restoration guarantee on crash unless a separate durable player-state design is approved.

**Exit:** all failure paths fail closed and are observable; no cross-match output; no unexplained resource growth; measured operating envelope meets operator budgets; exact build/API/config and evidence retained.

## Cross-phase invariants and non-goals

- Option B: configurable existing frontend → Velocity → exactly one dedicated backend; all matches inside one backend JVM. Frontend never owns matches; active backend matches survive frontend outage.
- Numeric Citizens ID binding; lowest currently eligible numeric instance ID; per-instance independent resources and audiences; 4–8 admitted players; source-excluding Play Again; acknowledged/failure-aware transfer; safe spectator/return; restore/cleanup failure quarantines; legacy journal is not trusted.
- No match `Bukkit.getOnlinePlayers()` broadcast or fake-player packet leak. No plugin-message send is treated as destination app acknowledgement.
- No per-match process/server, Folia, parties, cross-server leaderboards, replay infrastructure or gameplay rule changes without new approval.
- Never claim tests, builds, live validation, benchmarks or deployment that were not performed.

## Phase 1.6 correction — required sequence and exit gates

The following gates refine, and where necessary supersede, the earlier phase bullets. They are planning requirements only; every implementation phase still needs separate authorization.

1. **P1.6 design approval.** Review the full corrected architecture; keep Option B and all fixed gameplay/capacity requirements. Decide which product/operator questions block the chosen deployment. Do not edit or automatically recover legacy journal files.
2. **P2 exact environment and data authority.** Pin Paper API/server, Java, Velocity API/server, Citizens build and client protocol; determine playerdata authority, synchronization plugins, save order, captured field policy, storage/filesystem and performance budgets. Test optional Citizens backend classloading; one role-gated JAR is conditional, split frontend/backend Paper artifacts if it fails.
3. **P3 safe recovery and identity.** Immutable legacy arena/lobby journal quarantine and operator manual disposition procedure; new versioned full-parse identity/path-bound recovery; preserve evidence on every fault; durable monotonic IDs. Invalid preflight must perform zero world writes. No admission until recovery proof succeeds.
4. **P4 resource lifecycle and cleanup contract.** Define structured per-resource `complete/failed/unknown` results, retries, tile-state coverage, staging and the `READY` barrier before worlds can be reused or allocated. Partial failure remains quarantined; deletion requires independent owner/path/unload proof.
5. **P5 per-instance ownership and packet isolation.** Extract every stateful manager/task/audience; eliminate global match output. Record exact recipients that received fake profile/entity state; allocate through one backend-scoped live fake-ID service and withhold reuse until removal/quiescence proof. Run concurrent instances in one JVM.
6. **P6 backend ledger and pre-transfer reservation.** Backend grants short-lived correlated reservation before proxy connection; proxy transports only. Arrival, safe waiting-area teleport, token/readiness revalidation, then membership commit. Keep reservations out of displayed count/countdown. Define complete safe rejection/return saga before any optimistic-transfer alternative.
7. **P7 Citizens/Velocity and durable return.** Implement frontend-only Citizens adapter, exact stage ownership/expiry, durable server-local checkpoints, frontend application ack, idempotent replay and deterministic proxy/backend/frontend restart reconciliation. Unknown is not success.
8. **P8 operations and packaging.** Finalize artifact split, backup/restore/manual quarantine workflow, retention, permissions, safe drain and diagnostics. Choose finite world/instance caps only after approved target-hardware measurement.
9. **P9 release acceptance.** Complete E1–E8 in corrected architecture §12; retain exact artifact hashes, logs, per-client captures and human-client results. Run at least 100 warm cycles plus cold lifecycle series. No tests/benchmarks/compatibility claims substitute for the tier-specific evidence.

**Mandatory experiment groups:** E1 full recovery/journal fault injection (H/P); E2 fake-ID and recipient capture plus separate client visual inspection (K/C); E3 last-seat reservation/connection races and restart (H/V/P); E4 teleport/restore/playerdata failure/restart on exact plugin stack (H/P/V); E5 cleanup/READY fault injection including tiles/viewers/returns (P/K); E6 exact version and Citizens role-loading matrix (H/P/V); E7 independent proxy/backend/frontend restarts with delayed/missing/duplicate acknowledgements (H/P/V); E8 target-hardware resource, p95/p99 MSPT, disk, heap and 100-cycle soak (S). All are future experiments, not performed in Phase 1.6.

> **Phase 1.7 acceptance gate:** [`PHASE1_ACCEPTANCE_REVIEW.md`](PHASE1_ACCEPTANCE_REVIEW.md) conditionally accepts P2 discovery/planning only. Its unresolved high-risk gates block the affected implementation phases; the verdict does not authorize runtime changes.
