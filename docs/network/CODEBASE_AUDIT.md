# Mace Roulette Network — Codebase Audit (Final Phase 0)

**Audit basis:** checked-out repository at Phase 0 commit `79278572d9ebd1e868251c9a8be24611fc468793`; sources were read without modification. Current tree contains 44 main Java files (10,091 lines) and one Java headless test file (1,393 lines). The repository also contains 23 top-level `tools/live/*.js` scripts; they include diagnostics/fixes and are not all equivalent to independent test suites.

**Important:** this is a static audit, not a fresh successful test run. The documented historical headless/live results were not reproduced in this environment: `bash tools/run-tests.sh` could not run because `java` is not installed. No visual multi-client verification was performed.

## 1. Readiness summary

The existing game is a working single-match plugin, not a multi-instance runtime. The clean reusable core is mostly pure, but its Bukkit integration is built around one plugin-global `GameManager`, arena, lobby, clone renderer, UI, elimination manager and player-state manager. Making it host multiple matches requires a narrow but real ownership refactor before adding NPC matchmaking. Do not deploy a second copy of this plugin in the same JVM as a substitute for instance scoping.

## 2. Reuse, refactor, or replace

| Existing component | Verdict | Evidence / required boundary |
| --- | --- | --- |
| `core/MatchSession` | Reuse as a per-match session | Holds UUID participant/living/eliminated/disconnected/swap sets, round/assassin and round flags; no plugin/Bukkit dependency. One per instance. |
| `CircleGeometry`, `ArenaPlan`, `CombatRules`, `StartPolicy`, value records (`Vec2`, `BlockPos`, `SpawnPoint`, `PlannedBlock`, `ClonePose`), `RayCast`, `Text` | Reuse largely unchanged | Math/rules/value logic is testable without worlds. Preserve pure methods and add offset/world parameters only where required. |
| `StateMachine` | Reuse one per instance, review transitions | State is instance data; verify the new resource lifecycle is outside the gameplay state machine. |
| `GameManager` | Narrow extraction into `MatchEngine` per instance | It currently owns one queue, one task set, one `MatchSession`, countdown/attack timers and state machine, and calls through `plugin.*()` global accessors. Move ownership/context; preserve rule logic and regression behavior. |
| `ArenaManager` | Refactor to injected `World`/instance context | `world()` resolves configured name each time; geometry reads one global config; `prepare()`/`restore()` share fixed `arena-journal.yml`. Use instance world and journal; never restore by name alone. |
| `LobbyManager` | Refactor to per-instance lobby or location strategy | One configured world/location, one `lobby-journal.yml` and one built flag. `giveCompass()` asks global `plugin.game()`. Match waiting lobbies cannot remain this global helper. |
| `BlockJournal` | Do not reuse its recovery implementation unchanged | Format 1 is YAML `count` + string entries containing world **name** and block data. Save is direct, no atomic temp/replace or checksum; header/count/version are not validated; malformed entries are skipped; restore resolves world by name, skips failures, then clears entries. No world UUID/owner marker/path validation; record key hashes name + coordinates; block data omits arbitrary tile state. A crash before save may lose recent records. Upgrade or replace before any instance recovery. |
| `CloneManager` / `PacketCloneRenderer` | Reuse rendering mechanics after audience scoping | Renderer uses reflection and graceful mannequin fallback, but packet writes use `sendToAll()` over `Bukkit.getOnlinePlayers()` for clone/profile/entity packets. Every fake player operation must use an explicitly tracked instance audience and remove from prior viewers on transition. Keep renderer fallback and skin mechanics where tests prove safe. |
| `MannequinCloneRenderer` | Reuse after scope validation | Uses real ArmorStand entities in owner world; inject instance/world, restrict entity scope, remove all tracked entities on cleanup. |
| `MaceManager` | Per-instance | Owns ItemDisplay and scheduled animation tasks; currently has one plugin-global instance. Track and cancel each task/entity. |
| `EliminationManager` | Per-instance | `eliminatedThisMatch` and logic call global game/arena/clone/UI. Must own spectator state/actions and only notify that instance. |
| `MovementFreeze` | Per-instance or explicitly player-owned service | Maps frozen UUIDs, anchors, expected teleports and speed; `verify()` loops a game. It must resolve exact membership and clean state on every exit. |
| `PlayerStateManager` | Keep app-level only as a UUID vault with ledger ownership, or inject per-instance with one-owner invariant | Snapshot map is mutable and memory-only, records original location/inventory/status. Teleport return and quit/reconnect require transactional state. Never allow two instance snapshots for one UUID. Crash cannot restore it. |
| `SwapManager` | Per-instance | Uses global game/clones/items and plays sound to every server player. Scope feedback and clone updates to owner instance. |
| `ItemFactory`, `Messages`, immutable config parsing, `PlayerSkinResolver` data | Mostly application-level | Namespaced item construction, message template, and shared immutable config are not inherently match state. Mutable skin caches need explicit app-level ownership/thread confinement or per-instance scope. |
| `UIManager` | Split app message/config service from per-instance UI audience | Stores one BossBar, and `broadcast`, `broadcastRaw`, `hideBossBarAll` loop all online players. Current methods are process-wide by implementation; replace with `Audience` and tracked viewers. |
| `MatchListener` | One registered listener dispatching via membership | Every handler currently reaches `plugin.game()`/`plugin.clones()` global state. Route by player/entity/hitbox ownership; unrelated and spectator events must no-op or enforce restrictions. |
| `ConnectionListener` | One listener, ledger-aware | `PlayerQuitEvent` and delayed `PlayerJoinEvent` call only the global game. Quit during admission needs reservation cancellation; mid-match disconnect/elimination and reconnect need the owning instance. |
| `MaceRoulettePlugin` | Keep as application root | `onEnable()` constructs one of every manager and one global periodic `game.tick()`/`freeze.verify()` task. `onDisable()` calls one game shutdown plus clone/mace cleanup. Replace with registry startup/recovery/drain orchestration and an instance tick/task registry. |
| Commands/config/resources | Adapt, do not discard | Existing `/maceroulette` and `/swap` target singleton game state; player commands resolve membership/allocator. `plugin.yml` has no Citizens dependency/commands; config describes one world/arena/lobby and no instance cap. Current `softdepend` is only SkinsRestorer. |

