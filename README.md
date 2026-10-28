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
| **Server** | Paper 1.21.1 or newer — **verified live on Paper 1.21.1-128** (also works on Paper 1.21.x forks that keep the Bukkit API) |
| **Java** | 21 |
| **Client mods** | none |
| **Hard dependencies** | none (Adventure ships with Paper) |
| **Folia** | not supported (`folia-supported: false`) |
| **Players** | 4–8 (default min 4, max 8), each with exactly one clone |
| **Deliverable** | `dist/MaceRoulette-1.2.0.jar` (53 classes, 147,722 bytes) |
| **Package** | `dev.maceroulette` |

## Install

1. Copy `dist/MaceRoulette-1.2.0.jar` into your server's `plugins/` folder.
2. Restart the server (or `/reload confirm` on a test server).
3. Put yourself where the lobby should be and run `/maceroulette setlobby`, then stand where the
   arena centre should be and run `/maceroulette setcenter`.
4. Run `/maceroulette setup` — this generates the lobby plaza (floor, pillars, lanterns, four
   instruction signs) and a preview of the arena, and moves the world spawn into the lobby.
5. Players run `/maceroulette join` (or right-click the lobby compass). With 4 players the
   countdown starts automatically; an admin can force it with `/maceroulette start`, or skip the
   minimum entirely with `/maceroulette forcestart`.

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
| `/maceroulette start` | admin | start now (still needs `match.min-players` players), skipping the countdown |
| `/maceroulette forcestart` (`fs`) | admin | start now **even below `match.min-players`** — never fewer than 2 |
| `/maceroulette stop` | admin | abort the match and restore everything |
| `/maceroulette reload` | admin | reload `config.yml` + `messages.yml` |
| `/maceroulette setcenter` | admin | arena centre = your block position (floor = the block you stand on) |
| `/maceroulette setlobby` | admin | lobby spawn = your position and view direction |
| `/maceroulette setup` | admin | generate lobby + arena preview, set the world spawn |
| `/maceroulette buildarena` | admin | generate/refresh the arena preview |
| `/maceroulette resetarena` | admin | restore every block the arena touched |
| `/maceroulette buildlobby` | admin | generate the lobby plaza |
| `/maceroulette removelobby` | admin | restore every block the lobby touched |

Aliases: `/maceroulette`, `/mr`, `/mace`; the only sub-command alias is `fs` = `forcestart`.

### Permissions

| Node | Default | Grants |
|---|---|---|
| `maceroulette.play` | true | join/leave the queue |
| `maceroulette.swap` | true | use `/swap` |
| `maceroulette.admin` | op | all admin sub-commands (children below) |
| `maceroulette.admin.start` | op | `/maceroulette start` |
| `maceroulette.admin.forcestart` | op | `/maceroulette forcestart` — bypasses `match.min-players` |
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

The compiled plugin is committed at `dist/MaceRoulette-1.2.0.jar`. To rebuild:

```bash
JAVA=/path/to/java21/bin/java ./build.sh          # compiles src/main/java + packages dist/*.jar
JAVA=/path/to/java21/bin/java ./tools/run-tests.sh # 209 headless assertions, no server needed
python3 tools/verify_jar.py dist/MaceRoulette-1.2.0.jar dev.maceroulette.MaceRoulettePlugin
python3 tools/consistency_check.py                 # config/messages/permissions cross-check
```

The build script uses the Eclipse compiler (`libs/ecj.jar`) with `-source 21 -target 21`, so a full
JDK is not required — a Java 21 runtime is enough. Packaging is **reproducible**: rebuilding the
same sources produces a byte-identical jar (SHA-256
`a0486341fbe1277e4911498bb37043b5288bc02281376bc6551785b31678b44c`), so you can verify what you
downloaded. `libs/*.jar` are compile-time only and are
**not** shaded into the plugin jar.

## Verification status

Run and passing in this repository:

