# Architecture

The plugin is deliberately split into small, single-purpose classes. Nothing lives in the main
class except construction, command registration and the 10-tick safety task.

```text
dev.maceroulette
├── MaceRoulettePlugin          main class: wiring, /command registration, 10-tick tick, shutdown
├── core/                       pure Java, NO Bukkit imports - fully unit-testable
│   ├── GameState               enum with inMatch / swapAllowed / stableArena / combatLocked flags
│   ├── StateMachine            validated transition table + history + rejection log
│   ├── MatchSession            who is in, alive, eliminated, disconnected, swap used, assassin
│   ├── StartPolicy             pure "may this match start?" rules (normal start vs /forcestart)
│   ├── CombatRules             pure "is this damage a legitimate mace smash?" rules
│   ├── CircleGeometry          mirror, mirrorYaw, mirrorPitch, inside, clampInside, distance, spawnLayout
│   ├── ClonePose               pure crouch decision (flag byte + Pose name) shared with the tests
│   ├── ArenaPlan               buildPlatform, shrinkRemoval, rimRing, managedVolume (pure block plans)
│   ├── Vec2 / BlockPos / SpawnPoint / PlannedBlock / BlockRole
│   ├── ConfigModel             validated, immutable configuration + defaults
│   └── ConfigSource            tiny abstraction so config loading is testable without a server
├── config/
│   ├── ConfigManager           saveDefaultConfig + reloadConfig + validation warnings
│   ├── BukkitConfigSource      ConfigSource backed by Bukkit's FileConfiguration
│   └── Messages                configurable player strings + legacy colour conversion
├── ui/UIManager                chat, action bar, titles, boss bar, sounds, particles, swap indicator
├── ui/MatchSelectorMenu        paged selector with live capacity/status revalidation
├── ui/StatusBoardManager       private lobby sidebar; restores/yields scoreboard ownership
├── game/npc/NativeNpcManager   persistent Mace Roulette-owned NPC hitbox, click listener, skin lookup lifecycle
├── game/clone/NativeNpcRenderer reflective native player-model packets (not an Armor Stand/Citizens NPC)
├── game/ArenaSlotStore         one-way legacy slot-1 migration and independent slot persistence
├── game/MatchRegistry          ready-slot membership/allocation, journal recovery, lifecycle coordinator
├── game/MatchInstance          one isolated set of mutable match services and config
├── game/
│   ├── GameManager             match orchestration + state machine driving + task bookkeeping
│   ├── ArenaManager            builds/shrinks/restores the circular arena, geometric queries
│   ├── LobbyManager            generates/removes the lobby plaza and instruction signs
│   ├── BlockJournal            remembers and restores every block the plugin changed
│   ├── PlayerStateManager      captures/restores inventory, XP, effects, gamemode, position
│   ├── ItemFactory             tagged mace / wind charge / swap item / join compass, purge + duplication guard
│   ├── CloneManager            one clone per player, Q = 2C − P every tick, hitboxes
│   │   └── clone/CloneRenderer + PacketCloneRenderer + MannequinCloneRenderer + Reflect + ClonePose
│   ├── MaceManager             centre ItemDisplay, flight animation, cleanup
│   ├── SwapManager             one-per-match swap with instant clone re-sync (item and /swap share it)
│   ├── EliminationManager      the single elimination path (mace, void, disconnect, quit)
│   └── RoundOutcome            HIT_REAL_PLAYER, HIT_CLONE, TIMEOUT, ASSASSIN_LEFT, MATCH_DECIDED, ...
├── listener/
│   ├── MatchListener           combat validation, swap-item use, item protection, world protection, respawn
│   └── ConnectionListener      join/quit handling
├── command/
│   ├── MaceRouletteCommand     /maceroulette (+ aliases /mr, /mace) and tab completion
│   └── SwapCommand             /swap
└── util/Text                   hand-written `&`/`§` → Adventure Component parser
```

## Multiple matches in one Paper JVM

`MatchRegistry` owns an ordered set of `MatchInstance` runtimes plus UUID membership routing. Each instance owns its own `GameManager`, player snapshots, UI audience, clone renderer, mace entities, swap/freeze/elimination handlers, arena and lobby journals. Global Bukkit events resolve the participant's owner before calling match behavior; unowned world protection scans every configured region. Match effects/visuals are restricted to the owning participant audience. The singleton plugin getters resolve through a nested `InstanceScope`, while scheduled callbacks capture their instance with `bindTask`.

