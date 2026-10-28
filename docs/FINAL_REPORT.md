# Mace Roulette — final report

## 1. Summary

Mace Roulette is a complete Paper minigame plugin, not a prototype. It compiles to a single jar,
ships its own configuration and message catalogue, generates and restores its own lobby and arena,
and implements the full round loop: mirrored clones, one assassin per round, a flying mace, exactly
one attack, shrinking arena, single winner and full cleanup.

* **Deliverable:** `dist/MaceRoulette-1.2.1.jar` — 54 classes, 153,109 bytes,
  SHA-256 `88b3dc6e448117a786b74fa9bba7aa016627b62bfce96069571be4fa8f1a83b4`.
  Version 1.1.0 added the admin `/maceroulette forcestart` command; **1.2.0** fixed the wind charge
  (it could not be thrown at all), restricted eliminations to genuine mace smashes and reworked the
  clone skin-profile copy; **1.2.1** is the polish release — **clones now mirror crouching** and the
  `/swap` ability is a **real right-click item** with a strict one-use-per-match lifecycle. See
  [CHANGELOG.md](../CHANGELOG.md).
* **Source:** `src/main/java/dev/maceroulette/` (~5,700 lines), split into 8 packages (see
  [ARCHITECTURE.md](ARCHITECTURE.md)).
* **Tests:** **222 headless assertions** (0 failures) **plus** live suites on a real Paper
  1.21.1-128 server with 2–8 real protocol clients: the 1.0.0/1.1.0 gameplay runs, the 1.2.0
  fix suites (wind charge, smash-only elimination in **three separate server JVMs**, consecutive
  matches, preservation, death vectors, blast, skin plumbing — 108 checks), and the **1.2.1
  release run: 115/115** across nine suites on the shipped jar, including the new
  `fix_polish.js` (crouch mirroring + swap item, 26 checks) and `fix_swap_lifecycle.js` (item
  lifecycle, disconnect, duplication, 9 checks). Details: [TESTING.md](TESTING.md).

## 2. Target platform and versions

| Decision | Value | Why |
|---|---|---|
| Server | **Paper 1.21.1+** (verified live on **Paper 1.21.1-128**) | The Mace, Wind Charge, `ItemDisplay` and the 1.21 display-entity API are 1.21 features; `Material.MACE` was added in 1.21. The jar is compiled against the 1.21.4 API available in the build environment and executes on 1.21.1 (proven by the live run). |
| `api-version` | `'1.21'` | Declares the minimum API level. |
| Java | **21** | Required by Paper 1.21; the jar is compiled to class-file major 65. |
| Client | vanilla, **no mods** | Everything is server-side: clones, mace, effects, UI. |
| Hard dependencies | **none** | Only `org.bukkit.*` and the Adventure classes shipped with Paper. |
| Optional soft dependency | none | Works standalone on a fresh server. |
| Folia | **not supported** (`folia-supported: false`) | Uses the global scheduler and a single-region world model. |

The plugin was compiled against the Paper 1.21.4 API and runs on Paper 1.21.1+ (verified live); it uses only long-stable Bukkit API calls plus
the 1.21 display entities. The only reflection is in the optional fake-player clone renderer, and it
fails soft.

## 3. Requirement checklist

