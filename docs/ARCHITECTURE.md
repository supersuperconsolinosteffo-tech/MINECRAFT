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
│   └── Messages                109 configurable strings + legacy colour conversion
├── ui/UIManager                chat, action bar, titles, boss bar, sounds, particles, swap indicator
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
| `RESETTING` | `WAITING` |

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

`CircleGeometry.spawnLayout(count, centre, radius)` places player `i` at
`angle = 2π·i/count`, `x = cx + r·cos(angle)`, `z = cz + r·sin(angle)`, yaw facing the centre. Every
player is on the **same** circle (unit-tested for N = 4…8 and measured live with 8 clients:
radius 13.00..13.00, angular deviation 0.0000 rad). Because `Q = 2C − P` mirrors a point of a
centred circle onto the same circle, a clone may stand on the spot where another player spawned;
clone hitboxes are non-collidable, so this is visual only and is exactly what the reflection rule
implies.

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
