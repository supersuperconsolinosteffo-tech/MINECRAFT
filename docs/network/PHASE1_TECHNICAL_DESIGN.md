# Mace Roulette Network — Phase 1 Technical Design

> **Phase 1.6 status/correction notice (2026-12-08):** This file preserves the original Phase 1 proposal and its history. The authoritative corrective resolution of audit findings A1–A7 is now [`PHASE1_CORRECTED_ARCHITECTURE.md`](PHASE1_CORRECTED_ARCHITECTURE.md). Where this proposal's earlier transfer order, recovery, player-state, cleanup, packaging or version text conflicts with that correction, treat it as historical proposal text and follow the clearly labeled recommendations/gates in the Phase 1.6 correction. The correction does not alter fixed requirements or authorize runtime work. The adversarial audit remains unchanged.

**Status:** design proposal for approval; Option B topology and one-backend-JVM constraint are fixed. This document authorizes no runtime implementation. This phase is repository/API investigation and `docs/network/` Markdown only.

**Repository basis:** branch `arena/c7d1f856-minecraft`, checked-out source at the Phase 0 baseline lineage. The current plugin is a single-match Paper plugin, not a network-ready multi-instance implementation. No Java, test, build, dependency, runtime config, plugin metadata, JAR or server files are changed by this design.

**Evidence labels:** **[CODE]** inspected repository behavior; **[API]** platform/API documentation; **[REQ]** user/Phase 0 constraint; **[INFERENCE]** engineering implication; **[REC]** recommended target; **[OPEN]** requires explicit approval, deployment evidence or both. A recommendation is not an implemented capability or a passed test.

## 1. Executive decision record

| Topic | Phase 1 conclusion | Status |
|---|---|---|
| Deployment topology | Configurable existing Hub **or** Minigames Paper front end hosting a Citizens NPC → Velocity → exactly one dedicated Mace Roulette Paper backend. | **[REQ] Fixed: Option B approved.** |
| Match hosting | All concurrent logical matches run as isolated `MatchInstance` objects inside that one backend Paper JVM. Never a Paper process/container/server per match. | **[REQ] Fixed.** |
| Authority | Front end owns NPC binding and entry intent only. Backend owns admission, all match state, worlds/arenas, players, tasks, audiences, spectators, restoration and cleanup. | **[REQ] Fixed.** |
| Instance selection | Main-thread allocator chooses the lowest numeric ID among READY, accepting, capacity-available instances; no random or population-based selection. | **[REQ] Fixed.** |
| Match limits | Four admitted players starts countdown; target capacity eight; actual UI count is admitted `n/8`; late joins do not reset deadline; dropping below four cancels; ninth is rejected from that instance. | **[REQ] Fixed.** |
| Admission | Reservation consumes capacity but not occupancy; commit only after target arrival, successful safe lobby teleport and current token/readiness checks. | **[REQ] Fixed.** |
| Isolation | One instance owns all mutable gameplay collaborators and scopes audiences, entities, tasks, listeners, snapshots and journals. One registered listener set dispatches by authoritative UUID/entity ownership. | **[REC] Required for acceptance.** |
| World layout | Prefer one plugin-owned void world per logical instance, with that instance's waiting area and arena. Warm reuse after verified reset; cold destruction is optional. | **[REC] Not yet measured/approved.** |
| Paper packaging | Prefer one distributable Paper JAR with mutually exclusive `frontend` / `backend` roles only if Citizens API linkage is proven lazy and role gates run before game/world initialization; otherwise split frontend bridge and backend match artifacts. | **[REC] Conditional.** |
| Proxy | A small Velocity coordinator validates server-originated correlated intents, uses public Velocity connection requests, and separates proxy transport success from backend/frontend application acknowledgement. It owns no matches. | **[REC] Required by current acknowledgement requirements.** |
| Version floor | Paper 1.21.1 / Java 21 is the working API floor proposal; existing Maven/bundled API is 1.21.4 and whole-plugin minimum is not certified. Pin exact Paper, Citizens and Velocity builds before implementation. | **[OPEN] Compatibility gate.** |
| Recovery | Current BlockJournal is explicitly not a safe recovery authority. Require a versioned, owner/UUID/path-verified, full-parse, fail-closed journal and recovery before allocation. | **[REQ] Fixed safety constraint; schema/build is future work.** |

### Recommendation in one sentence

Keep existing gameplay rules and pure core, refactor singleton managers behind one backend-owned instance context, and only then add a deterministic allocator plus a versioned admission/transfer transaction; make no external transfer or match admission appear successful before its application-level commit point.

## 2. Scope, assumptions and non-goals

### Included in this design

- Static source audit and class-by-class migration boundary.
- Multi-instance ownership model, resource and match lifecycle, capacity, allocator and membership invariants.
- Approved Option B roles, optional Citizens integration boundary, Velocity request/ack protocol and failure semantics.
- Candidate world creation, warm reset/cold destroy and recovery model.
- Operator configuration/operations, compatibility gates, benchmark plan, milestones, test matrix and risk/approval register.

### Excluded

- No code, tests, build files, dependency versions, `plugin.yml`, `config.yml`, JARs, live servers, proxy, credentials, deployment or test execution.
- No per-match JVM, container, Pterodactyl server or proxy-owned match state.
- No parties, cross-server stats/leaderboards/replays, arbitrary player world templates or Folia support.
- No redesign of established combat, clone, swap or geometry rules unless a later review finds a proven defect and obtains gameplay approval.
- No claim of exactly-once message/transfer semantics through abrupt process, proxy, node or storage failure.

### Assumptions to validate rather than treat as fact

1. The dedicated backend has a stable persistent plugin-data and managed world root with backups and filesystem permissions controlled by its operator.
2. A supported Velocity proxy version can host the coordinator and the relevant backend servers are registered and reachable.
3. The backend has enough main-thread time, heap, disk and world budget for the operator-approved concurrency envelope. No numeric envelope is yet justified.
4. Citizens will be installed only on the selected front-end role. The current plugin has no Citizens binding code.

## 3. Evidence and repository audit summary

### 3.1 Facts established by inspected code

- `MaceRoulettePlugin.onEnable()` constructs one `GameManager`, `ArenaManager`, `LobbyManager`, `CloneManager`, `MaceManager`, `MovementFreeze`, `SwapManager`, `EliminationManager`, `PlayerStateManager`, `ItemFactory`, `UIManager`, then registers listeners and one periodic `game.tick()` / `freeze.verify()` task. It unconditionally prepares the configured arena/lobby and is unsafe to copy to a Hub as-is. **[CODE]**
- `GameManager` owns one `LinkedHashSet` queue, one task set, one `MatchSession`, one state machine and global countdown/attack/transition behavior. It broadcasts with `Bukkit.getOnlinePlayers()` in several round/result paths and reads collaborators through plugin-global accessors. **[CODE]**
- `MatchSession` is an appropriate pure per-match bookkeeping core: participant/living/eliminated/disconnected/swap sets, assassin, attempt and winner. It has no Bukkit types. `StateMachine`/`GameState` model only the current game lifecycle, not world readiness or instance resource state. **[CODE]**
- `ArenaManager` resolves one configured world by name and fixed global `arena-journal.yml`; `LobbyManager` resolves one configured lobby world and fixed `lobby-journal.yml`. Both mutate blocks; generated lobby signs are tile entities. **[CODE]**
- `BlockJournal` uses a format-1 YAML map with a name/coordinate hash key and block-data text; writes directly to target YAML; does not validate schema/count/checksum/owner UUID; restore skips unresolved entries and clears the in-memory map. It is not a write-ahead or fail-closed recovery system. **[CODE]**
- `PlayerStateManager` snapshots inventory, armor/offhand, game mode, location, health/food/XP/effects, movement/flight, glow and fire in memory only. Snapshot state is not durable across process crash. **[CODE]**
- `CloneManager` owns one renderer, UUID tracked set, mirror locations, armor-stand hitboxes and one ticking task. `PacketCloneRenderer` has multiple `sendToAll()` call sites that iterate every online player; a separate per-instance world is not sufficient to isolate those raw packets. **[CODE]**
- `UIManager` has one bossbar and process-wide chat/raw broadcasts and hide-all logic. `SwapManager` has a sound loop to all online players. `MaceManager`, `CloneManager`, `GameManager` and plugin root schedule tasks; task ownership must be explicit and cancelled by instance. **[CODE]**
- `MatchListener` and `ConnectionListener` dispatch through singleton getters. Combat, clone hit, spectator, world protection, inventory and disconnect paths all need exact instance resolution. **[CODE]**
- `ConfigModel` currently has one arena world/center and one lobby location plus 4–8 defaults; `ConfigManager` warns/defaults invalid settings rather than failing closed. No instance cap, role, proxy, return, pool or recovery owner settings exist. **[CODE]**
- The existing `plugin.yml` has `api-version: '1.21'`, `folia-supported: false`, optional SkinsRestorer only; no Citizens/Velocity integration. `pom.xml` / bundled API target Paper 1.21.4; code comments cite Java 21 and Paper 1.21.1 live target. An API version label does not prove method compatibility. **[CODE]**
- Repository contains 44 main Java source files and one Java test file (`Tests.java`). A historical test/live result is not a current test result. The server-independent test harness is not evidence of Bukkit world, proxy, packet or visual behavior. **[CODE]**

### 3.2 Platform evidence reviewed

