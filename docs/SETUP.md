# Setup guide

This guide takes a fresh Paper server to a playable Mace Roulette match. Everything the game shows
in the world (lobby, arena, centre mace, signs) is generated and removed by the plugin; you never
have to build anything by hand.

## 1. Requirements

* **Paper 1.21.1 or newer** (the plugin declares `api-version: '1.21'` and uses the 1.21
  `Material.MACE`, `Material.WIND_CHARGE` and display entities; it was verified live on
  Paper 1.21.1-128).
* **Java 21** (required by Paper 1.21).
* At least **4 players** for a match; **8** maximum.
* No other plugins are required. Any permissions plugin (LuckPerms, …) is optional.

Folia is **not** supported: the game relies on the global scheduler (`folia-supported: false`).

### Optional: SkinsRestorer

Clone skins work **without** SkinsRestorer: the plugin reads the signed `textures` property from the
player's live `GameProfile` (online-mode) or from their `PlayerProfile`. SkinsRestorer is only needed
for the cases where that is not enough — typically an **offline-mode** server, where Mojang supplies
no textures at all, and skins come from SkinsRestorer's storage.

* It is declared as `softdepend: [SkinsRestorer]`, never a hard dependency. Mace Roulette starts and
  plays normally with it absent, disabled, too old, or broken; every failure path falls back to the
  native profiles.
* **Install:** drop `SkinsRestorer.jar` (15.x, tested against the 15 API) into `plugins/` and restart.
  Not reachable from this sandbox, so the live suites use a stand-in (see `tools/live/README.md`);
  the production path is the real plugin.
* **Correct API version:** the plugin checks `VersionProvider.isCompatibleWith("15")` and logs
  `SkinsRestorer integration: active (API 15.x)` when it can use it, otherwise
  `installed but API … is not compatible with API 15 (native profile fallback)`.
* **No blocking work on the main thread:** only `PlayerStorage#getSkinOfPlayer(UUID)` is called,
  which reads a value the plugin has already resolved and stored. `getSkinForPlayer(...)` — the call
  that may contact Mojang — is deliberately **not** used.
* **What it reads:** the signed `textures` property, value **and** signature together, so the client
  accepts it. A value without its signature is rejected (the client would show the default skin).
* **Priority:** skin plugin API → live `GameProfile` → `PlayerProfile` → default. Because the plugin
  API wins, a skin set through SkinsRestorer overrides the profile — which is what its users expect.

The startup line tells you exactly what happened:

```text
[MaceRoulette] [clones] SkinsRestorer integration: active (API 15.12.6) - clone skins come from its player skins.
[MaceRoulette] Clone skins: source order = skin plugin API (SkinsRestorer) > live GameProfile > player profile | integration: active (API 15.12.6) [hits=…, misses=…, errors=…]
```

## 2. Install

1. Copy `dist/MaceRoulette-1.2.5.jar` into `plugins/`.
2. Start the server. On first start the plugin writes:
   * `plugins/MaceRoulette/config.yml`
   * `plugins/MaceRoulette/messages.yml`