Each runtime is backed by one persisted manual `ArenaSlot` (ID 1–8). `ArenaSlotStore` migrates legacy primary coordinates to slot 1 only and never sets its generated flag. No region is allocated with offsets. `MatchRegistry` and the selector filter to slots with both locations configured, explicit setup completion, loaded worlds, free capacity, and completed reset barriers. Each slot owns its own arena/lobby journals and queue/session runtime. `/mr setup <id>` validates the loaded worlds, configured positions, overlap buffer, and idle/reset state before generating. If `lobby.build-central: false`, every configured slot still receives a compact per-slot waiting pad when `lobby.build: true`; disabling lobby generation prevents slot readiness. During reset, an instance remains non-allocatable through RESETTING and COMPLETE; only a later scheduler turn changes it to WAITING and clears the barrier.

## Manual slots, selector, and NPC

`ArenaSlotStore` stores a distinct center world/XYZ, waiting world/XYZ/yaw/pitch, and generated flag for each ID. `ArenaRegionPolicy` rejects arena-to-arena, lobby-to-lobby, and cross-type region overlaps in the same world using an 8-block clearance buffer. Setup writes only after this preflight and retains per-slot block journals for restoration. The selector and Quick Join use ready runtimes only; an in-memory slot-1 object can exist while unconfigured, but startup/info paths do not expose its example defaults and setup has no implicit-region fallback.

The plugin-owned NPC persists exact world and `Location` doubles/floats, with a UUID profile. A Bukkit `Interaction` entity is the server interaction target; `NativeNpcRenderer` hides that target from each viewer and sends a native player-profile entity using reflective Paper/NMS packet access. Signed SkinRestorer API 15 skin lookup is optional and performed before scheduling NPC creation back onto the main thread; the returned property is attached to the rendered Authlib profile. This API retrieves Mojang skin data; it does not claim to apply skins to arbitrary NPC entities. Packet/mapping behavior still requires runtime validation on the target Paper build.

## State machine

`GameState` + `StateMachine` are the single authority for "what phase are we in". Illegal
transitions are rejected and logged instead of silently corrupting the match:

| From | Allowed to |
|---|---|
| `WAITING` | `COUNTDOWN`, `STARTING`, `RESETTING` |
| `COUNTDOWN` | `STARTING`, `WAITING`, `RESETTING` |
| `STARTING` | `ROUND_INTRO`, `WAITING`, `RESETTING` |
| `ROUND_INTRO` | `ASSASSIN_ANNOUNCE`, `ROUND_RESOLVING`, `ENDING`, `RESETTING` |
| `ASSASSIN_ANNOUNCE` | `MACE_TRAVEL`, `ROUND_RESOLVING`, `RESETTING` |
| `MACE_TRAVEL` | `ATTACK`, `ROUND_RESOLVING`, `RESETTING` |
| `ATTACK` | `ROUND_RESOLVING`, `RESETTING` |
| `ROUND_RESOLVING` | `SHRINKING`, `ENDING`, `RESETTING` |
| `SHRINKING` | `ROUND_INTRO`, `ENDING`, `RESETTING` |
| `ENDING` | `RESETTING` |
| `RESETTING` | `COMPLETE` |
| `COMPLETE` | `WAITING` (next scheduler turn only) |

Mapping to the requested phase list:

| Requested phase | Implementation |
|---|---|
| WAITING | `WAITING` (+ `COUNTDOWN` for the start timer) |
| STARTING | `STARTING` — arena build, teleport to spawn ring, clone spawn |
| INIT ARENA / CLONES | part of `STARTING` and every `ROUND_INTRO` |
| ROUND START | `ROUND_INTRO` (banner, radius, swap indicator) |
| SELECT ASSASSIN | `ASSASSIN_ANNOUNCE` (`selectAssassin` + "the mace is choosing…") |
| MACE TRAVELS | `MACE_TRAVEL` (ItemDisplay animation) |
| ITEMS | first tick of `ATTACK` (`deliverItems`) |
| ATTACK | `ATTACK` (single attempt window, `attack-seconds` timeout) |
| TRANSITION | `ROUND_RESOLVING` (result messages, effects) |
| CHECK WIN | `GameManager.afterRound()` → `ENDING` or `SHRINKING` |
| SHRINK | `SHRINKING` (annulus removed, players clamped inside) |
| UPDATE CLONES | continuous — `CloneManager` ticks every `clones.update-interval-ticks` |
| NEXT ROUND | `ROUND_INTRO` |