* **209/209 assertions** in `src/test/java/dev/maceroulette/test/Tests.java` — geometry,
  reflection maths, exact-circle 4–8 player spawn layout, swing ray-cast, arena plan, state machine,
  match rules, start policy (`start` vs `forcestart`), combat rules (only a real mace smash
  eliminates), config validation, message placeholders, swap integrity and 200 simulated matches.
* jar verification: 53 classes, all class file major 65 (Java 21), no shaded server/library
  classes, every internal reference resolvable, `plugin.yml`/`config.yml`/`messages.yml` present.
  The jar is byte-for-byte reproducible (two builds → identical SHA-256).
* resource consistency: every config key read by the code exists in `config.yml`, every message
  key used in code exists in `messages.yml` *and* is registered in `Messages.DEFAULTS`, every
  permission — including every child of `maceroulette.admin` — exists in `plugin.yml`.
  All four of those checks were themselves negative-tested (each injected fault was caught).

**Live server run — Paper 1.21.1-128, 4–8 real protocol clients:**

* **108/108** checks on the shipped **1.2.0** jar across seven suites and **three separate server
  processes** that cover the fixes: wind charge actually thrown by the vanilla item path (13/13),
  only a real smash eliminates and every other damage source is refused (14/14, repeated in three
  JVMs because the first version was order-dependent), two consecutive matches won by smashes alone
  (13/13), no regression in arena/clone/boss-bar/flight-animation/`/swap`/shrink/restore/lobby/
  `forcestart` (19/19), death vectors cannot end a round (7/7), the smash explosion cannot eliminate a bystander (7/7),
  clone skin-property plumbing (7/7).
  The suites live in [`tools/live/`](tools/live/) and can be re-run against your own server.

* **23/23** gameplay checks (match start, `Q = 2C − P` mirroring while moving, assassin draw,
  exactly one mace + one wind charge, non-assassin refusal, `/swap` and double-use refusal, mace
  kill → spectator, **clone hit → failed round with no elimination**, lobby return, full cleanup,
  arena restoration, second match without a restart).
* **13/13** checks in a complete 6-player match played to the end (five eliminations, one winner,
  everyone back in the lobby, clones removed, immediately playable again).
* **8/8** limits/edge checks (3 players refused, 4 auto-start, 8-player maximum, one-circle spawn
  ring measured server-side at radius 13.00 with zero angular deviation, mid-match disconnect).
* **13/13** `/forcestart` checks on the shipped `1.1.0` jar (non-op denied, plain `start` still
  refuses 2 players, forced 2-player match played to a winner, forced start announced and
  acknowledged, refused with 0 and with 1 player and the queue survives the refusal, 5-player
  normal start unaffected).
* **2/2** capacity checks (`/mr fs` on a full queue starts all 8 immediately during the countdown;
  a 9th player is refused).

**Not verified:** the *rendered* visuals were not inspected by a human — the live clients are
protocol clients, so skins, the mace flight animation, particles, titles, boss bar and sign text
were exercised over the network but not reviewed on screen. Clone **skin fidelity** in particular
needs a human with a Minecraft client on an online-mode server: the test server is offline-mode and
has no skin textures at all, so only the plumbing (profile property copied onto the clone's own
profile under its own UUID) is proven. See
[docs/TESTING.md](docs/TESTING.md) for the exact test logs and the honest list of untested paths.

## Documentation

* [docs/SETUP.md](docs/SETUP.md) — installation, first-time setup, first match, reset, troubleshooting
* [docs/CONFIGURATION.md](docs/CONFIGURATION.md) — every config key, default and valid range
* [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) — modules, state machine, safety and cleanup design
* [docs/TESTING.md](docs/TESTING.md) — what was executed, what passed, what is untested
* [docs/FINAL_REPORT.md](docs/FINAL_REPORT.md) — the complete project report
* [CHANGELOG.md](CHANGELOG.md) — what changed in each version
