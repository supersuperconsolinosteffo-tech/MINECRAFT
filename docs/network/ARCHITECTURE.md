# Mace Roulette Network — Target Architecture

> **Current decision gate (Phase 2.2, 2026-12-08):** [`PHASE2_2_ARCHITECTURE_DECISION_GATE.md`](PHASE2_2_ARCHITECTURE_DECISION_GATE.md) is the current disposition. Architecture is not cleared for implementation: control-plane, fake-ID/client lifecycle, playerdata authority, compatibility, recovery/cleanup, and operations gates remain open. This is documentation, not implementation authorization.
>
> **Phase 1.6 correction notice:** Where historical proposal detail conflicts, use [`PHASE1_CORRECTED_ARCHITECTURE.md`](PHASE1_CORRECTED_ARCHITECTURE.md), especially pre-transfer reservation, durable staged player restore, legacy journal quarantine, packet audience/ID lifecycle, cleanup/`READY`, optional Citizens linkage and saga restart ownership. Fixed Option B requirements are unchanged; historical audit/review documents remain unchanged.

**Status:** Option B topology and one-backend-JVM hosting are user-approved constraints. This is a Phase 1 design proposal, not implementation authorization. No runtime code/configuration is changed by this document. Detailed rationale, class mapping, transaction sequences, API evidence, test matrix and risks are in [PHASE1_TECHNICAL_DESIGN.md](PHASE1_TECHNICAL_DESIGN.md).

## 1. Fixed outcomes

- Configurable existing Hub **or** Minigames Paper front end hosts the Citizens NPC and an entry bridge → Velocity → **exactly one dedicated Mace Roulette Paper backend**.
- Every simultaneous logical match is a separate `MatchInstance` inside that same backend Paper JVM. Never create a server, process, container or Pterodactyl allocation per match.
- Front end owns NPC binding and transfer intent only. It never owns queues, matchmaking, arenas, active match state, players' match membership, spectators or cleanup. The backend continues active matches if the frontend goes offline.
- Backend owns all instance lifecycle, admission, worlds, arenas, state, entities, audiences, tasks, player snapshots, restoration and cleanup. Velocity coordinates transfers only; it never owns match state.
- Bind NPC by Citizens numeric ID plus UUID, not display name. Select the lowest numeric instance ID currently eligible; no random/population preference.
- Match capacity is 4–8 admitted players. Fourth committed admission starts countdown; late joins do not restart its deadline; dropping below four cancels; ninth is not admitted to a full instance. Every count UI displays actual admitted `n/8`; reservations do not count.
- One main-thread-owned membership ledger. Reserve capacity before transfer/teleport but commit only after successful backend arrival, safe lobby teleport and current-token/readiness checks. Failure/quit/timeout releases exactly one reservation.
- Independent instance resources and audiences; no match-scoped output or fake-player packets to `Bukkit.getOnlinePlayers()`.
- A cleanup, world ownership or restoration failure quarantines the instance. Legacy `BlockJournal` is not trusted for recovery.

## 1.1 Phase 2.2 decision status

The approved Option B topology, single backend JVM, backend authority, lowest-eligible numeric ID, 4–8 admitted-player/countdown rules, `n/8` occupancy, source-excluding Play Again, safe no-capacity spectator, and failure-aware return behavior remain fixed. The gate retains backend reservation-before-transfer as the required design target, but the exact control channel is unresolved; no optimistic-transfer fallback, new service, port, or artifact is silently approved. The current source has no multi-instance/network implementation. No safe fake entity ID allocation/reuse strategy, exact Citizens/Paper/Velocity matrix, crash-safe player restore, journal durability, numeric instance cap, or runtime behavior is certified. See the Phase 2.2 gate and [OPEN_DECISIONS.md](OPEN_DECISIONS.md) for the owner approvals that block implementation.

## 2. Topology and ownership

```text
Citizens NPC on selected Hub/Minigames Paper frontend
        │ trusted server-originated entry intent
        ▼
Velocity + small Mace Roulette transfer coordinator
        │ connection request + correlated result
        ▼
One dedicated Mace Roulette Paper backend JVM
   ├── RecoveryCoordinator / InstanceRegistry / monotonic IDs
   ├── one MembershipLedger / AdmissionService / LobbyAllocator
   └── MatchInstance #1 ... #N (all concurrent games remain in this JVM)
```