| Requirement | Status | Where |
|---|---|---|
| 4–8 real players, default min 4 / max 8, typical 6 | implemented | `match.min-players`, `match.max-players`; queue enforced by `GameManager` + `MatchSession` |
| Exactly one clone per player; clones never count for limits/alive/win | implemented | `CloneManager` (one visual + one hitbox per participant), `MatchSession` only knows `Player` UUIDs |
| Circular floating arena, radius 15 default, shrink 1/round, configurable min radius, centre, height, materials | implemented | `ArenaPlan` + `ArenaManager`, `arena.*` config keys |
| Mathematically accurate circle | implemented & unit-tested | `CircleGeometry.inside`, `ArenaPlan.buildPlatform`; tests check all blocks within `r` and count ≈ `πr²` |
| Safe reset, never delete unrelated blocks | implemented | `BlockJournal` records original `BlockData`; persist/restore across restarts |
| Even circular spawn layout `angle = 2π·i/N`, `x = cx + r·cos`, `z = cz + r·sin` | implemented, unit-tested **and measured live** (8 clients: radius 13.00..13.00, 0.0000 rad deviation) | `CircleGeometry.spawnLayout`; 40 assertions for N = 4…8 |
| Real-time mirrored clones `Q = 2C − P` every tick (not spawn-only, not offset) | implemented | `CloneManager.tick()` on a 1-tick timer by default; `CircleGeometry.mirror` |
| Y follows the player, `mirroredYaw = normalize(yaw + 180)`, pitch handling | implemented & unit-tested | `CloneManager.mirrorLocation`, `CircleGeometry.mirrorYaw/mirrorPitch` |
| Actual player skin via fake player/packet rendering (not an armour stand with a head) | implemented & live-exercised (packets), visuals not eyeballed | `PacketCloneRenderer`: `ClientboundPlayerInfoUpdatePacket` (profile copies the real skin properties) + `ClientboundAddEntityPacket`; `/maceroulette info` reports the active path |
| Animation sync | **partial** (position, yaw, pitch, held item/armour, **crouch**) | arm-swing/walk animation packets are *not* mirrored; the crouch pose **is** mirrored (1.2.1) as synched-entity-data, which is how vanilla renders a sneaking player |
| Clone mirrors the owner's crouch, visual only, no gameplay effect | implemented & live-verified at packet level (1.2.1) | `ClonePose` + `PacketCloneRenderer.syncPose`: one `ClientboundSetEntityDataPacket` (shared flags `0x02`, `Pose.CROUCHING`) when the owner's sneak state changes; fake entity, so no hitbox/collision/damage involvement |
| `/swap` replaced by a dedicated one-use item (right-click), identical logic, no second system | implemented & live-verified (1.2.1) | `ItemFactory.swapItem` (`CLONE SWAP`, `swap.item-material`, hotbar slot 8) → `MatchListener.onInteract` → the **same** `SwapManager.requestSwap` used by `/swap`; item removed on use |
| Swap item lifecycle: no drop, no pickup, no duplicate, removed on elimination/leave/match end, never in the lobby | implemented & live-verified (1.2.1) | tagged PDC item + `isGameItem` guards, `syncSwapItems()` grants/revokes on every state change, `PlayerDropItemEvent`/`EntityPickupItemEvent`/`InventoryClickEvent` guards |
| `/swap` once per match per player, survives rounds and disconnects, teleports to Q, clone stays correct, effect, ActionBar READY/USED, clear double-use feedback | implemented & unit-tested (rules) | `SwapManager`, `MatchSession.useSwap`, `UIManager.swapIndicator` |
| Centre decorative mace (ItemDisplay) flying to the chosen player with animation/particles/sounds | implemented & live-observed (display present in ROUND_INTRO/ASSASSIN_ANNOUNCE/MACE_TRAVEL, gone in ATTACK) | `MaceManager.animateTo` |
| Exactly 1 Mace + 1 Wind Charge per round | implemented | `GameManager.deliverItems` + `ItemFactory` (tagged items, purge before giving) |
| Only the selected assassin may attack | implemented | `MatchListener.onDamageByEntity` + `MatchSession.isActiveAssassin` |
| One attempt per round: success eliminates, miss/clone hit/timeout ends round, no duplication | implemented & unit-tested | `GameManager.resolveRound` guard, `MatchSession.consumeAttempt/resolveRoundWithoutHit`, `ItemFactory` purge + drop/pickup/craft guards |
| Explicit state machine WAITING→…→NEXT ROUND | implemented & unit-tested | `GameState`/`StateMachine`, transition table in [ARCHITECTURE.md](ARCHITECTURE.md) |
| Single winner | implemented & unit-tested (200 simulated matches) | `MatchSession.winner()` requires exactly one living player |
| Spectators cannot interfere | implemented | eliminated players → `GameMode.SPECTATOR` above the arena, all their damage cancelled, no mace, no clone |
| Commands `/maceroulette`, `join`, `leave`, `start`, `stop`, `reload`, `setlobby`, `setcenter`, `info`, `/swap` | implemented | `MaceRouletteCommand`, `SwapCommand`, `plugin.yml` |
| Admin-only `forcestart`: start below the minimum, never below 2 | implemented & live-tested (13/13) | `StartPolicy` (pure rules) + `GameManager.forceStart`; refusals `NO_PLAYERS` / `NEEDS_TWO` / `TOO_MANY` keep the queue intact |
| Permissions for admin | implemented | `maceroulette.admin` + `start/forcestart/stop/reload/setup` children |
| Full configuration with validation and safe defaults | implemented & unit-tested | `ConfigModel` (50 keys read), 18 validation assertions, invalid values warn + fall back |
| Modular architecture | implemented | 8 packages, 37 classes; mapping of the requested class names in [ARCHITECTURE.md](ARCHITECTURE.md#requested-class-names--actual-implementation) |
| No leaks / orphan tasks / entities; survives disconnect and disable; new match without restart | designed & wired | tracked tasks, single cleanup path, `BlockJournal` crash recovery, `GameManager.shutdown()` in `onDisable` |
| Plugin generates/manages the world: polished lobby with platform, decorations, instruction signs, configurable coordinates | implemented | `LobbyManager` (radius-11 quartz plaza, centre lantern, 4 pillars, 4 glowing signs) |
| Auto-generate circular arena with centre marker | implemented | arena is (re)built at every match start and by `/mr buildarena`; centre inlay + sea-lantern core + `ItemDisplay` mace above it |
| Arena reset / preserve original state | implemented | `/mr resetarena`, automatic restore at match end and after a crash |
| Admin commands to create/configure/inspect/reset arena | implemented | `setcenter`, `setlobby`, `setup`, `buildarena`, `resetarena`, `buildlobby`, `removelobby`, `info` |
| Documented exact setup steps | done | [SETUP.md](SETUP.md) |
| Final report (features, versions, build/install, jar path, config, commands/permissions, executed tests, limitations) | this document | |

## 4. World generation and management

* **Lobby** (`LobbyManager`): an 11-block-radius quartz plaza with alternating floor bands, a
  polished-blackstone rim, a lantern centre, four quartz pillars with lanterns and four glowing
  oak signs ("join", "rules", "swap", "clones"). It is built onto the configured coordinates,
  records every changed block in `lobby-journal.yml`, and can be removed again
  (`/mr removelobby`) restoring the original terrain exactly.
* **Arena** (`ArenaManager` + `ArenaPlan`): a circular platform of `starting-radius` (default 15)
  built from an exact disc test on block centres, with concentric material bands, marker rings
  every `ring-every` blocks, a distinct rim, a centre inlay and a lit core, plus
  `floor-thickness` solid layers underneath and the volume above cleared for `clear-above-height`
  blocks. A decorative `ItemDisplay` mace floats 2.6 blocks above the centre.
* **Shrinking**: each completed round removes only the annulus `rNew < d ≤ rOld` (never the centre,
  never anything outside) and redraws the rim; living players are teleported back inside if the new
  radius would leave them outside.
* **Restoration**: every modified block is journaled *before* the first change and restored on
  match end, `/mr resetarena`, `/mr removelobby` and on the next server start if the server was
  killed mid-match.

## 5. Game design details

* **Clone reflection**: `Q = (2Cx − Px, Py, 2Cz − Pz)`; yaw `normalize(yaw + 180°)`; pitch mirrored
  (`−pitch`); updated every tick while the player is in the arena world.
* **Clone rendering**: a packet fake player is the primary renderer — its own random entity UUID and
  a game profile that copies the real player's `textures` property when the server has one (offline
  mode players have none, so the clone legitimately falls back to the default skin; see
  [§10](#10-known-limitations)). Because it is a client-side packet entity and not a real server
  entity, it has no server-side hitbox: "the assassin hit a mirror image" is detected server-side by
  ray-casting the swing (`PlayerAnimationEvent` + `RayCast`) against the published clone positions.
  The public-API fallback renders a player-head mannequin, which *is* a real armour stand and
  therefore its own hitbox.
* **Crouch mirroring (1.2.1)**: the clone is a packet entity, so its pose is synched-entity-data, not
  an animation. `ClonePose` decides the two values once (`flags` = `0x02` while sneaking, else `0x00`;
  `pose` = `Pose.CROUCHING` (5) / `Pose.STANDING` (0)) and the renderer sends a single
  `ClientboundSetEntityDataPacket` only when the owner's sneak state *changes*, so rapid toggling costs
  one packet per transition and idle players cost nothing. Because the clone does not exist
  server-side, the crouch can never affect hitboxes, collision, damage or player state — and clone hit
  detection is unchanged (the ray-cast still uses the published clone position, not the pose).
* **Swap item (1.2.1)**: the ability is handed out as a real item (`CLONE SWAP`, default
  `ECHO_SHARD`, configurable material, lore explaining the right-click, hotbar slot 8). Right-clicking
  it calls `SwapManager.requestSwap` — the *same* method `/swap` calls — so the one-use-per-match flag,
  the teleport, the clone update and the item removal all live in one place. There is no second swap
  system: `/swap` (kept for admins/debug and for users of older docs) is refused with the identical
  message once the item has been consumed. The item is tagged in its persistent data container, so a
  plain `ECHO_SHARD` in someone's inventory is never mistaken for it, and it is revoked on
  elimination, leave, disconnect and match end.
* **Assassin draw**: uniform over living, connected participants (`selectAssassin`), optionally
  excluding the previous round's assassin (`match.allow-repeat-assassin`).
* **Round resolution**: exactly one code path (`GameManager.resolveRound`) guarded by a boolean and
  by `MatchSession` attempt flags; vanilla damage is always cancelled and the plugin applies the
  outcome itself, so a mace hit can never kill through normal damage, never roll back and never
  eliminate twice.
* **Wind charge**: the assassin receives exactly one for mobility, and using it never consumes the
  single mace attempt — only a valid mace smash, a clone hit or the attack timeout end the round.
  The item is handed over like any vanilla item: the plugin does not spawn the projectile and does
  not listen for it. The interaction listener only *cancels* the block-side of an interaction for
  non-assassins; the assassin's own interaction is left completely untouched, because Paper answers
  a cancelled interaction with `InteractionResult.FAIL`, which suppresses vanilla's
  `useOn` → `PASS` → `use()` fallback chain. That chain is exactly what throws a wind charge when
  the player clicks a block with it (the throw arrives as a second `USE_ITEM` packet), so cancelling
  the click silently ate the charge. See [§11](#11-design-decisions-worth-recording).
* **Elimination paths (what can actually remove a living player).** Only
  `GameManager.resolveRound(HIT_REAL_PLAYER)` eliminates a player, and that path is reachable only
  from a `VALID_SMASH`. The other ways out of a match are voluntary (`/mr leave`), a disconnect, and
  falling below the arena's void threshold after jumping or being knocked off the platform. That last
  one is an arena rule (the player left the play area), not a damage rule, and it only ever removes
  the player who fell — never the player they were fighting. A death from anything else (`/kill`,
  another plugin, a bug) is reverted by `onDeath` and the player is revived with a message
  (`round.revived`); it never eliminates anybody. Environmental damage inside the arena (fall, fire,
  void while still inside it, drowning) is cancelled outright, and every allowed damage cause
  (blast, foreign hit) is clamped so it can never drop a participant to zero.
* **Attempt accounting (exactly when the one attempt is consumed)**: the attempt is spent only by
  `VALID_SMASH` (a legal mace smash on a living opponent) or by a hit on a mirror image
  (`HIT_CLONE`), plus the `attack-seconds` timeout, which ends the round without a winner. Nothing
  else touches it — a normal mace hit, a swing at nothing, a wind-charge use, environmental damage,
  a non-assassin's attack and any damage blocked by the plugin all leave the attempt intact.
* **Spectating**: eliminated/left players become spectators at `centre.y + 12`, cannot deal damage,
  cannot be targeted, and are returned to the lobby at match end.
* **Player state**: game mode, inventory, armour, off-hand, health, food, saturation, XP, effects,
  flight, speeds, glowing and fire ticks are snapshotted before the match and restored afterwards.

## 6. Commands and permissions

See [README.md § Commands](../README.md#commands) for the table. Summary: `/maceroulette`
(aliases `/mr`, `/mace`) with `join`, `leave`, `swap` (same one-use rule as the swap *item*), `info`,
`help`, `start`, `forcestart`, `stop`,
`reload`, `setcenter`, `setlobby`, `setup`, `buildarena`, `resetarena`, `buildlobby`,
`removelobby`, plus the standalone `/swap`. Permissions: `maceroulette.play` and
`maceroulette.swap` (default true), `maceroulette.admin` (op) with children
`maceroulette.admin.start|forcestart|stop|reload|setup`.

`/maceroulette forcestart` (`/mr fs`) starts the match immediately regardless of
`match.min-players`, skipping a running countdown. It is refused with zero queued players, with a
single player (nobody to eliminate), and above `match.max-players`; a refusal never disturbs the
queue. The rules live in the pure class `StartPolicy`, which the headless suite covers for every
combination of queue size, minimum, maximum and `forced`.

## 7. Configuration

49 config keys (all read and validated by `ConfigModel`), 106 message keys. Full reference:
[CONFIGURATION.md](CONFIGURATION.md). Highlights: `match.*` (players, countdown, auto-start),
`arena.*` (world, centre, radius, shrink, min radius, spawn inset, floor thickness, rings,
clear height, protection, 7 materials), `lobby.*` (position, yaw/pitch, build, compass),
`timings.*` (six phase durations), `swap.*`, `clones.*` (renderer mode, interval, hitbox),
`combat.allow-foreign-damage`, `items.unbreakable-mace`, `ui.sounds|particles|bossbar`.

Every value is validated; out-of-range or wrongly typed values are clamped/replaced and reported in
the console. The shipped defaults are verified to produce **zero warnings**.

## 8. Build and install

```bash
# build (Java 21 runtime + ECJ, no JDK/Maven needed)
JAVA=/path/to/java21/bin/java ./build.sh

# outputs
build/classes/...                  compiled classes
build/compile.log                  full compiler log (fails the build on "ERROR in")
dist/MaceRoulette-1.2.0.jar        the plugin
```

Install: copy the jar into `plugins/`, restart, then `/maceroulette setlobby`,
`/maceroulette setcenter`, `/maceroulette setup` (see [SETUP.md](SETUP.md)).

## 9. What was actually tested (and what was not)

**Executed and passing**

| Check | Command | Result |
|---|---|---|
| Compilation | `JAVA=… ./build.sh` | 54 classes compiled, 0 errors |
| Jar structure/linkage | `python3 tools/verify_jar.py dist/…jar dev.maceroulette.MaceRoulettePlugin` | `classes: 54, class file version: 65, size: 153078 bytes` → `jar verification: OK` |
| Unit/integration (headless) | `JAVA=… ./tools/run-tests.sh` | `passed: 222   failed: 0` (13 groups incl. the start-policy grid, combat rules, clone crouch pose, 200 simulated matches) |
| Code ↔ resources consistency | `python3 tools/consistency_check.py` | 50/50 config leaves read, 109/109 message keys, 8 permissions declared, 8 checks → `consistency check: OK`; each check negative-tested |
| **Live gameplay suite** (4 clients) | `/tmp/bots/final.js` | **23 / 23 PASS** — match start, mirror maths, assassin draw, 1 mace + 1 wind charge, non-assassin refusal, `/swap` + double-use refusal, mace kill → spectator, **clone hit → failed round, no elimination**, lobby return, cleanup, arena restore, second match |
| **Live full match** (6 clients) | `/tmp/bots/winrun.js` | **13 / 13 PASS** — 5 eliminations across 5 rounds, single winner, others spectating, everyone back in the lobby, clones gone, immediately re-joinable |
| **Live limits/edge** (8 clients) | `/tmp/bots/edge.js` | **8 / 8 PASS** — 3-player start refused, 4-player auto-start, 8-player match, one-circle spawn ring, even angles, 8 clones, mid-match disconnect handled, world survives |
| **Live spawn geometry** | `/tmp/bots/ring.js` | 8 spawns at radius 13.00 (13.00..13.00), angles exactly 0/45/90/…/315° |
| **Live `/forcestart`** (2–9 clients) | `/tmp/bots/force.js` + `maxforce.js` + `queuekeep.js` | **13 / 13 PASS** — non-op denied, `start` still honours the minimum, 2-player forced match played to a winner, forced start announced + acknowledged, refusals at 0 and 1 player, queue intact after a refusal, full-queue `/mr fs` starts all 8 within 6.0 s during the countdown |
| **Live regression on the 1.1.0 jar** (4 clients) | `/tmp/bots/regress.js` | **12 / 12 PASS** — start, `Q = 2C − P`, assassin, 1 mace + 1 wind charge, `/swap` + double-use refusal, clone hit fails the round, lobby return, clones gone, arena restored (2127 blocks), second match |
| **1.2.0 wind charge suite** (4 clients) | `tools/live/fix_wind.js` | **13 / 13 PASS** on the shipped 1.2.0 jar — block click no longer denied, follow-up `use_item` throws, chat confirmation, real knockback, item consumed, no duplicate, mace retained, non-assassin has none |
| **1.2.0 smash-only elimination** (4 clients × 3 server JVMs) | `tools/live/fix_combat.js` | **14 / 14 × 3 PASS** — flat hit refused and harmless, sub-1.5-block fall refused, real smash eliminates, spectator, second attack cannot eliminate again, sword/fist refused, non-assassin refused, environment cannot kill, mirror hit fails the round and eliminates nobody |
| **1.2.0 full matches** (4 clients) | `tools/live/fix_match.js` | **13 / 13 PASS** — two consecutive matches won with smashes only (3 rounds each), everyone else spectating, lobby return, clones gone, 6 rounds total, log clean |
| **1.2.0 preservation** (4 clients) | `tools/live/preserve.js` | **19 / 19 PASS** — setup builds 2127 blocks, clones mirror (0.00), boss bar packets, flight `item_display` lifecycle, `/swap` + double refusal, shrink 15→14, restore 2127 blocks, lobby return, `/mr fs` |
| **1.2.0 death vectors** (4 clients) | `tools/live/fix_death.js` | **7 / 7 PASS** — ring-shrink survivor, 45-block fall, `/kill` all leave a living player alive; a real smash still eliminates |
| **1.2.0 smash explosion** (4 clients) | `tools/live/fix_blast.js` | **7 / 7 PASS** — a bystander next to the smashed target is not eliminated, keeps full health and stays in the round; exactly one elimination is announced |
| **1.2.0 skin plumbing** (4 clients) | `tools/live/fix_skin.js` | **7 / 7 PASS** — synthetic `textures` property reaches the clone profile under a separate UUID on the wire; skinless players report `default` without error; mirror intact |
| **1.2.1 crouch + swap item** (4 clients) | `tools/live/fix_polish.js` | **27 / 27 PASS** on the shipped 1.2.1 jar — clone metadata `flags=0/pose=0` standing, `flags=2/pose=5` crouching, back to `0/0`, **10/10 rapid toggles**, still mirrored (0.00), no cross-talk to other clones, a crouch that starts before a round change survives it; one `CLONE SWAP` per living player in slot 8, right-click lands exactly on the mirror spot, item consumed, second click inert, `/swap` refused with the same rule, drop refused, eliminated player loses it, nothing survives the match, lobby clean |
| **1.2.1 swap item lifecycle** (4 clients) | `tools/live/fix_swap_lifecycle.js` | **9 / 9 PASS** — one item per living player, left-click does not swap, another hotbar slot does nothing, mid-round disconnect survived, the rejoined player gets no item, a disconnect cannot duplicate it, an out-of-match player cannot swap, no item survives `/mr stop`, only the join compass remains |
| **1.2.1 full re-run of the 1.2.0 suites** (4 clients each) | `fix_wind`, `fix_combat`, `fix_match`, `preserve`, `fix_death`, `fix_skin`, `fix_blast` | **13 · 14 · 13 · 19 · 7 · 7 · 7 = 80 / 80 PASS** on the same 1.2.1 jar — the polish changed nothing that used to work. `fix_combat.js` was repeated in **two further server JVMs** (14/14 each) and `fix_polish.js` in a **second JVM** (27/27), because the 1.2.0 release had exposed an event-ordering bug that only a fresh JVM reveals: **171 checks executed, 0 failures** |

Details and the per-group breakdown: [TESTING.md](TESTING.md).

**Not executed**

* **Visual inspection by a human.** The live clients are protocol clients: they prove packets,
  positions, rules and state, but nobody looked at the screen. Skin rendering, the mace flight
  animation, particles, titles, boss bar and sign text were not eyeballed. **The new crouch is in
  this category too**: the suite proves the exact metadata a vanilla client needs (`0x02` flag +
  `Pose.CROUCHING`) arrives on the wire for the clone entity, which is the data the renderer
  consumes, but no human watched the crouched model.
* **A real custom skin on a clone.** The test server is offline-mode, so no player has a `textures`
  property; the custom-skin branch was exercised with a synthetic one. Skin *fidelity* needs a human
  on an online-mode server.
* **`minecraft:mace_smash` as a live damage type.** Paper 1.21.1 does not have it, so on the test
  server the smash is decided by the attacker's server-tracked fall distance (vanilla's own rule).
  The damage-type branch is unit-tested only; the plugin was not run against 1.21.2+.
* Animation mirroring (not implemented, see limitations).
* `kill -9` in the middle of a round (the journal recovery path exists and was exercised on a clean
  restart, not on a crash).
* Load beyond the 8-player maximum (spectators, multiple arenas — the latter is out of scope).
* The mannequin fallback's rendered result on a live client.

Nothing in this report claims those workloads pass.

## 10. Known limitations

1. **Fake-player packets are exercised, not eyeballed.** `PacketCloneRenderer` was verified live on
   Paper 1.21.1-128 (clones exist for every client, mirror with 0.00 error, rotate, carry the mace,
   and `/maceroulette info` reports `packets`, `movement=MoveEntity(PosRot+Pos)`,
   `equipment=true`), but the *rendered* skin/model was never inspected by a human. The reflective
   NMS calls are wrapped: on a future Paper build that changes them the plugin warns and falls back
   to the mannequin renderer.
2. **Mannequin fallback is an armour stand with a player-head skin**, not a real player model. It
   exists only for servers where the packet path is unavailable; the primary implementation is the
   packet fake player.
3. **Animations are not mirrored (the crouch pose is).** Clones reproduce position, body yaw, pitch,
   held item, armour, the player's name and — since 1.2.1 — the sneak **pose** (the same synched
   entity data vanilla uses). Arm-swing, walking and eating animations are still not replicated
   (that would require animation packets for every action). This is a visual-only gap, and the pose
   itself was verified on the wire, not in a screenshot (limitation 17).
4. **Clone hits are resolved by ray-cast, not by the hitbox entity being damageable.** Live testing
   showed that in survival a player swing at an armour stand produces no damage event at all
   (armour stands are effectively immune to survival melee), so clone hits would have been
   impossible if they depended on it. `MatchListener.onSwing` ray-casts the authoritative clone
   position on every arm swing (3.2-block reach, 0.6 × 1.8 body) and ends the round when a clone is
   the nearest thing in front of the mace; real players are still resolved through
   `EntityDamageByEntityEvent`. The invisible stands remain as a visual/aiming aid and are removed
   with the clone.
5. **`folia-supported: false`.** The plugin uses the global scheduler; Folia's regionised
   threading is not supported.
6. **One match at a time per server.** There is a single arena/lobby and a single `GameManager`;
   multi-arena sharding is not implemented.
7. **Legacy text on signs.** Lobby signs are written with `Sign#setLine(String)` (deprecated on
   1.20+, but still functional). Rich Adventure components on signs are not used. Signs are
   cosmetic — the game does not depend on them.
8. **BungeeCord chat is a compile-time dependency of the Paper API**, not of this plugin. It is on
   the build classpath only to satisfy `Player`/`CommandSender` signatures and is never shaded into
   the jar (verified: no `net/md_5` classes inside the jar).
9. **Environmental damage is disabled during a match.** Falling off the arena does not kill a
   player; a void-threshold check eliminates them instead. `combat.allow-foreign-damage` only
   governs damage from players outside the match.
10. **No statistics, economy or persistent leaderboard.** Nothing outside the match state is saved
    (deliberately: no database, no external services).
11. **Boss bar text is delivered, not eyeballed.** The bar is captured from the real `boss_bar`
    packet a client receives (default and customised text, placeholders substituted); its visual
    styling on screen was not reviewed.
12. **Packet clones and the tab list.** The fake profile is announced with `listed = false`, so it
    should not appear in the tab list; this has not been visually confirmed on a live client.
13. **Scoreboard config key removed.** An earlier draft exposed `ui.scoreboard`; the feature was not
    implemented, so the key and its model field were deleted rather than advertising a no-op.
14. **Smash detection depends on the server's own fall tracking.** Because 1.21.1 has no dedicated
    smash damage type, the plugin relies on the attacker's server-tracked fall distance exceeding
    vanilla's 1.5-block threshold without elytra — the exact predicate vanilla uses. A client that
    fakes movement can at most fake a *smash*, never a normal-hit elimination, and the hit is still
    bounded by the assassin/phase/attempt/mace checks; terrain exploits are out of scope. On 1.21.2+
    the `minecraft:mace_smash` damage type is preferred, which cannot be faked at all.
15. **Clone skin fidelity is unverified.** The profile-copy path is proven (property copied, own
    UUID, present on the wire), but the test server is offline-mode and has no skin textures, and no
    human has looked at a rendered clone.
16. **`/reload` is not recommended.** The plugin cleans up in `onDisable`, so a full restart or
    `/reload confirm` is safe, but Bukkit reloads of any plugin are inherently risky.
17. **Crouch mirroring is proven at packet level, not visually.** The suite reads the clone's own
    `entity_metadata` from a second connected client and asserts `flags=0x02` + `Pose.CROUCHING` on
    sneak and `0x00`/`Pose.STANDING` on release — exactly the two values a vanilla client renders —
    but no human has watched the crouched model. The pose path is version-shaped: on 1.21.1
    `SynchedEntityData$DataValue` is a record with `(int id, EntityDataSerializer, T)`, on newer
    builds it takes the accessor; the renderer reads the constructor's own parameter types so both
    shapes work, and if neither does it disables crouch mirroring with a single warning instead of
    throwing (position, rotation, skins and equipment are unaffected).
18. **The swap item is one item, not one per round.** It is granted when the ability becomes
    available (`ROUND_INTRO`/`ASSASSIN_ANNOUNCE`/`MACE_TRAVEL`/`ATTACK`) to every living player who
    still has their swap, and revoked the moment it is used, on elimination, on leave/disconnect and
    at match end. Because the grant is idempotent (count-based, never stacked), a player cannot
    accumulate copies across rounds.

## 11. Design decisions worth recording

* **Consolidated managers.** The specification listed `RoundManager`, `PlayerManager`,
  `CombatManager` and `InventoryManager`. They were folded into `GameManager`,
  `PlayerStateManager` + `MatchSession` + `EliminationManager`, `MatchListener` + `GameManager`,
  and `ItemFactory` + `PlayerStateManager` respectively, to avoid thin pass-through classes. The
  mapping is documented in [ARCHITECTURE.md](ARCHITECTURE.md#requested-class-names--actual-implementation).
* **Pure core.** All rules, geometry and configuration live in `core/` without a single Bukkit
  import, which is what makes 222 assertions runnable without a server.
* **Single resolution, single elimination path.** Duplicate damage events, timeouts racing hits and
  disconnects are the classic minigame bugs; they are structurally prevented rather than patched.
* **Honest degradation.** Clones, the renderer and every reflective API are optional: the game
  remains playable if the visual layer is unavailable. Crouch mirroring follows the same rule — if
  the server's synched-entity-data shape cannot be reached, it is switched off once with a warning
  and the clone keeps standing; nothing else changes.
* **One swap, one entry point.** The swap item and `/swap` both call `SwapManager.requestSwap`, which
  owns the per-match flag, the teleport, the clone update and the item removal. Keeping the command
  is a convenience for admins and old docs; it can never grant a second swap, because the state is
  not per-mechanism. The item's identity is its PDC tag, not its material, so a lookalike item in an
  inventory can never be used to swap.
* **Pose as data, not as an entity.** The crouch is sent as two synched-entity-data entries on the
  existing fake entity rather than by spawning a second (crouched) clone or by changing hitboxes.
  A fake entity has no server-side presence, so the requirement "visual only" is structural: there
  is nothing to collide with, hit or damage.
* **The build owns the version.** `plugin.yml`'s `version:` is stamped from `build.sh`'s `VERSION`
  when the jar is packaged (the same value names the jar and fills the manifest), after a stale
  literal made the plugin report `1.2.0` while the artifact was `1.2.1`.
* **Never cancel the assassin's interaction.** Paper answers a cancelled interaction with
  `InteractionResult.FAIL`, and `FAIL` suppresses vanilla's `useOn → PASS → use()` fallback. That
  fallback *is* the wind-charge throw (the throw arrives as a second `USE_ITEM` packet), so an
  interactive protection listener must leave the interaction alone instead of denying it —
  permission is enforced by validator, not by a veto on the event. Block protection for everyone
  else is unchanged.
* **Event priorities are part of the design, not an accident.** Two handlers for the same event at
  the same priority run in an order Bukkit does not define (it follows the JVM's method-scan order),
  so "decide the hit, then protect the player" is expressed as `HIGH` → `HIGHEST` rather than
  relying on registration order. This was not theoretical: the same jar passed 14/14 in one server
  process and failed 11/14 in the next. Any future damage handler must sit below the decision
  handler and be `ignoreCancelled`.
* **Smash = server-side fall distance, not damage.** A smash and a normal hit share
  `minecraft:player_attack` on 1.21.1, and damage magnitude is an enchantment/fall-height artefact
  the client influences. The rule therefore reuses vanilla's own predicate on state the server
  integrates itself (`fallDistance > 1.5 && !isFallFlying()`), and prefers the explicit
  `mace_smash` damage type when a newer server provides it. The rule is a pure class
  (`CombatRules`) so every branch is unit-tested without a server, and the refusal path cancels the
  vanilla damage — a refused hit cannot hurt either.

## 12. Reproducing everything

```bash
JAVA=/tmp/jdkpkg/jdk4py/java-runtime/bin/java ./build.sh            # -> dist/MaceRoulette-1.2.1.jar
JAVA=/tmp/jdkpkg/jdk4py/java-runtime/bin/java ./tools/run-tests.sh  # -> passed: 222  failed: 0
python3 tools/verify_jar.py dist/MaceRoulette-1.2.1.jar dev.maceroulette.MaceRoulettePlugin
python3 tools/consistency_check.py                                  # -> consistency check: OK
```

**Reproducible artifact.** The jar is byte-for-byte reproducible: classes are compiled from the
committed sources, resources are added in a fixed order with a fixed timestamp, and the version is
stamped by `build.sh`. Rebuilding from a fresh clone of this branch produces the same 153,109 bytes
and the same SHA-256.

Live run (as done here): put the jar in a Paper 1.21.1 server's `plugins/`, start it, run
`/maceroulette setup`, then drive real clients:

```bash
cd tools/live && ln -sfn /tmp/bots/node_modules node_modules
MR_LOG=/path/to/logs/latest.log node tools/live/fix_polish.js
MR_LOG=/path/to/logs/latest.log node tools/live/fix_swap_lifecycle.js
```

The exact suites, their checks and their observed output are listed in
[TESTING.md §5](TESTING.md#5-live-integration-tests-on-paper-1211).
