# Configuration reference

Two files, both generated on first start in `plugins/MaceRoulette/`:

* `config.yml` — gameplay defaults, legacy primary coordinates, hub, lobby build toggles, timings, items and UI settings. The manual per-slot locations and generated states are persisted under `arenas.1` through `arenas.8`.
* `messages.yml` — every player-facing string, grouped with comments.

Reload both with `/maceroulette reload`. Every value is validated when it is loaded: an invalid /
out-of-range value is **reported in the console and replaced by a safe default**; the plugin never
fails to start because of a typo.

Validation rules are implemented in `src/main/java/dev/maceroulette/core/ConfigModel.java` and
covered by the headless test suite (18 validation assertions).

---

## `match`

| Key | Default | Valid range | Meaning |
|---|---|---|---|
| `min-players` | `4` | 4–8 | players required before the countdown starts; forced start still has an absolute four-player floor |
| `max-players` | `8` | 4–8 | hard per-instance cap (raised to `min-players` if lower) |
| `start-countdown-seconds` | `30` | 3–600 | length of the automatic start countdown |
| `auto-start` | `true` | boolean | start automatically when the queue reaches `min-players` |
| `allow-repeat-assassin` | `true` | boolean | may the same player be picked as assassin twice in one match |

## `arena`

| Key | Default | Valid range | Meaning |
|---|---|---|---|
| `world` | `world` | non-empty | world containing the arena |
| `center.x` / `center.z` | `0.5` / `0.5` | ±30 000 000 | exact arithmetic centre of the circle |
| `center.y` | `100.0` | −512–512 | Y of the **walkable floor block** (spawns are at `center.y + 1`) |
| `starting-radius` | `15.0` | 4–96 | initial platform radius in blocks |
| `shrink-per-round` | `1.0` | 0–8 | radius removed after every completed round |
| `min-radius` | `5.0` | 2–`starting-radius` | the arena never shrinks below this |
| `spawn-inset` | `2.0` | 0–`starting-radius − 2` | distance between the platform edge and the spawn ring |
| `floor-thickness` | `2` | 1–8 | solid layers under the floor surface |
| `ring-every` | `5` | 0–32 | draw a marker ring every N blocks (0 = no rings) |
| `clear-above-height` | `14` | 0–64 | blocks above the floor cleared inside the arena when it is generated |
| `protect` | `true` | boolean | block break/place inside the arena columns and the lobby is cancelled |
| `materials.floor-primary` | `QUARTZ_BLOCK` | any block material | main floor |
| `materials.floor-secondary` | `SMOOTH_QUARTZ` | any block material | alternating floor band |
| `materials.ring-marker` | `LIGHT_BLUE_CONCRETE` | any block material | radius marker rings |
| `materials.center-inlay` | `AMETHYST_BLOCK` | any block material | centre decoration |
| `materials.center-core` | `SEA_LANTERN` | any block material | centre core (light) |
| `materials.rim` | `POLISHED_BLACKSTONE` | any block material | arena rim |
| `materials.underside` | `SMOOTH_STONE` | any block material | bottom layer of the platform |

Material names are case-insensitive; unknown or non-block materials fall back to the built-in
default and log a warning.

### Manual arena slots

IDs 1–8 persist independent arena world/center, waiting world/location/yaw/pitch, configured flags, and a generated flag. Configure them only with `/mr setcenter <id>`, `/mr setlobby <id>`, then `/mr setup <id>`. Legacy `arena.*` / `lobby.*` primary coordinates are migrated to slot 1 only, with `generated: false`; there are no offsets, implicit slot creation, or automatic arena generation. On a fresh install slot 1 must also be manually configured. A slot is not eligible until both locations are configured, setup completed, both worlds are loaded, and the local waiting-area region is usable.

## `hub`

| Key | Default | Meaning |
|---|---|---|
| `world` | `""` | Optional loaded world name for the central return hub. Configure in-game with `/mr sethub` to validate and save the exact position and facing. |
| `x`, `y`, `z` | `0.0` | Exact coordinates; not rounded to block centers. |
| `yaw`, `pitch` | `0.0` | Exact view direction captured by `/mr sethub`. |

A custom hub takes priority after queue departure and successful match cleanup. If unset or its world is unavailable, the plugin uses the configured proxy lobby, then a generated local waiting area; when neither exists, the player stays at their restored location and receives an explanation. `/mr setlobby` is separate and continues to control each instance's waiting area.

## `lobby`

