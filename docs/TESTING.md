# Testing

## Current manual-slot/NPC source work (local validation, 2026-12-13)

These results are for the current source edits in the active branch; they are not a CI or live-server result:

- Java 21 / ECJ build and JAR verification: **passed**, 90 classes packaged (class-file version 65); 12 compiler warnings, no errors.
- Headless tests: **447 passed, 0 failed**. Added coverage includes IDs 1–8, one-way slot-1 migration without generation, independent exact slot data, incomplete-slot overlap reservation, no-offset allocation policy, central-plaza-disabled waiting-pad mode, fixed compass index and no-overwrite placement choices, NPC input/skin validation, and exact NPC coordinates/orientation.
- `tools/consistency_check.py`, `node --check tools/live/multi_match.js`, `tools/verify_jar.py`, and `git diff --check`: **passed**.
- Source audit against the official SkinsRestorer **15.9.3** API tag (`989bf181e5326c42747adc52b004b87025b720c6`) confirmed that `MojangAPI#getSkin(String)` accepts a premium username or UUID and returns `MojangSkinDataResult#getSkinProperty()` with value/signature. It also exposed and fixed an incorrect version-discovery call: API 15 uses static `VersionProvider` methods, not `SkinsRestorer#getVersionProvider()`.
- Real Paper **1.21.4** and SkinRestorer NPC create/render/skin/interaction/removal/restart integration: **NOT RUN**. No server JAR or client is present locally, and Paper's server download host is outside this sandbox's network allowlist. The real packet renderer, actual skin retrieval, client rendering, and inventory event protections are therefore not claimed runtime-verified. No deployment occurred and existing `release/` artifacts were not rebuilt or changed.

The historical 1.3.2 CI results below are from an earlier source commit and do not validate these new manual-slot or NPC changes.

## Mace Roulette 1.3.2 validation status (2026-12-13)