## Round flow

0. `MatchListener.onDamageByEntity` converts the damage event into a `CombatRules.Attack` (assassin,
   phase, attempt, item, target, damage cause, server-side fall distance, `mace_smash` damage type)
   and lets `CombatRules.evaluate` decide. Only `VALID_SMASH` may eliminate; a `NORMAL_HIT` is
   cancelled and costs nothing, every other verdict is refused with the matching message.
0b. The only elimination path is `resolveRound(HIT_REAL_PLAYER)`, reachable from `VALID_SMASH`
   only. `onDeath` never eliminates (it revives); falling below the void threshold removes only the
   player who fell (an arena rule, not a damage rule).
1. `GameManager.deliverItems` puts the tagged mace in slot 0 and the wind charge in slot 1 and
   starts the attack timeout task; `GameManager.syncSwapItems()` keeps the tagged `CLONE SWAP` item
   in slot 8 of every living player who still owns their swap (dropped on use, elimination, leave and
   at match end). The item and `/swap` both call `SwapManager.requestSwap`.
2. Two independent, complementary detectors decide what the mace hit:
   * `MatchListener.onSwing` (`PlayerAnimationEvent`, `MONITOR`) ray-casts the swing
     (`RayCast`, 3.2-block reach, 0.6 × 1.8 body) against the **live clone positions** published by
     `CloneManager.cloneLocations()`. If a clone is the closest thing in front of the mace, the
     round ends with `HIT_CLONE`. This is the primary clone-hit path because it does not depend on
     the client or the server being able to damage an invisible hitbox entity — live testing showed
     armour stands produce no damage event for survival players at all. A real player standing
     closer along the same ray takes priority and is left to the damage event below.
   * `MatchListener.onDamageByEntity` (priority `HIGH`) validates real-player damage against
     `GameState.ATTACK`, `session.isActiveAssassin(uuid)` and the item in hand. All vanilla damage
     is cancelled; the plugin resolves the round itself.
3. `GameManager.resolveRound` is the **only** place a round ends. It is guarded by a
   `roundFinalised` boolean plus `MatchSession.resolveRoundWithoutHit()`, so two damage events, a
   damage event racing the timeout, or a disconnect during the animation can never resolve the
   same round twice or eliminate two players for one swing.
4. Elimination always goes through `EliminationManager.eliminate` → `MatchSession.eliminate`,
   which removes the player from the living set exactly once and reports `LAST_STANDING`.
5. `afterRound()` checks `session.winner()` (exactly one living player) → `endingSeconds` victory
   screen → `cleanupAndReset()`; otherwise `shrinkAndContinue()` → next `ROUND_INTRO`.

### Spawn layout

`CircleGeometry.spawnLayout(count, centre, radius)` places player `i` on a ring of **2N** slots
(`angleStep = 2π/(2N)`, `angle = i·angleStep`), i.e. players hold the N *consecutive* slots `0…N-1`
while their clones — which are always at `Q = 2C − P`, the slot opposite — hold the N opposite slots.
The ring is inset from the arena edge (`radius − spawnInset`), so a shrinking arena never pushes the
formation off the platform.

Why 2N and not N: with players spread over the whole circle at `2π/N`, a clone of a player at angle
`θ` sits at `θ + π`, which for an even player count is *exactly another player's spawn point*. The 2N
ring makes the two sets disjoint by construction: the minimum player↔clone gap is
`2·r·sin(π/(2N))` (5.07 blocks at N = 8, 6.73 at N = 6 on the standard arena). Unit-tested for
N = 4…8 and measured live with 4, 6 and 8 clients (8/8, 12/12 and 16/16 distinct slots, every clone
exactly opposite its owner).

`GameManager.formRoundRing()` re-applies the layout at the start of **every** round for the current
living count, so a match that shrinks from 8 to 3 players always starts its rounds from a valid
formation instead of from wherever the previous round ended.

### Clone pose (crouch mirroring)

```
owner.isSneaking()  ->  ClonePose.flagByte()  ->  0x02 (sneaking) | 0x00
                        ClonePose.poseName()  ->  CROUCHING (5)   | STANDING (0)
                                     |
                    PacketCloneRenderer.syncPose(clone, owner)
                                     |
                     one ClientboundSetEntityDataPacket, sent only when the state *changes*
```