| Key | Default | Valid range | Meaning |
|---|---|---|---|
| `world` | arena world | non-empty | world containing the lobby |
| `x` / `z` | `0.5` / `40.5` | ±30 000 000 | lobby plaza centre |
| `y` | `120.0` | −512–512 | **feet** Y of the lobby spawn (the plaza floor is one block below) |
| `yaw` / `pitch` | `180.0` / `0.0` | ±3600 / −90–90 | view direction at the lobby spawn |
| `build` | `true` | boolean | generate the per-instance waiting areas automatically; setting false disables lobby structure generation |
| `build-central` | `true` | boolean | with `build: true`, generate the full plaza at each configured slot's waiting point. When false, each slot still gets a compact journaled waiting pad. No central plaza is generated. |
| `give-join-compass` | `true` | boolean | give the "Join Mace Roulette" compass to players standing in the lobby |
| `join-item-material` | `COMPASS` | item material | material used for the lobby selector item |
| `join-item-slot` | `0` | compatibility key | fixed at Bukkit inventory index 0 (hotbar slot 1); legacy nonzero values are ignored with a warning. The plugin preserves unrelated items when making room and protects the compass from moving/storing/dropping. |

## `network`

| Key | Default | Valid range | Meaning |
|---|---|---|---|
| `lobby-server` | `""` | string | Optional registered BungeeCord-compatible proxy destination. Empty means standalone local lobby; only an outbound standard Connect request is sent. |
| `max-instances` | `8` | compatibility key | Eight manually configured slots are the hard maximum. This legacy key does not create runtimes, place coordinates, or enable offset-based scaling. |

Only persisted manual slots are eligible. Configured and generated state, world readiness, queue capacity, and each slot's reset barrier are checked before allocation. No runtime is generated from a coordinate offset.

## `timings` (seconds)

| Key | Default | Valid range | Meaning |
|---|---|---|---|
| `round-transition-seconds` | `6.0` | 0.5–120 | pause between a resolved round and the next one |
| `shrink-seconds` | `2.0` | 0.1–30 | duration of the shrink step (arena is rebuilt, then the next round starts) |
| `assassin-announce-seconds` | `2.5` | 0.2–20 | time between "the mace is choosing…" and the announcement |
| `mace-travel-seconds` | `1.6` | 0.2–10 | flight time of the decorative mace from centre to assassin |
| `attack-seconds` | `30.0` | 5–300 | how long the assassin has to land the single hit |
| `ending-seconds` | `8.0` | 1–120 | victory screen duration before cleanup |

## `swap`

| Key | Default | Meaning |
|---|---|---|
| `enabled` | `true` | master switch for the swap (item and `/swap`), the action-bar indicator and the rule itself |
| `effects` | `true` | portal particles + enderman sounds when a swap happens |
| `item-material` | `ECHO_SHARD` | material of the `CLONE SWAP` item; the item is recognised by its PDC tag, so changing this never affects ordinary items (an invalid name warns and falls back to `ECHO_SHARD`) |

## `clones`

| Key | Default | Valid range | Meaning |
|---|---|---|---|
| `enabled` | `true` | boolean | render mirror images at all (the reflection maths still runs) |
| `renderer` | `auto` | `auto`, `packets`, `mannequin` | `auto` = fake-player packets, fall back to mannequins; `packets` = same but warns if unavailable; `mannequin` = force the API-only fallback |
| `update-interval-ticks` | `1` | 1–10 | how often clone positions/orientations are pushed (1 = every tick) |
| `hitbox` | `true` | boolean | add the invisible aiming hitbox on each clone (clone hits are detected by the swing ray-cast regardless; the hitbox is the visual/aiming aid) |

## `combat`

| Key | Default | Meaning |
|---|---|---|
| `allow-foreign-damage` | `false` | whether players **not** in the match may hurt participants. Damage to participants is cancelled for the whole match (including the inter-round shrink) and can never be lethal: only a verified mace smash eliminates, so this option changes the "ouch" factor, not the game outcome. |

## `items`

| Key | Default | Meaning |
|---|---|---|
| `unbreakable-mace` | `true` | makes the round mace unbreakable (the attack limit is enforced by the round logic, not by durability) |

## `ui`

| Key | Default | Meaning |
|---|---|---|
| `sounds` | `true` | play the built-in sound effects |
| `particles` | `true` | play the built-in particle effects |
| `bossbar` | `true` | show the round/phase boss bar during a match |

A per-player status sidebar is shown in the lobby and follows the player's owning match. It yields if another plugin replaces the player's scoreboard and restores the previous board on quit or plugin disable.

---

## `messages.yml`

Every message is a single-line legacy-colour string (`&` codes are parsed by the plugin's own
converter, no external serializer needed). `{placeholders}` are replaced at send time; unknown
placeholders are left untouched, missing values become an empty string.

* `prefix` is prepended to every prefixed message (`[MACE ROULETTE]` by default).
* Player messages are grouped by subsystem: `join.*`, `leave.*`, `queue.*`, `countdown.*`,
  `match.*`, `round.*`, `swap.*`, `eliminated.*`, `spectator.*`, `arena.*`, `win.*`, `bossbar.*`,
  `item.*`, `sign.*`, `admin.*`, `info.*`, `error.*`.
* Missing keys fall back to the bundled defaults, so deleting a line never shows `null` to players.
* `/maceroulette reload` re-reads the file; a YAML syntax error is logged and the previous values
  stay active.
