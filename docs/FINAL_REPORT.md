# Mace Roulette — final report

## 1. Summary

Mace Roulette is a complete Paper minigame plugin, not a prototype. It compiles to a single jar,
ships its own configuration and message catalogue, generates and restores its own lobby and arena,
and implements the full round loop: mirrored clones, one assassin per round, a flying mace, exactly
one attack, shrinking arena, single winner and full cleanup.

* **Deliverable:** `dist/MaceRoulette-1.0.0.jar` — 46 classes, 37 source files, 132,096 bytes,
  50 jar entries (46 classes + `plugin.yml`, `config.yml`, `messages.yml`, `META-INF/MANIFEST.MF`).
* **Source:** `src/main/java/dev/maceroulette/` (~5,400 lines), split into 8 packages (see
  [ARCHITECTURE.md](ARCHITECTURE.md)).
* **Tests:** 147 headless assertions, all passing; plus jar verification and a code/resources
  consistency check. No live Paper server was available in the build environment — see
  [§9](#9-what-was-actually-tested-and-what-was-not).

## 2. Target platform and versions

| Decision | Value | Why |
|---|---|---|
| Server | **Paper 1.21.4+** | The Mace, Wind Charge, `ItemDisplay` and the 1.21 display-entity API are 1.21 features; `Material.MACE` was added in 1.21. Paper is the requested target and gives Adventure by default. |
| `api-version` | `'1.21'` | Declares the minimum API level. |
| Java | **21** | Required by Paper 1.21.4 itself; the jar is compiled to class-file major 65. |
| Client | vanilla, **no mods** | Everything is server-side: clones, mace, effects, UI. |
| Hard dependencies | **none** | Only `org.bukkit.*` and the Adventure classes shipped with Paper. |
| Optional soft dependency | none | Works standalone on a fresh server. |
| Folia | **not supported** (`folia-supported: false`) | Uses the global scheduler and a single-region world model. |

The plugin was compiled against the Paper 1.21.4 API and uses only long-stable Bukkit API calls plus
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
| Even circular spawn layout `angle = 2π·i/N`, `x = cx + r·cos`, `z = cz + r·sin` | implemented & unit-tested | `CircleGeometry.spawnLayout`; 30 assertions for N = 4…8 |
| Real-time mirrored clones `Q = 2C − P` every tick (not spawn-only, not offset) | implemented | `CloneManager.tick()` on a 1-tick timer by default; `CircleGeometry.mirror` |
| Y follows the player, `mirroredYaw = normalize(yaw + 180)`, pitch handling | implemented & unit-tested | `CloneManager.mirrorLocation`, `CircleGeometry.mirrorYaw/mirrorPitch` |
| Actual player skin via fake player/packet rendering (not an armour stand with a head) | implemented, **live-unverified** | `PacketCloneRenderer`: `ClientboundPlayerInfoUpdatePacket` (profile copies the real skin properties) + `ClientboundAddEntityPacket`; automatic mannequin fallback |
| Animation sync | **partial** (position, yaw, pitch, held item/armour) | arm-swing/walk animation packets are *not* mirrored; documented limitation |
| `/swap` once per match per player, survives rounds and disconnects, teleports to Q, clone stays correct, effect, ActionBar READY/USED, clear double-use feedback | implemented & unit-tested (rules) | `SwapManager`, `MatchSession.useSwap`, `UIManager.swapIndicator` |
| Centre decorative mace (ItemDisplay) flying to the chosen player with animation/particles/sounds | implemented | `MaceManager.animateTo` |
| Exactly 1 Mace + 1 Wind Charge per round | implemented | `GameManager.deliverItems` + `ItemFactory` (tagged items, purge before giving) |
| Only the selected assassin may attack | implemented | `MatchListener.onDamageByEntity` + `MatchSession.isActiveAssassin` |
| One attempt per round: success eliminates, miss/clone hit/timeout ends round, no duplication | implemented & unit-tested | `GameManager.resolveRound` guard, `MatchSession.consumeAttempt/resolveRoundWithoutHit`, `ItemFactory` purge + drop/pickup/craft guards |
| Explicit state machine WAITING→…→NEXT ROUND | implemented & unit-tested | `GameState`/`StateMachine`, transition table in [ARCHITECTURE.md](ARCHITECTURE.md) |
| Single winner | implemented & unit-tested (200 simulated matches) | `MatchSession.winner()` requires exactly one living player |
| Spectators cannot interfere | implemented | eliminated players → `GameMode.SPECTATOR` above the arena, all their damage cancelled, no mace, no clone |
| Commands `/maceroulette`, `join`, `leave`, `start`, `stop`, `reload`, `setlobby`, `setcenter`, `info`, `/swap` | implemented | `MaceRouletteCommand`, `SwapCommand`, `plugin.yml` |
| Permissions for admin | implemented | `maceroulette.admin` + `start/stop/reload/setup` children |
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
(aliases `/mr`, `/mace`) with `join`, `leave`, `swap`, `info`, `help`, `start`, `stop`, `reload`,
`setcenter`, `setlobby`, `setup`, `buildarena`, `resetarena`, `buildlobby`, `removelobby`, plus the
standalone `/swap`. Permissions: `maceroulette.play` and `maceroulette.swap` (default true),
`maceroulette.admin` (op) with children `maceroulette.admin.start|stop|reload|setup`.

## 7. Configuration

50 config keys (all read and validated by `ConfigModel`), 99 message keys. Full reference:
[CONFIGURATION.md](CONFIGURATION.md). Highlights: `match.*` (players, countdown, auto-start),
`arena.*` (world, centre, radius, shrink, min radius, spawn inset/band, floor thickness, rings,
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
dist/MaceRoulette-1.0.0.jar        the plugin
```

Install: copy the jar into `plugins/`, restart, then `/maceroulette setlobby`,
`/maceroulette setcenter`, `/maceroulette setup` (see [SETUP.md](SETUP.md)).

## 9. What was actually tested (and what was not)

**Executed and passing**

| Check | Command | Result |
|---|---|---|
| Compilation | `JAVA=… ./build.sh` | 46 classes compiled, 0 errors, 16 deprecation/unchecked warnings |
| Jar structure/linkage | `python3 tools/verify_jar.py dist/…jar dev.maceroulette.MaceRoulettePlugin` | `classes: 46, class file version: 65, size: 132096 bytes` → `jar verification: OK` |
| Unit/integration (headless) | `JAVA=… ./tools/run-tests.sh` | `passed: 147   failed: 0` (9 groups, 200 simulated matches) |
| Code ↔ resources consistency | `python3 tools/consistency_check.py` | 50/50 config keys read (the tool also lists the 11 section headers), 99/99 message keys, all permissions declared → `consistency check: OK` |

Details and the per-group breakdown: [TESTING.md](TESTING.md).

**Not executed (no Paper server in the build environment)**

* `onEnable`/`onDisable` on a real server, world block writes and restores against a real world.
* Packet clone rendering, real-skin transfer, and the mannequin fallback's visuals.
* Sounds, particles, titles, boss bar, sign text, spectator camera behaviour.
* Real 4–8 player matches, client disconnects mid-round, plugin disable mid-match.

Nothing in this report claims those workloads pass; they are written defensively (soft-failing
reflection, automatic renderer fallback, single cleanup path discovered by `/maceroulette info`) and
the manual smoke-test checklist in [TESTING.md §5](TESTING.md#5-what-is-not-covered-honest-list) can
validate them on a test server in a few minutes.

## 10. Known limitations

1. **Fake-player layer is unverified on a live server.** The NMS class names and packet constructor
   shapes used by `PacketCloneRenderer` match Paper 1.21.4 as resolved reflectively, but Paper
   updates can change records/constructors at any time. Every step is wrapped; if initialisation
   fails the plugin logs a warning and uses the mannequin renderer. `/maceroulette info` shows which
   renderer is active.
2. **Mannequin fallback is an armour stand with a player-head skin**, not a real player model. It
   exists only for servers where the packet path is unavailable; the primary implementation is the
   packet fake player.
3. **Animations are not mirrored.** Clones reproduce position, body yaw, pitch, held item, armour and
   the player's name, but arm swing, walking animation, crouching or eating animations are not
   replicated (that would require animation packets for every action). This is a visual-only gap.
4. **Clone hitboxes are armour stands.** In packet mode the visible clone is not a server entity, so
   an invisible armour stand is placed on it to make "hit a clone" detectable. That stand is
   invulnerable to game rules (all damage to it is cancelled) and is removed with the clone.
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
11. **Packet clones and the tab list.** The fake profile is announced with `listed = false`, so it
    should not appear in the tab list; this has not been visually confirmed on a live client.
12. **Scoreboard config key removed.** An earlier draft exposed `ui.scoreboard`; the feature was not
    implemented, so the key and its model field were deleted rather than advertising a no-op.
13. **`/reload` is not recommended.** The plugin cleans up in `onDisable`, so a full restart or
    `/reload confirm` is safe, but Bukkit reloads of any plugin are inherently risky.

## 11. Design decisions worth recording

* **Consolidated managers.** The specification listed `RoundManager`, `PlayerManager`,
  `CombatManager` and `InventoryManager`. They were folded into `GameManager`,
  `PlayerStateManager` + `MatchSession` + `EliminationManager`, `MatchListener` + `GameManager`,
  and `ItemFactory` + `PlayerStateManager` respectively, to avoid thin pass-through classes. The
  mapping is documented in [ARCHITECTURE.md](ARCHITECTURE.md#requested-class-names--actual-implementation).
* **Pure core.** All rules, geometry and configuration live in `core/` without a single Bukkit
  import, which is what makes 147 assertions runnable without a server.
* **Single resolution, single elimination path.** Duplicate damage events, timeouts racing hits and
  disconnects are the classic minigame bugs; they are structurally prevented rather than patched.
* **Honest degradation.** Clones, the renderer and every reflective API are optional: the game
  remains playable if the visual layer is unavailable.

## 12. Reproducing everything

```bash
cd /home/user/MINECRAFT
JAVA=/tmp/jdkpkg/jdk4py/java-runtime/bin/java ./build.sh
JAVA=/tmp/jdkpkg/jdk4py/java-runtime/bin/java ./tools/run-tests.sh
python3 tools/verify_jar.py dist/MaceRoulette-1.0.0.jar dev.maceroulette.MaceRoulettePlugin
python3 tools/consistency_check.py
```