**Validated:** GitHub Actions run [49110346122](https://github.com/supersuperconsolinosteffo-tech/MINECRAFT/actions/runs/49110346122), commit `1483399cf576621d33a6677d4d9edfb24232a9cd`, completed successfully with both `paper-plugin` and `paper-live` green.

- Java 21 / ECJ build and reproducibility checks: **passed**; versioned 1.3.2 JAR/ZIP candidate generated and checksummed.
- Headless suite: **364 passed, 0 failed**; resource/permission consistency and plugin JAR verification: **passed**.
- Clean install from the release ZIP on disposable **Paper 1.21.1 build 128**: **passed**. The test-only Paper probe remained excluded from the product JAR.
- Real-client suites: **passed** for all eight fresh-join compass deliveries, multi-match isolation/selector/capacity/cleanup recovery, real-smash/end-to-next-match behavior, and active-match shutdown/restart recovery. All eight participants' distinct marker inventories were restored after restart, including S05's five-item inventory that failed in the previous run.
- Optional Citizens artifact acquisition did not complete successfully (the best-effort step soft-failed), so the Citizens install/runtime test steps were skipped; **no Citizens compatibility claim is made**.

The previous 1.3.2 run [49103277209](https://github.com/supersuperconsolinosteffo-tech/MINECRAFT/actions/runs/49103277209) exposed that S05's inventory snapshot could be lost during shutdown/quit handling (`0/5`; the other seven clients passed). The fix persists each match's player snapshots before replacing inventories and keeps un-restored snapshots through quit/shutdown, with recovery on reconnect. The full rerun above passed the regression.

## 1.3.1 executed validation — 2026-12-13

GitHub Actions run [49102248008](https://github.com/supersuperconsolinosteffo-tech/MINECRAFT/actions/runs/49102248008), commit `a676ba1cff597ff421362c4365a30aa682b6c3ad`, completed successfully (both `paper-plugin` and `paper-live` jobs green).

- Java 21 / ECJ build: **passed**; 75 classes packaged; JAR descriptor verified as 1.3.1.
- Headless suite: **364 passed, 0 failed**.
- Resource/permission consistency and JAR verification: **passed**.
- Reproducible JAR and release ZIP checksums: **passed** in CI; the candidate artifact was uploaded. A fresh local build/package and checksum verification also passed. The release JAR is 229,413 bytes (SHA-256 `82c3be18f626d43416d713ee87d573b939a1e791ac3deb451a4ab2a3f9284f70`). The ZIP SHA-256 is recorded in the external `release/SHA256SUMS-1.3.1.txt` file; it is intentionally not embedded in the ZIP itself.
- Disposable real Paper: **Paper 1.21.1 build 128**, fetched from the official PaperMC Fill v3 API; the official SHA-256 was checked: `4dab63990686350dbf713f9044991f112cebadb64a44865cd79a5a750b820d91`.
- Clean install from the versioned release ZIP: **passed**. The disposable server booted standalone with no proxy or Citizens, generated its plugin configuration, followed the documented setup flow, and ran the protocol-client suites.
- Real-client multi-match acceptance: **passed**. This included lobby compass/sidebar and selectors, concurrent isolated matches, cross-match damage protection, per-match swap inventory, disconnect/reconnect routing, independent cleanup and reuse, Play Again allocation, eight-player capacity/ninth-player rejection, and the failed-cleanup/reset-barrier recovery probe (including the delayed stale-retry regression window).
- Real-smash/end-to-next-match regression: **passed**.
- Active-match shutdown, actual Paper restart, inventory recovery, game-item cleanup, and WAITING reallocation: **passed** with protocol clients.
- Optional Citizens: **not validated**. The best-effort Citizens artifact acquisition step did not succeed; the install/runtime tests were skipped, and the core-only Paper suites remained green. Citizens stays optional and no compatibility claim is made.

A later rerun of the 1.3.1 packaging commit failed the fresh-join compass assertion for one player under Paper's spawn spread (`Mrd` received no compass); the other jobs/suites did not complete in that run. This exposed that the lobby-only location guard could exclude players spawned just outside the plaza. Version 1.3.2 removes that location restriction for eligible nonparticipants and adds the regression to the pending full rerun.

Run logs and Paper metadata were uploaded to the successful 1.3.1 workflow run. The historical 1.3.0 release ZIP and its checksum file were not overwritten.

## Mace Roulette 1.3.0 release verification (2026-12-13)

- Java 21/ECJ build: **passed**, 75 classes packaged, plugin descriptor verified (`1.3.0`); 12 compile warnings, no errors.
- Headless test suite after current source edits: **364 passed, 0 failed**.
- `tools/consistency_check.py`: **passed** (54 config keys used / 66 declared, 113 message keys used / 114 declared, 4 permissions used / 8 declared).
- `git diff --check`: passed in the final source/documentation verification run.
- Live multi-match suite `tools/live/multi_match.js`: **not run**. No Paper server JAR/runtime is present in the workspace. The sandbox outbound allowlist does not include Paper's download host, and eight protocol clients require a live server. Therefore no live evidence is claimed for simultaneous match isolation, reset barrier, rejoin, selector/sidebar rendering, Citizens, clone audience, or lifecycle cleanup.

The multi-match suite is a reproducible test harness, not a record of a passing live test. Run only on a disposable Paper server. See `tools/live/README.md` for exact prerequisites and environment variables.

--- report

This document records **what was actually executed**, with the observed output, and what was not.

## Environment

| Component | What was used |
|---|---|
| Java runtime for the build | OpenJDK 21.0.8 (Temurin, `jdk4py`) — `JAVA=/tmp/jdkpkg/jdk4py/java-runtime/bin/java` |
| Java compiler | Eclipse Compiler for Java 3.37 (`libs/ecj.jar`) with `-source 21 -target 21` |
| API compile classpath | `libs/paper-api.jar` (Paper 1.21.4 API) + Adventure/Guava/annotations (compile time only) |
| Packaging | Python `zipfile` (`tools/package_jar.py`) |
| Unit test runner | plain `java` + hand-written assertions (`src/test/java/.../Tests.java`), no JUnit |
| **Live server** | **Paper 1.21.1-128** (Java 21.0.8), offline mode, RCON enabled, `plugins/MaceRoulette-1.2.1.jar` |
| Live clients | 4–8 real **protocol clients** (`mineflayer` 1.21.1) driven by RCON — not mocks: they join, receive packets, swing, take damage and are eliminated |
| Live test driver | Node scripts in `/tmp/bots` + a raw RCON client. 1.1.0 suites: `final.js`, `winrun.js`, `edge.js`, `ring.js`, `force.js`, `regress.js`, `maxforce.js`. 1.2.0 suites: `fix_wind.js`, `fix_combat.js`, `fix_match.js`, `preserve.js`, `fix_death.js`, `fix_skin.js`, plus `vanilla.js` (control) and `windrepro.js` (reproduction). 1.2.1 suites: `fix_polish.js` (clone crouch + swap item) and `fix_swap_lifecycle.js` (item lifecycle, disconnect, duplication) |
| Live diagnostics plugin | `/tmp/probe` (`dev.probe.Probe`, test-only, **not shipped**): logs raw damage/interact/launch events and injects a synthetic skin property via `/addskin` |

The plugin jar that was tested is the one shipped in `dist/MaceRoulette-1.2.1.jar`
(SHA-256 `a0486341fbe1277e4911498bb37043b5288bc02281376bc6551785b31678b44c`, 147,722 bytes).

**Reproducible build:** `tools/package_jar.py` writes every zip entry with a fixed timestamp, so
rebuilding the same sources produces the *identical* file and the published SHA-256 can be
verified. Two consecutive `./build.sh` runs produced the same hash; the packaged payload is
byte-identical to the jar that passed all live suites.

## 1. Build

```bash
JAVA=/tmp/jdkpkg/jdk4py/java-runtime/bin/java ./build.sh
```

```text
   compiled 53 classes
   jar verification: OK
```

The compiler emits deprecation/unchecked warnings only (`Damageable#getMaxHealth`, `Sign#setLine`,
`Nameable#setCustomName`, raw `EnumSet` use in the reflection helper, `Player#getFallDistance`).
`build.sh` fails on any `ERROR in` line, so a clean build is a hard gate. `build.sh` fails on any
`ERROR in` line, so a clean build is a hard gate.

## 2. Headless test suite

```bash
JAVA=/tmp/jdkpkg/jdk4py/java-runtime/bin/java ./tools/run-tests.sh
```

```text
 passed: 222   failed: 0
```

| Group | Assertions | What is checked |
|---|---|---|
| geometry / reflection | 17 | `Q = 2C − P`, mirror twice is identity, centre maps to itself, `mirrorYaw(0) = ±180`, `mirrorYaw(90) = −90`, range `(−180,180]`, involution, `inside()` on/inside/outside, `clampInside` bounds |
| circular spawn layout (4–8 players) | 40 | N spawns for N players, unique positions, `angle = 2π·i/N` exactly, **every spawn at exactly `r` on one circle**, `x = cx + r·cos(a)`, `z = cz + r·sin(a)`, mirrored clones stay on the same circle, spawns face the centre |
| clone crouch pose (visual only) | 8 | the flag byte is exactly `0x02` and nothing else, standing is `0x00`, crouching is `Pose.CROUCHING` (5) and standing `Pose.STANDING` (0), the two metadata entries always agree, the flag byte never leaks unrelated bits, nothing else about the clone changes, and **100 rapid toggles always produce the matching pose** |
| swing raycast (clone hit detection) | 9 | straight hit at the right distance, ray pointing away, ray past the side, ray above the head, target beyond reach, origin inside the box, diagonal approach, hitbox is 0.6 × 1.8 anchored at the clone's feet |
| circular arena generation | 10 | every floor block inside the circle, block count ≈ πr², 3 layers per column, central symmetry, shrink removes only `rNew < d ≤ rOld`, backwards shrink removes nothing, rim ring, managed volume, 5-block minimum arena |
| game state machine | 19 | every legal transition accepted, illegal ones rejected, duplicate transition ignored, per-state predicates, `forceReset` from every state, history |
| match session rules | 33 | join/full/duplicate/running handling, assassin reaches every living player over 200 draws, single attempt, elimination, double-elimination returns `ALREADY_GONE`, winner only with one living player, swap once per match incl. across rounds, no swap for eliminated players |
| configuration validation | 23 | shipped defaults produce **no warnings**, radius/shrink/spawn maths, junk values warn and fall back, clamping, unknown renderer fallback, material casing |
| messages | 9 | placeholder substitution, unknown placeholders untouched, missing values empty, catalogue size, prefix, colour parsing |
| swap keeps the reflection intact | 4 | after a swap the player is at the old clone position, the clone is at the old player position, midpoint is the centre, orientation stays mirrored |
| start policy (`start` vs `forcestart`) | 16 | forced start allowed down to 2 and up to the maximum, refused at 0 (`NO_PLAYERS`), 1 (`NEEDS_TWO`) and above the maximum (`TOO_MANY`), unforced start still honours `max(2, min-players)` across the whole 2–8 × 2–8 grid, `forced` never lowers the effective floor below 2 |
| full match simulation | 7 | 200 matches (4–8 players × 40 seeds): always exactly one winner, assassin always living, one elimination per attempt, radius never below the minimum, bounded round count |
| smash validation (`CombatRules`) | 27 | a `mace_smash` damage type with a real fall only is `VALID_SMASH`; the same hit without the damage type, without fall distance, from a non-assassin, outside `ATTACK`, on a clone, with a spent attempt, or during the shrink is refused with the documented verdict; a mace *not* used for the hit (sword, fist, projectile) never qualifies; magic/fall/void causes are never projectiles; `allow-foreign-damage` only ever softens `ENTITY_ATTACK` |

## 3. Jar verification

```bash
python3 tools/verify_jar.py dist/MaceRoulette-1.2.0.jar dev.maceroulette.MaceRoulettePlugin
```

```text
   classes: 53, class file version: 65, size: 147722 bytes
   plugin.yml name=MaceRoulette version=1.2.0 api-version='1.21' main=dev.maceroulette.MaceRoulettePlugin
   jar verification: OK
```

Checks `plugin.yml` completeness, that the main class exists and extends `JavaPlugin`, that every
class is Java 21 (major 65), that no `org/bukkit`, `net/minecraft`, `net/kyori` or `com/google`
classes were shaded in, that every `dev/maceroulette/*` reference resolves, and that
`config.yml` + `messages.yml` are present and parse.

## 4. Resource consistency

```bash
python3 tools/consistency_check.py
```

```text
config keys: 49 used / 60 declared
message keys: 106 used / 106 declared
permissions: 3 used / 8 declared
consistency check: OK
```

(`60 declared` includes 11 YAML section headers; the 49 real leaves are all read by `ConfigModel`.)
It runs **eight** checks: config keys read in code but missing from `config.yml`; stray top-level
config groups; message keys used in code but missing from `messages.yml`; keys in `messages.yml`
that `Messages.DEFAULTS` does not register (an admin could edit them with no effect); message keys
that are also section parents (never readable — the `bossbar` bug class); permissions used in code
but not declared in `plugin.yml`; `maceroulette.admin` children that are not declared; and
sub-commands missing from `plugin.yml`.

**The checks were themselves negative-tested** — a mutation harness rewrites a throw-away copy of
the resources and asserts the checker fails:

| Injected fault | Result |
|---|---|
| unmodified resources (control) | `consistency check: OK` |
| `match.max-players` renamed in `config.yml` | CAUGHT — `config keys read by ConfigModel but missing …` |
| stray top-level config group added | CAUGHT — `top level config keys outside the known groups` |
| `admin.force-started` renamed in `messages.yml` | CAUGHT — `message keys used in code but missing from messages.yml` |
| `admin.ghost: "x"` added to `messages.yml` | CAUGHT — `messages.yml` key not registered in `Messages.DEFAULTS` |
| `maceroulette.play` renamed in `plugin.yml` | CAUGHT — `permissions used in code but not declared` |
| `maceroulette.admin.ghost: true` child added | CAUGHT — `permission children of maceroulette.admin that are not declared` |
| `maceroulette` command key renamed | CAUGHT — `command /maceroulette is not declared in plugin.yml` |
| a real scalar key turned into a section (`admin.force-started.sub`) | CAUGHT — `message keys that are also section parents (never readable)` |

## 5. Live integration tests on Paper 1.21.1

Everything below was executed against a real Paper 1.21.1-128 server with the shipped jar, using
4–8 real protocol clients that join, move, look, swing and get eliminated. Reproduction:
`/tmp/bots/final.js`, `winrun.js`, `edge.js`, `ring.js` (Node + `mineflayer`, RCON on port 25575).

§5.1–§5.5 were run against the **1.1.0** jar and are kept as the record of that build. §5.6 is the
full re-run against the **1.2.0** jar, executed after the three fixes in §6.9–§6.11. §5.7 is the
full re-run against the **1.2.1** jar (the one shipped in `dist/` today), executed after the two
polish fixes in §6.13–§6.14.

### 5.1 Core gameplay loop — 23/23 PASS

| # | Check | Observed |
|---|---|---|
| 1 | four real clients join and a match starts | `MACE ROULETTE - 4 players` |
| 2 | participants teleported onto the arena floor | all at y = 101.0 |
| 3 | exactly one clone per player at `Q = 2C − P` | 4/4 clones, worst error 0.00 |
| 4 | the clone follows the player live (same entity, new mirror) | error 0.00 after a 12-block teleport |
| 5 | mirrored yaw (180° rotation) | error 0.000 rad |
| 6 | an assassin is drawn | `THE MACE HAS CHOSEN Dave!` |
| 7 | the assassin holds exactly one mace | 1 × `mace` |
| 8 | the assassin holds exactly one wind charge | 1 × `wind_charge` |
| 9 | a non-assassin cannot attack another player | `Only the chosen player may fight this round.` |
| 10 | `/swap` moves the player to their mirror position | `6.5,6.5 → −5.5,−5.5` |
| 11 | `/swap` refuses a second use | `You already used your swap this match.` |
| 12 | a mace hit on a real player eliminates them *(1.1.0 behaviour — since 1.2.0 only a genuine smash does, see §5.6)* | `Alice was eliminated by the Mace!` |
| 13 | the eliminated player becomes a spectator | `spectator` |
| 14 | the eliminated player loses all game items | inventory clean |
| 15 | **hitting a clone ends the round without an elimination** | `That was a mirror image - THE ATTACK FAILED`, victim still `survival` |
| 16 | players return to the lobby after `/mr stop` | all at y = 120 |
| 17 | every clone is removed on stop | 0 clones |
| 18 | no game items survive the match | inventory clean |
| 19 | arena blocks are restored to the original world | `execute if block 0 100 0 air` → block is air again |
| 20 | the generated lobby is left intact | lobby floor still present |
| 21 | a second match starts without a restart | `MACE ROULETTE - 4 players` |
| 22 | clones are recreated for the new match | 4 clones again |
| 23 | (implicit) no exceptions in the server log | clean |

### 5.2 A full match to victory — 13/13 PASS (6 clients)

| # | Check | Observed |
|---|---|---|
| 1 | six clients start a match | `MACE ROULETTE - 6 players` |
| 2 | six clones are mirrored | 6/6 |
| 3–7 | five consecutive rounds resolved by mace hits | `Alice` − `Bob`, `Erin` − `Carol`, `Erin` − `Frank`, `Dave` − `Erin`, `Alice` − `Dave` |
| 8 | exactly one winner is announced | `Alice WINS MACE ROULETTE!` |
| 9 | the winner is the last player standing | the other five are `spectator` |
| 10 | the winner is not a spectator | `survival` |
| 11 | everyone returns to the lobby when the match ends | all at y = 120 after the 8 s win screen |
| 12 | the clones are gone after the match | 0 clones |
| 13 | the world is playable again immediately | the winner can `/mr join` straight away |

### 5.3 Limits and edge cases — 8/8 PASS

| # | Check | Observed |
|---|---|---|
| 1 | a 3-player queue refuses to start | `At least 4 players are required to start (now: 3).` |
| 2 | a 4-player queue starts automatically once full | `MACE ROULETTE - 4 players` |
| 3 | **eight clients** start a match (documented maximum) | `MACE ROULETTE - 8 players` |
| 4 | all eight spawns sit on one circle | radius 13.00..13.00 (server-side positions) |
| 5 | spawn angles evenly spaced `2π·i/N` | max deviation 0.0000 rad |
| 6 | eight clones exist | 8/8 |
| 7 | a disconnect mid-match is handled | `State: ATTACK Alive: 7`, no exception |
| 8 | the world survives a mid-match disconnect | back to `State: WAITING` |

### 5.4 Extra probes

* **Boss bar**: captured from the real `boss_bar` packet of a connected client during a match. With
  the shipped text: `MACE ROULETTE - Round 0 - Alive 4 - Next round...`; with the text edited in
  `messages.yml` and `/mr reload`ed: `EDITED BAR r0 a4 pNext round...`. Placeholders `{round}`,
  `{alive}` and `{phase}` are substituted, and the bar follows the configured text.

* **Hitbox entities** (mid-round, via NBT): one per player, `Invulnerable: 0b`, `Health: 20.0f`,
  `Marker` absent (i.e. `false`), `BukkitValues {maceroulette:clone_hitbox: <uuid>}`, positioned
  exactly at the mirrored clone.
* **Server restart while idle**: lobby marker respected, no duplicate arena, `[arena] Restored …`
  messages balanced (`Build` 2127 blocks → `Restore` 2127 blocks).
* **`/maceroulette info`** mid-round: `State: ATTACK`, `Alive: 4`, `Round: 1`, `Clones: 4 (packets …,
  movement=MoveEntity(PosRot+Pos), equipment=true)`.
* **Centre mace `ItemDisplay`** sampled once per 700 ms through a whole round:
  `COUNTDOWN → none`, `ROUND_INTRO → 1 display`, `ASSASSIN_ANNOUNCE → 1 display`,
  `MACE_TRAVEL → 1 display`, `ATTACK → none`. That is the designed lifecycle: the decorative mace
  hovers over the centre until it flies into the chosen player's hands, so its absence during
  `ATTACK` is expected (and the earlier "item_display missing mid-round" note was this, not a bug).

### 5.5 `/maceroulette forcestart` — 13/13 PASS (re-run on the shipped 1.1.0 jar)

`force.js`: two clients queued, `match.min-players: 4`. Alice is op'ed only *after* the permission
probe so the ordering is honest (a non-op is refused, then the same command is retried as an admin).

| # | Check | Observed |
|---|---|---|
| 1 | a non-op cannot force a start | `You do not have permission to do that.` |
| 2 | plain `/maceroulette start` still honours the minimum with 2 queued | `At least 4 players are required to start (now: 2).` |
| 3 | `/maceroulette forcestart` starts a 2-player match below the minimum | `MACE ROULETTE - 2 players. One mace. One chance.` |
| 4 | the forced start is announced to everyone | `Forced start: 2 player(s) (the usual minimum is 4).` |
| 5 | the admin gets a confirmation with the count | `Match force-started with 2 player(s) (match.min-players is 4).` |
| 6 | the match really runs (not a stuck state) | `State: ASSASSIN_ANNOUNCE Alive: 2` |
| 7 | an assassin is drawn | `Bob` |
| 8 | the round is playable and the mace kills | `Alice was eliminated by the Mace!` |
| 9 | the forced match ends with a single winner | `Bob WINS MACE ROULETTE!` |
| 10 | 1 queued player is refused | `A match needs at least 2 players - there is nobody to eliminate otherwise.` |
| 11 | a refusal leaves the game usable (queue intact) | `State: WAITING`, `/mr leave` still finds the player queued |
| 12 | 0 queued players is refused | `Nobody is queued. Players must /maceroulette join first.` |
| 13 | a normal 5-player start is unaffected | `MACE ROULETTE - 5 players. One mace. One chance.` |

`maxforce.js`: nine clients try to join (`Queue: 8/8`, the ninth is refused), the auto-countdown is
running (`State: COUNTDOWN`), then `/mr fs` from the op'ed client starts **all 8** within 6.0 s
(`State: ASSASSIN_ANNOUNCE | Queue: 0/8 | Alive: 8`) — so a forced start also cuts a running
countdown short and can never exceed `match.max-players`.

`regress.js` (4 clients, full loop on the same jar): match start → clone at `Q = 2C − P` → assassin
drawn → exactly one mace + one wind charge → `/swap` works once → second `/swap` refused → hitting a
clone fails the round with no elimination → everyone back at lobby y = 120 → clones gone → arena
restored (`2127` blocks) → second match starts without a restart. **12/12 PASS.**

### 5.6 Re-run on the shipped 1.2.0 jar — 108/108 PASS across seven suites and **three server JVMs**

The fixes in §6.9–§6.12 were verified on the **same jar that ships in `dist/`**
(SHA-256 `a0486341…8b44c`), with `messages.yml` deleted first so the new default keys were
regenerated (`[messages] Loaded 106 custom message(s) of 106 known keys`).

`fix_combat.js` is run **once per server JVM** on purpose: during this round of testing the same jar
scored 14/14 on one server start and 11/14 on the next, which exposed an event-priority bug (§6.12).
Running the suite in three separate JVM sessions is what proves that bug is gone.

| Suite | JVM | Clients | Checks | What it proves |
|---|---|---|---|---|
| `fix_combat.js` | #1, #2, #3 | 4 | **14/14 · 14/14 · 14/14** | Only a genuine smash eliminates (§6.10): a flat mace hit is refused with feedback and cancels the vanilla damage; a 0.77-block fall is not a smash; a real falling smash eliminates and the target becomes a spectator; a second attack in the same round cannot eliminate again; a sword cannot eliminate; a non-assassin cannot eliminate; environmental damage cannot kill or eliminate; a mirror hit fails the round and eliminates nobody — including when the hit is a *falling* smash |
| `fix_wind.js` | #1 | 4 | **13/13** | The wind charge bug (§6.9) is fixed end-to-end: the block click reaches the server as `RIGHT_CLICK_BLOCK` with `useItem=DEFAULT useBlock=ALLOW cancelled=false`; the follow-up `use_item` that a vanilla client sends after a block click throws the charge (`new launches=1`); chat confirms it; knockback is real (`peak y=107.07 from 101.00`); the item is consumed; no leftover projectile; a second use creates nothing; the mace stays; a non-assassin has no wind charge |
| `fix_match.js` | #1 | 4 | **13/13** | Two consecutive matches played to a winner using smashes only (3 rounds each, winners Carol then Dave), every other player spectating, everyone back at lobby y = 120, clones gone, 6 rounds total, no exceptions or `SEVERE` entries |
| `preserve.js` | #2 | 4 | **19/19** | No collateral regression: `/mr setup` builds lobby + arena (2127 blocks, radius 15); clones mirror while players move (error 0.00); boss-bar packets still arrive; the decorative `item_display` mace exists during flight and is gone after delivery; `/swap` works once, lands the player on the mirror spot, keeps the mirror and refuses a second use; the arena shrinks 15 → 14; `/mr stop` restores 2127 blocks and leaves no clone or display behind; players return to the lobby; `/mr fs` still starts a 2-player match; no exceptions |
| `fix_death.js` | #2 | 4 | **7/7** | Death vectors cannot end a round: a player standing on the ring being shrunk survives (y 101 → 101, not eliminated); a 45-block fall cannot kill or eliminate; `/kill` cannot eliminate; a real smash afterwards still eliminates |
| `fix_blast.js` | #3 | 4 | **7/7** | A mace smash is an explosion, so the suite parks a bystander 1.2 blocks from the target: the target is eliminated, the bystander stays in survival with full health, and exactly one elimination is announced (2 broadcasts × 4 clients) |
| `fix_skin.js` | #3 | 4 | **7/7** | The skin path (§6.11): with a synthetic `textures` property injected into a player's profile, the plugin reports `skin for Alice: custom (1 profile property, textures=yes)`; players without one are reported as `default` (not an error); the clone is announced under its own UUID (`real=10920508…` vs `clone=f31b…`); 4 player-info entries carry the property; a skinless player's entry carries none; the clone is still at `Q = 2C − P` |

Total: **108 live checks, 0 failures**, spread over **three fresh server processes** (so three
different JVM method orders) against `dist/MaceRoulette-1.2.0.jar`. The only exceptions in
`logs/latest.log` are the sandbox's own `api.minecraftservices.com` handshake failures (no internet
in the test environment); there is no `[MaceRoulette]` `WARN`, `ERROR` or exception line in the run.

> An earlier run of the same six suites in a **single** server process totalled 73 checks, all
> passing. It is retained as history but it is *not* the evidence for the priority fix: that run
> happened before the fix and would not have caught it. `fix_combat.js` repeated in three separate
> JVMs is the evidence.

**What is protocol-client evidence and what is not.** All of §5.1–§5.6 is driven by `mineflayer`
clients over the real network protocol against the real server: packets, positions, inventories,
damage events, chat and state transitions are genuine server behaviour, not mocks or unit stubs.
They are still **not** a human sitting at a keyboard: nobody looked at the screen, so skin rendering,
the flight animation, particles and title styling remain unverified (§7).

**How the wind-charge evidence was obtained (why it is trustworthy).** A control run
(`tools/live/vanilla.js`) on the same server, with the plugin's listener disabled, showed that a
`USE_ITEM_ON` block click launches **0** wind charges and the follow-up plain `USE_ITEM` launches
**1** — i.e. the throw is vanilla's own fallback path. The failing build cancelled the interaction,
Paper answered `InteractionResult.FAIL`, and that suppressed the fallback, so the charge never left
the hand. The fixed build leaves the assassin's interaction alone, and the same script now records
`new launches=1`. This was measured, not assumed.

**How the smash evidence was obtained.** Nothing the client says is trusted; the rule uses only
state the server computed itself: the attacker's identity, the phase and attempt flags, the held
item, the damage cause, elytra state, the attacker's server-tracked **fall distance**, and — when the
running server provides it — the damage-type key `minecraft:mace_smash`. Damage *magnitude* is never
consulted (it depends on enchantments and fall height, and a client could not be trusted with it
anyway).

On the target runtime (Paper 1.21.1) there is no separate smash damage type: a normal hit and a
smash both arrive as `minecraft:player_attack`, so the decisive evidence is the same one vanilla
itself uses in `MaceItem.canSmashAttack` — `fallDistance > 1.5 && !isFallFlying()`. Fall distance is
integrated by the server from movement packets and cannot be set by the client; a genuine smash
always lands while it is still non-zero. On 1.21.2+ builds that do tag the hit with
`minecraft:mace_smash`, the tag is accepted as conclusive *in addition*, which makes the rule
stricter, never looser — a flat hit without the tag is still refused even if it deals maximum damage.
The refusal path cancels the vanilla damage, so a refused hit deals no health damage either.

### 5.7 Re-run on the shipped 1.2.1 jar — 116/116 PASS across nine suites

1.2.1 is the polish release: clones mirror crouching, and `/swap` became a real item. Both were
verified end-to-end on the **shipped jar** with fresh `messages.yml`/`config.yml` (regenerated on
first start, `[messages] Loaded 109 custom message(s) of 109 known keys`), plus a full re-run of every
1.2.0 suite so the polish could not have regressed anything.

| Suite | Clients | Checks | What it proves |
|---|---|---|---|
| `fix_polish.js` | 4 | **27/27** | **Crouch.** A second client watches the clone's own entity metadata: standing is `flags=0 pose=0`, crouching is `flags=2 pose=5`, standing back up returns to `0/0`. Ten toggles 120 ms apart all matched (10/10), the clone ended crouched after an odd number of toggles, the crouching clone is still mirrored (`Q = 2C − P`, error 0.00), and only the crouching player's clone crouched (3 others checked, 0 wrong). **Swap item.** Every living player carries exactly one `CLONE SWAP` (`echo_shard`, bold light-purple name, lore with "Right-click…", hotbar slot 8 = index 44). Selecting slot 8 and right-clicking moved the player from `13.5,0.5` exactly to the mirror `−12.5,0.5`, chat confirmed `SWAP!`, the item was consumed (0 left), a second right-click did nothing (moved 0.00), and `/swap` afterwards answered `You already used your swap this match.` with no movement — one shared one-use rule, not two systems. Dropping the item is refused (`You cannot drop the swap - it belongs to the match.`) and it stays in the inventory. **Regressions.** A real smash still eliminated the target, the eliminated player lost the item and became a spectator, the next round started, clones that were crouching across the round change still crouched in round 2 and stood back up cleanly, no item survived the match, everyone returned to the lobby at y = 120 |
| `fix_swap_lifecycle.js` | 4 | **9/9** | **Lifecycle.** One item per living player at match start; left-clicking with the item selected does not swap (moved 0.00, item kept); right-clicking a *different* hotbar slot does nothing; a mid-round disconnect is survived (3 clients still connected); the rejoined player gets no item outside the match (0) and the counts stay `Alice:0 Bob:1 Carol:1 Dave:1`, so a disconnect cannot duplicate it; an out-of-match player cannot swap; after `/mr stop` no item survives (0) and the lobby items are only the 4 join compasses |
| `fix_wind.js` | 4 | **13/13** | unchanged from 1.2.0 — the wind charge still throws through the block-click fallback |
| `fix_combat.js` | 4 | **14/14** (repeated in **JVM2** and **JVM3**: 14/14 each) | unchanged — flat hits, sub-1.5-block falls, swords, non-assassins and environment never eliminate; a genuine smash does |
| `fix_match.js` | 4 | **13/13** | unchanged — two consecutive matches won with smashes only, everyone else spectating, lobby return |
| `preserve.js` | 4 | **19/19** | unchanged — `/mr setup` (2127 blocks), live mirroring (0.00), boss bar packets, flight `item_display`, swap, shrink 15→14, restore, `/mr fs` |
| `fix_death.js` | 4 | **7/7** | unchanged — ring shrink, 45-block fall and `/kill` cannot end a round |
| `fix_skin.js` | 4 | **7/7** | unchanged — the `textures` property still reaches the clone profile |
| `fix_blast.js` | 4 | **7/7** | unchanged — a bystander next to a smashed target is not eliminated |

Total: **116 live checks, 0 failures**, on `dist/MaceRoulette-1.2.1.jar`. `fix_combat.js` was run in
**three separate server JVMs** and `fix_polish.js` in two (the event-ordering lesson from 1.2.0), so the
battery executed **171 checks in total** with no failure. The shipped jar's `plugin.yml` reports
`1.2.1` and `Starting Mace Roulette 1.2.1` appears in the log. `grep` of the whole server
console found **zero** `[MaceRoulette]` `WARN`/`SEVERE`/exception lines and **zero** occurrences of
`Crouch mirroring disabled` (the 1.2.0 probe build printed it twice, see §6.13).

**Test-methodology finding: `mineflayer`'s `lookAt(point, true)` never reaches the server.** While
chasing the failures above, half of the "mirror hit" runs failed with the client aimed *backwards*.
`bot.lookAt(point, force)` with `force = true` updates the local yaw/pitch **and** marks them as
already sent, so the physics tick that transmits rotations sees no change and sends nothing: the
client turns, the server keeps the old rotation, and a server-side ray-cast is evaluated against a
direction the client never had. The shared `lookAt(bot, point)` helper in `tools/live/lib.js` now uses
the normal (transmitted) path. The same class of problem made timed "fall onto the victim and swing"
steps fragile once the rotation took real time: `lib.js` gained `smash()`, which drops the attacker and
swings several times during the fall. A shallow swing is a harmless flat hit that does not spend the
round's single attempt, so the swing that lands deep enough is the one that resolves the round. Both
lessons are recorded in [`tools/live/README.md`](../tools/live/README.md).

**A second, older bug surfaced while chasing a flaky check.** `fix_combat.js` failed its
"hitting a mirror image" check in roughly one run out of four. The diagnostic added to that check
(`[diag] owner=… candidates=…`) showed the client holding the clone **58 blocks away** from the real
mirror, so the bot was swinging at empty air. The cause was not combat: on 1.21.x a fake player can
only be moved with *relative* move packets, and `PacketCloneRenderer` advanced its "last sent"
position only on spawn — so every packet carried the total offset since the spawn, the client added
each delta on top of the previous one, and the rendered clone accelerated away from the mirror as
soon as its owner moved (measured with `tools/live/diag_mirror.js`: **21.20 blocks of error after a
4-block walk**, 0.00 after the fix). Server-side mirroring, clone hit detection and swapping never
used the rendered position, which is why the game itself behaved correctly. The reference position
now advances with every packet, and `fix_polish.js` gained a walking regression check
(`a clone keeps mirroring while its player walks`, error 0.00).

**What the crouch evidence is, and what it is not.** The clones are fake entities; a vanilla client
renders their crouch from exactly two synched-entity-data entries — shared flags bit `0x02` and
`Pose.CROUCHING`. The suite hooks the raw `entity_metadata` packet of a *second* connected client and
asserts on those two values for that clone's entity id (`>= 2,000,000`), which is the same data the
renderer consumes, so "the client receives the crouch" is measured rather than assumed. What is still
**not** proven is the pixels: nobody sat at a keyboard and looked at the clone, so the visual result
(slightly shorter hitbox-independent model, head lowered) is inferred from the protocol, not observed
(§7).

**How the "no second swap system" claim was tested.** `/swap` and the item both call the single
`SwapManager.requestSwap(player)` entry point, which owns the per-match `usedSwap` flag and the item
removal. The suite proves it behaviourally: after the item is consumed, `/swap` is refused with the
*same* message the second item click would get, and the swap count for that player never exceeds one.

### 5.8c 1.2.5 — clone fallback skins (the premium/SP mismatch)

**Symptom.** From an SP/TLauncher client, the premium player `Itz_RealAle` rendered as one default
skin while their clone rendered as a *different* default skin; the same scene looked correct from
the premium client. `Ale03kendalfan` (SP) matched their own clone and was never the problem.

**Root cause, read out of the decompiled client.** With no `textures` property a client calls
`net.minecraft.client.resources.DefaultPlayerSkin#getDefaultSkin(UUID)`:

```java
private static boolean isSlimSkin(UUID playerUUID) { return (playerUUID.hashCode() & 1) == 1; }
```

so the fallback is **alex when the UUID hash is odd, steve when it is even** - chosen entirely
client-side. Clones were announced under `UUID.randomUUID()`, whose parity is independent of the
owner's, so about half of all clones fell back to the opposite default.

**Fixed** by `cloneProfileId(owner)`: the clone's UUID stays random, unique and distinct from the
owner's, but one bit is flipped so its `hashCode()` parity matches. Verified by 2000 randomised
draws in the headless suite and by three mutations (restoring `randomUUID()` fails 3 checks).

| Test | Where | Checks |
|---|---|---|
| parity rule, v4 shape, uniqueness, fallback consequence | headless | +11 (324 total) |
| `fix_skin_fallback.js` | live | 13/13 |
| regression battery (15 suites) | live | 264/264 - see the note below |

**Battery note.** Two suites are load-sensitive and can fail on a shared machine without being
regressions; both were proven so by re-running them standalone (the failing assertion and the server
log are quoted in each case):

* `fix_head_swing` - under load a bot's connection times out mid-test, the server eliminates the
  departed player, and "nobody is hurt by mirrored swings" sees `alive 4->3` while every health is
  still 20/20/20/20. The log shows `Carol lost connection` at the same second. 26/26 standalone.
* `preserve` - `/swap` from outside the shrinking ring teleports the subject out of the arena and
  the arena eliminates them, so the later swap/mirror/refusal checks have no valid subject. Passing
  since the suite waits for `WAITING` and picks its subject by aliveness; still order-sensitive if a
  previous round has not finished cleaning up.

**What is still not proven: the pixels.** Parity guarantees the owner and the clone *fall back to the
same default*; it cannot give the clone a real skin. If the clone receives no signed `textures`
property, both entities show a neutral default - matching, but not the owner's skin. `/mr skindiag`
prints which case is in force per clone. Only a human on a real client can confirm the rendered
result, and both client types must be checked.

### 5.8d 1.2.5 — clone skin layers (the "missing details" report)

**Symptom.** Base skin matched, but the clone lacked the owner's hat, jacket, sleeves and trouser
trim. Two similar figures, one flat, one detailed; the real player was the detailed one.

**Root cause.** `DATA_PLAYER_MODE_CUSTOMISATION` (accessor 17, `EntityDataAccessor<Byte>`) enables a
player model's outer layers. A real entity has it from birth; a packet-only clone does not exist on
the server, so it was never sent and clients used the new-entity default `0` - every layer hidden.
The base skin comes from the profile, so it still rendered.

**The type matters more than the value.** The field is a `Byte`. Sending an `Integer` makes
`ClientboundSetEntityDataPacket` fail to encode and **drops every client in the round** - observed,
not theorised. The accessor is therefore resolved by name and its serializer compared by identity to
`EntityDataSerializers.BYTE` before use; if that fails, the feature disables itself.

| Test | Where | Result |
|---|---|---|
| mask bits, byte round-trip, superset of vanilla 126 | headless | +10 (334 total) |
| mutation: mask := 0x00 | headless | 8 failures (caught) |
| `fix_queue_counts.js` | live | 9/9 |
| `fix_skin_layers.js` | live | 14/14 |
| pre-fix control (same probe, old jar) | live | clone byte `NOT SENT` - the suite would fail |
| full battery (16 suites) | live | 277 passed / 1 failed |

The single battery failure was `fix_death` (`landed y=null`), which passes 7/7 standalone; it is the
same load-sensitivity described above, not related to skins.

**What is still not proven: the pixels.** A decoded `127` on the wire means the client *was told* to
draw every outer layer. It does not prove the client drew them. That requires a human on a real
client, from both client types.

### 5.8b 1.2.4 root-cause pass — 249/249 across fourteen suites, one server, no restart

`1.2.4` is the root-cause pass on the three reported issues. Everything below ran as **one ordered
battery** (`fix_rootcause` first, then the thirteen suites) against `dist/MaceRoulette-1.2.5.jar`
(SHA-256 `ea9dfd07…37b6`) on Paper 1.21.1-128 with JDK 21.0.13, **without restarting the server** —
which is what exposed the last bug.

| Suite | Checks |
|---|---|
| `fix_rootcause.js` | **35/35** |
| `fix_skin.js` | **12/12** |
| `fix_head_swing.js` | 26/26 |
| `fix_counts.js` | 20/20 |
| `preserve.js` | 19/19 |
| `fix_polish.js` | 27/27 |
| `fix_combat.js` | 14/14 |
| `fix_freeze.js` | 24/24 |
| `fix_wind.js` | 13/13 |
| `fix_blast.js` | 7/7 |
| `fix_death.js` | 7/7 |
| `fix_match.js` | 13/13 |
| `fix_swap_lifecycle.js` | 9/9 |
| `fix_spawn_ring.js` | 23/23 |
| **Total** | **249 / 249** |

Headless suite: **313 / 313**. `tools/consistency_check.py`: OK.

**Two bugs were found by this pass, and only one of them was in the plugin.**

1. **The plugin's skin cache outlived the skin it described.** `PlayerSkinResolver` cached a resolved
   skin for 30 s, and `CloneManager` stopped retrying after 6 attempts (≈2 s). A skin changed after
   the clone was announced was therefore invisible for the rest of the round. The cache is now keyed
   on the content it was derived from — both profiles **plus** the skin plugin's stored value — and
   lasts 1 s; the re-check runs for the life of the clone and sends nothing unless the fingerprint
   changed.
2. **The test harness was polluting the server profiles.** `fix_skin.js` failed whenever it ran twice
   against the same server, and the log showed why: the profile held
   `[Property[name=textures, …], Property[name=textures, …]]`. authlib's `PropertyMap.put` *appends*
   instead of replacing, so the diagnostic plugin's `/addskin` added a second texture each run and the
   clone (correctly) wore the first, oldest one while the test compared against the newest. A real
   Mojang profile never carries two, so this was purely a harness defect. The probe now clears the
   existing entries first; `fix_skin.js` then passed three consecutive runs *and* the ordered battery.

**Mutation checks (the tests were proven to catch the bugs, not merely to pass).**

| Mutation | Result |
|---|---|
| Cache back to 30 s and the content fingerprint ignored (the pre-1.2.4 behaviour) | `fix_rootcause.js` **33/35** — the two new checks fail with `the clone kept the old skin` |
| Skin plugin lookup disabled (`out.addAll(fromPluginApi(...))` skipped) | 3 skin checks fail (`no textures property announced`, `default fallback`, `no payload`) |
| Slot shuffling disabled | formation checks fail (`the players do not keep the same arrangement every round`) |

Each mutant was built, deployed to the running server, tested, and the source restored afterwards;
the shipped jar's SHA-256 was re-verified against the deployed copy.

**Queue capacity and randomised formation needed no code change in this pass.** `fix_rootcause.js`
proves both: every counter reads `n/8` on chat, action bar and boss bar, the countdown starts at 4,
a join during the countdown updates the counter without restarting it, the ninth player is refused,
dropping below 4 cancels and later restarts the countdown, and every round gets a new shuffle plus a
new angular offset (`178.5°|322.7°|82.1°|281.9°` in one run) with clones mirrored and the ring frozen
before the assassin is chosen.

### 5.8 Re-run on the shipped 1.2.3 jar — 214/214 PASS across thirteen suites

1.2.3 carries the 1.2.2 bug-fix release (clone head, clone arm swing, clone skin, spawn ring, count
UI, plus the round-start formation and freeze) and the two follow-ups the owner still saw in game:
the `messages.yml` migration that finally reaches an already-installed config, and one `textures`
property per clone. Every suite below ran against `dist/MaceRoulette-1.2.5.jar` on the same Paper
1.21.1-128 server; `fix_combat.js` was repeated in
three separate server JVMs (the handler-ordering lesson of §6.12).

| Suite | Clients | Checks | What it proves |
|---|---|---|---|
| `fix_head_swing.js` | 4 | **26/26** | **Head.** Turning the owner turns the clone's *head* on the wire (`entity_head_rotation` for the clone id, head yaw 0.0–0.7° from the mirror): left, right, up (Δpitch 0.0°), down (Δpitch 0.0°), during the freeze, while walking, while crouching, and through eight alternating rotations (final Δyaw 0.7°, Δpitch 0.3°, worst transient 1.5°). A still owner sends **0** head packets in 1.4 s, and six rapid turns stay below one packet per tick. **Swing.** Five swings → five `animation` packets on the clone; ten swings 60 ms apart → ten; while moving → four; while crouching → three. The swings change nothing: four players alive, all at 20 health, state still `ATTACK`, and a real smash afterwards still eliminates. Zero clone packet errors in the log |
| `fix_freeze.js` | 4 | **24/24** | **Freeze.** During `ROUND_INTRO`/`ASSASSIN_ANNOUNCE`/`MACE_TRAVEL` a frozen player moves **0.00** blocks when walking, sprinting or jumping, a wind-charge burst cannot shift them, and the formation is untouched (4/4 distinct, radius 13.00..13.00). **Release.** The round reaches `ATTACK` only after the items exist, exactly one player holds exactly one mace and one wind charge, and within 700 ms every player moves 3.21–3.44 blocks — with the states sampled during that burst being `ATTACK` only. **Transitions.** The round resolves with a real smash and nobody stays frozen during `ROUND_RESOLVING`; the next round re-freezes the survivors (0.00); a disconnect during the freeze removes the player (`alive=2`), leaves nobody frozen (3.44) and removes their clone; and the attack **timeout** ends the round on its own (`was ATTACK, now ROUND_RESOLVING`) without leaving anybody frozen |
| `fix_spawn_ring.js` | 4/6/8 | **23/23** | **The 2N ring.** With 4, 6 and 8 players: 8/12/16 distinct slots, every player on the ring (radius 13.00), every clone exactly opposite its owner, the closest player↔clone pair 5.07 blocks apart at N = 8, no player standing on another player's clone, the centre and the reflection formula unchanged, and the formation recomputed by the server every round |
| `fix_counts.js` | 8 + 1 | **20/20** | **The count UI.** Joining one player at a time from 1 to 8: the chat line, the **action bar** (`action_bar` packet, decoded from its NBT component) and the **boss bar** (`MACE ROULETTE - Round 0 - Alive 0 - Waiting for players (n/8)`) all show `n/8`. The 8-player countdown starts and its boss bar reads `Starting in …s`; a ninth player is refused with `queue is full` and the queue stays at 8/8; leaving during the countdown cancels it and the bar updates; the in-match bar shows the round and the living count; after the match the bar is back to the waiting text; and **no UI ever contained the 4-player minimum**. The suite also covers the *upgrade* path that caused the report: it starts from the shipped configuration, then writes a 1.2.1-shaped `messages.yml` (capacity placeholders still `{min}`), reloads and asserts the migration log lines, `{max}` in the file, `messages-version: 1`, the `.v0.bak` backup and that a late joiner's chat line and action bar both read `n/8`; the shipped file is restored afterwards |
| `preserve.js` | 4 | **19/19** | unchanged 1.2.0 behaviour: `/mr setup` (2127 blocks), live mirroring (0.00), boss bar packets, the decorative `item_display` during the selection (sampled continuously), its removal at delivery, the swap (player → mirror, clone stays mirrored, second use refused), shrink 15 → 14 on the attack timeout, full restore, `/mr fs` with 2 players, clean log |
| `fix_polish.js` | 4 | **27/27** | unchanged 1.2.1 behaviour: crouch metadata (`flags=2 pose=5`), ten toggles, the swap item lifecycle, mirror consistency, regressions |
| `fix_combat.js` | 4 | **14/14** | unchanged: flat hits, short falls, swords, non-assassins and the environment never eliminate; a genuine smash does |
| `fix_match.js` | 4 | **13/13** | unchanged: two consecutive matches won with smashes only, spectators, lobby return |
| `fix_wind.js` | 4 | **13/13** | unchanged: the wind charge still throws and self-boosts, the mace stays in hand |
| `fix_swap_lifecycle.js` | 4 | **9/9** | unchanged: one item per living player, no duplication on disconnect, no item outside the match |
| `fix_death.js` | 4 | **7/7** | unchanged: shrinking ring, a 45-block fall and `/kill` cannot end a round |
| `fix_skin.js` | 4 | **12/12** | **Skin, at packet level.** Two *different* synthetic signed textures (slim and classic) are put into the server profiles of Alice and Bob, and Carol/Dave are left without one: the plugin must report `custom (1 profile property, textures=yes, value=… chars, signed=true)` for the first two and `default` for the others. Every clone is announced under the owner's **name** but with a **different UUID**; the payload on the clone is byte-for-byte the value that was injected, it decodes to a Mojang textures blob whose URL and model differ per player and match what was sent, there is **exactly one** `textures` property (a duplicate would make the rendered skin depend on iteration order), and each clone is spawned with its **profile UUID after that profile was announced** (`info@n` precedes `spawn@n`). The skin survives the elimination/round transition unchanged, and mirroring is unaffected. **What is not proven here:** the pixels — see §7 |
| `fix_blast.js` | 4 | **7/7** | unchanged: a bystander next to a smashed target is not eliminated |

Total: **214 live checks, 0 failures**. The full thirteen-suite run above was made on the 1.2.2
build of this exact code; 1.2.3 changes nothing but the version string (`plugin.yml`, `pom.xml`,
`build.sh`), and on the shipped 1.2.3 jar the battery was re-started and `fix_counts.js` (20/20,
including the `messages.yml` upgrade path) plus `preserve.js` (19/19) and `fix_polish.js` (27/27)
were re-run green before the owner asked to stop the repetition. The exact SHA-256 of the shipped
build is in [`FINAL_REPORT.md`](FINAL_REPORT.md) §8.
The headless suite reports **260/260** and `tools/consistency_check.py` answers `OK`
(109/109 message keys, 50/50 config keys used).

**The second pass on the two reported issues (same jar, same run).** The count problem was reproduced
from the *installed state* rather than from the code: with the shipped 1.2.1 `messages.yml` on disk
(placeholders `{min}`), the fixed jar still printed `chat 1/8 | action bar 1/4 | boss bar 1/4`. The
file is the source of truth for those strings and `writeMissingKeys` only ever added *absent* keys,
so an upgraded install kept the old wording forever. `Messages` now carries a `messages-version`
marker and migrates the raw text line by line **before** parsing (a YAML round-trip would have
rewritten the whole file and dropped every comment, which the suite also checks by comparing the
preserved comments); the old file is kept as `messages.yml.v0.bak`, and `consistency_check.py` now
fails the build if `queue.waiting`/`bossbar.waiting` mention `{min}`, if `join.success` stops using
`{max}`, or if the marker is missing.

The skin problem was re-investigated from the packet chain instead of re-applying the previous fix.
The chain is intact and now measured end to end: clone profile UUID ≠ owner UUID, the owner's
`textures` value is copied verbatim into that profile, the profile is announced in a
`player_info_update(ADD_PLAYER)` **before** the clone's `spawn_entity`, and that spawn packet carries
the same UUID (client-side capture asserts the ordering). The one thing this sandbox cannot do is
show the pixels: it is an offline-mode server with no Mojang session, so *neither the clone nor the
real players* have a server-side skin — the client is the only source. To make that visible instead
of silent, the plugin now logs a startup line when it detects offline mode. A real-client visual
check therefore remains the one unverified item (§7).

**A round that never ended — found by this battery, cause not found, backstop added.** In the first
full run of the battery one round stayed in `ATTACK` for 71 s: the mace was delivered at 17:32:59 and
the next line in the log was `The match was cancelled.` at 17:34:10, with no elimination and no
timeout, so `preserve.js` correctly reported `the arena still shrinks by one block per round — 15 -> 15`
(the shrink only happens after a resolved round). It could not be reproduced: six further rounds that
replayed the exact conditions of that round (the same `/swap` 3 s after the delivery, and the same
mid-freeze `/tp` of all four players) all ended at 29.6 s, and the same round resolved normally in
every later battery. No exception, warning or state-machine rejection was logged, so the scheduled
`attackTask` was lost without a trace. Because a round must never be able to hang, `GameManager` now
keeps a **wall-clock deadline for the attack phase** next to the scheduled task, and the 10-tick safety
task (which already re-derives the freeze from the state machine) resolves the round as a timeout when
the deadline has passed, logging
`The attack timer did not fire for round N; the safety tick resolved the round as a timeout.`
Both paths call the same `resolveRound(TIMEOUT, …)`, which is idempotent, so they cannot double-resolve.
The warning never appeared in any later run, i.e. the scheduled task is still what normally ends the
round.

**Four test defects this battery exposed (all fixed in the suites, none in the game).**

1. `fix_head_swing.js` counted **10** animate packets for 5 swings. The suite attaches a packet
   listener to *one* client, but a later match can pick a different viewer (the assassin is random);
   the old client stays connected, so both listeners saw every broadcast and each packet was counted
   twice. The listener is now detached when the viewer changes and the counters are reset (5/5, 10/10).
2. `fix_freeze.js` sampled the assassin's inventory in the same millisecond as the state change and
   once reported four players holding only their swap item while the round was already in `ATTACK`.
   The check now polls for up to 3 s for the grant to reach the client (it is sent in the same tick).
3. The same suite rejoined only *Carol* before its timeout section, although the disconnect test quits
   a random survivor; with three players no match can start, and two later checks passed *trivially*
   on `WAITING`. It now rejoins whoever is missing, and the timeout check requires that the round was
   actually in `ATTACK` before it ended.
4. `preserve.js` sampled the decorative display once, after the "chosen" chat line — but the display
   only lives for the ~4 s between the round intro and the delivery, which this suite reaches late.
   It is now sampled continuously from the match start.
5. `fix_head_swing.js` asserted "nobody was hurt" with a hard-coded `alive == 4`, which is wrong in a
   round that legitimately continues with three players after an elimination. It now compares the
   living count before and after the swings (`alive=4->4`).

## 6. Bugs found by live testing (and fixed)

These were all discovered **only** because the plugin was run on a real server. They are recorded
here because they are the evidence the live pass was worth it.

1. **Clone hitboxes were spawned as `Marker` armour stands** (`Marker: 1b`), which have no hitbox at
   all, so "hit a clone" could never be detected. `CloneManager` now forces `setSmall(false)` /
   `setMarker(false)` last and re-checks the flags after spawning.
2. **Armour stands are immune to survival melee.** `/damage … minecraft:player_attack by <player>`
   answers *"Target is invulnerable to the given damage type"* and a real client swing produces no
   `EntityDamageByEntityEvent` at all (a control mob next to the same stand loses health, so this is
   the stand, not the client). Relying on damage events alone would have made clone hits impossible
   for real players. **Fix:** clone hits are now resolved from the arm-swing packet by ray-casting
   the authoritative clone position (`RayCast` + `MatchListener.onSwing`, 3.2-block reach, real
   players are still resolved by the damage event). Verified live: the swing ends the round with
   `THE ATTACK FAILED` and no elimination.
3. **Spawn layout was not a circle for even player counts.** `spawnLayout` placed the second half of
   the players on an inner ring (`spawn-band-offset: 2.5`), which contradicts the required
   `x = cx + r·cos(2π·i/N)`, `z = cz + r·sin(2π·i/N)`. Measured live with 8 clients: radii
   `10.50…13.00`. The offset was removed (config key deleted); the same test now measures
   `13.00…13.00` with 0.0000 rad angular deviation.
4. **`lobby-built.flag` outlived the world folder**, which parked players at y ≈ 46 after a world
   wipe. The lobby build path now verifies the plaza volume instead of trusting the marker alone.
5. **One message key was shadowed by its own section.** `messages.yml` contained a scalar
   `bossbar:` next to `bossbar.waiting:`, `bossbar.countdown:` … Bukkit turns dotted keys into
   sections, so `bossbar` became a section and the loader skipped it: the bar kept using the
   built-in default and an admin editing that line saw no effect (visible as
   `Loaded 98 custom message(s) of 99 known keys`). The template was renamed to
   `bossbar.generic`, and `tools/consistency_check.py` now **fails the build** if any message key is
   also the parent of another key. After the fix the loader reports `99 of 99`, and a real client
   renders an edited value verbatim (`EDITED BAR r0 a4 pNext round...`), which also proves the boss
   bar is delivered to players rather than being a silent no-op.
6. **A refused start used to clear the queue.** `startMatch` emptied the queue before re-validating
   the online players, so a start that then failed (player left during the countdown) left everyone
   de-queued. The queue is now only cleared after the start is committed, which also makes a refused
   `/forcestart` retryable — verified live (check 11 above: the player is still queued after the
   refusal).
7. **The version banner was hard-coded.** `Starting Mace Roulette 1.0.0` was a string literal, so it
   would have lied after the bump to 1.1.0. It now reads `getPluginMeta().getVersion()`; the live log
   shows `Starting Mace Roulette 1.1.0 (Paper 1.21.1+ / Java 21)`.
8. **Damage probes from the RCON console** need `execute as/at` — the console sender has its own
   origin, so bare selectors fail with *"No entity was found"* even though the entity exists. This is
   a test-harness lesson, recorded so it is not mistaken for a plugin bug again.

9. **The wind charge could not be thrown at all (1.2.0).** Reported symptom: the wind charge was in
   the hand but clicking with it did nothing. Root cause found by instrumenting the raw interact
   event (`/tmp/probe`): `MatchListener.onInteract` cancelled block interactions for everyone to keep
   players from breaking the arena, and Paper maps a cancelled interaction to
   `InteractionResult.FAIL`. `FAIL` is not `PASS`, so vanilla's `useOn → PASS → use()` fallback never
   ran — and that fallback is exactly what throws a wind charge when the player clicks a block (the
   throw itself arrives as a *second* `USE_ITEM` packet; the block click alone throws nothing, proven
   by the `vanilla.js` control). **Fix:** the assassin's interaction attempt is left completely
   untouched during `ATTACK`; everybody else is still cancelled exactly as before, so the arena is
   still protected and no state validation was removed or bypassed. Verified: `fix_wind.js` 13/13.
10. **Any mace hit eliminated the target (1.2.0).** The rule is that only a mace *smash* may
    eliminate. The old listener accepted any melee hit from the assassin. **Fix:** the decision moved
    into a pure, unit-tested `CombatRules` class: cause must be a direct melee hit, the attacker must
    be the assassin in `ATTACK` with an unspent attempt and a mace in hand, the victim must be a
    living opponent, and the hit must be a genuine smash (server `mace_smash` tag when available,
    otherwise the attacker's server-tracked fall distance > 1.5 blocks and no elytra). A refused hit
    is cancelled with a message and costs nothing; damage magnitude is never used as evidence.
    Verified: `fix_combat.js` 14/14, `fix_match.js` 13/13 (whole matches won with smashes only).
11. **Clone skin mismatch — the cause was the server, not the renderer (1.2.0, partially verified).**
    `PacketCloneRenderer` rebuilt the fake profile from `Player#getPlayerProfile()`. Profile
    construction was rewritten to copy every profile property explicitly (not just the textures one)
    and to log what it found: `skin for <player>: custom (N profile properties, textures=yes)` or
    `default (no textures property - the player has no skin on this server)`. Live result on a
    **genuine** server profile (a synthetic `textures` property was injected, `fix_skin.js` 7/7):
    the property is copied into the clone's own profile, announced under its own UUID, present on the
    wire in all four player-info packets, while a skinless player's copy carries none and does not
    error — and the clone stays at `Q = 2C − P`. **Honest limitation:** the test server runs in
    offline mode, where *no* player has a `textures` property at all (all real players report
    `default`, which is correct behaviour), so a real custom skin was never available to test with;
    and no human has looked at the rendered clone. Skin *fidelity* therefore remains unverified.

12. **The smash rule silently stopped working after a server restart (found while re-running).** The
    same jar scored 14/14 in one server process and 11/14 in the next: `A flat hit does nothing` was
    never sent, the real smash was cancelled without an elimination, yet the round ran on until the
    attack timeout. The cause was **event-handler ordering**: `onDamageByEntity` (which decides and
    applies the smash) and `onDamage` (the protection handler, which cancels melee damage to
    participants) were both `EventPriority.HIGH` with `ignoreCancelled = true`. Bukkit does not
    define the order of two handlers at the same priority — it follows the JVM's method-scan order,
    which differed between the two server starts. When the protection handler ran first it cancelled
    the hit, and the smash handler was skipped as "already cancelled": every smash became a no-op.
    This is exactly the class of bug a single passing run cannot catch. **Fix:** the protection
    handler runs at `HIGHEST`, so "decide the hit, then protect" is explicit and deterministic;
    `ignoreCancelled = true` then makes it a no-op for hits the smash handler already resolved.
    Verified by running `fix_combat.js` in **three separate server JVMs** (14/14 each, §5.6).

13. **The crouch packet could not be built at all (1.2.1, found by a live probe).** The first
    implementation resolved `Entity.DATA_SHARED_FLAGS_ID` / `DATA_POSE` with `Class#getField`, which
    throws for **protected** fields — the live log said `Crouch mirroring disabled` while the plugin
    otherwise ran fine, and the clone never crouched. The accessors are `protected static final`, so
    the lookup now walks declared fields up the hierarchy (`Reflect.staticFieldAny`). That still
    failed: `SynchedEntityData$DataValue` is a record whose constructor is
    `(int id, EntityDataSerializer, T)` on 1.21.1, not `(EntityDataAccessor, EntityDataSerializer, T)`
    as on later versions, and the reflective call answered `IllegalArgumentException: argument type
    mismatch` for every attempt. **Fix:** `dataValue()` reads the constructor's *own* parameter types
    and passes the accessor's `id()` when the first parameter is an `int` (falling back to the
    accessor itself otherwise), so the same code builds the value on 1.21.1 and on the newer shape.
    Verified live: `[entity_metadata] 2000000 Bob [{"key":0,"type":"byte","value":2},
    {"key":6,"type":"pose","value":5}]` on sneak and `0`/`0` on stand. The pose is sent as a single
    `ClientboundSetEntityDataPacket` only when the owner's sneak state changes, and the clone is a
    fake entity, so the crouch cannot touch hitboxes, collision, damage or player state.
14. **The drop refusal told swap users about the mace (1.2.1).** `PlayerDropItemEvent` used one
    message for every game item, so refusing to drop the swap item said *"You cannot drop the mace -
    the attempt is spent."* — confusing and wrong. The handler now picks `item.swap.drop-denied`
    (`You cannot drop the swap - it belongs to the match.`) for the swap item and keeps the mace
    message for the mace; `tools/consistency_check.py` keeps both keys in sync with
    `Messages.DEFAULTS`. Verified live in `fix_polish.js`.

15. **Clones drifted away from their mirror while their owner moved (1.2.1).** Found through a
    flaky live check rather than a report. `buildRelativeMovePacket` computed its delta from
    `clone.lastX/Y/Z`, which were assigned in `spawnEntity` and never afterwards, so packet *n*
    carried the distance walked since the spawn instead of the distance walked since packet *n-1*.
    The client adds each delta to the position it already has, so the error accumulated
    quadratically: 21.20 blocks after a 4-block walk, growing with every step. Fixed by advancing
    `lastX/Y/Z` (and the yaw reference) whenever a packet is sent; verified with a new check that
    walks the player and compares the rendered clone with `Q = 2C − P` (0.00 error). This was
    **visual only** — the server's mirror position, the swing ray-cast and the swap all use the
    server-side location, which is why gameplay was unaffected and the earlier position assertions
    (taken while players stood still) passed.

16. **A round could hang in `ATTACK` (1.2.2, seen once).** The scheduled attack timeout is the only
    thing that ends a round when nobody strikes, and one round in the first 1.2.2 battery stayed in
    `ATTACK` for 71 s with no elimination, no timeout and no log line at all — the match was only
    ended by an admin `/mr stop` (§5.8). The task was neither cancelled (that would have logged or
    changed the state) nor run (that would have broadcast `round.timeout`). Six reproductions of the
    identical sequence, including the `/swap` and the mid-freeze `/tp` that made that round unusual,
    all ended at 29.6 s, so the trigger is still unknown. **Fix (structural, not a guess):** the
    attack phase now also has a wall-clock deadline that the existing 10-tick safety task enforces,
    next to the scheduled timer, and it logs a warning when it has to act. Two independent mechanisms
    both end in the same idempotent `resolveRound(TIMEOUT, …)`, so the round can no longer hang even
    if a task is lost again.

## 7. What is still not covered

* **Human-client visuals (this includes the new crouch).** The live clients are protocol clients:
  they prove packets, positions, rules and state, but nobody looked at the screen. Skin rendering,
  the mace flight animation, the clone's crouched model, particles, titles and sign text were not
  visually inspected. The crouch is proven to *reach* the client (§5.7) and is the exact data
  vanilla renders, but "it looks right" is an inference, not an observation.
* **Clone skin fidelity.** The profile-copy path is proven (§5.6, `fix_skin.js`), but the server used
  for testing is offline-mode, so no player on it has a `textures` property: every real player
  correctly reports `default`, and the "custom skin" case could only be exercised with a synthetic
  property. Whether a real player's skin *looks* right on the clone is unverified and needs one
  human with a Minecraft client on an online-mode server.
* **Smash detection on newer Paper builds.** On 1.21.1 the smash is decided by the attacker's
  server-tracked fall distance (vanilla's own rule), because a normal hit and a smash share
  `minecraft:player_attack`. The `minecraft:mace_smash` damage-type path is implemented and unit
  tested but *not* observed on 1.21.1 (the type does not exist there); it was not run against a
  1.21.2+ server. The boss bar *text* was captured
  from the real `boss_bar` packet (§5.4); its on-screen styling was not reviewed. (The packet
  path itself is exercised: `/maceroulette info` reports
  `Clones: 4 (packets …, movement=MoveEntity(PosRot+Pos), equipment=true)` and clones move, rotate
  and carry equipment on every client.)
* **Animation sync.** Crouching **is** mirrored since 1.2.1 (§5.7) — as a pose flag, not an
  animation, which is how vanilla renders a sneaking player. Since 1.2.2 the clone's **head yaw** and
  its **arm swing** are mirrored too (`entity_head_rotation` and `animation` packets addressed to the
  clone id, §5.8), which is the same data a vanilla client renders. Walking and eating animations are
  still not mirrored, and all three were verified at the packet level — nobody watched the model, so
  "the arm moves at the right moment on screen" remains an inference from correct packets.
* **Performance under load.** 8 clients is the maximum the game allows and was tested; no profiling
  with 100+ spectators or multiple arenas was done.
* **Folia / multi-region.** Not supported, not tested.
* **Crash recovery mid-match** was tested only as "restart while idle" and via the journal code
  path; a `kill -9` in the middle of a round was not reproduced.
* **The lost attack timer (§5.8).** A round that never ended was observed exactly once and never
  reproduced; the state-derived deadline now guarantees that the round ends, but *why* the scheduled
  task was lost is still unknown. If it ever happens again the server log says so explicitly
  (`The attack timer did not fire for round N …`), which is the evidence that was missing here.
* **Mannequin fallback visuals** (used only if the packet renderer is unavailable on a future Paper
  build) were not rendered on a live client; the code path compiles and the rule path is identical.
