# Mace Roulette

A complete, self-contained Paper minigame: **4–8 players, one clone each, one mace, one chance.**

Every player is mirrored across the centre of a floating circular arena (`Q = 2C − P`, recomputed
every tick). Each round the mace picks one assassin, flies from the arena centre into their hands,
and gives them exactly one swing. Hit a *real* opponent and they are out. Hit a mirror image,
miss, or run out of time and the round is wasted. The arena shrinks every round until one player
is left standing.

```text
WAITING → COUNTDOWN → STARTING (teleport + arena + clones) → ROUND_INTRO
        → ASSASSIN_ANNOUNCE → MACE_TRAVEL → ATTACK → ROUND_RESOLVING
        → SHRINKING → ROUND_INTRO … → ENDING → WAITING
```

| | |
|---|---|
| **Server** | Paper 1.21.4 or newer (also works on Paper 1.21.x forks that keep the Bukkit API) |
| **Java** | 21 |
| **Client mods** | none |
| **Hard dependencies** | none (Adventure ships with Paper) |
| **Folia** | not supported (`folia-supported: false`) |
| **Players** | 4–8 (default min 4, max 8), each with exactly one clone |
| **Deliverable** | `dist/MaceRoulette-1.0.0.jar` (46 classes, 132,096 bytes, 37 source files) |
| **Package** | `dev.maceroulette` |

## Install

1. Copy `dist/MaceRoulette-1.0.0.jar` into your server's `plugins/` folder.
2. Restart the server (or `/reload confirm` on a test server).
3. Put yourself where the lobby should be and run `/maceroulette setlobby`, then stand where the
   arena centre should be and run `/maceroulette setcenter`.
4. Run `/maceroulette setup` — this generates the lobby plaza (floor, pillars, lanterns, four
   instruction signs) and a preview of the arena, and moves the world spawn into the lobby.
5. Players run `/maceroulette join` (or right-click the lobby compass). With 4 players the
   countdown starts automatically; an admin can force it with `/maceroulette start`.

Full step-by-step instructions, world requirements and troubleshooting:
**[docs/SETUP.md](docs/SETUP.md)**.

## Commands

| Command | Who | What |
|---|---|---|
| `/maceroulette join` (`/mr join`) | players | join the queue |
| `/maceroulette leave` | players | leave the queue |
| `/maceroulette info` | everyone | state, queue, alive count, round, radius, clone renderer, coordinates |
| `/maceroulette help` | everyone | usage |
| `/swap` | players in a match | exchange places with your clone, **once per match** |
| `/maceroulette start` | admin | force-start immediately |
| `/maceroulette stop` | admin | abort the match and restore everything |
| `/maceroulette reload` | admin | reload `config.yml` + `messages.yml` |
| `/maceroulette setcenter` | admin | arena centre = your block position (floor = the block you stand on) |
| `/maceroulette setlobby` | admin | lobby spawn = your position and view direction |
| `/maceroulette setup` | admin | generate lobby + arena preview, set the world spawn |
| `/maceroulette buildarena` | admin | generate/refresh the arena preview |
| `/maceroulette resetarena` | admin | restore every block the arena touched |
| `/maceroulette buildlobby` | admin | generate the lobby plaza |
| `/maceroulette removelobby` | admin | restore every block the lobby touched |

Aliases: `/maceroulette`, `/mr`, `/mace`.

### Permissions

| Node | Default | Grants |
|---|---|---|
| `maceroulette.play` | true | join/leave the queue |
| `maceroulette.swap` | true | use `/swap` |
| `maceroulette.admin` | op | all admin sub-commands (children below) |
| `maceroulette.admin.start` | op | `/maceroulette start` |
| `maceroulette.admin.stop` | op | `/maceroulette stop` |
| `maceroulette.admin.reload` | op | `/maceroulette reload` |
| `maceroulette.admin.setup` | op | `/maceroulette setcenter`, `setlobby`, `setup`, `buildarena`, `resetarena`, `buildlobby`, `removelobby` |

## Game rules (as implemented)

* **One clone per real player**, mirrored through the arena centre every tick (`x,z` reflected,
  `y` follows the player, yaw rotated by 180°, pitch mirrored). Clones are never participants:
  they never count towards player limits, never count as alive and can never win.