## 3. Concrete multi-instance hazards established by code

1. **Global mutable managers:** `MaceRoulettePlugin` owns one of each match-related manager; `GameManager` owns one queue/session/state/task set. This blocks concurrent matches until managers have per-instance owners.
2. **Packet audience leak:** `PacketCloneRenderer.sendToAll()` sends fake-player spawn/move/remove and profile packets to every online player. World separation does not constrain raw NMS packets. `UIManager` broadcasts globally and hides its boss bar from all online players. `SwapManager` globally sounds; `GameManager` contains further `Bukkit.getOnlinePlayers()` loops. Search hits include gameplay choosing/round/result effects. These must be inventoried and replaced, not merely the obvious chat broadcast.
3. **World/journal collision:** `ArenaManager` and `LobbyManager` use configured world names and fixed plugin-data journal files. Concurrent managers would collide, and current restore chooses a loaded world by matching name only.
4. **Listener cross-routing:** `MatchListener` directly queries one singleton engine/clone manager. Event dispatch by player UUID and entity ownership has to map to one instance first. Spectators must not fall through to another engine.
5. **Task scope:** Game, clone and mace schedulers each create tasks. Some GameManager tasks are tracked, but ownership is distributed across managers. Every task needs one owner, task registration/cancellation, stale-callback token checks, and cleanup verification.
6. **Player ownership:** player snapshots, freeze maps and match membership are global UUID maps/sets without an admission transaction. The future ledger must reserve capacity, delay admitted membership until teleport success, cancel on disconnect, and ensure all cleanup paths remove exactly one record.
7. **Cleanup asymmetry:** `onDisable()` invokes game shutdown, clone clear and mace cleanup; it does not establish a multi-instance drain, confirmed transfer, or safe per-instance world lifecycle. Current lobby journal does not have a corresponding general shutdown restore path. The existing shutdown method also cannot overcome process termination.
8. **Spectator assumptions:** existing elimination code sets spectator mode and teleports above arena; listener cancels participant attacks when non-living, but does not provide the proposed Play Again/Back actions or a full interaction fence for all events. Spectator lifecycle needs explicit `MembershipRecord`, item cleanup, protected interaction, visibility/audience, return-at-end tests.
9. **ID/resource assumptions:** no instance IDs, allocator, world pool or maximum instance limit exists. Persistent monotonic ID storage and resource caps are new, not a current capability.
10. **Static mutable fields:** source scan found no obvious process-wide mutable static field; this is positive but does not remedy ordinary singleton instances. `static final` constants and helper methods are not multi-instance state.

## 4. Restoration and ownership findings

`BlockJournal.record()` stores the first block data observed in memory, but durability only occurs when a later `save()` call writes the YAML. `ArenaManager` saves after its build/shrink operations, not before every mutation; abrupt failure during those operations can outpace the persisted log. `save()` writes directly to the target file. `load()` does not compare `format` or `count` to parsed entries. `restore()` resolves `Bukkit.getWorld(entry.world())`, restores what it can, and clears entries even when some worlds/blocks failed. It does not prove that a world is plugin-owned or has the original UUID. Thus current recovery is a best-effort legacy single-world feature, **not safe Network crash recovery**.

