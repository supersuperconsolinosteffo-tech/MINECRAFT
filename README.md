# Mace Roulette 1.3.3

A standalone Paper minigame with mirrored clones, one mace attempt per round, and a shrinking arena. The plugin supports **up to eight independently configured arena slots**, each hosting its own isolated 4–8-player match runtime. No proxy, companion plugin, extra port, database, or third-party NPC plugin is required.

## Requirements and install

- Paper 1.21.4 and Java 21 (Folia is not supported).
- SkinsRestorer is optional. Mace Roulette's native selector NPC does not use Citizens.

Copy `MaceRoulette-1.3.3.jar` from the release ZIP into `plugins/`, start Paper, and let it create `plugins/MaceRoulette/config.yml` and `messages.yml`. Back up the target world and plugin data before generating any arena regions.

## Configure the arena slots

Slots **1–8 are manual placements**. Mace Roulette never derives coordinates with offsets, creates missing slots automatically, relocates existing worlds/structures, or makes an arena ready just because its config exists. For each slot, choose non-overlapping arena and waiting-lobby locations in loaded worlds:

```text
/mr setcenter 1
/mr setlobby 1
/mr setup 1
```

Repeat those three commands with the desired slot ID (2–8). `/mr setcenter <id>` records the block-centered arena position and floor convention; `/mr setlobby <id>` records the exact waiting location including yaw and pitch. `/mr setup <id>` validates that both coordinates and worlds exist, that the slot does not overlap another configured arena or lobby, and that no match/reset barrier is active **before changing blocks**. Its managed block journals allow restoration; keep those journals and world backups intact. `/mr arenas` reports each slot's configuration and readiness; `/mr matches` reports live state and occupancy.

A legacy installation's old primary coordinates are copied to **slot 1 only**, with the generated flag left false. No world blocks are changed by migration, and slots 2–8 remain unconfigured. Finish the manual workflow with `/mr setup 1` before slot 1 can be selected. On a fresh install, slot 1 also requires manual configuration; it does not inherit a usable arena from example/default coordinates.

Quick Join (`/mr join`, `/mr playagain`, and the selector opened by `/mr menu`) considers only slots with both positions configured, explicit successful setup, loaded worlds, available capacity, and a completed cleanup barrier. Waiting/countdown and match state are isolated by slot. Selection never allocates a new arena from a coordinate offset.

### Waiting areas and central hub

`/mr setlobby <id>` is each arena's independent waiting point; it is **not** the central return hub. `/mr sethub` separately saves the central return destination and exact orientation. When `lobby.build-central: false`, `/mr setup <id>` still generates that slot's compact journaled waiting pad when `lobby.build: true`; it skips the full plaza. No waiting area is generated when `lobby.build: false`, and setup will not mark the slot ready without one.

After a queue departure or match, Mace Roulette completes player restoration and arena cleanup before returning the player. Return preference is custom hub, configured proxy lobby, then the selected local generated waiting area; if no destination is usable, the restored player location is retained. No hub is created implicitly.

## Selector compass and native NPC

The protected selector compass is placed in hotbar slot 1 (Bukkit inventory index 0). It cannot be moved, dropped, swapped to the offhand, or moved by inventory automation; Mace Roulette removes only duplicate copies of its own tagged compass. If slot 0 is occupied, an existing item is moved only into a free inventory slot or empty offhand. A full inventory leaves existing items untouched and reports that space is needed.

A single Mace Roulette-owned, player-model selector NPC can be configured by an operator:

```text
/mr npc create [profile-name] [skin-username-or-uuid]
/mr npc remove
```

It persists its world, exact XYZ, yaw, pitch, profile name, and (if available) signed skin textures. It uses a server-side Bukkit `Interaction` hit target and a packet-rendered native player model—not an Armor Stand or Citizens NPC. Right-click opens the same live selector menu as the compass. SkinRestorer is optional: Mace Roulette checks the installed API's version compatibility and uses its supported Mojang skin lookup; missing/unavailable/unsigned skin data degrades to a default player skin. NPC packets are implemented reflectively to avoid a compile-time NMS or SkinRestorer dependency. A build is not a claim of compatibility with every server mapping: validate on the target Paper release before relying on the NPC.

## Commands

| Command | Purpose |
|---|---|
| `/mr join`, `/mr menu`, `/mr playagain` | Join an eligible configured slot or open the live selector. |
| `/mr leave`, `/mr lobby` | Leave queue / safely forfeit and return after cleanup. |
| `/mr matches`, `/mr arenas`, `/mr info` | Inspect match state, slot readiness, and configuration. |
| `/mr setcenter <id>`, `/mr setlobby <id>`, `/mr setup <id>` | Configure and manually generate slots 1–8. |
| `/mr sethub` | Set the independent central return hub. |
| `/mr npc create [name] [skin]`, `/mr npc remove` | Create/remove the plugin-managed selector NPC. |
| `/mr start`, `/mr stop` | Administer the match in the current slot. |
| `/mr forcestart <arenaId>` (`/mr fs <arenaId>`) | Force-start only that arena's waiting/countdown match with at least two real online queued players. |
| `/mr repair <id>`, `/mr reload` | Retry cleanup or reload settings when safe. |
| `/swap` | Use the once-per-match clone swap. |

Setup, NPC, repair, and hub commands require `maceroulette.admin.setup`; player commands use `maceroulette.play`. `maceroulette.admin` grants administrative permissions. Full nodes and aliases: [`docs/COMMANDS_PERMISSIONS.md`](docs/COMMANDS_PERMISSIONS.md).

## Optional integrations

- **SkinsRestorer:** optional signed skin lookup for the native NPC and clone skin resolution. No dependency is required to start or play.
- **BungeeCord-compatible proxy:** optional outbound lobby `Connect` message. Leave `network.lobby-server` empty for standalone operation.
- **Citizens:** not used or required by Mace Roulette's NPC implementation.

See [`docs/OPTIONAL_INTEGRATIONS.md`](docs/OPTIONAL_INTEGRATIONS.md), [`docs/CONFIGURATION.md`](docs/CONFIGURATION.md), and [`docs/SETUP.md`](docs/SETUP.md).

## Build and test

```bash
JAVA=/path/to/java21/bin/java ./build.sh
JAVA=/path/to/java21/bin/java ./tools/run-tests.sh
python3 tools/consistency_check.py
```

The headless suite tests game rules, allocation/cleanup policies, manual slot configuration/migration, compass-slot configuration, hub returns, and NPC/skin validation. Packet rendering and Bukkit event behavior still require testing on a real Paper server. **Real Paper 1.21.4 and SkinRestorer NPC integration testing has not been run for this work.** No production deployment was performed.

The 1.3.3 owner ZIP is built from this working tree and has a versioned checksum sidecar at `release/SHA256SUMS-1.3.3.txt`; older versioned archives and checksum files are retained unchanged. Verify the ZIP from the same directory as its sidecar with `sha256sum -c SHA256SUMS-1.3.3.txt`. The package also contains checksums for its JAR, defaults, and documentation.
