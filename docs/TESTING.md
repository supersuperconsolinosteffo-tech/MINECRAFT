# Testing report

## Environment

The build environment had **no JDK and no Maven**, and only GitHub/PyPI were reachable (Maven
Central, PaperMC, Adoptium and Mojang were not). The toolchain that was actually used:

| Component | What was used |
|---|---|
| Java runtime | OpenJDK 21 (`jdk4py` 21.0.8, JRE) — `JAVA=/tmp/jdkpkg/jdk4py/java-runtime/bin/java` |
| Java compiler | Eclipse Compiler for Java 3.37 (`libs/ecj.jar`) with `-source 21 -target 21` |
| API compile classpath | `libs/paper-api.jar` (Paper 1.21.4 API), `adventure-api`, `adventure-key`, `examination-api`, `bungeecord-chat` (compile-time only), `guava`, `annotations` |
| Packaging | Python `zipfile` (`tools/package_jar.py`) — no `jar` tool available |
| Test runner | plain `java` + hand-written assertions (`src/test/java/.../Tests.java`), no JUnit |

## 1. Build

```bash
cd /home/user/MINECRAFT
JAVA=/tmp/jdkpkg/jdk4py/java-runtime/bin/java ./build.sh
```

Observed output (final run):

```text
   compiled 46 classes
   jar verification: OK
```

The compiler reports **16 warnings** (all deprecation/unchecked-reflection warnings: deprecated
`Damageable#getMaxHealth`, `Sign#setLine`, `Nameable#setCustomName`, raw `EnumSet` usage in the
reflection helper). There is **no** `ERROR in` line in `build/compile.log`
(`build.sh` fails the build if one appears).

## 2. Headless test suite

```bash
JAVA=/tmp/jdkpkg/jdk4py/java-runtime/bin/java ./tools/run-tests.sh
```

The suite compiles and runs only the server-independent packages (`core`, `config`) plus the test
source against the same jars; it needs no Paper server.

Final result:

```text
 passed: 147   failed: 0
```

### What the 147 assertions cover

| Group | Assertions | Examples of what is checked |
|---|---|---|
| geometry / reflection | 17 | `Q = 2C − P` (X and Z), mirror twice returns the original point, a point at the centre mirrors to itself, `mirrorYaw(0) = ±180`, `mirrorYaw(90) = −90`, `mirrorYaw(±170)`, range `(−180,180]`, yaw mirroring is an involution, `inside()` inside/on the boundary/outside, `clampInside` never exceeds `r − margin` and leaves inside points untouched |
| circular spawn layout (4–8 players) | 30 | exactly N spawn points, unique positions, `angle = 2π·i/N` for every index, every spawn inside the platform radius, **no spawn coincides with a mirrored spawn** (checked at < 1 block), spawns face the centre (yaw converted back to a look vector has dot ≥ 0.999 with the centre direction) |
| circular arena generation | 10 | every floor block lies inside the circle, block count within 10 % of πr², exactly 3 layers per column (floor + 2 underside), central symmetry of the floor set, shrink removal contains only cells with `rNew < d ≤ rOld`, shrinking backwards removes nothing, rim ring on the outer edge, managed volume matches the platform columns, a 5-block minimum arena still generates |
| game state machine | 19 | all legal transitions accepted, illegal ones rejected, duplicate transition ignored, `isInMatch`/`isSwapAllowed`/`isCombatLocked` per state, `forceReset` from every state, history recorded |
| match session rules | 33 | join/full/duplicate/running-match handling, living count, assassin selection reaches every living player over 200 draws, first `consumeAttempt` accepted / second rejected, elimination removes the player, double elimination returns `ALREADY_GONE`, winner only with exactly one living player, swap success → second call `ALREADY_USED`, swap state persisted across rounds, no swap for eliminated players, disabled switch |
| configuration validation | 18 | shipped defaults produce **no warnings**, min/max player defaults, radius and shrink defaults, spawn radius is inset, junk values produce warnings, min players below 2 falls back, max players clamped, starting radius clamped, min radius never above starting radius, attack time clamped positive, unknown renderer falls back to `auto`, material names upper-cased, per-round radius maths, radius never below the minimum |
| messages | 9 | placeholder substitution, unknown placeholders untouched, multiple placeholders, missing values become empty, catalogue size, prefix defined, colour codes survive parsing, colours become Adventure components with the right colour |
| swap keeps the reflection intact | 4 | after a swap the player is at the old clone position, the recomputed clone is at the old player position, the midpoint stays the arena centre, orientation stays mirrored |
| full match simulation | 7 | 200 simulated matches (4–8 players × 40 seeds): every match ends with a winner, an assassin is always a living player, exactly one elimination per accepted attempt, radius never below the minimum, the arena plan is non-empty at every radius, round count bounded |