3. Watch the console. You should see:

   ```text
   [MaceRoulette] Starting Mace Roulette 1.2.5 (Paper 1.21.1+ / Java 21)
   [MaceRoulette] Arena center: world 0.5/100.0/0.5 radius 15.0 (min 5.0)
   [MaceRoulette] Lobby: world 0.5/120.0/40.5 [not generated]
   [MaceRoulette] Clones: packets (fake players) [ready (...)]   <- or "mannequin (...)"
   [MaceRoulette] Players: 4-8, swaps enabled
   ```

   The `Clones:` line tells you which renderer is active. `packets (fake players)` uses
   `Clientbound*` packets and the player's real skin; `mannequin (...)` is the public-API fallback
   (player-head mannequin). Both are fully playable — see
   [Known limitations](FINAL_REPORT.md#10-known-limitations).

## Proxy network return (source change in this redesign branch)

The source branch now has an **outbound-only** standard `BungeeCord` plugin-message transfer for `/maceroulette lobby` and match-end lobby return. This is not yet present in the checked-in `MaceRoulette-1.2.5.jar`; it must be rebuilt from source before use. It does not add a lobby-to-backend NPC/GUI add-on, multi-match allocation, a control port, a TCP service, or any new shared secret.

For a Velocity network, the owner must have the usual secure forwarding already configured for the Paper backend and enable Velocity's BungeeCord plugin-message channel (`bungee-plugin-message-channel = true` in `velocity.toml`). Do not weaken modern forwarding or expose the backend to arbitrary direct clients. The proxy already needs a `servers` entry for its lobby; set that exact registered name in the backend's `plugins/MaceRoulette/config.yml`:

```yaml
network:
  lobby-server: lobby
```

The value is a proxy server label, not an IP or `host:port`. Empty string keeps standalone local-lobby behavior. Players can use `/maceroulette lobby`; end-of-match cleanup also sends a Connect request. Plugin messaging is best effort and does not confirm that the lobby accepted the transfer. There is no additional Mace Roulette Pterodactyl port, Egg change, container DNS, or custom network secret.

**Not yet provided:** the lobby-facing installer/add-on for NPC, menu, or button entry; one-JVM multi-match architecture; Play Again; and the final pair of lobby/backend release artifacts. Existing proxy-side command/NPC tools can route players to the backend, but do not provide Mace Roulette matchmaking or GUI integration by themselves.

## 3. Choose where the lobby and arena go

The defaults are safe for a **void/skyblock test world**: lobby at `world 0.5 / 120 / 40.5`,
arena centre at `world 0.5 / 100 / 0.5`, radius 15. The arena is a floating platform, so it does
not need terrain underneath, but the world must be loaded.

> **Do not** place the arena inside a protected region you care about. The plugin journals and
> restores every block it changes, but during a match the arena volume (a cylinder of the arena
> radius + 14 blocks above the floor) is cleared of blocks.

### Point-and-click placement (recommended)

1. Teleport to where players should appear in the lobby, look in the direction they should face:

   ```text
   /maceroulette setlobby
   ```

2. Teleport to where the **centre of the arena floor** should be — stand on the block that will be
   the floor, not in the air — and run:

   ```text
   /maceroulette setcenter
   ```

   The command uses the block you are standing on as the floor (`center.y = your feet Y − 1`) and
   your X/Z block centre.

### Or edit `config.yml`

```yaml
arena:
  world: world
  center:
    x: 0.5
    y: 100.0     # Y of the walkable floor block
    z: 0.5

lobby:
  world: world
  x: 0.5
  y: 120.0       # feet position of the lobby spawn
  z: 40.5
  yaw: 180.0
```

Then `/maceroulette reload`.

## 4. Generate the world

```text
/maceroulette setup
```

This single command:

* builds the **lobby plaza** — an 11-block-radius quartz platform with a lantern centre, four
  quartz pillars with lanterns and four glowing instruction signs (join, rules, swap, clones),
* builds an **arena preview** at the configured radius (so you can check placement before a match),
* moves the **world spawn** into the lobby.

You can also run the parts separately:

| Command | Effect |
|---|---|
| `/maceroulette buildlobby` | generate the lobby plaza only (honours `lobby.build`) |
| `/maceroulette buildarena` | generate/refresh the arena preview |
| `/maceroulette forcestart` (`fs`) | start now even below `match.min-players` (minimum 2) |
| `/maceroulette resetarena` | restore every block the arena changed |
| `/maceroulette removelobby` | restore every block the lobby changed |

The lobby is generated once. On later restarts the plugin detects the existing lobby via
`plugins/MaceRoulette/lobby-built.flag` (world + coordinates + 0.5-block tolerance) and does not
rebuild it; if you move the lobby coordinates it is treated as missing and can be regenerated.

## 5. Verify the setup

```text
/maceroulette info
```

Example output (green = OK):

```text
----- MACE ROULETTE -----
State: WAITING
Queue: 0/8
Alive: 0
Round: 0
Arena radius: 15
Clones: 0 (packets (fake players) [...])
Center: 0.5, 100, 0.5 (world)
Lobby: 0.5, 120, 40.5 (world)
-------------------------
arena built: true, lobby generated: true, swap used: false
```

If `arena built` is `false`, run `/maceroulette buildarena`. The arena is also (re)built
automatically at the start of every match, so a preview is optional.

## 6. Permissions

Defaults: `maceroulette.play` and `maceroulette.swap` are granted to everyone, all admin nodes are
op-only. With LuckPerms:

```text
/lp group default permission set maceroulette.play true
/lp group default permission set maceroulette.swap true
/lp group admin permission set maceroulette.admin true
```

A node list is in the [README](../README.md#permissions).

### Starting with fewer players

`/maceroulette forcestart` (alias `/mr fs`, permission `maceroulette.admin.forcestart`, implied by
`maceroulette.admin`) starts the match immediately with whatever is queued, ignoring
`match.min-players` and skipping a running countdown. It refuses fewer than 2 players and more than
`match.max-players`, and a refusal leaves the queue untouched so you can add players and retry.
Players see `Forced start: N player(s) (the usual minimum is M).` before the match banner.

## 7. First match

1. Four players each run `/maceroulette join` (or right-click the compass in the lobby).
2. A 30-second countdown starts automatically (`match.auto-start: true`,
   `match.start-countdown-seconds: 30`). An admin can skip the wait with
   `/maceroulette start` (still needs `match.min-players` players), or start a smaller match with
   `/maceroulette forcestart` — the floor is always 2 players, because a single player has nobody
   to eliminate.
3. The arena is built, players are teleported to the spawn ring, one clone appears per player and
   the round banner shows the current radius.
4. The mace chooses an assassin, flies to them and hands over one Mace + one Wind Charge.
5. The assassin strikes once. A mirrored player is eliminated; a clone hit or a timeout wastes the
   round.
6. The arena shrinks by one block per round. Last player standing wins, sees the victory screen and
   everyone returns to the lobby with their pre-match inventory, XP, effects and game mode restored.

Every player receives one **`CLONE SWAP`** item (hotbar slot 8) when the ability becomes
available and can right-click it **once per match** to trade places with their own mirror image; it
is taken away when used, on elimination, on disconnect and at match end. `/swap` does the same thing
and obeys the same one-use rule. Clones also mirror crouching.

## 8. Stop, reset and uninstall

* `/maceroulette stop` — aborts the running match, removes the arena/clones/mace, restores players
  and the world, and returns everyone to the lobby.
* If the server is stopped mid-match, the block journal (`plugins/MaceRoulette/arena-journal.yml`)
  is read on the next start and the arena is restored automatically.
* To remove the plugin completely: run `/maceroulette removelobby` and `/maceroulette resetarena`,
  stop the server, delete the jar and (optionally) the `plugins/MaceRoulette` folder (it only
  contains config, messages, the two journals and the lobby flag).

## 9. Troubleshooting

| Symptom | Cause / fix |
|---|---|
| `World 'xxx' is not loaded!` in the console | `arena.world` / `lobby.world` must name a loaded world (case-sensitive). |
| Players fall into the void | The arena platform is at `arena.center.y`; make sure the whole area is inside the world border and not inside another plugin's region that blocks block changes. |
| Nothing is generated | Look for `[arena]`/`[lobby]` warnings in the console; usually a region protection plugin is cancelling the block changes or the world is read-only. |
| `Clones: mannequin (...)` instead of packets | The server does not expose the expected `net.minecraft.*` classes (a very new/old or heavily remapped build). The game still works; the fallback renders the player's skin on a mannequin. |
| Sign text is empty | The server's sign API differs (1.20+ Adventure-only signs). Signs are cosmetic; the game does not depend on them. |
| `/swap` says "You cannot swap right now" | Swaps are only allowed while the round is live (intro, announcement, mace travel, attack). |
| The swap item is missing from the hotbar | It is granted only while the swap is allowed and only to living players who have not used it; it is removed on use, elimination, disconnect and at match end. |
| Match does not start | At least `match.min-players` players must be queued; if `match.auto-start` is `false`, use `/maceroulette start`, or `/maceroulette forcestart` to run with 2–3 players. |
