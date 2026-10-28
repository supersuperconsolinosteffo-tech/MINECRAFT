# Live regression suites

These are the scripts that produced the live evidence in
[`docs/TESTING.md`](../../docs/TESTING.md) §5.6. They drive **real protocol clients**
(`mineflayer`) against a **real Paper server**, so they exercise packets, inventories, damage
events, chat and the state machine end to end — not mocks.

They are *not* part of the plugin build and are never shipped in the jar.

## What each suite proves

| Script | Clients | Checks | Covers |
|---|---|---|---|
| `fix_wind.js` | 4 | 13 | A wind charge actually leaves the assassin's hand: block click not denied, the follow-up `use_item` launches it, knockback is real, the item is consumed, no duplication, mace retained, non-assassins have none |
| `fix_combat.js` | 4 | 14 | Run **once per server JVM** — it is the suite that caught the event-priority bug; a single run is not enough. Only a genuine mace smash eliminates: flat hit refused and harmless, sub-1.5-block fall refused, real smash eliminates, second attack cannot eliminate again, sword/fist refused, non-assassin refused, environmental damage cannot kill, mirror hit fails the round and eliminates nobody |
| `fix_match.js` | 4 | 13 | Two consecutive matches won with smashes only, everyone else spectating, lobby return, clones gone, clean log |
| `preserve.js` | 4 | 19 | No collateral regression: `/mr setup`, mirror maths, boss bar, flight `item_display` lifecycle, `/swap`, shrink, restore, lobby return, `/mr fs` |
| `fix_death.js` | 4 | 7 | Death vectors (ring shrink under your feet, 45-block fall, `/kill`) cannot eliminate; a real smash still can |
| `fix_blast.js` | 4 | 7 | A mace smash is an explosion: a bystander standing next to the target is not eliminated, not damaged, and exactly one elimination is announced |
| `fix_skin.js` | 4 | 7 | Skin-property plumbing (needs the probe plugin's `/addskin`, see below) |
| `vanilla.js` | 1 | — | Control experiment: proves a block click alone launches 0 wind charges and the follow-up `use_item` launches 1 (i.e. the throw is vanilla's own fallback path) |

## Requirements

1. **Paper 1.21.1+** server, offline mode, `online-mode=false`, `enable-rcon=true` with
   `rcon.password=testrcon` and `rcon.port=25575` (override with `MR_RCON_PASS`/`MR_RCON_PORT`).
2. The plugin jar in `plugins/`. The server must have been started with it at least once.
3. Node.js 18+ and the client library:
   ```bash
   cd tools/live && npm install     # mineflayer ^4.39.0
   ```
4. For `fix_skin.js` only: the throw-away diagnostic plugin:
   ```bash
   tools/live/probe/build.sh && cp tools/live/probe/probe.jar <server>/plugins/
   ```
   It logs the raw `DAMAGE`/`INTERACT`/`LAUNCH`/`SWING` events and adds `/addskin <player> [b64]`,
   which injects a synthetic `textures` profile property (offline-mode servers have none, so there
   would otherwise be nothing to copy).
   `fix_wind.js` and `fix_combat.js` use it for *evidence only* — they pass without it, but you lose
   the server-side log lines that prove what the server really saw.

## Running

```bash
cd tools/live
MR_LOG=/path/to/server/logs/latest.log node fix_combat.js
```

Environment overrides for `lib.js`: `MR_HOST`, `MR_PORT`, `MR_RCON_PORT`, `MR_RCON_PASS`, `MR_LOG`.

Each script prints `PASS`/`FAIL` lines with the observed value and a final
`passed: N   failed: M`. Suites assume the server is idle (no match running) when they start; they
start their own matches and clean up with `/mr stop`.

## Notes and gotchas (learned the hard way)

* Teleporting an attacker next to a rim clone is snapped back by the arena clamp — approach from the
  centre side.
* Ending a round by hitting a mirror is not deterministic; use a real smash when a specific arena
  shrink is needed.
* `maceroulette info` prints `Arena radius:`; command replies arrive as RCON text padded with NULs —
  pipe through `grep -a`.
* `mineflayer` has no reliable `player.uuid`; take the real UUID from the server log
  (`UUID of player X is …`).
* Benign log noise to ignore: protodef `SlotComponent`/`ArmorTrimMaterial` warnings, yggdrasil
  public-key failures on a sandboxed host, `moved too quickly!`.
