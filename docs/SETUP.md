# Setup guide — Mace Roulette

For one ordinary Paper server. Mace Roulette does not need a proxy, database, extra port, companion plugin, or third-party NPC plugin. Use a disposable test server first; this guide does not authorize or perform any production change.

## Requirements and install

- Paper 1.21.4 and Java 21. Folia is not supported.
- Four to eight players per match, up to eight manual slots.
- SkinsRestorer is optional. Citizens is neither required nor used for NPCs.

Copy the plugin JAR into `plugins/`, start Paper once to create `plugins/MaceRoulette/config.yml` and `messages.yml`, then stop normally before editing config. Back up both the target world and plugin data before arena setup. Existing worlds and structures are not moved or deleted by migration; setup writes only inside the configured journaled region and checks slot overlaps first.

## Manually configure each slot

There are eight slot IDs, 1 through 8. Each slot has its own arena world/center, waiting-lobby world/location/orientation, generated readiness, queue, match state, and cleanup barrier. No slot is built automatically from another slot's coordinates.

For each slot, stand at the desired location and run:

```text
/mr setcenter 1
/mr setlobby 1
/mr setup 1
```

Use the chosen ID for each command; repeat for every slot you want to make selectable. The center command sets the center to the block under the operator's feet (centered in X/Z, floor block below). The lobby command records the exact position and yaw/pitch. Both worlds must already be loaded. `/mr setup <id>` rejects incomplete configuration, unloaded worlds, any arena/lobby overlap with an 8-block buffer, and active match/reset state before writing blocks. Check `/mr arenas` and `/mr matches` after setup.

**Slot 1 is not automatically ready.** On upgrade, the old primary configuration is copied to slot 1 only, with `generated: false`. This migration does not generate blocks or change coordinates/worlds. Run `/mr setup 1` after reviewing it. Slots 2–8 stay unconfigured until explicitly set. A fresh install also requires manual setcenter/setlobby/setup for slot 1; defaults are never selected as an arena.

Quick Join and the selector show only configured, generated slots with loaded worlds, free capacity, and a completed cleanup barrier. A new match is not created by allocating an offset, and incomplete slots do not appear as choices.

## Lobby and hub behavior

`/mr setlobby <id>` is the independent waiting spawn for that arena. `/mr sethub` separately saves the central return destination's world, XYZ, yaw, and pitch. Set `lobby.build: true` to generate waiting areas. With `lobby.build-central: false`, `/mr setup <id>` still creates a compact waiting pad for **each** slot and skips full plaza generation. If `lobby.build: false`, setup refuses to make a slot selectable without a generated waiting area.

Players are restored and arena cleanup must finish before they are returned. Return order is custom hub, configured proxy lobby, then a usable local generated waiting area. If none is available, players remain at their restored location. No hub or missing arena is created implicitly.

## Compass and native selector NPC

The compass is protected in hotbar slot 1 (inventory index 0), including from moving, dropping, offhand swapping, and inventory automation. If occupied, its current item is moved only to an available inventory slot or empty offhand; if there is no safe space, the plugin leaves all items alone. `/mr menu` remains available.

Operators may use `/mr npc create [profile-name] [skin-username-or-uuid]` and `/mr npc remove`. Mace Roulette owns one persistent NPC location/orientation, uses a native packet-rendered player model with a Bukkit `Interaction` click target, and opens the same selector on right-click. It is not an Armor Stand and does not use Citizens. If SkinsRestorer is installed, the plugin checks API compatibility and resolves a signed skin via its supported lookup API; missing/unsupported skin lookup falls back to a default skin. Packet mappings and API behavior must be confirmed on the exact Paper/SkinRestorer versions in a disposable server.

## Helpful commands

`/mr join`, `/mr menu`, `/mr leave`, `/mr lobby`, `/mr playagain`, `/mr matches`, `/mr arenas`, `/mr info`, `/mr setcenter <id>`, `/mr setlobby <id>`, `/mr setup <id>`, `/mr sethub`, `/mr npc create`, `/mr npc remove`, `/mr repair <id>`, `/mr reload`, `/mr stop`.

See [`COMMANDS_PERMISSIONS.md`](COMMANDS_PERMISSIONS.md) for permission nodes and [`CONFIGURATION.md`](CONFIGURATION.md) for settings.

## Recovery and rollback

- Keep the world backup, all `arena-journal*.yml` / `lobby-journal*.yml` files, and the plugin data directory. Do not delete a journal while cleanup is incomplete.
- Let matches finish before changing arena settings. If a reset barrier is waiting, load the relevant world and use `/mr repair <id>` only after reviewing server logs.
- Stop Paper normally before replacing or rolling back the JAR. Restore the matching plugin-data backup as well as the prior JAR. Do not hot-reload during a match.
- Setup restores journaled blocks when its waiting-area generation fails after arena generation; retain journals for recovery.

## Validation status

Headless tests and Java 21 compilation exercise source-level policies. A real Paper 1.21.4 plus SkinRestorer NPC runtime test was **NOT RUN** for this work. Do not interpret mocks or successful compilation as proof of packet/API runtime compatibility. See [`TESTING.md`](TESTING.md) for the current test results and limits.