The format serializes `BlockData#getAsString()` only; arbitrary block-entity/tile state (e.g. sign text, container contents) is outside that payload. `ArenaManager` and `LobbyManager` can modify sign states. For the proposed plugin-owned void instance world, either constrain warm-reset mutations to non-tile blocks and verify that invariant, or extend snapshots to all state that can be changed. Do not assert “exact restoration” until this is tested.

**Mandatory rule:** unknown/legacy journal files with no UUID/ownership proof are quarantined/manual review. Never restore by name into `world`, Hub, default world, or any other arbitrary loaded world.

## 5. Dependency, config and version observations

- `plugin.yml`: `api-version: '1.21'`, `folia-supported: false`, optional `SkinsRestorer`. There is no Citizens integration yet.
- `pom.xml` uses provided `paper-api:1.21.4-R0.1-SNAPSHOT`; `libs/README.md` and `build.sh` describe bundled Paper API 1.21.4. The runtime target comment and live reports state Paper 1.21.1. The API/runtime discrepancy must be resolved before claiming a supported minimum.
- Existing API requirement proposal: Paper 1.21.1 / Java 21, but compile and verify against an exact 1.21.1 API before acceptance. `api-version: '1.21'` is not evidence of binary compatibility.
- Existing config supports one configured arena world, one lobby world/location, 4–8 player config (with validator bounds 2–8), timing, UI, clone, swap and gameplay parameters. It has no instance count/resource cap, managed-world identity, return destination, recovery policy or NPC binding.
- Invalid legacy values are generally replaced with safe defaults/warnings by `ConfigModel`, rather than refusing plugin enable; future safety-critical Network configuration should fail closed when world identity/path or pool configuration is unsafe.

## 6. Narrow future refactors before simultaneous matches

1. Add version-pinned API/build verification and static guards; keep runtime changes out until approved.
2. Implement `InstanceRegistry`, the unique membership/reservation ledger, and a pure deterministic selector; no world changes in selector tests.
3. Put existing engine and managers behind an instance context; retain combat/geometry methods unchanged where possible.
4. Replace global output with explicit `Audience`, including every packet/profile call in `PacketCloneRenderer`, global sound loops, UI viewers and any scoreboard/actionbar/title paths.
5. Inject exact `World`/instance configuration into arena and waiting-lobby managers. Separate one instance's arena/lobby and journal paths.
6. Replace legacy journal recovery with versioned owner/UUID-checked recovery; gate all matchmaking on recovery completion.
7. Introduce world provider (create/load/unload on main, chunk preparation with bounded/verified policy), fail quarantine and cleanup invariants.
8. Make listeners/commands resolve one match by membership; add spectator actions and interaction constraints.
9. Implement backend `ReturnService` for correlated Velocity return requests and acknowledgements under the approved Option B topology; keep proxy routing outside match ownership.
10. Instrument worlds, entities, tasks, viewers, reservations, membership, journals, heap and MSPT for repeated-cycle leak checks.

## 7. Option B deployment consequences (design finding)

The current `MaceRoulettePlugin.onEnable()` unconditionally saves/loads gameplay config, constructs arena/lobby managers and calls `prepare()`, creates clones/game managers, registers gameplay listeners and schedules the global game tick. The current `plugin.yml` has no runtime-role setting or Citizens/proxy integration. Therefore simply copying the current JAR to a Hub is unsafe: it would initialize game/world code on the front end. A future single-JAR deployment is viable only after a strict role gate runs before any match/world initialization, with independent `frontend` and `backend` startup paths and explicit fail-closed validation. If Citizens classes are referenced, isolate them in a lazy front-end adapter so the dedicated backend can start without Citizens installed.

The deployment comparison favors one distributable Paper JAR with mutually exclusive roles (front-end bridge or backend match host) **if** classloading and startup tests prove the split clean. Otherwise use a small front-end bridge artifact plus the backend match plugin rather than risking accidental match initialization. In either model, use a small Velocity-side transfer coordinator for correlated request outcomes: the documented plugin-message send acceptance is not arrival proof. Front end owns NPC binding/entry intent only; the backend owns all instance/match state; the proxy coordinates routes and acknowledgements, not games. Active backend matches do not depend on front-end availability. The selected front-end server and resource caps remain runtime/deployment configuration.

This is an architectural implication of the existing entrypoint and metadata, not an implementation. No gameplay source, tests, build files, dependencies, runtime configuration, plugin metadata or JARs were changed in this review.