| Service | Owns | Must not own |
|---|---|---|
| Frontend role | Citizens adapter, persisted NPC ID+UUID binding, player-facing entry request, and (if approved) a server-local pre-entry player-state checkpoint for safe restoration; that checkpoint is not match state. | Match state, arena/world, queue, admission ledger, gameplay or reset. |
| Velocity coordinator | Trusted server role map, request IDs, route intents, connection results, timeouts and target app-ack correlation. | Matchmaking, instance ID, capacity, gameplay, player match ownership. |
| Backend app root | Role validation, immutable config, recovery barrier, registry and service lifecycle. | Multiple global singleton game managers. |
| `InstanceRegistry` | Ordered numeric IDs and resource lifecycle/readiness. | Player membership or game phase. |
| `MembershipLedger` | Sole UUID attachment/reservation/return status. | A second authoritative membership map in each engine. |
| `MatchInstance` | One `MatchEngine`, MatchSession/state, world/lobby/arena, UI audience, clone/mace/elimination/freeze services, snapshots and all tasks/entities. | Output or mutation belonging to another instance. |

All Bukkit world/player/entity access and lifecycle/ledger transitions are main-thread confined. Async Paper chunk/teleport/file/proxy results are immutable completion data; marshal to main and revalidate current UUID, generation token, readiness and plugin drain state. Do not block a server thread on disk, network or a future. Folia is unsupported.

## 3. Independent resource and match lifecycle

Resource lifecycle and game phase are orthogonal:

```text
ID_RESERVED → CREATING_OR_LOADING → RECOVERING → PREPARING → READY
   └─ failure or ambiguity → FAILED_QUARANTINED
READY → DRAINING → RESETTING → READY                 (warm reuse)
READY → DRAINING → RESETTING → UNLOADING → DESTROYED (optional cold removal)
```

- `READY` requires exact world ownership (generated name, world UUID, canonical folder and owner marker), validated/recovered journal, safe prepared waiting/arena locations, clean baseline and successful readiness checks.
- Only READY resources with match state `WAITING` or `COUNTDOWN` and available capacity can receive reservations. A world being created/reset/quarantined is never a candidate.
- IDs are durable, monotonic and never reused after ambiguous allocation. A failed/partial creation burns the ID. Quarantined resources count toward configured resource limits.
- One world-per-instance is the preferred candidate: instance-owned void world contains its own waiting lobby and arena. Frontend's public lobby is never managed by the backend plugin. Warm reuse is the normal path; cold destroy is optional and requires clean unload and exact ownership/path proof.
- Resource caps, number of concurrent preparations, idle warm pool and cold-destroy policy require measurement and operator approval; no defaults are evidence-based.

## 4. Match admission and membership

### Eligibility and numeric selection

On backend main thread, validate backend role/readiness, player UUID, permission, no duplicate membership/reservation, and optional transfer context. Candidate is eligible only when resource lifecycle is READY, admission is open, per-instance match state is `WAITING`/`COUNTDOWN`, source exclusion passes and `admitted + unexpired reservations < 8`. Choose the smallest numeric ID. If none qualifies, create the next unused ID only if finite configured caps permit; do not admit into a preparing world. A full instance rejects its ninth player; the allocator can choose another eligible ID.

### Reservation → teleport → commit

1. Create one UUID/target/token/expiry reservation on main thread; it consumes one slot but is not an occupant.
2. Prepare/check destination chunk using supported Paper API and return to main thread. All block/location safety checks occur on main.
3. Teleport to instance waiting location and inspect actual result; revalidate online player, target READY, admission-open state, token generation and no conflicting membership.
4. Only after successful teleport commit membership, add to that instance's queue and publish actual `n/8`. The fourth committed waiting player starts countdown.
5. Late admitted joins do not reset the deadline. If admitted waiting count drops below four, cancel countdown and return to WAITING. A later crossing to four starts a fresh countdown.
6. Failure, disconnect, timeout or stale callback releases exactly one reservation; it cannot revive membership. Restore/re-stage safely where possible.