## 3. Jar verification

```bash
python3 tools/verify_jar.py dist/MaceRoulette-1.0.0.jar dev.maceroulette.MaceRoulettePlugin
```

```text
   classes: 46, class file version: 65, size: 132096 bytes
   plugin.yml name=MaceRoulette version=1.0.0 api-version='1.21' main=dev.maceroulette.MaceRoulettePlugin
   jar verification: OK
```

`verify_jar.py` checks that `plugin.yml` declares name/version/main/api-version/commands/
permissions, that the main class exists in the jar and extends `JavaPlugin` with `onEnable`/
`onDisable`, that every class is Java 21 (major 65), that no `org/bukkit`, `net/minecraft`,
`io/papermc`, `net/kyori`, `com/google` classes were shaded in, that every internal
`dev/maceroulette/*` reference resolves, and that `config.yml` + `messages.yml` are present and
parse.

## 4. Resource consistency check

```bash
python3 tools/consistency_check.py
```

```text
config keys: 50 used / 61 declared
message keys: 99 used / 99 declared
permissions: 3 used / 7 declared
consistency check: OK
```

The `61 declared` figure includes the 11 YAML section headers (`match`, `arena`, `arena.center`,
`arena.materials`, `lobby`, `timings`, `swap`, `clones`, `combat`, `items`, `ui`); the real number
of configuration leaves is 50 and all 50 are read by `ConfigModel`.

This catches the class of bugs a compiler cannot see: a config key read by `ConfigModel` but
missing from `config.yml`, a message key used in code but missing from `messages.yml`, a permission
used in code but not declared in `plugin.yml`, or a command missing from `plugin.yml`.

## 5. What is **not** covered (honest list)

No Paper server was available in this environment, so the following paths are **compiled and
statically verified but not executed**:

* server startup / `onEnable` / `onDisable` on a real Paper 1.21.4 server,
* world block changes (arena/lobby generation and restore) against a real world,
* all packet-level clone rendering (`ClientboundAddEntityPacket`,
  `ClientboundPlayerInfoUpdatePacket`, `ClientboundEntityPositionSyncPacket`,
  `ClientboundSetEquipmentPacket`) and the real-skin transfer,
* the mannequin fallback's visual result (it is public API only and does compile/link),
* scoreboard/tab list side effects of fake players (the renderer sets `listed = false`),
* sounds, particles, titles, boss bar and sign text rendering,
* fake-player behaviour across respawns, world changes and client reconnects,
* performance under a real 8-player match (the design avoids per-tick scans larger than 8
  iterations plus one clone update per player).

The code for those paths is written defensively: every reflective step is wrapped, the packet
renderer reports `initialise()` failure and `CloneManager` falls back to the mannequin renderer,
and `/maceroulette info` prints the active renderer so an operator can confirm which path is live.

### Suggested live smoke test (5 minutes, on a test server)

1. `/maceroulette setup` → check the console for `[arena] Built …` / `[lobby] Lobby plaza generated …`
   and no exceptions; `/maceroulette info` → `arena built: true, lobby generated: true`.
2. Stand in the arena and `/maceroulette buildarena`, then `/maceroulette resetarena` → the platform
   appears and disappears, terrain is unchanged.
3. Join with 4 accounts → countdown → arena → one clone per player appears on the opposite side.
4. Move and look around → the clones mirror every tick (position, yaw, pitch).
5. `/swap` → the player and clone trade places, `SWAP: USED` in the action bar, second `/swap` is
   refused.
6. Let the mace pick an assassin → the ItemDisplay flies, the mace + wind charge are handed over,
   only the assassin can deal damage.
7. Hit a clone → round fails, no elimination. Hit a real player → that player is eliminated.
8. Finish the match → victory screen → everyone back in the lobby with their inventory/XP restored;
   `/maceroulette stop` mid-match must leave nothing behind (no clones, no ItemDisplay, no arena).
