# Testing report

This document records **what was actually executed**, with the observed output, and what was not.

## Environment

| Component | What was used |
|---|---|
| Java runtime for the build | OpenJDK 21.0.8 (Temurin, `jdk4py`) — `JAVA=/tmp/jdkpkg/jdk4py/java-runtime/bin/java` |
| Java compiler | Eclipse Compiler for Java 3.37 (`libs/ecj.jar`) with `-source 21 -target 21` |
| API compile classpath | `libs/paper-api.jar` (Paper 1.21.4 API) + Adventure/Guava/annotations (compile time only) |
| Packaging | Python `zipfile` (`tools/package_jar.py`) |
| Unit test runner | plain `java` + hand-written assertions (`src/test/java/.../Tests.java`), no JUnit |
| **Live server** | **Paper 1.21.1-128** (Java 21.0.8), offline mode, RCON enabled, `plugins/MaceRoulette-1.1.0.jar` |
| Live clients | 4–8 real **protocol clients** (`mineflayer` 1.21.1) driven by RCON — not mocks: they join, receive packets, swing, take damage and are eliminated |
| Live test driver | Node scripts in `/tmp/bots` (`final.js`, `winrun.js`, `edge.js`, `ring.js`, `force.js`, `regress.js`, `maxforce.js`) + a raw RCON client |

The plugin jar that was tested is the one shipped in `dist/MaceRoulette-1.1.0.jar`
(SHA-256 `3626c9ea547e12b6a5c608507fdd0d3048b9bfad5a23c3d2f12c73274c99b72c`, 139,033 bytes).

**Reproducible build:** `tools/package_jar.py` writes every zip entry with a fixed timestamp, so
rebuilding the same sources produces the *identical* file and the published SHA-256 can be
verified. Two consecutive `./build.sh` runs produced the same hash; the packaged payload is
byte-identical to the jar that passed all live suites.

## 1. Build

```bash
JAVA=/tmp/jdkpkg/jdk4py/java-runtime/bin/java ./build.sh
```

```text
   compiled 49 classes
   jar verification: OK
```

The compiler emits deprecation/unchecked warnings only (`Damageable#getMaxHealth`, `Sign#setLine`,
`Nameable#setCustomName`, raw `EnumSet` use in the reflection helper). `build.sh` fails on any
`ERROR in` line, so a clean build is a hard gate.

## 2. Headless test suite

```bash
JAVA=/tmp/jdkpkg/jdk4py/java-runtime/bin/java ./tools/run-tests.sh
```

```text
 passed: 182   failed: 0
```

| Group | Assertions | What is checked |
|---|---|---|
| geometry / reflection | 17 | `Q = 2C − P`, mirror twice is identity, centre maps to itself, `mirrorYaw(0) = ±180`, `mirrorYaw(90) = −90`, range `(−180,180]`, involution, `inside()` on/inside/outside, `clampInside` bounds |
| circular spawn layout (4–8 players) | 40 | N spawns for N players, unique positions, `angle = 2π·i/N` exactly, **every spawn at exactly `r` on one circle**, `x = cx + r·cos(a)`, `z = cz + r·sin(a)`, mirrored clones stay on the same circle, spawns face the centre |
| swing raycast (clone hit detection) | 9 | straight hit at the right distance, ray pointing away, ray past the side, ray above the head, target beyond reach, origin inside the box, diagonal approach, hitbox is 0.6 × 1.8 anchored at the clone's feet |
| circular arena generation | 10 | every floor block inside the circle, block count ≈ πr², 3 layers per column, central symmetry, shrink removes only `rNew < d ≤ rOld`, backwards shrink removes nothing, rim ring, managed volume, 5-block minimum arena |
| game state machine | 19 | every legal transition accepted, illegal ones rejected, duplicate transition ignored, per-state predicates, `forceReset` from every state, history |
| match session rules | 33 | join/full/duplicate/running handling, assassin reaches every living player over 200 draws, single attempt, elimination, double-elimination returns `ALREADY_GONE`, winner only with one living player, swap once per match incl. across rounds, no swap for eliminated players |
| configuration validation | 18 | shipped defaults produce **no warnings**, radius/shrink/spawn maths, junk values warn and fall back, clamping, unknown renderer fallback, material casing |
| messages | 9 | placeholder substitution, unknown placeholders untouched, missing values empty, catalogue size, prefix, colour parsing |
| swap keeps the reflection intact | 4 | after a swap the player is at the old clone position, the clone is at the old player position, midpoint is the centre, orientation stays mirrored |
| start policy (`start` vs `forcestart`) | 16 | forced start allowed down to 2 and up to the maximum, refused at 0 (`NO_PLAYERS`), 1 (`NEEDS_TWO`) and above the maximum (`TOO_MANY`), unforced start still honours `max(2, min-players)` across the whole 2–8 × 2–8 grid, `forced` never lowers the effective floor below 2 |
| full match simulation | 7 | 200 matches (4–8 players × 40 seeds): always exactly one winner, assassin always living, one elimination per attempt, radius never below the minimum, bounded round count |

## 3. Jar verification

```bash
python3 tools/verify_jar.py dist/MaceRoulette-1.1.0.jar dev.maceroulette.MaceRoulettePlugin
```

```text
   classes: 49, class file version: 65, size: 139033 bytes
   plugin.yml name=MaceRoulette version=1.1.0 api-version='1.21' main=dev.maceroulette.MaceRoulettePlugin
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
message keys: 104 used / 104 declared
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
| 12 | a mace hit on a real player eliminates them | `Alice was eliminated by the Mace!` |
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

## 7. What is still not covered

* **Human-client visuals.** The live clients are protocol clients: they prove packets, positions,
  rules and state, but nobody looked at the screen. Skin rendering, the mace flight animation,
  particles, titles and sign text were not visually inspected. The boss bar *text* was captured
  from the real `boss_bar` packet (§5.4); its on-screen styling was not reviewed. (The packet
  path itself is exercised: `/maceroulette info` reports
  `Clones: 4 (packets …, movement=MoveEntity(PosRot+Pos), equipment=true)` and clones move, rotate
  and carry equipment on every client.)
* **Animation sync.** Arm swings, walking, crouching and eating are not mirrored for clones.
* **Performance under load.** 8 clients is the maximum the game allows and was tested; no profiling
  with 100+ spectators or multiple arenas was done.
* **Folia / multi-region.** Not supported, not tested.
* **Crash recovery mid-match** was tested only as "restart while idle" and via the journal code
  path; a `kill -9` in the middle of a round was not reproduced.
* **Mannequin fallback visuals** (used only if the packet renderer is unavailable on a future Paper
  build) were not rendered on a live client; the code path compiles and the rule path is identical.