A Play Again player stays a source-instance non-playing spectator while holding a distinct target reservation. Exclude source ID for that request, and atomically switch membership only after target teleport success. On failure keep the source spectator. If no different target is available at cap, explain and keep spectator until source match end.

## 5. Instance isolation and source refactor boundary

`MaceRoulettePlugin` currently creates one global game/arena/lobby/clone/mace/freeze/elimination/UI/snapshot manager and global tick. `GameManager`, `UIManager`, `SwapManager` and `PacketCloneRenderer` have global queues/state/broadcast/send loops. `ArenaManager`/`LobbyManager` use one configured world and fixed journals. `MatchListener`/`ConnectionListener` dispatch through singleton getters. These are concrete source findings, not multi-instance-ready behavior.

Target mapping: pure `MatchSession`, `StateMachine`, `GameState`, `CircleGeometry`, `ArenaPlan`, `CombatRules`, value records, `RayCast` and `Text` remain reusable; `GameManager` becomes per-instance `MatchEngine`; `ArenaManager`, waiting lobby, clone renderer/manager, UI, mace, elimination, freeze, swap and task/entity tracking become per-instance; one set of listeners dispatches through the UUID ledger/entity ownership; `PlayerStateManager` becomes a single ledger-linked snapshot vault; shared config/messages/item construction remain application-level and immutable. See the full class-by-class table in [PHASE1_TECHNICAL_DESIGN.md](PHASE1_TECHNICAL_DESIGN.md) §5.

Isolation includes: player membership/reservations; match phase/timers; world/journal; game entities/hitboxes; clone fake-player/profile packets and prior viewers; bossbar viewers, chat/actionbar/title/sound/particles; tasks; player snapshots; spectator restrictions; restoration and cleanup. World separation alone does not isolate manually sent packets.

## 6. Packaging, Citizens and roles

Preferred deployment candidate is one Paper JAR with mutually exclusive `frontend` and `backend` roles, plus one small Velocity coordinator. Role must be validated before any match/world manager initializes. Frontend role loads only Citizens binding/bridge; backend must start and recover without Citizens. Keep Citizens references isolated in a lazily loaded frontend adapter; wait for Citizens enable/load before invoking CitizensAPI. `softdepend` gives ordering/full functionality but does not prove optional classloading safety. If a no-Citizens backend start/classloading test fails, split a minimal frontend bridge JAR from backend match JAR. Both shapes use the same approved topology and one backend JVM.

The server owner creates the Citizens NPC. Authorized admin stores `NPC#getId()` and `NPC#getUniqueId()`; click validates both. Display name is never identity. Exact Citizens build, binding persistence and compatibility with selected Paper patch remain unverified.

## 7. Velocity request/ack boundary

A small proxy coordinator is recommended because plugin-message acceptance or BungeeCord `Connect` does not prove destination application admission/return. Use a namespaced, versioned bounded protocol with random request ID, UUID, trusted source role/server, configured target, purpose and expiry. Proxy marks private-channel messages handled before parsing, rejects player-originated spoofing, validates `ServerConnection` role, target and request freshness, and uses public Velocity connection-request APIs. Never trust player-supplied destination IDs.

Keep three results distinct:

1. plugin-message receipt/send acceptance;
2. Velocity connection request / target server connection result;
3. destination Paper application result (backend `ADMITTED` or frontend return-arrival ack).

Only stage 3 is application success. Duplicate/replayed/wrong-source/wrong-target/stale messages are rejected. Timeout is failure/unknown with configured bounded retry/fallback; never report success on send or connect initiation alone. Play Again is local backend admission and does not route through the proxy.

API evidence: Velocity 3.3.0 docs describe `ConnectionRequestBuilder#connect()` and statuses and `PluginMessageEvent` source/target/handled result. This version was inspected, not selected; pin and test deployed release/event ordering before implementation. Abrupt process/proxy/node failure has no exactly-once or arrival guarantee.

## 8. World creation, reset and recovery

Paper 1.21.1 Javadocs expose `WorldCreator#createWorld`, async chunk loads and `Entity#teleportAsync`; this is API presence evidence, not live or performance certification. Create/load/unload, block/entity access and player mutation remain main-thread operations. Prepare chunks before admission, marshal completion, check teleport Boolean and revalidate tokens. Do not infer world creation is async.