* **Circular arena** generated from real circle maths (`x² + z² ≤ r²`), radius 15 by default,
  shrinking by 1 block per completed round down to the configured minimum (5 by default).
  Only blocks inside the managed arena volume are ever touched, and the original state of every
  modified block is journaled and restored.
* **Spawn ring**: player *i* of *N* stands at `angle = 2π·i/N`, `x = cx + r·cos(angle)`,
  `z = cz + r·sin(angle)`, facing the centre. For even player counts the ring alternates between
  two radii so a player's mirror image never lands inside another player.
* **Assassin selection**: one living, connected player per round; the decorative
  `ItemDisplay` mace flies from the centre to them with particles and sounds, then they receive
  exactly one Mace and one Wind Charge. Only that player may attack that round; everybody else's
  attacks are cancelled.
* **One attempt**: the first mace hit resolves the round. A real opponent is eliminated, a mirror
  image or a timeout ends the round without an elimination, and no second swing is possible
  (the items are removed and the round is guarded by a single-resolution flag).
* **`/swap`**: once per match per player, preserved across rounds and disconnects. Teleports the
  player to their own clone's position and immediately re-syncs the clone to the old position, so
  the reflection stays valid. Action bar shows `SWAP: READY` / `SWAP: USED`.
* **Spectators cannot interfere**: eliminated players are put in spectator mode above the arena,
  cannot damage, cannot be targeted by the mace, and are restored to the lobby when the match ends.

## Configuration

Everything is configurable in `plugins/MaceRoulette/config.yml` and validated on load — an invalid
value is reported in the console and replaced with a safe default instead of breaking the game.
All player-facing text lives in `plugins/MaceRoulette/messages.yml` (99 keys).

Full reference: **[docs/CONFIGURATION.md](docs/CONFIGURATION.md)**.

## Build from source

The compiled plugin is committed at `dist/MaceRoulette-1.0.0.jar`. To rebuild:

```bash
JAVA=/path/to/java21/bin/java ./build.sh          # compiles src/main/java + packages dist/*.jar
JAVA=/path/to/java21/bin/java ./tools/run-tests.sh # 147 headless assertions, no server needed
python3 tools/verify_jar.py                        # jar structure/linkage checks
python3 tools/consistency_check.py                 # config/messages/permissions cross-check
```

The build script uses the Eclipse compiler (`libs/ecj.jar`) with `-source 21 -target 21`, so a full
JDK is not required — a Java 21 runtime is enough. `libs/*.jar` are compile-time only and are
**not** shaded into the plugin jar.

## Verification status

Run and passing in this repository:

* **147/147 assertions** in `src/test/java/dev/maceroulette/test/Tests.java` — geometry,
  reflection maths, 4–8 player spawn layout, arena plan, state machine, match rules, config
  validation, message placeholders, swap integrity and 200 simulated matches.
* jar verification: 46 classes, all class file major 65 (Java 21), no shaded server/library
  classes, every internal reference resolvable, `plugin.yml`/`config.yml`/`messages.yml` present.
* resource consistency: every config key read by the code exists in `config.yml`, every message
  key used in code exists in `messages.yml`, every permission exists in `plugin.yml`.

**Not verified here:** a live Paper server was not available in the build environment, so the
in-game visual/network layer (fake-player packets, skin transfer, mannequin fallback, particles,
sounds, sign text rendering) has not been exercised end-to-end. The packet renderer degrades
automatically to an API-only mannequin renderer if the server classes do not match, and
`/maceroulette info` reports which renderer is active. See
[docs/TESTING.md](docs/TESTING.md) for the exact test log and the honest list of untested paths.

## Documentation

* [docs/SETUP.md](docs/SETUP.md) — installation, first-time setup, first match, reset, troubleshooting
* [docs/CONFIGURATION.md](docs/CONFIGURATION.md) — every config key, default and valid range
* [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) — modules, state machine, safety and cleanup design
* [docs/TESTING.md](docs/TESTING.md) — what was executed, what passed, what is untested
* [docs/FINAL_REPORT.md](docs/FINAL_REPORT.md) — the complete project report
