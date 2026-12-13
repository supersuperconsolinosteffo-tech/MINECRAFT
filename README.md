# Mace Roulette 1.3.0

A standalone Paper minigame: mirrored clones, a flying mace, one attempt per round, and shrinking arenas. **This release supports multiple isolated 4–8-player matches in one Paper JVM**, with deterministic allocation and local arena/lobby regions. No proxy, companion plugin, custom server image, extra port, or database is required.

## Simple install

1. Download `release/MaceRoulette-1.3.0.zip` and extract it.
2. Copy `MaceRoulette-1.3.0.jar` into `plugins/` on Paper 1.21.1+ (Java 21).
3. Start the server once. The plugin creates `plugins/MaceRoulette/config.yml` and `messages.yml`.
4. Stand where you want the lobby and run `/mr setlobby`; stand on the arena floor center and run `/mr setcenter`.
5. Run `/mr setup`, check `/mr info`, then invite four players to use `/mr join`.

The plugin provides a per-player lobby/status sidebar, a live selector menu, join compass, queue action bar/boss bar, and match status messages. It restores the previous scoreboard on quit/disable and yields if another plugin replaces it. Full first-start steps, Pterodactyl panel notes, troubleshooting and rollback: [`docs/SETUP.md`](docs/SETUP.md). The ZIP includes an owner-oriented copy of the guides and the exact default configs.

## Player commands

| Command | Purpose |
|---|---|
| `/mr join` or `/mr menu` | Join the best eligible instance or open the live arena selector. |
| `/mr leave` | Leave queue or forfeit the current match safely. |
| `/mr lobby` | Return to the configured local lobby, or request an optional proxy transfer. |
| `/mr playagain` | Join another eligible match; avoids the previous instance where possible. |
| `/mr matches` | View match states and occupancy. |
| `/swap` | Use the once-per-match clone swap (also available via the tagged item). |

## Admin commands and permissions

| Command | Permission | Purpose |
|---|---|---|
| `/mr setup` | `maceroulette.admin.setup` | Build configured arena preview and lobby. |
| `/mr setcenter`, `/mr setlobby` | `maceroulette.admin.setup` | Point-and-click location setup. |
| `/mr buildarena`, `/mr resetarena`, `/mr buildlobby`, `/mr removelobby` | `maceroulette.admin.setup` | Build or restore managed regions. |
| `/mr start`, `/mr forcestart` | `maceroulette.admin.start`, `.forcestart` | Start now; forced start still requires at least four players. |
| `/mr stop` | `maceroulette.admin.stop` | Stop the primary match and clean it up. |
| `/mr matches`, `/mr arenas` | everyone / `maceroulette.admin.setup` | Inspect runtime state / configured regions. |
| `/mr repair <match-id>` | `maceroulette.admin.setup` | Retry a match cleanup held behind the reset barrier. |
| `/mr reload`, `/mr info`, `/mr help` | `maceroulette.admin.reload` / everyone | Reload settings / inspect / help. |
| `/mr npc bind|unbind` | `maceroulette.admin.setup` | Bind the selected Citizens NPC if Citizens is installed. |

`maceroulette.admin` grants the standard admin children. `maceroulette.play` and `maceroulette.swap` default to everyone. The full command aliases, defaults, and node behavior are in [`docs/COMMANDS_PERMISSIONS.md`](docs/COMMANDS_PERMISSIONS.md).

## Optional integrations

- **Citizens** is a soft dependency. Without it, players use `/mr menu` or the lobby compass. With it, `/mr npc bind` binds the selected NPC by stable Citizens ID and UUID and opens the selector on interaction.
- **SkinsRestorer** is optional and improves clone skins in offline-mode / custom-skin deployments.
- An optional BungeeCord-compatible lobby destination uses the standard outbound `Connect` plugin message only. Leave `network.lobby-server` empty for standalone Paper. No inbound network service or credential is used.

No optional JAR is needed for core operation. Details and limits: [`docs/OPTIONAL_INTEGRATIONS.md`](docs/OPTIONAL_INTEGRATIONS.md).

## Multi-match behavior and safety

A single Paper process hosts independent match runtimes. Join allocation prefers the lowest eligible instance ID. A COUNTDOWN match remains joinable until capacity; when full, the allocator uses another eligible match or safely scales to the configured `network.max-instances`. Maximum occupancy is eight per match. RESETTING and COMPLETE are non-allocatable; arena restoration and player cleanup finish before the next scheduler turn can reopen a region. Regions are offset in the configured world and restoration journals are kept per instance. On restart, stale instance journals are replayed before the primary runtime is prepared.

The game remains the existing Mace Roulette ruleset; no BedWars code or assets were copied. See [`docs/REFERENCE_REVIEW.md`](docs/REFERENCE_REVIEW.md) for the source architecture study and GPL-3.0 boundary.

## Build and tests

```bash
JAVA=/path/to/java21/bin/java ./build.sh
JAVA=/path/to/java21/bin/java ./tools/run-tests.sh
python3 tools/consistency_check.py
python3 tools/verify_jar.py dist/MaceRoulette-1.3.0.jar dev.maceroulette.MaceRoulettePlugin
```

The release has headless tests for the pure game rules, allocation policy, and state machine. `tools/live/multi_match.js` is a reproducible disposable-server suite for two simultaneous matches, a reset barrier, rejoin, and Play Again. It requires a locally available Paper 1.21.1 server, RCON, and eight offline protocol clients; it was **not run in this environment** because no Paper server JAR/runtime is present and Paper's download host is outside the sandbox's allowed outbound hosts. Do not treat the old single-match live results in `docs/TESTING.md` as proof of multi-match behavior.

## Project docs

- [`docs/SETUP.md`](docs/SETUP.md) — install, setup, Pterodactyl, troubleshooting and safe rollback.
- [`docs/CONFIGURATION.md`](docs/CONFIGURATION.md) — config keys and defaults.
- [`docs/COMMANDS_PERMISSIONS.md`](docs/COMMANDS_PERMISSIONS.md) — command and permission reference.
- [`docs/OPTIONAL_INTEGRATIONS.md`](docs/OPTIONAL_INTEGRATIONS.md) — Citizens, skins and proxy notes.
- [`docs/ARCHITECTURE.md`](docs/ARCHITECTURE.md) and [`docs/REFERENCE_REVIEW.md`](docs/REFERENCE_REVIEW.md) — design and comparison.
- [`docs/TESTING.md`](docs/TESTING.md) — verification results and limitations.

## Integrity

The versioned ZIP is `release/MaceRoulette-1.3.0.zip`. `release/SHA256SUMS.txt` records the ZIP and plugin JAR hashes after packaging. Verify from the repository root with `sha256sum -c release/SHA256SUMS.txt`. If you downloaded the ZIP and checksum text separately, compare the ZIP's `sha256sum` output with the `release/MaceRoulette-1.3.0.zip` line.