The values are the ones a vanilla client uses for its own player: entity data key `0`
(`DATA_SHARED_FLAGS_ID`, byte, bit `0x02`) and key `6` (`DATA_POSE`, pose id). The clone is a
client-side fake entity, so the pose cannot influence hitboxes, collision, damage or the owner's
state — there is no server entity to affect. Clone hit detection is untouched: `onSwing` ray-casts
the published clone *position* (`0.6 × 1.8`), not the pose.

Version note (this is the part that differs between Paper builds): `Entity.DATA_SHARED_FLAGS_ID` and
`Entity.DATA_POSE` are `protected static final`, so they are reached with a declared-field walk
(`Reflect.staticFieldAny`), and `SynchedEntityData$DataValue` is built from the constructor's *own*
parameter types — `(int id, EntityDataSerializer, T)` on 1.21.1, `(EntityDataAccessor, …)` on newer
builds. If no shape matches, crouch mirroring is disabled once with a warning and everything else
keeps working ("honest degradation", below).

### Movement packets

A fake player has no server entity, so on 1.21.x it can only be moved with *relative* move packets
(deltas in 1/4096 of a block). The renderer keeps a reference position and advances it with every
packet it sends; a jump larger than one packet can express (8 blocks) re-spawns the entity instead.
Leaving the reference at the spawn position makes every packet carry the total offset since the
spawn, and because the client *adds* each delta the rendered clone runs away from the mirror as soon
as its owner moves — this happened, and `fix_polish.js` now walks a player and asserts that the
rendered clone stays on `Q = 2C − P`.

### Head rotation and arm swing (packets)

```text
owner yaw change   ->  ClientboundRotateHeadPacket(cloneId, headYaw)     only when the sent byte changes
owner pitch        ->  carried by the ordinary move packet (PosRot)
owner arm swing    ->  ClientboundAnimatePacket(cloneId, SWING_MAIN_HAND) one per PlayerAnimationEvent
```

A player's body yaw travels in the move packet, but the **head** is a separate value that vanilla
sends as `ClientboundRotateHeadPacket`; without it the client keeps the head at the yaw the entity was
spawned with, so the body turns and the head does not. Both packets are built through their
`(FriendlyByteBuf)` constructor (a fake clone has no `Entity`), verified by reading the fields back,
and then sent through the same connection path as everything else.

The verification reads a `duplicate()` of the backing netty buffer wrapped in a fresh
`FriendlyByteBuf`. It must **not** use `FriendlyByteBuf.copy()`: reflection resolves that to netty's
`AbstractByteBuf.copy()` (returns a plain `ByteBuf` *without* `readVarInt()`), the check then fails on
every call and both features switch themselves off while the startup log still reports them as
available. This exact mistake happened and cost a whole evening — see `docs/TESTING.md` §6.

The swing handler is registered separately from the gameplay handler (priority `MONITOR` vs the
ray-cast), so an animation can never damage, eliminate or spend an attempt.

### Round-start freeze

```
beginRound()            formRoundRing()  ->  recompute the 2N ring, teleport, refresh clones
                        freeze.lockLivingPlayers()
ROUND_INTRO   (locked)    walking / sprinting / jumping / knockback are undone
ASSASSIN_ANNOUNCE (locked)
MACE_TRAVEL   (locked)
deliverItems()          mace + wind charge into the assassin's inventory, state -> ATTACK
                        freeze.releaseAll()          <-- the single synchronisation point
ATTACK        (free)    movement allowed again
```

The lock is **derived from the state machine** (`GameState.isMovementLocked()`), never from a boolean
that some code path has to remember to clear, so a missed release cannot leave a player stuck:
`MovementFreeze.verify()` runs from the 10-tick safety task and releases anybody whose state no longer
locks. `releaseAll()` is also called from round resolution, match cleanup and quit. Turning the head
stays allowed (it changes nothing about the formation); the plugin's own teleports go through
`MovementFreeze.teleport()` and are explicitly allowed, and any jump larger than 1.5 blocks is treated
as a server-side teleport so third-party teleports keep working.

### Skin profile

