# Mace Roulette — final report

## 1. Summary

Mace Roulette is a complete Paper minigame plugin, not a prototype. It compiles to a single jar,
ships its own configuration and message catalogue, generates and restores its own lobby and arena,
and implements the full round loop: mirrored clones, one assassin per round, a flying mace, exactly
one attack, shrinking arena, single winner and full cleanup.

* **Deliverable:** `dist/MaceRoulette-1.1.0.jar` — 49 classes, 139,033 bytes, 53 jar entries
  (49 classes + `plugin.yml`, `config.yml`, `messages.yml`, `META-INF/MANIFEST.MF`),
  SHA-256 `3626c9ea547e12b6a5c608507fdd0d3048b9bfad5a23c3d2f12c73274c99b72c`.
  Version 1.1.0 adds the admin `/maceroulette forcestart` command; everything else is 1.0.0.
* **Source:** `src/main/java/dev/maceroulette/` (~5,700 lines), split into 8 packages (see
  [ARCHITECTURE.md](ARCHITECTURE.md)).
* **Tests:** **182 headless assertions** (0 failures) **plus 58 live checks on a real Paper
  1.21.1-128 server** with 2–8 real protocol clients: a 23-check gameplay suite, a 13-check
  full-match-to-victory run, an 8-check limits/edge-case suite, a 13-check `/forcestart` suite and
  a 12-check regression run of the whole loop on the shipped jar — all passing. Details:
  [TESTING.md](TESTING.md).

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
| Animation sync | **partial** (position, yaw, pitch, held item/armour) | arm-swing/walk animation packets are *not* mirrored; documented limitation |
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
* **Clone rendering**: a packet fake player (own random entity UUID and game profile carrying the
  real player's skin properties) is the primary renderer. Because a fake player is not an entity,
  an invisible armour stand with the same bounding box provides the server-side hitbox, so
  "the assassin hit a mirror image" is a detectable, rules-relevant event. The public-API fallback
  renders a player-head mannequin (which is also its own hitbox).
* **Assassin draw**: uniform over living, connected participants (`selectAssassin`), optionally
  excluding the previous round's assassin (`match.allow-repeat-assassin`).
* **Round resolution**: exactly one code path (`GameManager.resolveRound`) guarded by a boolean and
  by `MatchSession` attempt flags; vanilla damage is always cancelled and the plugin applies the
  outcome itself, so a mace hit can never kill through normal damage, never roll back and never
  eliminate twice.
* **Wind charge**: the assassin receives exactly one for mobility. Using it never consumes the
  single mace attempt — only a mace hit, a clone hit or the attack timeout end the round.
* **Spectating**: eliminated/left players become spectators at `centre.y + 12`, cannot deal damage,
  cannot be targeted, and are returned to the lobby at match end.
* **Player state**: game mode, inventory, armour, off-hand, health, food, saturation, XP, effects,
  flight, speeds, glowing and fire ticks are snapshotted before the match and restored afterwards.

## 6. Commands and permissions

See [README.md § Commands](../README.md#commands) for the table. Summary: `/maceroulette`
(aliases `/mr`, `/mace`) with `join`, `leave`, `swap`, `info`, `help`, `start`, `forcestart`, `stop`,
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

49 config keys (all read and validated by `ConfigModel`), 104 message keys. Full reference:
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
dist/MaceRoulette-1.1.0.jar        the plugin
```

Install: copy the jar into `plugins/`, restart, then `/maceroulette setlobby`,
`/maceroulette setcenter`, `/maceroulette setup` (see [SETUP.md](SETUP.md)).

## 9. What was actually tested (and what was not)

**Executed and passing**

| Check | Command | Result |
|---|---|---|
| Compilation | `JAVA=… ./build.sh` | 49 classes compiled, 0 errors |
| Jar structure/linkage | `python3 tools/verify_jar.py dist/…jar dev.maceroulette.MaceRoulettePlugin` | `classes: 49, class file version: 65, size: 139033 bytes` → `jar verification: OK` |
| Unit/integration (headless) | `JAVA=… ./tools/run-tests.sh` | `passed: 182   failed: 0` (11 groups incl. the start-policy grid, 200 simulated matches) |
| Code ↔ resources consistency | `python3 tools/consistency_check.py` | 49/49 config leaves read, 104/104 message keys, 8 permissions declared, 8 checks → `consistency check: OK`; each check negative-tested |
| **Live gameplay suite** (4 clients) | `/tmp/bots/final.js` | **23 / 23 PASS** — match start, mirror maths, assassin draw, 1 mace + 1 wind charge, non-assassin refusal, `/swap` + double-use refusal, mace kill → spectator, **clone hit → failed round, no elimination**, lobby return, cleanup, arena restore, second match |
| **Live full match** (6 clients) | `/tmp/bots/winrun.js` | **13 / 13 PASS** — 5 eliminations across 5 rounds, single winner, others spectating, everyone back in the lobby, clones gone, immediately re-joinable |
| **Live limits/edge** (8 clients) | `/tmp/bots/edge.js` | **8 / 8 PASS** — 3-player start refused, 4-player auto-start, 8-player match, one-circle spawn ring, even angles, 8 clones, mid-match disconnect handled, world survives |
| **Live spawn geometry** | `/tmp/bots/ring.js` | 8 spawns at radius 13.00 (13.00..13.00), angles exactly 0/45/90/…/315° |
| **Live `/forcestart`** (2–9 clients) | `/tmp/bots/force.js` + `maxforce.js` + `queuekeep.js` | **13 / 13 PASS** — non-op denied, `start` still honours the minimum, 2-player forced match played to a winner, forced start announced + acknowledged, refusals at 0 and 1 player, queue intact after a refusal, full-queue `/mr fs` starts all 8 within 6.0 s during the countdown |
| **Live regression on the shipped jar** (4 clients) | `/tmp/bots/regress.js` | **12 / 12 PASS** — start, `Q = 2C − P`, assassin, 1 mace + 1 wind charge, `/swap` + double-use refusal, clone hit fails the round, lobby return, clones gone, arena restored (2127 blocks), second match |

Details and the per-group breakdown: [TESTING.md](TESTING.md).

**Not executed**

* **Visual inspection by a human.** The live clients are protocol clients: they prove packets,
  positions, rules and state, but nobody looked at the screen. Skin rendering, the mace flight
  animation, particles, titles, boss bar and sign text were not eyeballed.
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
3. **Animations are not mirrored.** Clones reproduce position, body yaw, pitch, held item, armour and
   the player's name, but arm swing, walking animation, crouching or eating animations are not
   replicated (that would require animation packets for every action). This is a visual-only gap.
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
14. **`/reload` is not recommended.** The plugin cleans up in `onDisable`, so a full restart or
    `/reload confirm` is safe, but Bukkit reloads of any plugin are inherently risky.

## 11. Design decisions worth recording

* **Consolidated managers.** The specification listed `RoundManager`, `PlayerManager`,
  `CombatManager` and `InventoryManager`. They were folded into `GameManager`,
  `PlayerStateManager` + `MatchSession` + `EliminationManager`, `MatchListener` + `GameManager`,
  and `ItemFactory` + `PlayerStateManager` respectively, to avoid thin pass-through classes. The
  mapping is documented in [ARCHITECTURE.md](ARCHITECTURE.md#requested-class-names--actual-implementation).
* **Pure core.** All rules, geometry and configuration live in `core/` without a single Bukkit
  import, which is what makes 182 assertions runnable without a server.
* **Single resolution, single elimination path.** Duplicate damage events, timeouts racing hits and
  disconnects are the classic minigame bugs; they are structurally prevented rather than patched.
* **Honest degradation.** Clones, the renderer and every reflective API are optional: the game
  remains playable if the visual layer is unavailable.

## 12. Reproducing everything

```bash
cd /home/user/MINECRAFT
JAVA=/tmp/jdkpkg/jdk4py/java-runtime/bin/java ./build.sh
JAVA=/tmp/jdkpkg/jdk4py/java-runtime/bin/java ./tools/run-tests.sh
python3 tools/verify_jar.py dist/MaceRoulette-1.1.0.jar dev.maceroulette.MaceRoulettePlugin
python3 tools/consistency_check.py
```

Live run (as done here): put the jar in a Paper 1.21.1 server's `plugins/`, start it, run
`/maceroulette setup`, then drive real clients. The exact suites, their checks and their observed
output are listed in [TESTING.md §5](TESTING.md#5-live-integration-tests-on-paper-1211).