- Paper 1.21.1 Javadocs expose `WorldCreator#createWorld`, `World#getChunkAtAsync` overloads and `Entity#teleportAsync`; these are API-surface evidence, not performance/behavioral acceptance. World create/load/unload and all Bukkit state access remain main-thread work in this design. [Paper `WorldCreator` 1.21.1](https://jd.papermc.io/paper/1.21.1/org/bukkit/WorldCreator.html), [Paper `World` 1.21.1](https://jd.papermc.io/paper/1.21.1/org/bukkit/World.html), [Paper `Entity` 1.21.1](https://jd.papermc.io/paper/1.21.1/org/bukkit/entity/Entity.html), [Paper scheduler guidance](https://docs.papermc.io/paper/dev/scheduler/).
- Velocity 3.3.0 API docs show `Player#createConnectionRequest(RegisteredServer)`, `ConnectionRequestBuilder#connect()` yielding a result after the user has logged on, and request statuses `SUCCESS`, `ALREADY_CONNECTED`, `CONNECTION_IN_PROGRESS`, `CONNECTION_CANCELLED`, `SERVER_DISCONNECTED`. A connection-request result is transport/connection evidence, not proof that destination Paper accepted application admission. [Connection request](https://jd.papermc.io/velocity/3.3.0/com/velocitypowered/api/proxy/ConnectionRequestBuilder.html), [statuses](https://jd.papermc.io/velocity/3.3.0/com/velocitypowered/api/proxy/ConnectionRequestBuilder.Status.html), [Velocity Player](https://jd.papermc.io/velocity/3.3.0/com/velocitypowered/api/proxy/Player.html).
- Velocity 3.3.0 `PluginMessageEvent` can originate from a proxy player or backend `ServerConnection`; it exposes source/target and a `ForwardResult` (`handled` or `forward`). Official docs explicitly warn that forwarding backend messages may permit client forgery. Design must mark the channel handled before parsing and only accept expected server-originated messages from a configured server identity. [PluginMessageEvent](https://jd.papermc.io/velocity/3.3.0/com/velocitypowered/api/event/connection/PluginMessageEvent.html), [ForwardResult](https://jd.papermc.io/velocity/3.3.0/com/velocitypowered/api/event/connection/PluginMessageEvent.ForwardResult.html), [Velocity plugin messaging guide](https://docs.papermc.io/velocity/dev/plugin-messaging/).
- Velocity 3.3.0 `ServerConnectedEvent` is documented as firing after successful connection to target and de-establishment of the prior connection. It remains distinct from the target plugin's application-level response. [ServerConnectedEvent](https://jd.papermc.io/velocity/3.3.0/com/velocitypowered/api/event/player/ServerConnectedEvent.html).
- Citizens API guidance says to wait for Citizens enable/load before calling `CitizensAPI`; official Javadocs expose `NPC#getId()` and `NPCRightClickEvent`. Citizens' supported-version guidance is patch-specific, so this does not pin a Citizens artifact compatible with this project's exact Paper build. `softdepend` expresses optional ordering/full functionality, not proof that optional API classes are safe to load in the backend role. [Citizens API guide](https://wiki.citizensnpcs.co/API), [NPC API](https://jd.citizensnpcs.co/net/citizensnpcs/api/npc/NPC.html), [right-click event](https://jd.citizensnpcs.co/net/citizensnpcs/api/event/NPCRightClickEvent.html), [supported versions](https://wiki.citizensnpcs.co/Supported_Versions), [Paper plugin metadata](https://docs.papermc.io/paper/dev/plugin-yml/).

The referenced Velocity Javadocs are 3.3.0 API pages and Citizens Javadocs are the moving current API. Neither is a selected deployment version. No API code was compiled, no live behavior was tested, and no compatibility is certified by these lookups.

## 4. Proposed target topology and trust boundaries

```text
Players
  │ right-click bound Citizens NPC (numeric ID + UUID checked)
  ▼
Existing Hub OR Minigames Paper front end (configurable; bridge role only)
  │ server-originated, versioned entry intent via registered channel
  ▼
Velocity + small Mace Roulette transfer coordinator
  │ public connection request to configured destination; correlated request ID
  ▼
Exactly one dedicated Mace Roulette Paper backend (backend role)
  ├── RecoveryCoordinator → InstanceRegistry / ordered IDs
  ├── MembershipLedger + AdmissionService + Allocator
  └── MatchInstance #N (all active logical matches share this one JVM)
```

### Ownership matrix

| Concern | Front end | Velocity coordinator | Backend |
|---|---|---|---|
| Citizens NPC creation/binding | Owner; validates ID/UUID and click event | None | None |
| Entry/return route intent | Sends only allowed server-originated intent | Validates source, destination, request freshness; performs player connection request | Publishes readiness/admission/return result for correlated request |
| Match/queue/admission state | Never | Never | Sole authoritative owner |
| Arenas/worlds/restore | Never | Never | Sole owner, per instance |
| Player active match membership | Never | Tracks transport correlation only, no gameplay occupancy | Sole UUID ledger; commit after destination safe arrival/teleport |
| Active match operation if front end unavailable | No new NPC joins | May still process existing routes if online | Continues independently |
| Data persistence | NPC binding config and a separate pre-entry player-state checkpoint for safe restoration (not match state) | Proxy request correlation/cache only; no gameplay or inventory authority | IDs, ownership manifests, journals, per-backend match snapshots and membership; exact playerdata authority must be validated |

Trust model: the proxy accepts intents only from the configured backend `ServerConnection` identity for that role, never a player-originated `PluginMessageEvent`; the specific connected player/target, channel, version, request ID, allowed source and target server are checked. Mark the message handled before rejecting/parsing so it cannot fall through as a client relay. A compromised trusted server remains inside the trust boundary; a shared-secret MAC may be evaluated if the operator threat model requires it, but secret storage/rotation and protocol ownership need approval. Do not put keys in this document, logs, URLs or player-controlled data.

## 5. Class-by-class source-to-target mapping

The migration targets below are architectural boundaries, not new APIs or code already present. Pure game rules remain server-independent wherever practical.

| Existing source | Current responsibility / hazard | Proposed target and ownership |
|---|---|---|
| [`MaceRoulettePlugin.java`](../../src/main/java/dev/maceroulette/MaceRoulettePlugin.java) | Creates one instance of every manager, unconditionally prepares one arena/lobby, registers listeners/commands and global tick. | Thin application root. Parse role before constructing role-specific services. Backend initializes recovery/registry/instance factory once; frontend initializes only `NpcBinding`/`FrontEndBridge`; invalid role/recovery fails closed. |
| [`command/MaceRouletteCommand.java`](../../src/main/java/dev/maceroulette/command/MaceRouletteCommand.java) | Commands call singleton `plugin.game()/arena()/lobby()`; setup mutates one configured world. | Role-gated command facade. Backend player join/leave/swap resolves UUID membership; admin status/instance diagnostics target explicit ID; legacy world setup commands are replaced by generated-world lifecycle operations. Frontend exposes only NPC bind/status actions. |
| [`command/SwapCommand.java`](../../src/main/java/dev/maceroulette/command/SwapCommand.java) | Invokes global swap manager. | Resolve the caller's active MatchInstance via MembershipLedger and invoke its swap service. |
| [`config/BukkitConfigSource.java`](../../src/main/java/dev/maceroulette/config/BukkitConfigSource.java) | Bukkit-backed `ConfigSource`. | Shared config parsing only; role-specific validated immutable settings separated from per-instance runtime state. |
| [`config/ConfigManager.java`](../../src/main/java/dev/maceroulette/config/ConfigManager.java) | Loads one forgiving gameplay config. | Shared versioned config loader; safety-critical role/server/path/capacity/return values fail closed, not default to an unsafe world. Reload disallowed for topology/resource identity while live instances exist unless a drain migration is designed. |
| [`config/Messages.java`](../../src/main/java/dev/maceroulette/config/Messages.java) | Shared message defaults/migrations, mutable loaded values. | Application-level immutable message catalog; templates support actual count `{current}/{max}` and instance-local audience rendering. |
| [`core/ArenaPlan.java`](../../src/main/java/dev/maceroulette/core/ArenaPlan.java) | Pure block geometry. | Reuse unchanged; instance config/world passed from owning arena adapter. |
| [`core/BlockPos.java`](../../src/main/java/dev/maceroulette/core/BlockPos.java) | Pure coordinate record with packed key. | Reuse as value type; recovery key must include instance/world identity and must not rely on hash collision-prone legacy key. |
| [`core/BlockRole.java`](../../src/main/java/dev/maceroulette/core/BlockRole.java) | Pure platform block role. | Reuse; instance theme is immutable config. |
| [`core/CircleGeometry.java`](../../src/main/java/dev/maceroulette/core/CircleGeometry.java) | Pure circle, spawn and formation math. | Reuse; center/radius come from instance-specific arena configuration. |
| [`core/ClonePose.java`](../../src/main/java/dev/maceroulette/core/ClonePose.java) | Pure pose data. | Reuse unchanged. |
| [`core/CombatRules.java`](../../src/main/java/dev/maceroulette/core/CombatRules.java) | Pure attack verdict logic. | Reuse unchanged unless the separately validated Paper compatibility gate identifies a rule/API discrepancy. |
| [`core/ConfigModel.java`](../../src/main/java/dev/maceroulette/core/ConfigModel.java) | One-server gameplay values plus one arena/lobby world coordinates. | Keep gameplay model concepts, split into immutable shared `GameplayConfig`, validated `NetworkConfig` and immutable per-instance `ArenaSpec`; no mutable `ConfigModel` lookup through plugin globals in match code. |
| [`core/ConfigSource.java`](../../src/main/java/dev/maceroulette/core/ConfigSource.java) | Pure settings source interface. | Reuse for validation/headless config tests. |
| [`core/GameState.java`](../../src/main/java/dev/maceroulette/core/GameState.java) | Per-match phases and derived movement rules. | One state per MatchInstance; do not add resource lifecycle states here. Preserve existing rule semantics. |
| [`core/MatchSession.java`](../../src/main/java/dev/maceroulette/core/MatchSession.java) | Pure participant/living/eliminated/disconnected/swap/round data. | One per MatchInstance; player's cross-instance ownership remains in central MembershipLedger, avoiding duplicated membership authority. |
| [`core/PlannedBlock.java`](../../src/main/java/dev/maceroulette/core/PlannedBlock.java) | Pure planned block value. | Reuse unchanged. |
| [`core/SpawnPoint.java`](../../src/main/java/dev/maceroulette/core/SpawnPoint.java) | Pure spawn value. | Reuse unchanged. |
| [`core/StartPolicy.java`](../../src/main/java/dev/maceroulette/core/StartPolicy.java) | Pure single-game start policy incl. forced 2-player path. | Reuse only after resolving network minimum: baseline is countdown/start at four; do not silently allow legacy forcestart to bypass 4-player admission. Any lower-than-four admin exception is an explicit gameplay approval. |
| [`core/StateMachine.java`](../../src/main/java/dev/maceroulette/core/StateMachine.java) | Pure game state transitions/history. | One per match. Separate InstanceResourceState and BackendReadiness state machines are new concepts. |
| [`core/Vec2.java`](../../src/main/java/dev/maceroulette/core/Vec2.java) | Pure geometry value. | Reuse unchanged. |
| [`game/ArenaManager.java`](../../src/main/java/dev/maceroulette/game/ArenaManager.java) | One configured name-resolved arena, fixed journal, block build/shrink/restore. | `InstanceArena` injected with exact owned World + instance ID/config + RecoveryJournal. Region mutations restricted to managed instance world and journal transaction. |
| [`game/BlockJournal.java`](../../src/main/java/dev/maceroulette/game/BlockJournal.java) | Legacy format-1 block YAML; no safe ownership/recovery proof. | Retire as authoritative recovery mechanism. Replace with versioned per-instance WAL/snapshot adapter; quarantine legacy journal, never restore it by world name. |
| [`game/CloneManager.java`](../../src/main/java/dev/maceroulette/game/CloneManager.java) | One tracked clones/hitboxes/map, global arena lookup, one task. | Instance-owned clone service; enforce owner instance and world on spawn/update/hit. Keep exact prior viewer set per fake entity for remove/refresh and player transfer. |
| [`game/EliminationManager.java`](../../src/main/java/dev/maceroulette/game/EliminationManager.java) | One eliminated list; global session, arena, clones, UI; spectator teleports. | Instance-owned elimination; attach spectator role within ledger; remove gameplay ability/items; present Play Again/Back choices. |
| [`game/GameManager.java`](../../src/main/java/dev/maceroulette/game/GameManager.java) | Singleton queue/session/timers/tasks/lifecycle; global online loops. | Extract `MatchEngine` per instance. It owns queue of committed local waiting players only, one MatchSession/state/deadlines/task scope, and only broadcasts through its Audience. |
| [`game/ItemFactory.java`](../../src/main/java/dev/maceroulette/game/ItemFactory.java) | Tags game items and purges all online players in helper. | Shared item construction; purge must accept an explicit player/instance ownership, never scan/purge players from other matches. Preserve PDC game-item identity. |
| [`game/LobbyManager.java`](../../src/main/java/dev/maceroulette/game/LobbyManager.java) | One public lobby, one fixed journal/flag; may place signs/tile entities. | `InstanceWaitingArea` inside each owned instance world, independently prepared. Define tile-state restoration or replace sign blocks with tracked non-block UI before journal acceptance. Front-end Hub lobby is not managed by this plugin. |
| [`game/MaceManager.java`](../../src/main/java/dev/maceroulette/game/MaceManager.java) | One ItemDisplay, task maps and animation. | Per-instance display/task owner; PDC instance ID on real entities; cleanup fails/quarantines if owned entity removal cannot be verified. |
| [`game/MovementFreeze.java`](../../src/main/java/dev/maceroulette/game/MovementFreeze.java) | One global UUID map/event listener and global game lookup. | Per-instance freeze state with global listener dispatching by MembershipLedger. Unfreeze on every transition/removal and reject cross-instance teleport callback. |
| [`game/PlayerStateManager.java`](../../src/main/java/dev/maceroulette/game/PlayerStateManager.java) | Memory-only snapshots keyed UUID. | Backend server-local snapshot vault linked to ledger, plus a distinct frontend pre-entry checkpoint for that server's player state. Restore each only on its owning server; never teleport using a Location from another server. Exact shared-playerdata authority and crash persistence require deployment approval/tests. |
| [`game/RoundOutcome.java`](../../src/main/java/dev/maceroulette/game/RoundOutcome.java) | Pure outcome enum. | Reuse unchanged. |
| [`game/SwapManager.java`](../../src/main/java/dev/maceroulette/game/SwapManager.java) | Global game/clone/service and global sound loop. | Per-instance swap service; sound/particle audience scoped; retain one-use session rule. |
| [`game/clone/CloneRenderer.java`](../../src/main/java/dev/maceroulette/game/clone/CloneRenderer.java) | Visual renderer interface. | Add explicit instance audience/owner context to renderer calls; keep interface behavior per owner. |
| [`game/clone/MannequinCloneRenderer.java`](../../src/main/java/dev/maceroulette/game/clone/MannequinCloneRenderer.java) | ArmorStand visual entities per renderer, no instance tag. | Per-instance renderer; tag every entity with instance ID/PDC; viewer/world cleanup tests. |
| [`game/clone/PacketCloneRenderer.java`](../../src/main/java/dev/maceroulette/game/clone/PacketCloneRenderer.java) | Reflection NMS packets; `sendToAll()` sends packets to all online players. | Per-instance packet renderer using explicit viewer set; track profile visibility by viewer, send spawn/move/equipment/remove only to intended audience; validate entity/profile ID reuse. No global sends. |
| [`game/clone/PlayerSkinResolver.java`](../../src/main/java/dev/maceroulette/game/clone/PlayerSkinResolver.java) | Mutable cache/invalidation keyed UUID, optional SkinsRestorer reflection. | Shared app service only if thread-confined and cache invalidation keyed by profile generation; no match state. Keep optional SkinsRestorer integration separate from Citizens role. |
| [`game/clone/Reflect.java`](../../src/main/java/dev/maceroulette/game/clone/Reflect.java) | Reflection helper. | Reuse only behind server-version compatibility tests; no mutable match data. |
| [`game/clone/SkinSource.java`](../../src/main/java/dev/maceroulette/game/clone/SkinSource.java) | Pure source enum. | Reuse unchanged. |
| [`listener/ConnectionListener.java`](../../src/main/java/dev/maceroulette/listener/ConnectionListener.java) | Global join/quit calls to one game manager. | One listener dispatches to PendingTransfer/AdmissionService/ledger; quit cancels reservation or transitions the exact instance membership; join handles backend-arrival correlation and return restoration. |
| [`listener/MatchListener.java`](../../src/main/java/dev/maceroulette/listener/MatchListener.java) | Global combat/world/item interactions; clone lookup via one manager. | One registered listener routes by UUID ledger and entity PDC/owner ID; enforce spectator fence; world events require exact instance world. Frontend role does not register it. |
| [`ui/UIManager.java`](../../src/main/java/dev/maceroulette/ui/UIManager.java) | One bossbar and global broadcasts/hide-all. | Split shared message rendering from `InstanceAudience` / per-instance UI owner. Track exact bossbar viewers, chat/actionbar/title/sound/particle recipients; no all-online match output. |
| [`util/RayCast.java`](../../src/main/java/dev/maceroulette/util/RayCast.java) | Ray test with Bukkit vectors. | Keep utility; call only for local instance clone/player candidate set. |
| [`util/Text.java`](../../src/main/java/dev/maceroulette/util/Text.java) | Pure Adventure text conversion. | Reuse unchanged. |
| [`src/test/java/dev/maceroulette/test/Tests.java`](../../src/test/java/dev/maceroulette/test/Tests.java) | One headless pure test runner. | Extend in future authorization with allocator/ledger/WAL/protocol pure tests; do not claim it validates Paper/proxy behavior. |
### 5.1 Additional target-only components

| New responsibility | Required invariant |
|---|---|
| `BackendRoleBootstrap` / `FrontendRoleBootstrap` | Validate explicit role before constructing world/game/Citizens services; fail closed on missing/invalid role. |
| `InstanceRegistry` | Main-thread ordered map of numeric ID → resource lifecycle; monotonic IDs persist across restart and are never reused after ambiguous allocation. |
| `MatchMembershipLedger` | Sole UUID owner; one active instance role at most, optional single transfer reservation; derived indexes only. |
| `AdmissionService` + `LobbyAllocator` | Validate, reserve, teleport, revalidate and commit/rollback transaction on backend main thread. |
| `InstanceFactory` / `WorldProvider` | Create/load/prepare only generated managed worlds; verify world identity; never publish partial resources. |
| `RecoveryCoordinator` | Validate all manifests/journals and complete recovery or stop backend matchmaking before listeners expose READY. |
| `InstanceTaskScope` / `EntityRegistry` / `Audience` | Own all asynchronous tasks, real entities, fake packet visibility and audience membership; cleanup verifiable. |
| `PendingTransferRegistry` | Correlate request IDs, UUIDs, source/destination/purpose, timeout, transport result and application result; deduplicate/replay-reject. |
| `NpcBinding` / `CitizensAdapter` | Frontend-only Citizens access and persisted numeric ID + UUID; no game/instance dependency. |
| `VelocityTransferCoordinator` | Proxy-level trusted route and acknowledgement state only; never allocate instances or own match rules. |

## 6. State, ownership and non-negotiable invariants

### 6.1 Thread/ownership policy

All Bukkit API object access/mutation, player/world/entity operations, registry/ledger transitions, allocator decisions, gameplay state and Audience changes are main-thread confined. Asynchronous chunk/teleport/file/proxy completions carry immutable identifiers/results only, then marshal to the backend main thread and revalidate UUID, request token/generation, instance lifecycle, reservation, plugin draining state and player connection. Never block the main thread waiting on `Future`, disk fsync or proxy response. Do not add `synchronized` as a substitute for a single state owner. Folia is explicitly unsupported.

### 6.2 Player and occupancy definitions

- **Reservation:** temporary capacity lease for a UUID/target instance. It consumes one available seat, does not count as admitted occupancy, does not enter the waiting queue and cannot trigger countdown/UI count.
- **Admitted waiting player:** successful backend arrival + safe lobby teleport + ledger commit; counted as `n/8` and in exactly one instance queue.
- **Participant/living player:** committed match member after match start; remains in exact instance until elimination/disconnect/return rules resolve.
- **Spectator:** non-playing attachment to the source match; has no game items/actions, cannot damage/interact/alter blocks, and receives only source-instance spectator UI/audience.
- **Return pending:** transfer in flight or awaiting destination application acknowledgement; not a second match occupant. Keep a source spectator attachment until source-side departure/cleanup policy can safely release it.
- **Disconnected/pending restore:** no active online occupancy, but an exact ledger/snapshot record may be retained for reconnect policy; it never makes a target instance eligible by itself.

Central invariant: one UUID has at most one active instance attachment and at most one reservation. Play Again is the only case where a source spectator attachment coexists with a *target reservation*; these are distinct roles, source stays non-playing, and commit atomically switches attachment only after target teleport succeeds. Pending reservations never increase displayed count or countdown eligibility.

### 6.3 Instance resource lifecycle (separate from game phase)

```text
ID_RESERVED → CREATING_OR_LOADING → RECOVERING → PREPARING → READY
    ├─ any uncertain/failing operation → FAILED_QUARANTINED
READY → DRAINING → RESETTING → READY                  (warm reuse)
READY → DRAINING → RESETTING → UNLOADING → DESTROYED (cold destroy)
```

- `READY` requires exact world owner/UUID/path proof; journal/recovery validation complete; waiting area and arena safe and prepared; baseline consistent; task/entity registries clean; configured resource cap not exceeded; admission enabled.
- `READY` must not mean “world object exists” or “creation returned non-null”.
- `FAILED_QUARANTINED` is visible to operators and never allocator-eligible. Preserve its world directory and journal evidence unless ownership/path and cleanup are proven.
- IDs are monotonically issued from durable backend state. A creation attempt that may have created a world burns its ID; never reuse an ambiguous ID/name. Counter corruption stops new allocation pending operator action.
- Resource lifecycle and match `GameState` are orthogonal: instance `READY` can host `WAITING`, `COUNTDOWN`, or the appropriate engine lifecycle, but admission additionally requires the per-match state to accept it.

### 6.4 Match state/admission matrix

| Per-instance match state | New reservation? | Waiting count? | Required behavior |
|---|---:|---:|---|
| `WAITING` | Yes if total admitted + reserved < 8 | Admitted only | At fourth committed player, start countdown. |
| `COUNTDOWN` | Yes if capacity | Admitted only | Additional success updates count but does not restart deadline; if admitted count drops below four, cancel and return to `WAITING`. |
| `STARTING` or gameplay states | No | Not queue | Close admission before moving members into arena. |
| `ENDING` / `RESETTING` / `DRAINING` | No | Not queue | Keep source spectators safe; reset only after required departure/restore invariants. |
| `FAILED_QUARANTINED` / destroyed | No | Not queue | Excluded from selector. |

If maximum eight is reached, a ninth player is not admitted to that instance. The allocator may choose the next eligible numeric ID, or create the next never-issued ID subject to configured resource bounds; if neither is possible, return a truthful capacity error.

### 6.5 Deterministic selection algorithm

On backend main thread:

1. Validate role `backend`, backend readiness, sender online, play permission, no existing membership/reservation, and correct arrival intent where required.
2. Derive eligible instances: `resourceState == READY`, admissions open, match state `WAITING|COUNTDOWN`, no source exclusion, and `admitted + valid reservations < 8`.
3. Select `min(instanceId)` among eligible IDs. Population is not a tie-breaker.
4. If empty, attempt one new never-issued ID only if `max-instances`, `max-preparing-worlds`, storage and startup policy permit. ID creation/prepare is non-joinable until READY. Re-evaluate selector after readiness; do not reserve an unready world as admitted.
5. Reserve target capacity with opaque per-admission token and expiry; atomically reject duplicate UUID requests. Revalidate on each async boundary.

With multiple pending creations, serialize ID allocation and cap checks on main thread. Do not allow two requests to issue the same ID or exceed preparation concurrency.

## 7. Admission and transfer transactions

### 7.1 Entry: Citizens click through proxy to backend

1. Front-end checks the clicked `NPC` is the configured binding: numeric ID equals configured ID **and** UUID equals stored UUID; display name is never identity. Click from any other NPC is ignored. Validate player online and optional play permission as configured.
2. Front-end creates random request ID, includes UUID, configured frontend server ID, target backend ID, purpose `ENTRY`, protocol version and bounded expiry. Send via server-originated plugin message. Do not create backend membership or promise a seat here.
3. Velocity marks the configured channel handled before parsing. Accept only the expected source server and player target, validate version/source/target/player association/request freshness, then initiate `Player#createConnectionRequest(backend).connect()`. Never treat `Server#sendPluginMessage` boolean or channel receipt as arrival.
4. Velocity retains the pending request keyed to UUID and request ID. After matching target connection (`ServerConnectedEvent` / connection future), send a trusted `ENTRY_CONTEXT` envelope through the player's new backend `ServerConnection`, binding request ID, UUID, configured source/target and expiry. A backend `PlayerJoinEvent` without valid context is held in a safe non-match transit state and cannot reserve/admit; it waits only for a bounded context timeout. The exact event ordering and context delivery are version-gated. Velocity `ServerConnection` exposes its associated player/server and plugin-message sink, but send acceptance is still not an app acknowledgement.
5. Only after backend validates `ENTRY_CONTEXT`, backend role/readiness and pending request does local allocation start. Reserve seat; prepare/check safe waiting chunk; teleport to target waiting-lobby location and inspect Boolean success. Re-enter main thread and recheck online state, target READY, match acceptance, reservation token and no conflicting membership.
6. Commit ledger attachment and local queue only after successful teleport. Update every count surface with admitted `n/8`; countdown transitions only on crossing four admitted players. Backend returns correlated application outcome `ADMITTED(instanceId)` or precise `REJECTED(reason)` to coordinator; this is separate from Velocity request `SUCCESS`.
7. Any timeout, quit, teleport cancellation/failure, unready target, duplicate/stale request or disable releases exactly its reservation and keeps/returns player in a safe state. A stale completion cannot resurrect membership. If backend admission fails after proxy transfer, coordinator applies the configured failure/fallback policy; report failure, never invent a match seat.

Transport nuance: Velocity's connection future `SUCCESS` reports that the player connected to the server; `ALREADY_CONNECTED` is not an admission event; `CONNECTION_IN_PROGRESS`, `CONNECTION_CANCELLED`, `SERVER_DISCONNECTED`, exceptional completion and timeout are non-success for this request unless the correlation layer proves an already completed matching operation. Exact mapping needs the selected Velocity release and integration tests.

### 7.2 Play Again

- On elimination, source instance `S` marks UUID as spectator and disables all game actions/items. The player remains attached to S while allocator is asked for another eligible instance with `excludeInstanceId=S`.
- A different target reservation may coexist with source spectator attachment. If no eligible target exists, create another instance only within caps; otherwise explain the capacity result and keep a safe non-interacting spectator in S until S ends.
- Teleport to target waiting area; on success and fresh token check atomically remove S spectator/viewer membership, attach target admitted waiting status, add to target queue and clear reservation. Countdown rules apply to target's committed count only.
- On failure/cancel, release target reservation once and retain the source spectator. S remains excluded for this request even if it resets while the transaction is pending.

### 7.3 Back to Lobby and automatic return

- Back to Lobby requests a configured target (Hub or Minigames) through Velocity. Keep the source spectator safe while no target connection has completed. Do not detach source state or report success on message acceptance or connection-request issuance.
- After Velocity observes the configured destination connection and sends `RETURN_CONTEXT`, the frontend holds the player in a safe non-game state until that context is validated, then sends correlated `RETURN_ARRIVAL_ACK`. `ServerConnectedEvent` / connection request result is transport state; the frontend acknowledgement is application state.
- When the source observes transfer departure, remove the player from its world/audience and atomically convert the backend ledger attachment into a non-occupying return-pending record; this is not success. The proxy coordinator retains the correlated saga until frontend app ack. If the route fails before source departure, keep the source spectator; if the frontend app ack times out after departure, do not claim success and apply the configured retry/fallback/reconciliation policy.
- At match end, source cleanup cannot strand an online spectator in a world being reset/unloaded. If the return has not departed, keep or move the player to a known safe backend transit location before detaching match occupancy; if staging fails, quarantine source instance. If source departure already occurred, match cleanup may proceed once the player is absent and audience/entity cleanup verifies, while the coordinator separately tracks destination acknowledgement. Never unload/reset while a player remains in the world or subscribed to its audience.
- When nobody chooses, remain source spectator until match end and run the same return procedure. Return failure does not rejoin gameplay.

#### Player-state preservation across server boundaries

The existing `PlayerStateManager` captures a memory-only `Snapshot` including a Bukkit `Location`; that `Location` belongs to the world/server where it was captured and must never be teleported on another backend. A safe cross-server return therefore needs separate server-local checkpoints, not one snapshot shared across Paper worlds:

1. Before the frontend starts `ENTRY_INTENT`, save an immutable, versioned checkpoint of the player's frontend-local inventory/armor/offhand, game mode, effects, health/food/XP, movement/flight/fire/glow and safe return location, keyed by UUID + request ID. Persist it durably on the frontend and retain it through entry failure, disconnect, backend play and return retries. This is player restoration data only; frontend still owns no match state, queue or arena.
2. Backend captures its own local pre-match snapshot before changing gameplay state. Before a successful external return or normal cleanup, restore only through that backend's own APIs/worlds and use a separate safe-return/staging path; never apply the frontend `Location` on backend. The current code's `restore()` combines state and location, so future implementation needs an explicit server-local return adapter and tests.
3. On return, the frontend validates `RETURN_CONTEXT`, restores its checkpoint idempotently on the frontend main thread, resolves the stored location only if its world/chunk is loaded and safe (otherwise uses a configured safe frontend spawn), then sends `RETURN_ARRIVAL_ACK`. Keep the checkpoint until restore completion is recorded; retries must not duplicate inventory or lose the original snapshot.
4. Determine whether the deployment uses isolated per-server playerdata or a shared/synchronized inventory plugin. Test exact precedence and save ordering on the selected network. If no durable frontend checkpoint or supported restore path exists, do not claim safe inventory/location return; fail closed or keep the player in a safe backend state until the owner resolves policy.

This proposed boundary does not establish crash-safe backend snapshots: the existing backend snapshot is memory-only. Frontend checkpoint persistence, backend snapshot restore ordering, shared playerdata behavior and recovery after abrupt backend/frontend loss are approval and compatibility gates (see O9). Never claim that a proxy connection alone restores player state.

### 7.4 Disconnect/reconnect and shutdown

- Quit before admission commit cancels reservation and invalidates token. Quit after commit follows the match's existing disconnect/elimination semantics for that exact instance and preserves only policy-required snapshot/restore state.
- A player reconnect is resolved by UUID against pending snapshot/return/match state; names are never used. No second assignment occurs until prior record is resolved or explicitly expired by recovery policy.
- Planned backend drain closes admissions, cancels countdowns/aborts or finishes matches by selected operator policy, requests returns, records acknowledgements and verifies source cleanup. `onDisable` is best-effort only; it cannot guarantee an asynchronous proxy transfer will finish after process teardown.
- Normal Paper shutdown runs cleanup while Bukkit is available and then player disconnects; do not promise remote return. Abrupt process crash executes no callback and loses current in-memory player snapshots.

## 8. Instance resource and world design

### 8.1 World topology options

| Option | Advantages | Risks | Recommendation |
|---|---|---|---|
| One plugin-owned void world per logical match | Strong block/entity/world scope; compatible with existing single arena coordinate model; simple instance-to-world ownership; no coordinate collision. | Loaded-world count, chunk memory, generation, filesystem, startup/recovery and tick spikes grow with concurrency; needs leak/resource caps. | **Preferred candidate**, subject to benchmark and world lifecycle tests. |
| One managed world with disjoint instance regions | Fewer world objects. | Every geometry, lobby, event, entity and journal needs spatial partition checks; boundary leaks and generator/terrain interactions are harder to prove. | Not preferred absent measurement showing world-per-instance untenable. |
| External template/reset plugin or cloned template folders | Potential reset optimization. | New dependency/version/support and data-copy safety; world cloning while loaded is unsafe; licensing/ownership/compatibility not investigated. | Out of current design pending separate review. |

One instance world contains its own waiting area and arena at separated, fixed instance-local coordinates. The frontend Hub/Minigames world is outside this system and is never prepared/restored by the backend plugin. The instance waiting area is not an arena participant region: listeners and world protection classify it explicitly. It must not share public lobby state.

### 8.2 World generation/readiness

Paper 1.21.1 Javadocs show synchronous `WorldCreator#createWorld()` returns a `World` or nullable result; do not infer it is asynchronous. Use generated name grammar, monotonic instance ID and canonical managed root only. Verify loaded world UUID, generated name, canonical world-folder path and matching owner marker before block/entity access or recovery. Do not call create/load/unload, read/mutate blocks, inspect chunks/entities, or mutate player state from arbitrary async threads.

Proposed startup/build sequence:

1. Atomically persist a never-reused instance ID and `CREATING_OR_LOADING` manifest before resource side effects.
2. Create/load only the generated world name on main thread with the approved void generator. Validate world UUID/folder/owner token and plugin marker.
3. Run full recovery validation on the exact owned world before rebuilding or declaring it eligible. Legacy format-1 files are quarantined and never automatically applied.
4. Prepare arena/lobby chunks using the documented Paper async chunk API only as load/generation requests. Async completion returns to main thread; all chunk reads, safe-floor/headroom checks, blocks and entities happen there. Bound synchronous build work into measured batches if needed; no unbounded loops over large regions in one tick.
5. Establish the trusted clean baseline, spawn destinations, owner marker and task/entity registry. Only after all readiness checks transition `PREPARING→READY` and publish to allocator.
6. Teleport/admission runs only against READY worlds. Paper `Entity#teleportAsync` is an option to avoid synchronous destination chunk loads; inspect Boolean result and revalidate on main before commit. It does not make world lifecycle or match logic async.

If any step fails or times out, release pending reservations, cancel tasks, prevent allocation, retain evidence and quarantine. Do not delete a partial world until exact ownership, path safety and successful unload have all been independently verified.

### 8.3 Warm reset and cold destruction

**Warm reset (recommended normal cycle):** close admission → drain or safely stage all players/spectators → invalidate callbacks/tokens → cancel every task → remove match-owned real entities and packet profiles from all prior viewers → release freezes → restore in-memory player state where player remains local → clear instance audience/bossbar/UI → restore blocks from validated journal to known baseline → restore permitted tile state → verify arena/lobby baseline, journal completion, entity/task/viewer/member counts → only then `RESETTING→WAITING` and re-open admission. Any failure enters `FAILED_QUARANTINED`; do not call “best effort” success or reuse.

**Cold destroy (optional pool management):** remove from allocator first → drain/return players → same cleanup and restoration checks → unload exact world on main and check return value → verify no plugin-owned entities/viewers/tickets remain → canonicalize the world folder and verify it is a strict child of approved managed root and matches recorded UUID/marker → delete only after all checks → retire ID permanently. Failed unload/path/cleanup means quarantine and no deletion.

`World#setAutoSave(false)` is not rollback and does not replace journal/recovery. Do not turn autosave off as a shortcut. Warm/cold policy and startup retention need live measurement.

### 8.4 Journal/recovery contract (mandatory design gate)

Current `BlockJournal` is not trusted for network recovery. Future per-instance journal contract:

- Root is canonical plugin data path with generated per-instance subdirectory; normalize and reject traversal/symlink escapes. World directory remains under a separately configured canonical managed root.
- Manifest binds schema/version, instance ID, generated world name, world UUID, relative canonical folder, per-world owner marker/token, operation ID, coordinate bounds, entry count and checksum. Identity mismatch is zero-write fail-closed.
- Parse and validate the **entire** journal (schema, counts, duplicate coordinates, bounds, materials/block-data and tile-state serialization, checksum, owner identity/path) before any mutation. Unknown version, truncated/corrupt data, absent world or invalid entry preserves original evidence and quarantines; no skip-one-entry-then-clear behavior.
- Before a world mutation, persist immutable preimage data for the whole bounded transaction (or a correctly ordered append-only WAL) durably, then mutate on main. A crash during mutation replays old values idempotently. Use same-directory temporary file + flush/force + atomic replace where supported; retain prior valid file on failure. Filesystem durability is conditional, not an absolute power-loss promise.
- Verify restoration of every value and the clean instance baseline before marking journal complete. The implementation must validate how world/chunk save completion is established before retiring the only recovery record; keep journal until durable completion semantics are proven on the target Paper/filesystem.
- Store all changed state that the build can mutate. Current lobby writes signs, so either capture/restore tile entity state, or remove tile-entity placement from managed areas. Do not claim exact restoration from `BlockData` alone.
- Recovery occurs before READY publication, allocator access, player admission or role readiness. If a journal cannot be proven, keep the affected instance/backend unavailable and provide operator-visible quarantine diagnostics.
- Player inventories, location and effects currently have memory-only snapshots. Network world recovery does not imply crash-safe player restoration; durable player snapshot persistence requires privacy, serialization and consistency design and remains outside this phase.

No plugin can guarantee restoration through storage-device loss, filesystem failure to honor flush/rename, simultaneous corruption, or a crash before journal data is durable. No crash path can run transfer or in-memory snapshot callbacks.

## 9. Citizens / Paper packaging and role behavior

### 9.1 Recommended deployable shape

**Conditional preference:** one Paper artifact with early, mutually-exclusive `frontend` and `backend` role selection, plus a small separate Velocity coordinator. The role must be read and validated before any match/world/listener manager is constructed. Frontend mode may load only message/config, Citizens adapter, NPC binding and transfer bridge. Backend mode loads recovery and match services without Citizens. Do not use one JAR in both roles with both subsystems active.

Citizens adapter lives in a separate class/package and is loaded only after frontend role plus Citizens-enabled verification; do not expose Citizens types from common entrypoint fields, method signatures, annotations, static initializers or shared listeners. Add a plugin metadata soft dependency for frontend ordering only if exact target classloader behavior is proven; wait for `CitizensEnableEvent`/`CitizensLoadEvent` before CitizensAPI calls per Citizens guide. A missing Citizens install fails the frontend NPC feature with explicit diagnostic; backend remains operational without Citizens. This lazy-linkage safety is **not proven** by docs alone.

**Fallback:** if any backend startup/classloading test fails because Citizens classes are unavailable or linked too early, split a minimal frontend bridge JAR from the backend match JAR. Keep protocol/schema version compatibility explicit across the artifacts. This means two coordinated Paper artifacts, not more server processes.

### 9.2 NPC binding and identity

Network owner creates Citizens NPC using their normal admin workflow on selected front end. Authorized admin binds currently selected/target NPC to the configured service, recording numeric `NPC#getId()` and `NPC#getUniqueId()`; display name is diagnostic only. On click, validate both values, configured server role, player, and binding state. If NPC is recreated, mismatch fails closed and admin must rebind. Store the UUID because numeric ID persistence/reuse behavior across registry resets and server migrations must be tested; do not assume numeric ID alone is globally unique.

Citizens current docs expose right-click event and ID accessor, and recommend waiting for plugin enable/load. The exact Citizens build compatible with the chosen Paper build, binding persistence, hot reload, NPC deletion/recreation, and event priority/cancellation must be verified before implementation.

### 9.3 Install/configure sequence

1. Select and register the existing Hub or Minigames frontend on Velocity; do not hard-code either in the jar.
2. Install/configure the backend Paper role on exactly one dedicated Mace Roulette server; set managed-world/storage/backup policy and conservative caps; validate Paper build and proxy forwarding.
3. Install the Velocity coordinator and configure approved identifiers, channel, role map, fallback and timeout policy. Verify client-originated messages cannot invoke service actions.
4. Install frontend Paper role on selected existing frontend and Citizens compatible build; bind NPC numeric ID + UUID; configure destination as the same dedicated backend ID.
5. Run integration acceptance for entry, admission, Back to Lobby, automatic return, offline/full/unready backend, timeout, front-end outage, and planned backend drain.
6. Upgrade in a maintenance window: drain backend; backup plugin data/worlds/proxy configs/NPC binding; upgrade compatible components as a set; validate status; reopen admissions. Never upgrade by silently reusing a new protocol schema with an old peer.

## 10. Velocity protocol proposal

This section specifies an application protocol candidate, not an established Velocity wire guarantee. Final channel/version/message encoding must be pinned to a selected Velocity release and reviewed before implementation.

### 10.1 Channel and message envelope

Use a namespaced custom channel, not the legacy BungeeCord `Connect` subchannel as the complete reliability protocol. Fixed-width or length-delimited bounded payload; reject oversized payloads, unknown versions/types, invalid UUIDs, duplicate keys, trailing bytes and stale timestamps. Candidate envelope:

```text
magic | protocolMajor | protocolMinor | messageType | requestId(UUID/random 128b)
playerUUID | sourceServerId | targetServerId | purpose | issuedAt | expiresAt
resultCode? | instanceId? | bounded reasonCode?
```

Request IDs are random and one-use; each request has expiry/timeout and a bounded replay cache. Never treat a name/display component as identity or use player-supplied target IDs. Validate target against configuration, not a payload-supplied arbitrary server.

### 10.2 Message types (logical; actual bytes TBD)

| Direction | Message | Sender acceptance checks | Effect |
|---|---|---|---|
| Frontend server → Velocity | `ENTRY_INTENT` | Source `ServerConnection` is configured frontend; target/connected player UUID and source association match; request fresh; configured backend target. | Proxy records intent and issues connection request. No backend seat reserved yet. |
| Proxy → backend via player's `ServerConnection` | `ENTRY_CONTEXT` | Proxy has matching pending request and observed target connection; target `ServerConnection` and UUID match configured backend. | Backend may begin admission only after context arrives; join without context is held safely then rejected on timeout. |
| Backend server → Velocity | `ADMISSION_RESULT` | Source is configured backend; request/player match active pending transfer and same backend; result is bounded code. | Update transport/application saga; `ADMITTED` only after backend local commit. |
| Backend server → Velocity | `RETURN_INTENT` | Source is configured backend; UUID currently on source; target exactly configured frontend/fallback; request unique. | Proxy requests connection to configured destination. |
| Proxy → frontend via player's `ServerConnection` | `RETURN_CONTEXT` | Proxy has matching pending return and observed target connection; target server/UUID match configured frontend. | Frontend holds player in safe pending state until context, then returns correlated application ack. |
| Frontend server → Velocity | `RETURN_ARRIVAL_ACK` | Source is configured destination frontend; same player/request; server confirms role/readiness and target connection. | Mark destination application acknowledgement; coordinator retains/reconciles correlation result. |
| Backend server → Velocity | `SAFE_STAGED` / `RETURN_PENDING` (if needed) | Configured backend, matching request/player/instance state. | Correlates safe fallback, not destination arrival. Never interpreted as delivery. |
| Any peer → Velocity | `ERROR/REJECTED` | Source role and request correlation match. | Record precise failed stage; cannot mutate another request or create membership. |

Potential simplification is one request plus outcome family; choose protocol only after sequence and compatibility review. Do not make the front-end the authority for backend admission.

### 10.3 Proxy algorithm and idempotency

- Register custom channel before accepting messages. For every message on the private channel, set `PluginMessageEvent.ForwardResult.handled()` before source checks or parsing; reject player source, unexpected target, or unexpected backend role. Official Velocity docs explicitly warn against forwarding messages because a client may send arbitrary data pretending to be proxy-related.
- Verify the `ServerConnection` identity against a fixed configured role map. Validate request is associated with actual connected player, source/destination, UUID, purpose, expiry and protocol. A message receipt is not connection or application acknowledgement.
- Invoke public Velocity `createConnectionRequest(server).connect()`; do not call `fireAndForget()` for flows requiring acknowledgement. Keep proxy connection future result separate from `ServerConnectedEvent` and destination Paper app ack. Do not block proxy event loop; callbacks update correlation state using appropriate scheduler/executor and must not touch Paper objects.
- Deduplicate same request ID and UUID/purpose, reject replay/stale ack/wrong server. Handle a repeated request idempotently only by returning recorded state; never issue a second admission/return side effect.
- Apply a bounded timeout at each stage: intent received; connection request; target connection; target application result. Timeout means `UNKNOWN/FAILED` with configured retry/fallback, never guessed success.
- On frontend entry, backend admission result is final app outcome. On return, the target frontend arrival ack is app-level receipt. For Play Again, no proxy connection is requested: the backend admission transaction is local.
- Map API `SUCCESS` only to connection request success; `ALREADY_CONNECTED` only counts as progress if current server and matching request prove the target; `CONNECTION_IN_PROGRESS` waits for matching event; cancelled/disconnected/exception/timeout are failures. Exact values and event ordering are version-gated.

### 10.4 Failure semantics and guarantees

| Failure point | Honest state/action |
|---|---|
| NPC invalid, no Citizens, wrong role | No transfer; frontend reports disabled/misconfigured. |
| Proxy rejects source/payload/target | No transfer; record bounded rejection; no backend membership. |
| Backend offline/unready | Connection fails or app rejects; no committed membership; configured fallback only. |
| Connect request success but no backend app result | Pending until deadline; then not admitted unless backend ledger independently proves commit; reconcile by request ID. |
| Teleport cancelled/false after backend join | Release reservation; remain safe; report admission failure; proxy fallback/retry per policy. |
| Return destination connection succeeds but no frontend app ack | Do not report successful return; retain/reconcile pending record; configured retry/fallback. |
| Backend shuts down before transfer complete | No onDisable delivery promise; planned drain required; normal disconnect/fallback may apply. |
| Proxy/backend/node abruptly terminates | No exactly-once callback or arrival guarantee; recover only durable backend state. |

## 11. Configuration and operational controls

Final key names are not approved; below are semantic settings, validation and default status. Network acceptance requires minimum admission/countdown threshold 4 and maximum 8. The current config validator permits a minimum below four and legacy forcestart can start with two; the backend network profile must reject unsafe values and must not preserve a below-four exception without explicit gameplay approval. Keep existing countdown timings unless separately approved.

| Setting group | Semantics | Validation / default decision |
|---|---|---|
| `network.role` | `frontend` or `backend`; immutable at runtime. | Required, no default; reject absent/unknown. Role services initialized only after validation. |
| `network.frontend-server-id` | Selected Hub or Minigames Velocity ID. | Required for route; operator selects. Never hard-coded. |
| `network.backend-server-id` | Exactly one dedicated Mace Roulette Paper backend ID. | Required; target allowlist; no per-instance server IDs. |
| `network.protocol` / channel | Explicit coordinator protocol/schema compatibility. | Required; refuse incompatible/missing coordinator for network operations. |
| `network.entry-timeout`, `return-timeout`, `retry-limit`, `fallback-server` | Bounded transfer/app ack policy. | Values require operator SLA; never unbounded retries; fallback optional and explicit. |
| `player-state.checkpoint-policy`, `retention-ttl`, `max-snapshot-bytes` | Frontend-only durable pre-entry checkpoint retention and backend server-local restore policy. | Minimal data, UUID/request-scoped, access-controlled and never logged; keep until confirmed restore or explicit expiry/recovery decision. Shared inventory plugin behavior must be tested. |
| `npc.id`, `npc.uuid` | Citizens numeric binding and identity guard; frontend only. | Both required for active binding; mismatch disables NPC service and requires admin rebind. |
| `instances.id-prefix` / managed root | Generated world names and canonical directory root. | Strict name grammar; root must be configured, writable, canonical child of approved world container; never accept path from player. |
| `instances.max-live` | Hard cap on non-destroyed owned instances including quarantined resources. | Required conservative finite value; choose after benchmark, not guessed. Quarantine counts against cap. |
| `instances.max-preparing` | Concurrent world creation/chunk preparations. | Finite; default should be conservative pending benchmark; avoid parallel world startup spikes. |
| `instances.warm-idle-target` | Desired warm READY empty instances. | May default to zero until resource measurements; cannot imply unlimited prewarming. |
| `instances.admission-timeout` / `reservation-ttl` | Bound pending reservations/teleport. | Required finite; all timeout callback paths token-checked. |
| `recovery.policy` | Strict validation/quarantine only; optional operator-controlled repair workflow. | Fail closed; never `restore-by-world-name`. No auto-delete on corruption. |
| `return.drain-policy` | Finish/abort, safe staging, return retry/fallback and process stop behavior. | Operator choice and runbook; shutdown does not promise transfer. |
| Existing gameplay config | Geometry, arena materials, round timings, clone settings etc. | Immutable per instance at creation or config generation; reload cannot mutate live instances inconsistently. |

### Operational commands/status (future; UX approval required)

Recommended read-only backend diagnostics: role/backend readiness, Paper/proxy protocol versions, instance ID/resource/match state, admitted/reserved counts, quarantines, world UUID/path status, journals, task/entity/audience counts, pending transfer stage/timeouts, heap/MSPT and recent failure reason. Mutations like force reset, quarantine clear/delete, ID counter repair, route fallback and NPC rebind need explicit permission/audit logging and a confirmation workflow. Never expose secrets or raw player inventories in logs.

### Startup and backup runbook requirements

- Verify exact Paper/Java/proxy/Citizens compatibility matrix and file hashes supplied by deployment owner.
- Backup plugin data, ID counter/manifests/journals, owned world folders and frontend NPC binding before upgrade or recovery. Backups must be consistent snapshots; document how to stop/drain before filesystem copy.
- Startup scans only generated world names in the configured managed root. Unexpected directories are not owned by default. Verify manifests before load/recovery. Any corruption makes affected ID quarantined and prevents unsafe reuse; backend readiness may remain degraded.
- Health checks expose no player as admitted until backend RecoveryCoordinator is complete. Frontend NPC can display unavailable when backend/proxy is unhealthy but does not own match lifecycle.
- Reload only message/non-safety display config live. Role, server IDs, world roots, ID state, journal schema and resource limits require restart/drain validation; do not hot mutate live instances.
- Planned drain closes admission first, then follows explicit finish/abort/return policy. Abrupt termination is documented as best effort only.

## 12. Compatibility matrix and version gates

| Component/API | Current repository evidence | Design target / status | Gate before implementation |
|---|---|---|---|
| Java runtime | Project declares Java 21; `pom.xml` uses release/target info requiring confirmation in full build; code comments state Java 21. | Java 21 candidate. | Capture `java -version`; compile and live run on selected runtime. No test run in this phase. |
| Paper compile API | `pom.xml` and bundled `libs/paper-api.jar` are 1.21.4-R0.1-SNAPSHOT. | Paper 1.21.1 API floor candidate based on existing comment/live rig and APIs cited. | Pin immutable 1.21.1 API artifact and compile all source/future API calls; no compatibility inferred from `api-version`. |
| Paper server | Existing code comments say Paper 1.21.1-128 live verified historically; current tests not reproduced. | Exact server build TBD; one supported production line. | Live create/load, chunk prepare, teleport result, world save/unload, journal recovery and clone tests on exact server. |
| Paper world/chunk/teleport APIs | 1.21.1 Javadocs show `WorldCreator#createWorld`, async chunk-loading, `Entity#teleportAsync`. | Use create/load/unload and Bukkit object operations on main; async APIs only as documented; revalidate after completion. | Verify exact method availability and callback/thread semantics in selected build; benchmark. |
| Velocity API | Official 3.3.0 docs were fetched; no deployed version config in repo. | Pin one compatible Velocity build/API; coordinator is separate artifact. | Compile coordinator against exact API; test statuses, event order, plugin message source/target/forwarding, route timeout and reconnect. |
| Citizens | Current Citizens API Javadocs expose NPC numeric ID/UUID and right-click event; official guidance requires waiting for enable/load; compatibility is patch-specific. | Exact artifact/build unselected; frontend-only. | Pin supported release for selected Paper; verify classloader no-Citizens backend startup, ID/UUID persistence, event lifecycle and NPC rebind. |
| SkinsRestorer | Existing plugin metadata soft-depends; reflection integration in clone skin resolver. | Optional; not a match owner and not a Citizens dependency. | Regression test with absent/present plugin after instance scoping. |
| NMS/packets | `PacketCloneRenderer` uses reflection and fallback mannequin. | Build-sensitive, fallback not proof of visual correctness. | Packet capture + clients on exact Paper/server/proxy combination, all show/remove/profile transitions. |
| Folia | `folia-supported: false`. | Unsupported. | Keep false unless separate region-thread architecture and test effort is approved. |
| Filesystem | No deployment filesystem specified. | WAL atomic replace/force behavior is conditional. | Test root, permissions, atomic move, crash/restart, backups on production-like filesystem; document limits. |

Minimum claim after future validation is the exact matrix actually compiled and exercised, not the broad `api-version` declaration or a Javadoc method list.

## 13. Benchmark and capacity-sizing approach

No `max-instances`, warm-pool size or performance limit is evidence-based yet. Do not invent one.

### Environment and controls

Use a disposable production-like backend (same Paper build, Java flags, host/storage class, proxy path, plugin set and client/bot workload intended for deployment). Record server jar/build hash, Java vendor/version/flags, heap, CPU, storage/filesystem, plugin config, `max-preparing`, active players per instance, Paper timings/spark profile version and test repetition. Establish idle baseline and one-match baseline before scaling.

### Workloads

1. **Resource curve:** create/load 1, 2, 4, then bounded higher owned worlds at zero players; measure startup wall time, peak tick duration/MSPT, heap/GC, loaded worlds/chunks, disk bytes, chunk tickets and restart/recovery duration.
2. **Steady gameplay:** 1/2/4/... simultaneous full 8-player instances, clone renderer forced packets and mannequin separately, swaps/rounds/arena shrink/UI traffic. Measure p50/p95/p99 MSPT and worst ticks over fixed duration; observe proxy packet and client latency.
3. **Admission burst:** simultaneous player entry/Play Again requests, outstanding reservation caps, world preparation concurrency and backend teleport. Check queue time and no oversubscription; include a failed teleport and disconnect per load wave.
4. **Lifecycle churn:** at least 100 warm cycles per tested concurrency and separate cold create/unload/delete series; measure resource counts before/after each cycle and post-GC trend. Confirm task/entity/viewer/member/journal counts return to expected baseline.
5. **Failure/recovery:** restart with empty journal, valid partial WAL, corrupt manifest, mismatched UUID, failed file write, interrupted restore; record startup block time and verify zero writes for invalid journals. Exercise planned drain and return timeouts separately.
6. **Audience cost:** capture packets with two concurrent matches; measure fake-profile/entity packet counts by recipient, not just aggregate. Confirm no cross-instance output at every tested scale.

### Measurement and decision rule

- Collect server tick metrics and resource telemetry at a fixed interval; preserve raw logs/CSV/profile output. Repeat each workload at least three times after warmup or document why not.
- Define explicit operator ceilings for p95/p99 MSPT, memory headroom, startup/recovery time, disk usage and active player capacity **before** using measurements to choose max instances.
- Set `max-instances` below the first repeatable limit with headroom for ordinary traffic; include quarantined worlds in the cap. `max-preparing` is chosen to keep startup ticks within budget. `warm-idle-target` is justified by observed join latency versus memory/disk cost.
- If the engine cannot meet the desired envelope with world-per-instance, compare shared-region design or reset/template strategies only in a new measured design review. Do not hide capacity limits by creating more JVMs per match.
- Results qualify only the tested hardware/config/build. No target or benchmark has been run in Phase 1.

## 14. Detailed future implementation milestones and exit gates

Phase 1 itself completes only when this design is reviewed, all constraints are recorded, genuine operational unknowns are assigned, and the implementation sequence is accepted. Work below is planning; each code phase needs separate implementation authorization.

| Phase | Work package | Exit criteria / evidence |
|---|---|---|
| P1 — technical design (this phase) | Complete audit/mapping; approve state/ledger, topology, compatibility gates, world/recovery and protocols; document unresolved values. | Docs cross-consistent; every claim tagged evidence/inference/recommendation/open; no runtime changes; user approval gates recorded. |
| P2 — reproducible baseline + safety contracts | Reproduce headless suite on Java 21; classify live scripts; pin Paper API/server and proxy/Citizens candidates; create regression checklist and thread/ownership assertions. | Saved baseline outputs and exact versions; compiled version floor decision; no unsafe dependency assumptions. |
| P3 — identity, manifest, journal and recovery | Implement monotonic ID store, owner manifest/marker, versioned WAL, complete validation/quarantine and restart recovery; legacy journal quarantine. | Headless parser/fault-injection plus live world recovery matrix passes; corrupt/unowned data causes zero block writes. |
| P4 — instance world/resource provider | Implement one world per instance candidate, bounded preparation, READY barrier, warm reset/cold destroy and quarantined states. | Two or more owned worlds coexist on one JVM; create/load/chunk/unload/reset failures never become allocator-visible; measured tick/resource envelope begins. |
| P5 — instance-owned game engine | Extract MatchEngine, managers, task scopes, local worlds, audience, player vault; preserve game rules. | Single-match regression; two manually started instances independent in state/timers/world/entities/tasks; listeners dispatch exact instance. |
| P6 — backend ledger and admission | Implement ordered IDs, capacity reservations, token expiry, successful teleport commit, countdown semantics and source-excluding Play Again. | Selector/property tests; P-level 8/9, duplicates, pending failures, late joins, countdown cancel/restart; occupancy equals ledger. |
| P7 — spectator/return saga and proxy | Implement safe spectator fence, Back/automatic return state, proxy coordinator, strict message validation, correlation/ack/timeout/fallback. | V-level entry/return, forged/replayed messages, backend/frontend failures, planned drain, no success before app ack. |
| P8 — operations/compatibility acceptance | Final role packaging decision, install/backup/recovery/status runbooks, config migration and exact server matrix. | Clean deployment from docs; backend starts without Citizens; frontend rejects missing Citizens; rollback/drain verified. |
| P9 — isolation, load, soak and release gate | Packet/client tests, failure matrix, repeated warm/cold cycles and capacity benchmark on target hardware. | No cross-match output; no unexplained resource growth; target budgets met with measured headroom; operator signs off; release checklist complete. |

Parallelize only independent pure tests/docs; world recovery and match refactor remain gated in that sequence. P7 depends on stable P6 membership and P5 audiences; P8/P9 depend on exact versions and operational choices. No “phase complete” inference from compilation alone.

## 15. Consolidated test matrix

Tier labels: **H** headless/pure; **P** live Paper; **K** packet capture; **C** human client; **V** Velocity integration; **S** resource/soak. Existing [TEST_PLAN.md](TEST_PLAN.md) remains the larger case catalog; entries below map the design's critical invariants to evidence tier.

| Area | Required cases | Pass condition | Tier |
|---|---|---|---|
| Allocator | Lowest eligible numeric ID; lower ID full/running/resetting/unready/quarantined; population does not influence choice; source exclusion; cap exhausted. | Chosen ID is smallest eligible, source excluded, no creation beyond cap. | H + P |
| Unique membership | Duplicate click, rapid double request, stale token, simultaneous main-thread admission callbacks, quit at each transition, reconnect. | One UUID has ≤1 active attachment and ≤1 reservation; indexes match authoritative ledger. | H + P |
| Capacity/countdown | 3→4, 4→5, 7→8, ninth request, pending reservation at threshold, countdown departure to 3 then re-cross. | Countdown starts only at four admitted; late join keeps deadline; below-four cancels; UI is actual admitted `n/8`; ninth not in full instance. | H + P |
| Teleport transaction | Safe chunk prepared; teleport success/false/cancel; world becomes unavailable; player quits before completion; duplicate callback. | Commit only after successful local safe teleport and token recheck; otherwise release exactly once and no phantom count. | H + P |
| World identity | Same-name foreign world, wrong UUID, marker mismatch, outside canonical path, symlink/traversal, invalid world generator. | No data write/load/delete against unowned/uncertain resource; quarantine with evidence. | H + P |
| Recovery | Valid journal replay twice; truncated/unknown schema/bad checksum/count/block state/duplicate coords; crash at write-ahead, partial apply, verification and retirement; legacy v1. | Invalid journal causes zero world writes and retention/quarantine; valid recovery is idempotent before READY. | H + P |
| Tile and block restoration | Mutate every block type/state in managed arena/lobby including sign state if signs retained; restart mid-reset. | Exact declared baseline restored; unsupported tile data is excluded/blocked rather than silently lost. | P |
| World lifecycle | Create/load/async chunk prepare/teleport/unload failure; safe-spawn validation; warm reset and cold delete. | Not READY until all checks; failed unload/path/cleanup prevents deletion/reuse. | P |
| Engine isolation | Two+ matches run, one ends/reset while another is in every gameplay phase; random eliminations/disconnects. | No change to other match state, timers, world, members, entities, snapshots or UI. | P + C |
| Listener/spectator | Combat, clone swing, damage, inventory/drop/pickup/crafting, block/place/break, movement, interaction, commands, death/respawn, cross-match target. | Events route to only owning instance; spectators cannot affect any match; no foreign membership fallback. | P + C |
| Fake-player isolation | Clone create/update/swing/equipment/profile/remove and viewer moving between instances. | Packet capture shows only intended audience; prior viewers receive removal; no ghost profile/entity or ID collision. | K + C |
| UI isolation | Bossbar, chat, action bar, title, sound, particles and admin output with two matches + hub-only player. | Match effects only to explicit audience; console/global admin messages are separately marked. | K + C |
| Play Again | Valid alternate target; source completes during pending request; cap no alternate; target teleport failure/disconnect. | Source never selected; source spectator remains on failure; transfer commits/detaches only on target success; capacity case keeps spectator to end. | H + P + C |
| Return flow | Frontend ack success; timeout before connect, after Velocity success, after target connection; frontend down; proxy down; fallback disabled/enabled; match end staging failure. | No false success; safe pending state; source not reset with player inside; outcome follows explicit policy. | V + P |
| Plugin roles | Invalid/absent role; frontend with/without Citizens; backend with/without Citizens; role switch reload; optional adapter class linkage. | No frontend world/game managers; backend starts without Citizens; frontend NPC disabled clearly if Citizens absent; invalid role fails closed. | P + V |
| Velocity protocol security | Player-originated spoof; wrong source/target; malformed/oversized payload; old version; duplicate/replay/stale ack; wrong UUID. | All rejected as handled; no route/admission mutation; bounded audit log. | V |
| Shutdown | Plugin disable/reload, planned backend drain, normal server stop, abrupt process kill, proxy/front-end outage while matches live. | Outcomes distinguish each case; active backend matches do not depend on frontend; crash promises limited to durable recovery only. | P + V |
| Compatibility | Exact Paper API compile, exact Paper live, Velocity compile/proxy, Citizens backend classload/NPC behavior, SkinsRestorer absent/present, packet fallback. | Exact supported matrix recorded; no claim based solely on API version labels/docs. | H + P + V + C |
| Performance/soak | 1/2/4/... worlds, 8 players/instance, packet/mannequin modes, admission burst, 100 warm cycles and cold cycles. | Operator ceilings met with headroom; no unexplained monotonic leak; actual cap derived from measurements. | S + K |

For all tests retain build hashes, API/server versions, Java version, config, logs, raw metrics and tier. A headless pass cannot prove Paper thread behavior, world recovery, Velocity delivery, packet audience or visual correctness. No tests were run as part of this design phase.

## 16. Risk register

Scale: severity **Critical / High / Medium**; likelihood is unmeasured unless stated. Mitigation is a gate, not a guarantee.

| Risk | Severity / likelihood | Evidence or uncertainty | Mitigation and acceptance signal |
|---|---|---|---|
| Singleton/global state leaks across matches | Critical / High | Existing singleton managers, global online loops, one state/session. | Per-instance ownership extraction; two-match P suite and dependency/accessor scan. |
| Cross-match fake-player packet exposure | High / High | `PacketCloneRenderer.sendToAll()` loops all online players. | Explicit viewer tracking for every packet type; K packet capture + C visual tests. |
| Player duplicated/phantom membership on transfer race | Critical / Medium (unmeasured) | Current source has no reservation/ledger or correlation. | One ledger, tokenized reserve/commit/rollback; randomized H and duplicate/failure P/V tests. |
| Unsafe legacy journal recovery modifies foreign world | Critical / High | Legacy name-only lookup, partial skip then clear, direct YAML save. | Never auto-restore format 1; owner/UUID/path/checksum WAL, zero-write negative cases. |
| Cross-server playerdata restore loses or overwrites inventory/location | Critical / Unknown | Current PlayerStateManager is memory-only and contains server-local Bukkit Location; frontend/backend playerdata authority and shared-inventory plugins are unspecified. | Separate frontend durable entry checkpoint from backend-local snapshot; restore only on owning server; test save ordering/shared plugins; do not promise safe return until verified. |
| World create/generation/unload spikes or memory growth | High / Unknown | No concurrent world measurements; API surface does not imply capacity. | Bounded preparation, strict caps, warm/cold benchmark; operator budget signoff. |
| Main-thread fsync or block edits cause tick stalls | High / Unknown | WAL durability competes with Paper tick budget. | Immutable preimage + bounded async file I/O; all Bukkit mutation main; benchmark operation batches and crash windows. |
| Optional Citizens linkage prevents backend start | High / Unknown | Soft dependency does not prove lazy classloading. | Isolated adapter + no-Citizens backend launch test; split artifact fallback. |
| Citizens build incompatible with selected Paper patch | High / Unknown | Citizens support is patch-specific; exact artifact unpinned. | Pin supported release; clean Paper/Citizens live NPC test before packaging acceptance. |
| Velocity event ordering/status semantics change | High / Unknown | API evidence reviewed at 3.3.0; deployed version absent. | Pin exact API; integration tests for connect future, ServerConnectedEvent and application ack. |
| Client forges plugin messages | High / Medium | Velocity docs warn forwarding can let clients spoof backend-related messages. | Set channel handled first, accept only trusted server source/role, bind player/request, reject replay; V security tests. |
| Return failure strands spectator or cleans occupied world | Critical / Medium | Cross-server callbacks can be missing on outage; no existing return logic. | Separate transport/app ack, safe staging, `RETURN_PENDING`, cleanup fence; staged failure tests. |
| Warm reset misses tile/entity/task/UI residue | High / Medium | Existing components have distributed tasks, signs/tile state and global bossbar. | Central per-instance registries and reset checklist; repeated cycle counts/invariants. |
| Clone entity/profile ID reuse creates ghosts | High / Unknown | Reflection renderer maintains fake profile/entity IDs; viewer transition behavior not yet scoped. | Track per-viewer lifecycle and allocator; cross-match packet capture and client movement tests. |
| Configuration migration silently targets default `world` | Critical / Medium | Current ConfigModel falls back to `world` and warnings. | Network safety config required; generated managed worlds only; fail closed on missing root/identity. |
| Admin forcestart behavior conflicts with 4-player rule | Medium / Known design mismatch | Existing StartPolicy permits forced starts at two; network rule says countdown at four/4–8. | Do not silently retain <4 network starts; user explicitly chooses whether forcestart bypasses min or only bypasses timer. |
| Shutdown reports transfer despite backend teardown | High / High | Async remote operation cannot be guaranteed by onDisable. | Planned drain before process stop; honest status; no transfer guarantee for abrupt shutdown. |
| Performance claims extrapolated from one host/version | High / Unknown | No benchmark run, no operator budget. | Repeated S tier on deployment-like hardware; publish measured envelope, not universal guarantee. |

## 17. Genuinely unresolved approvals and inputs

Fixed requirements are not reopened here: Option B; exactly one backend Paper JVM; no per-match processes; Citizens numeric ID binding; lowest eligible numeric ID; independent instance resources/audiences; 4–8 limit and threshold rules; source-excluding Play Again; failure-aware transfer; safe spectator/return; cleanup/restoration failure quarantines; legacy journal not trusted.

| ID | Unresolved input/approval | Safe default until resolved |
|---|---|---|
| O1 | Which existing front end is selected (Hub or Minigames), its Velocity server ID, and desired fallback destination? | Keep both configurable; no baked-in destination; do not claim a return route works. |
| O2 | Exact Paper build/API + Java runtime support floor; can Paper 1.21.1 actually be compiled and live validated, or should minimum become the tested 1.21.4 line? | State 1.21.1 as candidate only; no certified compatibility promise. |
| O3 | Exact Citizens build compatible with that Paper build, and is one-JAR lazy role isolation acceptable after tests? | Prefer one role-gated JAR conditionally; split artifacts if classloading proof fails. |
| O4 | Velocity release, forwarding mode, coordinator ownership, protocol/channel and security policy (server identity vs MAC key provisioning). | No protocol artifact or secret chosen; only configured server-source validation is a design minimum. |
| O5 | Backend host resource budgets: memory, acceptable p95/p99 MSPT, maximum live worlds/instances, preparation concurrency, warm-idle count and cold-destroy policy. | Finite conservative caps required; numeric values withheld until measurements and operator budget. |
| O6 | Managed world root, backup/retention/restore policy, storage filesystem and quarantine operator procedure. | No deletion or legacy recovery; fail closed and preserve evidence. |
| O7 | Return timeout/retry/fallback policy and planned shutdown policy (finish vs abort matches, staging location, whether process stop waits for ack). | No success before ack; bounded retries; retain/re-stage safe state; abrupt failure remains best effort. |
| O8 | Does `forcestart` remain able to launch 2–3 player matches, or does network backend enforce four players and permit only a countdown bypass? | Enforce 4-player minimum for network acceptance until explicit gameplay approval. |
| O9 | Which server is authoritative for pre-entry player data; is playerdata isolated or shared/synchronized; should frontend persist a pre-entry checkpoint; is crash-safe recovery required? | Keep server-local snapshots separate and retain frontend checkpoint until confirmed restore; do not promise exact inventory/location return or enable unsafe shared-inventory combinations until tested. |
| O10 | Warm reset baseline details: preserve signs/tile entities with serialized tile data or replace them with non-tile UI; what exact environment/blocks are allowed? | Do not claim exact restore until tested; ban unsupported tile writes or extend snapshot schema before enabling. |

## 18. Phase 1 verification and current status

Completed for this document: source/resource inventory, selective class-by-class review, static global-state/task/broadcast search, Phase 0 document review, official Paper/Velocity/Citizens API page review, and design synthesis. These are static findings only.

Not completed/performed: exhaustive dynamic source audit of every method on a running server; Java build; headless tests; Paper lifecycle tests; proxy/Citizens tests; packet capture; human-client visual tests; benchmark; deployment; code edits; any runtime change. The design must not be represented as verified implementation.

### Cross-document map

- [ARCHITECTURE.md](ARCHITECTURE.md): concise target ownership/lifecycle/protocol/recovery invariants.
- [IMPLEMENTATION_ROADMAP.md](IMPLEMENTATION_ROADMAP.md): phase order, work packages and evidence-based exit gates.
- [OPEN_DECISIONS.md](OPEN_DECISIONS.md): fixed constraints vs unresolved approvals/inputs.
- [TEST_PLAN.md](TEST_PLAN.md): expanded test catalogue; update only if a requirement is not represented here.
- [CODEBASE_AUDIT.md](CODEBASE_AUDIT.md): Phase 0 source facts; this design adds target mapping without rewriting historical evidence.
- [RESEARCH.md](RESEARCH.md): public evidence and version caveats; 3.3.0 Velocity/Citizens moving docs remain unpinned evidence, not support commitments.