The clone is announced with a **new** `GameProfile` (unique UUID, owner's name) whose properties are
copied from the owner. Both sources are always consulted — `Player#getPlayerProfile()` (Bukkit API)
and the server-side `GameProfile` — and merged, preferring a copy that carries a signature. Fields are
read through a version-agnostic accessor (`getName()/getValue()/getSignature()` **or** the record
accessors `name()/value()/signature()` that authlib 6 introduced for 1.21.1); reading only the legacy
names silently produced nameless, valueless properties on modern servers. A property with a blank name
or an empty value is skipped: authlib accepts it, but the encoder cannot write it, and a thrown
encoder exception while sending `player_info_update` disconnects every client.

## Safety mechanisms

* **Clones never leak into the game logic**: they are not `Player`s, are never registered in
  `MatchSession`, and are not counted by `livingCount()`, `participantCount()` or `winner()`.
* **Single resolution**: state machine + `roundFinalised` + `MatchSession` attempt flags.
* **Single elimination path**: `EliminationManager` is the only caller of `MatchSession.eliminate`.
* **Item duplication**: round items are tagged with persistent data (`game_item` + `game_kind`);
  drops, pickups, crafting and external-inventory moves are cancelled; every round start purges the
  assassin's game items before handing out exactly one of each; purge covers inventory, armour,
  off-hand and cursor.
* **World safety**: `BlockJournal` records the original `BlockData` of every block before the first
  change (`arena-journal.yml`, `lobby-journal.yml`). `restore()` writes them back. The journal is
  persisted, so an unclean shutdown is recovered on the next start. Only the arena cylinder (and
  the lobby plaza) is ever touched.
* **Player safety**: `PlayerStateManager` snapshots game mode, inventory, armour, off-hand, health,
  food, saturation, XP, effects, flight, speeds, glowing and fire ticks before a match and restores
  them afterwards; disconnects keep the snapshot until the player returns.
* **No orphan tasks/entities**: every delayed action in `GameManager` goes through `later()`, whose
  tasks are tracked in a set and cancelled in `cleanupAndReset()`/`shutdown()`; `CloneManager`,
  `MaceManager` and `MatchListener` own and cancel their own tasks; `MaceManager`, `CloneManager`
  and `ItemFactory` remove every entity/item they created.

## Cleanup sequence (`cleanupAndReset`, also used by `/stop`, aborts and `onDisable`)

```text
force state RESETTING
cancel all scheduled tasks
remove mace displays + animation
remove all clones + hitboxes (including players who already left)
destroy boss bar
purge game items from every online player
restore player snapshots  →  return to lobby (if generated)
restore arena blocks from the journal
close the MatchSession, clear the queue
state → WAITING, give lobby compasses, re-arm the auto-start countdown
```

`onDisable()` runs the same sequence (`GameManager.shutdown()`), so disabling the plugin mid-match
leaves no floating arena, no clones, no mace display and no missing inventories. A new match can be
started immediately afterwards without a server restart.

## Requested class names → actual implementation

The specification listed `RoundManager`, `PlayerManager`, `CombatManager` and `InventoryManager`
as separate classes. They were intentionally folded into fewer, cohesive units instead of creating
thin wrappers:

| Requested | Implemented in |
|---|---|
| `RoundManager` | `GameManager` (round phases, assassin selection, mace travel, timeout, shrink, win) |
| start rules | `StartPolicy` (pure) driven by `GameManager.start` / `GameManager.forceStart` |
| smash validation | `CombatRules` (pure) driven by `MatchListener.onDamageByEntity` |
| `PlayerManager` | `PlayerStateManager` (snapshot/restore) + `MatchSession` (participation/alive) + `EliminationManager` (removal path) |
| `CombatManager` | `MatchListener` (validation/cancellation) + `GameManager.onMaceHit/onCloneHit` + `EliminationManager` |
| `InventoryManager` | `ItemFactory` (creation, tagging, purge, duplication guard) + `PlayerStateManager` (save/restore) |

Every other requested component exists under its specified name: `GameManager`, `GameSession`
(`MatchSession`), `GameState`, `ArenaManager`, `CloneManager`, `CloneEntity` (the renderer's
`Clone` record + hitbox), `SwapManager`, `MaceManager`, `EliminationManager`, `UIManager`,
`ConfigManager` (`ConfigManager` + `ConfigModel`).

## Files written at runtime

| File | Purpose |
|---|---|
| `plugins/MaceRoulette/config.yml` | configuration |
| `plugins/MaceRoulette/messages.yml` | all player-facing text |
| `plugins/MaceRoulette/arena-journal.yml` | original state of every arena block changed |
| `plugins/MaceRoulette/lobby-journal.yml` | original state of every lobby block changed |
| `plugins/MaceRoulette/lobby-built.flag` | world + coordinates of the generated lobby |