Warm reset: close admission; safely transfer or stage all players; cancel tasks; remove entities and fake profiles from all prior viewers; release freezes; restore permitted player snapshots; clear instance UI/audience; restore journal/tile state; verify zero residual tasks/entities/members/viewers and baseline; only then reopen. Any failure quarantines.

Cold removal additionally requires successful unload, no player/entity/viewer/ticket remaining, generated world path under canonical managed root and matching world UUID/owner marker before deletion. Otherwise preserve evidence and quarantine. `setAutoSave(false)` is not rollback.

Current format-1 `BlockJournal` is not a crash-recovery authority: name-only world lookup, hash key, direct YAML save, no full schema/count/checksum/ownership validation, malformed-entry skip and clear after partial restore. Quarantine legacy journals; never restore by name. Required future journal: per-instance manifest binds schema, ID, generated world, UUID, owner marker, canonical path, count/checksum and all block/tile state; full validation before writes; durable write-ahead preimages; idempotent replay; original evidence retained through verified restore; recovery completes before READY. Filesystem force/atomic rename guarantees are conditional. Current backend player snapshots are memory-only and cannot recover abrupt-crash inventories. Cross-server return additionally needs a separate frontend-local pre-entry checkpoint and a tested playerdata authority/save-order policy; never apply a Bukkit `Location` captured on one Paper server to another.

## 9. Version and operational gates

| Surface | Evidence / current status | Required acceptance |
|---|---|---|
| Paper | Repository Maven/bundled API 1.21.4; project comments cite Java 21 and Paper 1.21.1 live rig. | Pin exact Paper API + server and compile/live-test it; no compatibility inferred from `api-version: '1.21'`. |
| Velocity | 3.3.0 API pages reviewed; deployed version absent. | Pin coordinator API/server; test request statuses, message source handling, target event and application ack. |
| Citizens | Current docs/Javadocs expose NPC ID/UUID and right-click event; supported patch is version-specific. | Pin a compatible build and test load order, role classloading, NPC deletion/rebind and event behavior. |
| NMS renderer | Reflection-based packets with mannequin fallback. | Packet capture and human-client visual check on exact Paper/proxy/client matrix. |
| Folia | Current metadata states unsupported. | Remains unsupported. |
| World storage | No target host/filesystem specified. | Validate managed root, backups, permissions, atomic move/flush, restart recovery and retention. |

Operations config must include required runtime role, frontend ID, one backend ID, channel/schema, NPC ID+UUID (frontend), managed-world root/prefix, finite instance/preparation caps, admission/reservation timeout, warm pool, return destination/retry/fallback and recovery policy. Role/server IDs/world root/journal schema/resource limits are restart/drain settings, not casual reload fields. Missing/unsafe safety configuration fails closed.

## 10. Test, performance and approval summary

Test evidence must be labeled H (headless), P (live Paper), K (packet capture), C (human client), V (Velocity integration) or S (soak). Required gates include lowest-ID allocation, reservation races, 8/9 and countdown boundaries, zero-write corrupt recovery, two simultaneous matches, all packet/UI audiences, spectator fence, Play Again source exclusion, transfer failures and replay rejection, frontend outage, backend drain/crash, exact version compatibility, and 100 warm/cold lifecycle cycles. See [PHASE1_TECHNICAL_DESIGN.md](PHASE1_TECHNICAL_DESIGN.md) §15 and [TEST_PLAN.md](TEST_PLAN.md).

Benchmark on production-like Paper/Java/proxy/hardware; measure p95/p99 MSPT, heap/GC, world/chunk count, preparation/startup/recovery time, disk, tasks/entities/viewers and packet counts at 1/2/4/... concurrent full matches. Set operator budgets before choosing maximum instances. No benchmark or test has run in this phase; no numeric cap is asserted.

Open decisions: selected frontend/fallback; exact Paper+Java, Velocity and Citizens versions; one-JAR classloading proof versus split artifacts; resource budgets/caps/world root/filesystem; return retry/drain policy; legacy `forcestart` exception below four; crash-safe player inventory restoration; tile-state baseline. See [OPEN_DECISIONS.md](OPEN_DECISIONS.md).
