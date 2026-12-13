# Owner setup guide — Mace Roulette 1.3.2

This guide assumes one ordinary Paper server. **No proxy, second backend, companion plugin, database, extra port, Docker network, or source changes are needed.** The plugin creates its config and message files itself. Use a disposable test server before installing on a busy production world.

## Requirements

- Paper **1.21.1 or newer**, Java **21**. Folia is not supported.
- Four to eight players per match. The plugin can host several independent match areas in the same Paper world/JVM.
- No required dependencies. Citizens and SkinsRestorer are optional.
- Enough free space in the configured world for offset match regions. Keep the configured center and lobby away from existing builds and protected land.

## Install from the release ZIP

1. Download and extract `MaceRoulette-1.3.2.zip`.
2. Upload **only** `MaceRoulette-1.3.2.jar` to `<server-root>/plugins/`.
3. Start Paper normally. On first startup, let it finish and stop normally once if you want to edit the generated defaults before enabling play.
4. Inspect `plugins/MaceRoulette/config.yml`. The server has not been made online-safe by this guide; back up the world before arena setup.
5. Start the server again. Check the plugin startup lines and `/mr info`.

The ZIP keeps `defaults/config.yml` and `defaults/messages.yml` for reference. The plugin's data-folder files are authoritative after install; don't upload the `defaults/` folder as another plugin.

### Pterodactyl

Use an existing Paper 1.21+ egg/container with Java 21. Upload the JAR using the panel's **Files** page to `plugins/MaceRoulette-1.3.2.jar` (create the `plugins` folder if necessary), then restart. Do not create or expose extra allocations/ports for Mace Roulette. Keep the normal server port and any RCON allocation private; RCON is only used by the optional disposable test suite, not by the plugin. Follow the same in-game setup below. If you cannot edit files through the panel, use SFTP and the same destination path.

## First-time in-game setup

1. Join as an operator (or grant `maceroulette.admin.setup`). Choose a protected-free local waiting-area point, face the direction players should look, then run `/mr setlobby`. Optionally stand at the exact central return destination and run `/mr sethub`; its world, XYZ, yaw and pitch are saved exactly.
2. Stand on the **arena floor block** where the primary arena center belongs and run `/mr setcenter`. The command sets the center's floor Y to the block under your feet. The configured world must be loaded.
3. Run `/mr setup`. It generates waiting areas (if `lobby.build` is enabled) and the primary arena preview. Set `lobby.build-central: false` to skip the full central plaza while keeping per-instance waiting areas (the primary keeps a compact queue pad). It never deletes existing world content. Review locations first.
4. Check `/mr info`, `/mr matches`, and `/mr arenas`. Make sure the primary arena/lobby are where you expect and that the world has sufficient space for scaled-out matches.
5. Invite four players and have them use `/mr join` or the lobby compass. The fourth player triggers the configured countdown (default 30 seconds); players can still join during COUNTDOWN, up to eight. Admin `/mr start` skips the timer but still requires the configured four-player minimum; `/mr forcestart` skips the timer/minimum but never starts with fewer than four.

The settings `network.max-instances` (default 8) and `arena.starting-radius` determine region spacing. The plugin uses offset regions in the configured world. Reserve a quiet area with adequate clearance for all configured instances; don't assume that an existing protected-region plugin will automatically understand this plugin's offset regions.

## Commands and permissions

Use `/mr help` in game or see [`COMMANDS_PERMISSIONS.md`](COMMANDS_PERMISSIONS.md). Essentials include `/mr join`, `/mr menu`, `/mr leave`, `/mr lobby`, `/mr playagain`, `/mr matches`, `/mr setup`, `/mr stop`, and `/mr repair <match-id>`.

For LuckPerms, example grants:

```text
/lp group default permission set maceroulette.play true
/lp group default permission set maceroulette.swap true
/lp group admin permission set maceroulette.admin true
```

Never grant setup/repair or stop permissions to untrusted players.

## Backups, updates, and rollback

- Before first `/mr setup`, back up the configured world and `plugins/MaceRoulette/`.
- Let a running match finish before replacing the plugin. For planned maintenance, use `/mr stop`, wait for `/mr matches` to show the primary instance as `WAITING`, then stop Paper normally. A reset barrier may take time if the world cannot accept restoration writes; do not delete its journal.
- To update, stop Paper, preserve the whole plugin data folder, replace the JAR, start, and inspect console warnings. Do not use `/reload` or hot-swap the JAR in a live match.
- To rollback, stop Paper, restore the previous JAR **and** matching plugin data backup, start and verify. Keep the release ZIP and SHA-256 file.
- If you uninstall, stop the server cleanly first. The plugin attempts to restore managed block journals on shutdown; retain the data folder and world backup until you have confirmed the area.

## Troubleshooting

| Symptom | Checks / recovery |
|---|---|
| Plugin is not enabled | Confirm Paper (not CraftBukkit/Spigot) and Java 21; read the first exception in `logs/latest.log`; verify the JAR was uploaded intact with SHA-256. |
| `world` / location error | Set `arena.world` and `lobby.world` to exact loaded world names, run `/mr reload`, then `/mr setcenter`, `/mr setlobby`, `/mr setup`. |
| Players cannot join | Check `maceroulette.play`, `/mr matches`, match capacity, and whether the instance is `RESETTING`/behind a recovery barrier. Wait for recovery; an operator may use `/mr repair <id>` to request another cleanup pass. |
| Arena/lobby location is wrong | Stop play, correct point with `/mr setcenter` or `/mr setlobby`, then rebuild. Back up the world before running block restore commands. |
| A lobby compass is missing | Check `lobby.give-join-compass`, `lobby.join-item-material`, `lobby.join-item-slot`; players can still use `/mr menu`. |
| Citizens NPC does nothing | Citizens is optional; confirm it loaded before Mace Roulette and use `/mr npc bind` while selecting the intended NPC. Without Citizens, use `/mr menu`. |
| Clone skins are defaults | Check online-mode/profile behavior. SkinsRestorer is optional for offline/custom skins; inspect the plugin startup integration line. |
| Proxy lobby transfer does nothing | Leave `network.lobby-server: ""` for local standalone operation, or set the exact registered proxy server name and enable the proxy's normal BungeeCord plugin-message channel. This is best-effort outbound Connect only. |
| Recovery journal remains | Don't delete `arena-journal-match-*.yml` or `lobby-journal-match-*.yml`; confirm the world is loaded/writable, inspect console errors, then use `/mr repair <id>`. Preserve a world backup. |

## Optional integrations

Core play works with no optional plugins. Refer to [`OPTIONAL_INTEGRATIONS.md`](OPTIONAL_INTEGRATIONS.md). Citizens, SkinsRestorer, and a proxy are never a prerequisite to boot or play standalone.

## Testing caveat

This repository includes headless tests and a disposable Paper integration workflow that provisions its own server and clients. Mace Roulette 1.3.2 passed the build, release packaging, real-client compass/multi-match/smash, and shutdown/restart restoration suites on disposable Paper 1.21.1 build 128 (GitHub Actions run [49110346122](https://github.com/supersuperconsolinosteffo-tech/MINECRAFT/actions/runs/49110346122)). Optional Citizens runtime validation was skipped, so no Citizens compatibility is claimed. See [`TESTING.md`](TESTING.md) for exact results. Never use a live production world just to test the plugin.
